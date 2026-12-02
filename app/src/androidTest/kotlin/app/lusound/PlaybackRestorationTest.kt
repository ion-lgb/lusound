package app.lusound

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lusound.library.Track
import app.lusound.library.TrackSource
import app.lusound.playback.PlaybackService
import app.lusound.playback.PlaybackSnapshot
import app.lusound.playback.PlaybackStateStore
import app.lusound.playback.playbackStateFile
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackRestorationTest {

    @Test
    fun restoresQueueAndPositionWithoutAutoPlaying() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as LuSoundApplication
        val audioOne = File(context.cacheDir, "restore-one.wav")
        val audioTwo = File(context.cacheDir, "restore-two.wav")
        audioOne.writeBytes(testWav())
        audioTwo.writeBytes(testWav())
        val trackOne = Track(
            uri = Uri.fromFile(audioOne).toString(),
            title = "Restore One",
            artist = "LuSound",
            album = "Test",
            folder = context.cacheDir.absolutePath,
            durationMs = 6_000L,
            artworkUri = null,
            container = "wav",
            sourceKind = TrackSource.MEDIASTORE,
            sourceRef = null,
        )
        val trackTwo = trackOne.copy(uri = Uri.fromFile(audioTwo).toString(), title = "Restore Two")
        val deadCloudUri = "lusound://missing-server/missing-song"
        val store = PlaybackStateStore(playbackStateFile(context))
        var controller: MediaController? = null

        try {
            app.database.library().upsertTracks(listOf(trackOne, trackTwo))
            store.write(
                PlaybackSnapshot(
                    queueUris = listOf(trackOne.uri, deadCloudUri, trackTwo.uri),
                    currentIndex = 2,
                    positionMs = 2_000L,
                    repeatMode = Player.REPEAT_MODE_ALL,
                    shuffleEnabled = true,
                ),
            )

            lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
            instrumentation.runOnMainSync {
                future = MediaController.Builder(
                    context,
                    SessionToken(context, ComponentName(context, PlaybackService::class.java)),
                ).buildAsync()
            }
            controller = future.get(15, TimeUnit.SECONDS)
            val player = controller

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var restored = false
            while (!restored && System.nanoTime() < deadline) {
                instrumentation.runOnMainSync {
                    restored = player.mediaItemCount == 2
                }
                if (!restored) Thread.sleep(50)
            }
            assertTrue("PlaybackService should restore surviving items", restored)

            instrumentation.runOnMainSync {
                assertEquals(listOf(trackOne.uri, trackTwo.uri), (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId })
                assertEquals(1, player.currentMediaItemIndex)
                assertTrue(player.currentPosition >= 2_000L)
                assertFalse("Restoration must never start playback automatically", player.playWhenReady)
                assertFalse("Restoration must never output audio automatically", player.isPlaying)
                assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
                assertTrue(player.shuffleModeEnabled)

                player.prepare()
                player.play()
            }

            var playing = false
            val playDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!playing && System.nanoTime() < playDeadline) {
                instrumentation.runOnMainSync { playing = player.isPlaying }
                if (!playing) Thread.sleep(50)
            }
            assertTrue("Explicit user playback from restored idle state should succeed", playing)
        } finally {
            instrumentation.runOnMainSync {
                controller?.stop()
                controller?.clearMediaItems()
                controller?.release()
            }
            store.clear()
            app.database.library().deleteTracks(listOf(trackOne.uri, trackTwo.uri))
            audioOne.delete()
            audioTwo.delete()
        }
    }
}
