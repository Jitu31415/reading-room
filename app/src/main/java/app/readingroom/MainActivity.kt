package app.readingroom

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.lifecycleScope
import app.readingroom.ui.AppNav
import app.readingroom.ui.theme.LocalContainer
import app.readingroom.ui.theme.ReadingRoomTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container get() = (application as ReadingRoomApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CompositionLocalProvider(LocalContainer provides container) {
                ReadingRoomTheme { AppNav() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        container.updater.appVisible = true
        lifecycleScope.launch { container.updater.checkAndDownloadIfDue() }
    }

    override fun onStop() {
        super.onStop()
        container.updater.appVisible = false
        // "Keep playing in the background" off: leaving the app pauses native playback.
        if (!isChangingConfigurations && !container.prefs.backgroundPlay.value) container.playback.pause()
    }
}
