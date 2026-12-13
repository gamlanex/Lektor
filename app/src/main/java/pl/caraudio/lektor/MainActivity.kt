package pl.caraudio.lektor

import android.Manifest
import android.content.ComponentName
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors

/** Phone side: connects to PlaybackService and shows [LektorScreen]. */
class MainActivity : ComponentActivity() {

    private var controller by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Library.init(this)
        Settings.init(this)
        Positions.init(this)
        MediaCache.init(this)
        Offline.init(this)
        Playlists.init(this)
        Bookmarks.init(this)
        pl.caraudio.lektor.books.OwnBooks.init(this)
        pl.caraudio.lektor.books.GoogleTts.init(this)
        pl.caraudio.lektor.books.VoiceStore.refresh(this)
        LektorColors.light = Settings.lightTheme
        requestPermissions()
        setContent {
            // Status/navigation bar icons follow the theme (dark icons on the light skin).
            val light = LektorColors.light
            LaunchedEffect(light) { applySystemBars(light) }
            LektorTheme {
                LektorScreen(controller)
            }
        }
    }

    private fun applySystemBars(light: Boolean) {
        val style = if (light) {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
    }

    override fun onStop() {
        controller?.release()
        controller = null
        super.onStop()
    }

    private fun requestPermissions() {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            // Location only for the chat ("pogoda tutaj"); the user can pick "approximate".
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (Where.granted(this)) Thread { Where.refresh(applicationContext) }.start()
        }
            .launch(wanted.toTypedArray())
    }
}
