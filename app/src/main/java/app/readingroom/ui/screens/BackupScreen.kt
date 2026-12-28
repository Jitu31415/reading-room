package app.readingroom.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.readingroom.data.sources.Sources
import app.readingroom.ingest.Scheduler
import app.readingroom.lansync.Backup
import app.readingroom.lansync.LanSyncException
import app.readingroom.lansync.Offer
import app.readingroom.ui.RestoreRoute
import app.readingroom.ui.components.ErrorNote
import app.readingroom.ui.theme.LocalContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** The "Backup" part of Settings. Android's own file picker decides where the file goes, so no storage permission is needed. */
@Composable
fun BackupSettings(nav: NavHostController) {
    val c = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            failed = false
            status = try {
                withContext(Dispatchers.IO) {
                    val offer = c.lanSync.everything(limit = Int.MAX_VALUE)
                    // "wt": replacing a longer old backup must not leave its end behind.
                    val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("the file could not be opened")
                    val saved = out.use { Backup.write(it, offer, LocalDate.now().toString(), c.lanSync::load) }
                    "Backup saved: ${offer.choices().count { it.group.isSource }} sources and $saved saved items."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { // file providers throw more than IOException
                failed = true
                "The backup was not saved: ${e.message ?: e.javaClass.simpleName}"
            }
            busy = false
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) nav.navigate(RestoreRoute(uri.toString()))
    }

    Text(
        "Save your sources and saved items, with their text, as a JSON file. Your Substack login is not in it.",
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
    )
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy, onClick = { save.launch("reading-room-backup-${LocalDate.now()}.json") }) { Text(if (busy) "Saving…" else "Save backup") }
        // Any type: many file apps do not know .json files as JSON.
        OutlinedButton(enabled = !busy, onClick = { open.launch(arrayOf("*/*")) }) { Text("Restore") }
    }
    status?.let {
        Text(
            it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp),
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

/** Shows what a backup file has that this device does not, and adds what is ticked. */
@Composable
fun RestoreScreen(nav: NavHostController, uri: String) {
    val c = LocalContainer.current
    val context = LocalContext.current
    var fresh by remember { mutableStateOf<Offer?>(null) }
    var known by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uri) {
        try {
            withContext(Dispatchers.IO) {
                val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw IOException("the file could not be opened")
                val all = input.use(Backup::read)
                val new = c.lanSync.newHere(all)
                known = all.choices().size - new.choices().size
                fresh = new
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // file providers throw more than IOException
            error = (e as? LanSyncException)?.message ?: "The file could not be read: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    val offer = fresh
    val problem = error
    val done = added
    when {
        problem != null -> Message(nav, RESTORE) {
            ErrorNote(problem)
            Button(onClick = { nav.popBackStack() }) { Text("Back") }
        }
        done != null -> Message(nav, RESTORE) {
            Text(done, style = MaterialTheme.typography.titleMedium)
            Button(onClick = { nav.popBackStack() }) { Text("Done") }
        }
        offer == null -> Message(nav, RESTORE) { CircularProgressIndicator() }
        offer.choices().isEmpty() -> Message(nav, RESTORE) {
            Text(if (known == 0) "This backup is empty." else "You already have everything in this backup.", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { nav.popBackStack() }) { Text("Done") }
        }
        else -> ChooseStep(
            nav, title = RESTORE, offer = offer,
            intro = (if (known > 0) "You already have $known things from this backup. " else "") + "Tick what to add. Nothing on this device is removed.",
            empty = "", button = { n -> if (n == 0) "Tick something to add" else "Add $n" }, allowNone = false,
            onChosen = { picked ->
                c.lanSync.add(picked).also { problem ->
                    if (problem == null) {
                        added = summary(picked)
                        if (picked.sources != Sources()) Scheduler.runNow(context)
                    }
                }
            },
        )
    }
}

private const val RESTORE = "Restore backup"
