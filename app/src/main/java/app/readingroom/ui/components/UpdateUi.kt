package app.readingroom.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.readingroom.BuildConfig
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.update.AppUpdater
import app.readingroom.update.UpdateState

/** Home: shown only when a new version is waiting for a tap (or on its way after one). */
@Composable
fun UpdateBanner() {
    val updater = LocalContainer.current.updater
    val state by updater.state.collectAsState()
    val (text, action) = when (val s = state) {
        is UpdateState.Available -> "Version ${s.manifest.versionName} is available. Tap to download." to { updater.startDownload() }
        is UpdateState.Downloading -> "Downloading version ${s.manifest.versionName}: ${s.percent}%" to null
        is UpdateState.Ready -> "Version ${s.manifest.versionName} is ready. Tap to install." to { updater.startInstall() }
        is UpdateState.Installing -> "Installing version ${s.manifest.versionName}…" to null
        else -> return
    }
    Card(
        onClick = { action?.invoke() }, enabled = action != null,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer,
            disabledContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) { Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.labelLarge) }
}

/** The "App updates" group in Settings. */
@Composable
fun UpdateSettings() {
    val c = LocalContainer.current
    val updater = c.updater
    val context = LocalContext.current
    val state by updater.state.collectAsState()
    val auto by c.prefs.autoUpdate.collectAsState()

    Text("Installed version: ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 16.dp))
    val status = when (val s = state) {
        UpdateState.Idle -> "Not checked yet."
        UpdateState.Checking -> "Checking…"
        UpdateState.UpToDate -> "You have the latest version."
        is UpdateState.Available -> "Version ${s.manifest.versionName} is available."
        is UpdateState.Downloading -> "Downloading version ${s.manifest.versionName}: ${s.percent}%"
        is UpdateState.Ready -> "Version ${s.manifest.versionName} is ready to install."
        is UpdateState.Installing -> "Installing version ${s.manifest.versionName}…"
        is UpdateState.Failed -> s.message
    }
    Text(
        status, style = MaterialTheme.typography.labelMedium,
        color = if (state is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state) {
            is UpdateState.Available -> Button(onClick = { updater.startDownload() }) { Text("Download") }
            is UpdateState.Ready -> Button(onClick = { updater.startInstall() }) { Text("Install") }
            else -> {
                val busy = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
                Button(enabled = !busy, onClick = { updater.startCheck() }) { Text("Check for updates") }
            }
        }
        OutlinedButton(onClick = { openExternally(context, AppUpdater.RELEASES_PAGE) }) { Text("Release notes") }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Update automatically")
            Text(
                "Downloads on Wi-Fi. On Android 12 and later it can also install while the app is closed.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = auto, onCheckedChange = c.prefs::setAutoUpdate)
    }
}
