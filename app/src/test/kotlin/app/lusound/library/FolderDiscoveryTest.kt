package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderDiscoveryTest {

    private fun treeTrack(uri: String, treeUri: String): Track = Track(
        id = uri,
        title = "Title",
        artist = "Artist",
        album = "Album",
        durationSec = 10.0,
        codec = "mp3",
        sourceKind = TrackSourceKind.LOCAL,
        sourceKey = "local",
        fileUri = uri,
        originKind = LocalOriginKind.SAF,
        originRef = treeUri,
    )

    @Test
    fun treeCoverageHandlesExactAncestorPrefixBoundaryAndVolumeIsolation() {
        assertTrue(isTreeCoveringDocumentId("primary:Music", "primary:Music"))
        assertTrue(isTreeCoveringDocumentId("primary:music/", "primary:Music"))
        assertTrue(isTreeCoveringDocumentId("primary:", "primary:Music"))
        assertTrue(isTreeCoveringDocumentId("primary:netease", "primary:netease/cloudmusic/Music"))
        assertFalse(isTreeCoveringDocumentId("primary:Music", "primary:Music2"))
        assertFalse(isTreeCoveringDocumentId("primary:Music", "secondary:Music"))
        assertFalse(isTreeCoveringDocumentId("", "primary:Music"))
    }

    @Test
    fun sourceHintsPrioritizeDetectedUnauthorizedAndNeverReferenceAndroidData() {
        assertTrue(KNOWN_MUSIC_SOURCES.none { it.relativePath.contains("Android/data", ignoreCase = true) })
        assertTrue(KNOWN_MUSIC_SOURCES.none { it.initialDocumentId.contains("Android/data", ignoreCase = true) })

        val hints = discoverAccessibleSourceHints(
            existingRelativePaths = setOf("qqmusic/song", "Music"),
            authorizedTreeDocumentIds = setOf("primary:Music"),
        )

        assertEquals("qqmusic", hints.first().preset.id)
        assertTrue(hints.first().detectedOnDevice)
        assertFalse(hints.first().alreadyAuthorized)

        val systemMusic = hints.single { it.preset.id == "system_music" }
        assertTrue(systemMusic.detectedOnDevice)
        assertTrue(systemMusic.alreadyAuthorized)
        assertEquals("system_music", hints.last().preset.id)
    }

    @Test
    fun folderStateStorePersistsUpdatesRemovesAndHandlesCorruptJson() {
        val dir = createTempDirectory("lusound-folder-store").toFile()
        try {
            val file = File(dir, "folder-scan-state.json")
            val store = FolderStateStore(file)
            assertTrue(store.readAll().isEmpty())

            val outcome = FolderScanOutcome(
                lastScannedAtMs = 1_700_000_000_000L,
                unsupportedCount = 2,
                unsupportedSample = listOf("a.qmcflac", "b.kgm"),
                lastError = null,
            )
            store.record("content://tree/1", outcome)
            assertEquals(mapOf("content://tree/1" to outcome), store.readAll())
            assertFalse(File(dir, "folder-scan-state.json.tmp").exists())

            store.remove("content://tree/1")
            assertTrue(store.readAll().isEmpty())

            file.writeText("{bad-json", Charsets.UTF_8)
            assertTrue(store.readAll().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun buildManagedFoldersDistinguishesActiveExpiredAndScanFailedWhileKeepingCounts() {
        val activeUri = "content://tree/active"
        val failedUri = "content://tree/failed"
        val expiredUri = "content://tree/expired"

        val tracks = listOf(
            treeTrack("content://tree/active/doc/1", activeUri),
            treeTrack("content://tree/active/doc/2", activeUri),
            treeTrack("content://tree/failed/doc/1", failedUri),
            treeTrack("content://tree/expired/doc/1", expiredUri),
        )
        val outcomes = mapOf(
            activeUri to FolderScanOutcome(lastScannedAtMs = 100L, unsupportedCount = 1, unsupportedSample = listOf("song.qmc0")),
            failedUri to FolderScanOutcome(lastScannedAtMs = 90L, lastError = "无法读取音频"),
        )

        val managed = buildManagedFolders(
            grantedTreeUris = setOf(activeUri, failedUri),
            storedTracks = tracks,
            outcomes = outcomes,
            displayPathOf = { it.substringAfterLast('/') },
        ).associateBy { it.treeUri }

        assertEquals(FolderHealth.ACTIVE, managed.getValue(activeUri).health)
        assertEquals(2, managed.getValue(activeUri).trackCount)
        assertEquals(1, managed.getValue(activeUri).unsupportedCount)
        assertEquals(listOf("song.qmc0"), managed.getValue(activeUri).unsupportedSample)

        assertEquals(FolderHealth.SCAN_FAILED, managed.getValue(failedUri).health)
        assertEquals(1, managed.getValue(failedUri).trackCount)
        assertEquals("无法读取音频", managed.getValue(failedUri).lastError)

        assertEquals(FolderHealth.PERMISSION_EXPIRED, managed.getValue(expiredUri).health)
        assertEquals(1, managed.getValue(expiredUri).trackCount)
    }

    @Test
    fun foldersDueForAutoRescanRespectsIntervalAndNeverIncludesUngrantedTrees() {
        val never = "content://tree/never"
        val fresh = "content://tree/fresh"
        val stale = "content://tree/stale"
        val now = 1_000_000L
        val outcomes = mapOf(
            fresh to FolderScanOutcome(lastScannedAtMs = now - FOREGROUND_FOLDER_RESCAN_INTERVAL_MS + 1_000L),
            stale to FolderScanOutcome(lastScannedAtMs = now - FOREGROUND_FOLDER_RESCAN_INTERVAL_MS),
            "content://tree/revoked" to FolderScanOutcome(lastScannedAtMs = 0L),
        )

        val due = foldersDueForAutoRescan(listOf(never, fresh, stale, stale), outcomes, now)
        assertEquals(listOf(never, stale), due)
    }
}
