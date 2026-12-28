package app.readingroom.lansync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A problem worth showing to the user as it is. */
class LanSyncException(message: String) : IOException(message)

class Frame(val type: Int, val body: ByteArray)

/**
 * An encrypted connection between two devices that have never met.
 *
 * Both sides make a throwaway P-256 key and agree on a secret (ECDH). That alone does not say WHO is on
 * the other end, so both screens show [code], derived from everything that was exchanged, and nothing is
 * sent until both people say the numbers match. The joining side first sends only a hash of its key and
 * nonce (a commitment): someone in the middle must choose their own values before seeing the real ones,
 * so they cannot search for values that give both screens the same number. This is the scheme behind
 * Bluetooth's "do these numbers match?".
 *
 * After that, frames are AES-256-GCM with one key per direction and a counter as the nonce, so frames
 * cannot be read, changed, replayed or reordered.
 */
class SecureLink private constructor(
    private val input: DataInputStream,
    private val output: DataOutputStream,
    sendKey: ByteArray,
    receiveKey: ByteArray,
    val code: String,
    val peerName: String,
) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sent = 0L
    private var received = 0L

    fun send(type: Int, body: ByteArray = ByteArray(0)) {
        val sealed = Cipher.getInstance(CIPHER).run {
            init(Cipher.ENCRYPT_MODE, sendKey, nonce(sent++))
            update(byteArrayOf(type.toByte())).orEmpty() + doFinal(body)
        }
        output.writeInt(sealed.size)
        output.write(sealed)
        output.flush()
    }

    fun receive(maxBytes: Int): Frame = readable {
        val size = input.readInt()
        if (size < TAG_BYTES + 1 || size > maxBytes + TAG_BYTES + 1) throw LanSyncException(DAMAGED)
        val sealed = ByteArray(size).also(input::readFully)
        val plain = try {
            Cipher.getInstance(CIPHER).run { init(Cipher.DECRYPT_MODE, receiveKey, nonce(received++)); doFinal(sealed) }
        } catch (e: GeneralSecurityException) {
            throw LanSyncException(DAMAGED)
        }
        Frame(plain[0].toInt(), plain.copyOfRange(1, plain.size))
    }

    private fun nonce(counter: Long) = GCMParameterSpec(TAG_BYTES * 8, ByteBuffer.allocate(12).putInt(0).putLong(counter).array())

    companion object {
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val TAG_BYTES = 16
        private const val NONCE_BYTES = 16
        private const val MAX_NAME_BYTES = 160
        /** Changes when the exchange changes, so two versions that cannot talk say so. */
        private val MAGIC = "RRSYNC01".toByteArray(Charsets.US_ASCII)

        /** An encoded P-256 public key is always this long and starts with the same bytes up to the point itself. */
        private const val KEY_BYTES = 91
        private const val KEY_PREFIX_BYTES = 27

        private const val DAMAGED = "The other device sent something unreadable. Try again."

        /** Blocking. The caller sets the socket's timeout and closes it on failure. */
        fun open(rawIn: InputStream, rawOut: OutputStream, joining: Boolean, myName: String): SecureLink = readable {
            val input = DataInputStream(rawIn.buffered())
            val output = DataOutputStream(rawOut.buffered())

            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val me = Side(pair.public.encoded, ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes), myName.toByteArray().let { if (it.size > MAX_NAME_BYTES) ByteArray(0) else it })
            check(me.key.size == KEY_BYTES)

            val peer: Side
            if (joining) {
                output.write(MAGIC); output.write(me.commitment()); output.writeName(me.name); output.flush()
                input.expectMagic()
                peer = Side(input.bytes(KEY_BYTES), input.bytes(NONCE_BYTES), input.readName())
                output.write(me.key); output.write(me.nonce); output.flush()
            } else {
                input.expectMagic()
                val promised = input.bytes(32)
                val name = input.readName()
                output.write(MAGIC); output.write(me.key); output.write(me.nonce); output.writeName(me.name); output.flush()
                peer = Side(input.bytes(KEY_BYTES), input.bytes(NONCE_BYTES), name)
                if (!MessageDigest.isEqual(promised, peer.commitment())) throw LanSyncException(DAMAGED)
            }

            if (!peer.key.copyOf(KEY_PREFIX_BYTES).contentEquals(me.key.copyOf(KEY_PREFIX_BYTES))) throw LanSyncException(DAMAGED)
            val secret = try {
                KeyAgreement.getInstance("ECDH").run {
                    init(pair.private)
                    doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peer.key)), true)
                    generateSecret()
                }
            } catch (e: GeneralSecurityException) {
                throw LanSyncException(DAMAGED)
            }

            val (joiner, host) = if (joining) me to peer else peer to me
            val transcript = sha256(MAGIC, joiner.key, joiner.nonce, sha256(joiner.name), host.key, host.nonce, sha256(host.name))
            val master = hmac(transcript, secret)
            val joinerKey = hmac(master, "joiner to host".toByteArray())
            val hostKey = hmac(master, "host to joiner".toByteArray())
            val number = ByteBuffer.wrap(sha256("compare".toByteArray(), transcript)).long.mod(1_000_000L)

            SecureLink(
                input, output,
                sendKey = if (joining) joinerKey else hostKey,
                receiveKey = if (joining) hostKey else joinerKey,
                code = number.toString().padStart(6, '0'),
                peerName = cleanName(String(peer.name, Charsets.UTF_8)),
            )
        }

        private class Side(val key: ByteArray, val nonce: ByteArray, val name: ByteArray) {
            fun commitment() = sha256("commit".toByteArray(), key, nonce)
        }

        /** The name comes from the network before anything is verified: one short line of plain text, no more. */
        internal fun cleanName(raw: String): String =
            raw.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }.trim().take(40).ifEmpty { "Another device" }

        private fun DataOutputStream.writeName(name: ByteArray) { writeByte(name.size); write(name) }
        private fun DataInputStream.readName(): ByteArray = bytes(readUnsignedByte())
        private fun DataInputStream.bytes(n: Int) = ByteArray(n).also(::readFully)
        private fun DataInputStream.expectMagic() {
            if (!bytes(MAGIC.size).contentEquals(MAGIC)) throw LanSyncException("The two devices have different versions of Reading Room. Update both, then try again.")
        }

        private fun ByteArray?.orEmpty() = this ?: ByteArray(0)
        private fun sha256(vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }
        private fun hmac(key: ByteArray, data: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

        private inline fun <T> readable(block: () -> T): T = try {
            block()
        } catch (e: EOFException) {
            throw LanSyncException("The other device stopped the sync.")
        } catch (e: SocketTimeoutException) {
            throw LanSyncException("The other device did not answer in time.")
        }
    }
}
