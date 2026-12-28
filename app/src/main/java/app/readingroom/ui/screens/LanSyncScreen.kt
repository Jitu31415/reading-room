package app.readingroom.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.readingroom.data.sources.Sources
import app.readingroom.ingest.Scheduler
import app.readingroom.lansync.LanState
import app.readingroom.lansync.LanSync
import app.readingroom.lansync.Offer
import app.readingroom.lansync.SyncChoice
import app.readingroom.lansync.SyncGroup
import app.readingroom.ui.DetailScaffold
import app.readingroom.ui.components.EmptyState
import app.readingroom.ui.components.ErrorNote
import app.readingroom.ui.components.SectionTitle
import app.readingroom.ui.theme.LocalContainer
import kotlinx.coroutines.launch

/** Choose what to share -> find the other device -> compare numbers -> choose what to add. The same on both devices. */
@Composable
fun LanSyncScreen(nav: NavHostController) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sync = remember { LanSync(context.applicationContext, scope, c.lanSync) }
    val state by sync.state.collectAsState()

    var mine by remember { mutableStateOf<Offer?>(null) }
    var searching by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { mine = c.lanSync.everything() }
    DisposableEffect(Unit) { onDispose { sync.close() } }
    // Finding a device takes a while, and a phone that falls asleep drops off the Wi-Fi.
    val view = LocalView.current
    DisposableEffect(searching) {
        view.keepScreenOn = searching
        onDispose { view.keepScreenOn = false }
    }

    val offer = mine
    val now = state
    val done = added
    when {
        offer == null -> Message(nav) { CircularProgressIndicator() }

        !searching -> ChooseStep(
            nav, title = "Share from this device", offer = offer,
            intro = "Tick what the other device may have. It can do the same for you. Nothing is sent until you connect, and your Substack login is never shared.",
            empty = "There is nothing to share on this device yet. You can still receive.",
            button = { n -> if (n == 0) "Only receive" else "Share $n and continue" }, allowNone = true,
            onChosen = { sync.start(it); searching = true; null },
        )

        done != null -> Message(nav) {
            Text(done, style = MaterialTheme.typography.titleMedium)
            Button(onClick = { nav.popBackStack() }) { Text("Done") }
        }

        now is LanState.Searching -> FindStep(nav, sync, now.message)

        now is LanState.Connecting -> Message(nav) {
            CircularProgressIndicator()
            Text("Connecting to ${now.peer}…")
        }

        now is LanState.Compare -> CompareStep(nav, now, sync::answer)

        now is LanState.Transferring -> Message(nav) {
            CircularProgressIndicator()
            Text("Exchanging with ${now.peer}…")
        }

        now is LanState.Received -> if (now.fresh.choices().isEmpty()) Message(nav) {
            Text(
                if (now.known == 0) "${now.peer} shared nothing. What you shared is on its screen now." else "You already have everything ${now.peer} shared.",
                style = MaterialTheme.typography.titleMedium,
            )
            Button(onClick = { nav.popBackStack() }) { Text("Done") }
        } else ChooseStep(
            nav, title = "Add to this device", offer = now.fresh,
            intro = "New from ${now.peer}." + (if (now.known > 0) " ${now.known} more you already have." else "") + " Tick what to add. Nothing on this device is removed.",
            empty = "", button = { n -> if (n == 0) "Tick something to add" else "Add $n" }, allowNone = false,
            onChosen = { picked ->
                c.lanSync.add(picked).also { error ->
                    if (error == null) {
                        added = summary(picked)
                        if (picked.sources != Sources()) Scheduler.runNow(context)
                    }
                }
            },
        )
    }
}

internal fun summary(added: Offer): String {
    val (sources, saved) = added.choices().partition { it.group.isSource }.let { (a, b) -> a.size to b.size }
    val parts = listOfNotNull(
        if (sources > 0) "$sources ${if (sources == 1) "source" else "sources"}" else null,
        if (saved > 0) "$saved saved ${if (saved == 1) "item" else "items"}" else null,
    )
    return "Added ${parts.joinToString(" and ")}." + if (sources > 0) " New sources are loading now." else ""
}

