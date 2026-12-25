package app.duet.mobile

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.sync.Collections
import app.duet.mobile.ui.Duet
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {
    private val collections by viewModels<Collections>()
    private var future: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private var sessionExtras by mutableStateOf(Bundle.EMPTY)
    private var connectionError by mutableStateOf(false)
    private var openPlayerSignal by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettingsStore.init(applicationContext)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        WebView.setWebContentsDebuggingEnabled(false)
        consumeOpenPlayerIntent(intent)
        setContent { Duet(collections, controller, connectionError, sessionExtras, openPlayerSignal) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenPlayerIntent(intent)
    }

    private fun consumeOpenPlayerIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) {
            openPlayerSignal++
            intent.removeExtra(EXTRA_OPEN_PLAYER)
        }
    }

    override fun onStart() {
        super.onStart()
        collections.onForeground()
        connectionError = false
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val current = MediaController.Builder(this, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    sessionExtras = Bundle(extras)
                }
            })
            .buildAsync()
        future = current
        current.addListener({
            if (future === current) runCatching {
                val connected = current.get()
                controller = connected
                sessionExtras = Bundle(connected.sessionExtras)
            }.onFailure { connectionError = true }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        super.onStop()
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "app.duet.mobile.OPEN_PLAYER"
    }
}
