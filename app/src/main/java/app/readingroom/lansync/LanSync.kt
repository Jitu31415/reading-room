package app.readingroom.lansync

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.random.Random

sealed interface LanState {
    /** Visible to other devices and looking for them. [message] says why the last attempt ended. */
    data class Searching(val message: String? = null) : LanState
    data class Connecting(val peer: String) : LanState
    data class Compare(val peer: String, val code: String, val answered: Boolean = false) : LanState
    data class Transferring(val peer: String) : LanState
    /** [fresh] is what this device does not have yet; [known] counts what it already had. */
    data class Received(val peer: String, val fresh: Offer, val known: Int) : LanState
}

/**
 * Finds another copy of Reading Room on the same Wi-Fi and talks to it. Both devices do the same thing: they announce
 * themselves (DNS-SD), listen, and list who else is there; whoever is tapped becomes the host. It works only while its
 * screen is open: [close] stops everything.
 */
class LanSync(context: Context, private val scope: CoroutineScope, private val repo: LanSyncRepository) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** The model, not the name the owner gave the phone: everyone on the Wi-Fi can see it. The suffix tells twins apart. */
    val name = "${Build.MODEL.take(30)} ${Random.nextInt(0x1000, 0x10000).toString(16)}"

    private val _state = MutableStateFlow<LanState>(LanState.Searching())
    val state: StateFlow<LanState> = _state.asStateFlow()

    private val found = MutableStateFlow<Map<String, NsdServiceInfo>>(emptyMap())
    private val _devices = MutableStateFlow<List<String>>(emptyList())
    val devices: StateFlow<List<String>> = _devices.asStateFlow()

    private val _address = MutableStateFlow<String?>(null)
    /** Where this device listens, for typing in by hand. null = not on a local network. */
    val address: StateFlow<String?> = _address.asStateFlow()

    private var offer = Offer()
    private var server: ServerSocket? = null
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val jobs = mutableListOf<Job>()
    private var answer: CompletableDeferred<Boolean>? = null

    /** One conversation at a time: set from tapping a device, or from a finished handshake, until it ends. */
    private val busy = AtomicBoolean(false)

    fun start(share: Offer) {
        offer = share
        val socket = try {
            listen()
        } catch (e: IOException) {
            _state.value = LanState.Searching("This device could not open a connection: ${e.message}")
            return
        }
        server = socket
        jobs += scope.launch(Dispatchers.IO) {
            while (isActive) {
                val peer = try { socket.accept() } catch (e: IOException) { break } // closed by stopSearching()
                if (arrivedLocally(peer)) launch { host(peer) } else runCatching { peer.close() }
            }
        }
        jobs += scope.launch(Dispatchers.IO) {
            while (isActive) {
                _address.value = localAddress()?.let { if (socket.localPort == PORT) it else "$it:${socket.localPort}" }
                delay(3_000)
            }
        }
        announce(socket.localPort)
        discover()
    }

    fun connect(device: String) {
        val service = found.value[device] ?: return
        join(device) {
            resolve(service) ?: throw LanSyncException("$device is no longer there. Open Wi-Fi sync on it again.")
        }
    }

    /** [typed] is what the other device shows as its address: "192.168.0.12" or "192.168.0.12:40000". */
    fun connectTo(typed: String) = join(typed.trim()) {
        parseAddress(typed) ?: throw LanSyncException("That is not an address on this Wi-Fi. Type it as the other device shows it.")
    }

    fun answer(numbersMatch: Boolean) {
        _state.update { if (it is LanState.Compare) it.copy(answered = true) else it }
        answer?.complete(numbersMatch)
    }

    fun close() {
        stopSearching()
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    private fun join(label: String, locate: suspend () -> InetSocketAddress) {
        if (!busy.compareAndSet(false, true)) return
        _state.value = LanState.Connecting(label)
        jobs += scope.launch(Dispatchers.IO) {
            val socket = Socket()
            try {
                val target = locate()
                networkFor(target.address)?.bindSocket(socket)
                socket.connect(target, CONNECT_MS)
                talk(socket, Exchange.handshake(socket, joining = true, myName = name))
            } catch (e: IOException) {
                fail((e as? LanSyncException)?.message ?: "Could not reach $label. Check that both devices are on the same Wi-Fi and Wi-Fi sync is open on both.")
            } finally {
                runCatching { socket.close() }
            }
        }
    }

    private suspend fun host(socket: Socket) {
        // Until the handshake is complete this may be anything that found the port, so problems are not shown.
        val link = try { Exchange.handshake(socket, joining = false, myName = name) } catch (e: IOException) { return }
        if (!busy.compareAndSet(false, true)) { runCatching { socket.close() }; return }
        talk(socket, link)
    }

    private suspend fun talk(socket: Socket, link: SecureLink) {
        val confirmed = CompletableDeferred<Boolean>().also { answer = it }
        _state.value = LanState.Compare(link.peerName, link.code)
        try {
            val received = Exchange.run(socket, link, offer, confirmed, repo::load) { _state.value = LanState.Transferring(link.peerName) }
            val fresh = repo.newHere(received)
            stopSearching()
            _state.value = LanState.Received(link.peerName, fresh, received.choices().size - fresh.choices().size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            fail((e as? LanSyncException)?.message ?: "The connection was lost. Try again.")
        }
    }

    private fun fail(message: String) {
        _state.value = LanState.Searching(message)
        busy.set(false)
    }

    // ---- being found and finding -----------------------------------------------------------

    private fun announce(port: Int) {
        val info = NsdServiceInfo().apply { serviceName = name; serviceType = SERVICE; this.port = port }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) { registration = null }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registration = listener
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun discover() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) { discovery = null } // typing the address still works
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) { if (info.serviceName != name) show { it + (info.serviceName to info) } }
            override fun onServiceLost(info: NsdServiceInfo) = show { it - info.serviceName }
        }
        discovery = listener
        nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun show(change: (Map<String, NsdServiceInfo>) -> Map<String, NsdServiceInfo>) {
        found.update(change)
        _devices.value = found.value.keys.sorted()
    }

    @Suppress("DEPRECATION") // its replacement needs Android 14
    private suspend fun resolve(service: NsdServiceInfo): InetSocketAddress? = withTimeoutOrNull(RESOLVE_MS) {
        suspendCancellableCoroutine { waiting ->
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (waiting.isActive) waiting.resume(info.host?.takeIf(::isLocal)?.let { InetSocketAddress(it, info.port) })
                }
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { if (waiting.isActive) waiting.resume(null) }
            })
        }
    }

    private fun stopSearching() {
        registration?.let { runCatching { nsd.unregisterService(it) } }
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        registration = null
        discovery = null
        runCatching { server?.close() }
        server = null
    }

    private fun listen(): ServerSocket = try {
        bind(PORT)
    } catch (e: IOException) {
        bind(0) // taken by something else: any free port, shown as part of the address
    }

    private fun bind(port: Int) = ServerSocket().apply {
        try { reuseAddress = true; bind(InetSocketAddress(port)) } catch (e: IOException) { close(); throw e }
    }

    /**
     * On a Wi-Fi without internet, or with a VPN on, Android would send this over mobile data or the VPN. Picks the
     * network the address is directly on. null (nothing to pick) when this device is itself the hotspot.
     */
    @Suppress("DEPRECATION")
    private fun networkFor(target: InetAddress) = connectivity.allNetworks.firstOrNull { network ->
        connectivity.getLinkProperties(network)?.takeIf { usable(it.interfaceName) }?.routes?.any { !it.isDefaultRoute && it.matches(target) } == true
    }

    companion object {
        private const val SERVICE = "_readingroom._tcp"
        const val PORT = 47321
        private const val CONNECT_MS = 5_000
        private const val RESOLVE_MS = 6_000L

        /** Home-network ranges only: nothing here ever talks to the internet. */
        internal fun isLocal(a: InetAddress): Boolean = when (a) {
            is Inet6Address -> a.isLinkLocalAddress || a.isLoopbackAddress || (a.address[0].toInt() and 0xFE) == 0xFC
            else -> a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress
        }

        private val IPV4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?::(\d{1,5}))?""")

        internal fun parseAddress(typed: String): InetSocketAddress? {
            val parts = IPV4.matchEntire(typed.trim())?.groupValues ?: return null
            val bytes = parts.subList(1, 5).map { it.toInt() }.also { if (it.any { b -> b > 255 }) return null }
            val port = parts[5].ifEmpty { "$PORT" }.toInt().takeIf { it in 1..65535 } ?: return null
            return InetSocketAddress(InetAddress.getByAddress(ByteArray(4) { bytes[it].toByte() }), port).takeIf { isLocal(it.address) }
        }

        /** Mobile data and VPN interfaces can have home-looking addresses too, so they are ruled out by name. */
        private val NOT_LOCAL = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "ipsec", "wwan", "clat", "v4-", "dummy")
        private fun usable(interfaceName: String?) = interfaceName != null && NOT_LOCAL.none { interfaceName.startsWith(it) }

        private fun arrivedLocally(socket: Socket): Boolean =
            isLocal(socket.inetAddress) && runCatching { usable(NetworkInterface.getByInetAddress(socket.localAddress)?.name) }.getOrDefault(false)

        private fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && usable(it.name) }
                .sortedByDescending { it.name.startsWith("wlan") }
                .firstNotNullOfOrNull { i -> i.inetAddresses.toList().firstOrNull { it is Inet4Address && isLocal(it) }?.hostAddress }
        }.getOrNull()
    }
}