/** A list of [offer] with tick boxes, everything ticked to begin with. [onChosen] returns an error message or null. */
@Composable
internal fun ChooseStep(
    nav: NavHostController, title: String, offer: Offer, intro: String, empty: String,
    button: (Int) -> String, allowNone: Boolean, onChosen: suspend (Offer) -> String?,
) {
    val scope = rememberCoroutineScope()
    val choices = remember(offer) { offer.choices() }
    val groups = remember(choices) { choices.groupBy { it.group }.toSortedMap() }
    var ticked by remember(offer) { mutableStateOf(choices.mapTo(HashSet()) { it.key } as Set<String>) }
    var open by remember(offer) { mutableStateOf(emptySet<SyncGroup>()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun toggle(rows: List<SyncChoice>) {
        val keys = rows.map { it.key }
        ticked = if (ticked.containsAll(keys)) ticked - keys.toSet() else ticked + keys
    }

    DetailScaffold(
        title = title, nav = nav,
        bottomBar = {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                Button(
                    enabled = !busy && (allowNone || ticked.isNotEmpty()), modifier = Modifier.weight(1f),
                    onClick = { busy = true; scope.launch { error = onChosen(offer.pick(ticked)); busy = false } },
                ) { Text(button(ticked.size)) }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item(key = "intro") { Note(intro) }
            error?.let { item(key = "error") { ErrorNote(it) } }
            if (choices.isEmpty()) item(key = "empty") { EmptyState(empty) }
            for ((isSource, section) in groups.entries.groupBy { it.key.isSource }) {
                val all = section.flatMap { it.value }
                val name = if (isSource) "Sources" else "Saved"
                item(key = "s-$name") {
                    HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SectionTitle(name, Modifier.clickable { toggle(all) }) { Ticks(all, ticked, "All $name") { toggle(all) } }
                }
                for ((group, rows) in section) {
                    val expanded = group in open
                    item(key = "g-$group") {
                        Row(
                            Modifier.fillMaxWidth().clickable { open = if (expanded) open - group else open + group }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (expanded) "Hide ${group.label}" else "Choose from ${group.label}")
                            Text(group.label, Modifier.weight(1f).padding(start = 8.dp))
                            Text("${rows.count { it.key in ticked }} of ${rows.size}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Ticks(rows, ticked, group.label) { toggle(rows) }
                        }
                    }
                    if (expanded) items(rows, key = { it.key }) { row ->
                        Row(Modifier.fillMaxWidth().clickable { toggle(listOf(row)) }.padding(start = 48.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                Text(row.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (row.subtitle.isNotBlank()) Text(
                                    row.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Checkbox(checked = row.key in ticked, onCheckedChange = { toggle(listOf(row)) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Ticks(rows: List<SyncChoice>, ticked: Set<String>, label: String, onClick: () -> Unit) {
    val n = rows.count { it.key in ticked }
    TriStateCheckbox(
        state = when (n) { 0 -> ToggleableState.Off; rows.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
        onClick = onClick, modifier = Modifier.semantics { contentDescription = label },
    )
}

@Composable
private fun FindStep(nav: NavHostController, sync: LanSync, message: String?) {
    val devices by sync.devices.collectAsState()
    val address by sync.address.collectAsState()
    var typed by remember { mutableStateOf("") }

    DetailScaffold(title = "Find your other device", nav = nav) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            message?.let { ErrorNote(it) }
            Note("On the other device, open Reading Room → Settings → Wi-Fi sync and go to this same page. Then tap its name on one of the two.")
            if (address == null) ErrorNote("This device is not on a Wi-Fi network. Connect both devices to the same Wi-Fi.")

            SectionTitle("Nearby") { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            if (devices.isEmpty()) Note("Looking…")
            for (d in devices) {
                Text(d, style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth().clickable { sync.connect(d) }.padding(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            SectionTitle("This device", Modifier.padding(top = 16.dp))
            Text(sync.name, Modifier.padding(horizontal = 16.dp))
            address?.let { Text(it, Modifier.padding(horizontal = 16.dp), fontFamily = FontFamily.Monospace) }

            SectionTitle("Not showing up?", Modifier.padding(top = 16.dp))
            Note("Some Wi-Fi networks hide devices from each other. Type the address shown on the other device:")
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it }, singleLine = true, label = { Text("Address") }, placeholder = { Text("192.168.0.12") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { sync.connectTo(typed) }, enabled = typed.isNotBlank()) { Text("Connect") }
            }
        }
    }
}

@Composable
private fun CompareStep(nav: NavHostController, state: LanState.Compare, onAnswer: (Boolean) -> Unit) = Message(nav) {
    Text("Does ${state.peer} show the same number?", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    Text("${state.code.take(3)} ${state.code.drop(3)}", style = MaterialTheme.typography.displayMedium, fontFamily = FontFamily.Monospace)
    if (state.answered) {
        CircularProgressIndicator()
        Text("Now confirm on the other device.")
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { onAnswer(false) }) { Text("No, stop") }
            Button(onClick = { onAnswer(true) }) { Text("Yes, same number") }
        }
        Note("If the numbers differ, or you did not start this, stop: someone else may be trying to connect.")
    }
}

@Composable
internal fun Message(nav: NavHostController, title: String = "Wi-Fi sync", content: @Composable () -> Unit) {
    DetailScaffold(title = title, nav = nav) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        ) { content() }
    }
}

@Composable
private fun Note(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)
