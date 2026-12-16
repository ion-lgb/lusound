package app.lusound

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.lusound.library.LocalLibraryViewModel
import app.lusound.playback.PlaybackService
import app.lusound.ui.LuSoundApp
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val library: LocalLibraryViewModel = viewModel()
            var controller by remember { mutableStateOf<MediaController?>(null) }

            val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            var hasPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(this, audioPermission) == PackageManager.PERMISSION_GRANTED,
                )
            }

            val requestAudio = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                hasPermission = granted
                if (granted) {
                    library.scanMediaStore()
                } else {
                    library.reportError("未获得音频读取权限；可通过「监控文件夹」选择本地目录。")
                }
            }

            val importFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                uri?.let(library::addWatchedFolder)
            }

            val importPluginFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                uri?.let(library::importPluginFromUri)
            }

            val lifecycle = LocalLifecycleOwner.current.lifecycle
            DisposableEffect(lifecycle) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        hasPermission = ContextCompat.checkSelfPermission(this@MainActivity, audioPermission) == PackageManager.PERMISSION_GRANTED
                        if (hasPermission) library.scanMediaStore()
                        library.refreshAuthorizedFoldersIfDue()
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }

            DisposableEffect(Unit) {
                val future = MediaController.Builder(
                    this@MainActivity,
                    SessionToken(this@MainActivity, ComponentName(this@MainActivity, PlaybackService::class.java)),
                ).buildAsync()
                future.addListener(
                    {
                        try {
                            controller = future.get()
                        } catch (error: ExecutionException) {
                            library.reportError("连接播放服务失败：${error.cause?.message}")
                        } catch (error: CancellationException) {
                            library.reportError("播放服务连接已取消：${error.message}")
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            library.reportError("播放服务连接被中断")
                        }
                    },
                    ContextCompat.getMainExecutor(this@MainActivity),
                )
                onDispose { MediaController.releaseFuture(future) }
            }

            LuSoundApp(
                library = library,
                controller = controller,
                hasAudioPermission = hasPermission,
                onRequestAudioPermission = { requestAudio.launch(audioPermission) },
                onPickFolder = { initialUri -> importFolder.launch(initialUri) },
                onPickPluginFile = {
                    importPluginFile.launch(arrayOf("application/javascript", "text/javascript", "text/plain", "*/*"))
                },
            )
        }
    }
}
