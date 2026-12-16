package app.lusound

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.lusound.playback.PlaybackService
import app.lusound.ui.LuSoundApp
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LuSoundApplication
        setContent {
            var controller by remember { mutableStateOf<MediaController?>(null) }

            DisposableEffect(Unit) {
                val future = MediaController.Builder(
                    this@MainActivity,
                    SessionToken(this@MainActivity, ComponentName(this@MainActivity, PlaybackService::class.java)),
                ).buildAsync()
                future.addListener(
                    {
                        try {
                            controller = future.get()
                        } catch (_: ExecutionException) {
                            controller = null
                        } catch (_: CancellationException) {
                            controller = null
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            controller = null
                        }
                    },
                    ContextCompat.getMainExecutor(this@MainActivity),
                )
                onDispose { MediaController.releaseFuture(future) }
            }

            LuSoundApp(store = app.store, controller = controller)
        }
    }
}
