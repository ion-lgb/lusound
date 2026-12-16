package app.lusound

import android.content.ComponentName
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.net.toUri
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.lusound.library.Track
import app.lusound.library.TrackSource
import app.lusound.metadata.MetadataSource
import app.lusound.metadata.metadataEnabled
import app.lusound.metadata.setMetadataEnabled
import app.lusound.playback.PlaybackService
import app.lusound.playback.toMediaItem
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Self-contained verification of E03 manual lyrics/cover selection, override persistence and lyric timing offset. */
@RunWith(AndroidJUnit4::class)
class MetadataManualSelectionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun manualLyricsCoverAndOffsetPersistAndRevertCleanly(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as LuSoundApplication
        val dir = File(app.cacheDir, "manual-metadata-test").apply { mkdirs() }
        val audio = File(dir, "sample.wav").apply { writeBytes(testWav()) }
        val sidecar = File(dir, "sample.lrc").apply { writeText("[00:01.00]旁置歌词第一句\n[00:03.00]旁置歌词第二句") }
        val manualLrc = File(dir, "manual.lrc").apply { writeText("[00:02.00]手动歌词第一句\n[00:04.00]手动歌词第二句") }
        val manualPng = File(dir, "manual.png").also { file ->
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val track = Track(
            uri = Uri.fromFile(audio).toString(),
            title = "Manual Metadata Track",
            artist = "LuSound",
            album = "Test",
            folder = dir.absolutePath,
            durationMs = 6_000L,
            artworkUri = null,
            container = "wav",
            sourceKind = TrackSource.DOCUMENT,
            sourceRef = null,
        )
        val wasEnabled = metadataEnabled(app)
        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaController>
        instrumentation.runOnMainSync {
            future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        }
        val controller = future.get(15, TimeUnit.SECONDS)

        try {
            setMetadataEnabled(app, false)
            app.database.library().upsertTracks(listOf(track))

            val initial = app.metadata.local(track)
            assertEquals(MetadataSource.SIDECAR, initial.lyricsSource)
            assertTrue(initial.lyrics.orEmpty().contains("旁置歌词第一句"))

            // Manual lyrics import overrides the sidecar and survives re-reading local metadata.
            val manualLyrics = app.metadata.importManualLyrics(track, Uri.fromFile(manualLrc))
            assertEquals(MetadataSource.LYRICS_MANUAL, manualLyrics.lyricsSource)
            assertTrue(manualLyrics.lyrics.orEmpty().contains("手动歌词第一句"))
            assertEquals(MetadataSource.LYRICS_MANUAL, app.metadata.local(track).lyricsSource)

            // Offset persists and survives re-reads.
            val withOffset = app.metadata.setLyricsOffset(track, 1_500L)
            assertEquals(1_500L, withOffset.lyricsOffsetMs)
            assertEquals(1_500L, app.metadata.local(track).lyricsOffsetMs)

            // Manual cover import stores an image in app cache and survives re-reads.
            val withCover = app.metadata.importManualCover(track, Uri.fromFile(manualPng))
            assertEquals(MetadataSource.COVER_MANUAL, withCover.coverSource)
            val coverPath = requireNotNull(requireNotNull(withCover.coverUri).toUri().path)
            assertTrue(File(coverPath).isFile)
            assertEquals(MetadataSource.COVER_MANUAL, app.metadata.local(track).coverSource)

            // Drive LyricsSheet offset controls and MetadataEditorSheet reset controls through the UI.
            instrumentation.runOnMainSync {
                controller.setMediaItem(toMediaItem(track))
                controller.prepare()
                controller.pause()
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("mini_player").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("mini_player").performClick()
            compose.onNodeWithTag("player_screen").assertIsDisplayed()
            compose.onNodeWithTag("player_quality").assertTextContains("本地 · 可离线 · WAV", substring = true)
            compose.onNodeWithTag("open_lyrics").performScrollTo().performClick()
            compose.onNodeWithTag("fullscreen_lyrics").performClick()

            compose.onNodeWithTag("lyrics_offset_label").assertTextEquals("偏移 +1.5s")
            compose.onNodeWithTag("lyrics_offset_plus").performClick()
            compose.waitUntil(5_000) { runBlocking { app.database.metadata().get(track.uri)?.lyricsOffsetMs == 2_000L } }
            compose.onNodeWithTag("lyrics_offset_label").assertTextEquals("偏移 +2.0s")

            compose.onNodeWithTag("lyrics_offset_reset").performClick()
            compose.waitUntil(5_000) { runBlocking { app.database.metadata().get(track.uri)?.lyricsOffsetMs == 0L } }
            compose.onNodeWithTag("lyrics_offset_label").assertTextEquals("偏移 0.0s")

            // Open manual metadata editor, reset manual cover first.
            compose.onNodeWithTag("open_metadata_editor").performClick()
            compose.onNodeWithTag("metadata_editor_sheet").assertIsDisplayed()
            compose.onNodeWithTag("metadata_tab_cover").performClick()
            compose.onNodeWithTag("reset_manual_cover").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { runBlocking { app.database.metadata().get(track.uri)?.coverSource == null } }
            assertNull(app.database.metadata().get(track.uri)?.coverUri)

            // Open manual metadata editor again and reset manual lyrics back to sidecar.
            compose.onNodeWithTag("open_metadata_editor").performClick()
            compose.onNodeWithTag("metadata_editor_sheet").assertIsDisplayed()
            compose.onNodeWithTag("reset_manual_lyrics").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { runBlocking { app.database.metadata().get(track.uri)?.lyricsSource == MetadataSource.SIDECAR } }
            val reverted = requireNotNull(app.database.metadata().get(track.uri))
            assertNotNull(reverted.lyrics)
            assertTrue(reverted.lyrics.orEmpty().contains("旁置歌词第一句"))
            assertEquals(0L, reverted.lyricsOffsetMs)
        } finally {
            setMetadataEnabled(app, false)
            instrumentation.runOnMainSync {
                controller.stop()
                controller.clearMediaItems()
                controller.release()
            }
            app.database.library().deleteTracks(listOf(track.uri))
            dir.deleteRecursively()
            if (wasEnabled) setMetadataEnabled(app, true)
        }
    }
}
