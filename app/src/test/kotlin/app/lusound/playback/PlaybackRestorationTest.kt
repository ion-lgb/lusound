package app.lusound.playback

import app.lusound.library.Track
import app.lusound.library.TrackSource
import app.lusound.library.fileIdentityKey
import app.lusound.metadata.MetadataSource
import app.lusound.metadata.TrackMetadata
import app.lusound.metadata.metadataFingerprint
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRestorationTest {

    private fun track(
        uri: String,
        sourceKind: String = TrackSource.MEDIASTORE,
        sourceRef: String? = null,
        durationMs: Long = 180_000L,
        artworkUri: String? = null,
        identityKey: String? = null,
    ): Track = Track(
        uri = uri,
        title = "Title $uri",
        artist = "Artist",
        album = "Album",
        folder = "Music",
        durationMs = durationMs,
        artworkUri = artworkUri,
        container = "mp3",
        sourceKind = sourceKind,
        sourceRef = sourceRef,
        identityKey = identityKey,
    )

    // ---- PlaybackStateStore -------------------------------------------------

    @Test
    fun storeRoundTripsSnapshotPreservingDuplicatesAndOrder() {
        val dir = createTempDirectory("lusound-store").toFile()
        try {
            val file = File(dir, "nested/playback-state.json")
            val store = PlaybackStateStore(file)
            val snapshot = PlaybackSnapshot(
                queueUris = listOf("track://a", "track://a", "track://b"),
                currentIndex = 1,
                positionMs = 42_500L,
                repeatMode = 2,
                shuffleEnabled = true,
            )

            store.write(snapshot)
            assertEquals(snapshot, store.read())
            assertFalse(File(file.parentFile, "${file.name}.tmp").exists())

            val updated = snapshot.copy(currentIndex = 2, positionMs = 99_000L, shuffleEnabled = false)
            store.write(updated)
            assertEquals(updated, store.read())
            assertFalse(File(file.parentFile, "${file.name}.tmp").exists())

            store.clear()
            assertNull(store.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun storeRoundTripsEmptyQueue() {
        val dir = createTempDirectory("lusound-store-empty").toFile()
        try {
            val store = PlaybackStateStore(File(dir, "playback-state.json"))
            val empty = PlaybackSnapshot(
                queueUris = emptyList(),
                currentIndex = 0,
                positionMs = 0L,
                repeatMode = 1,
                shuffleEnabled = true,
            )
            store.write(empty)
            assertEquals(empty, store.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun storeReturnsNullForMissingMalformedAndUnsupportedVersionFiles() {
        val dir = createTempDirectory("lusound-store-bad").toFile()
        try {
            val file = File(dir, "playback-state.json")
            val store = PlaybackStateStore(file)

            assertNull(store.read())

            file.writeText("{not-json", Charsets.UTF_8)
            assertNull(store.read())

            file.writeText("""{"version":99,"queueUris":["a"],"currentIndex":0,"positionMs":0,"repeatMode":0,"shuffleEnabled":false}""", Charsets.UTF_8)
            assertNull(store.read())

            file.writeText("""{"version":1,"queueUris":["a"],"currentIndex":0,"positionMs":123,"repeatMode":1,"shuffleEnabled":true,"extraField":"ignored"}""", Charsets.UTF_8)
            assertEquals(
                PlaybackSnapshot(version = 1, queueUris = listOf("a"), currentIndex = 0, positionMs = 123L, repeatMode = 1, shuffleEnabled = true),
                store.read(),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- resolveRestoredPlayback --------------------------------------------

    @Test
    fun restoresQueueDuplicatesIndexPositionAndModesExactly() {
        val a = track("content://media/external/audio/media/1")
        val b = track("content://media/external/audio/media/2")
        val snapshot = PlaybackSnapshot(
            queueUris = listOf(a.uri, a.uri, b.uri),
            currentIndex = 1,
            positionMs = 54_321L,
            repeatMode = 2,
            shuffleEnabled = true,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(a, b),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )

        assertEquals(listOf(a, a, b), restored.tracks)
        assertEquals(1, restored.startIndex)
        assertEquals(54_321L, restored.startPositionMs)
        assertEquals(2, restored.repeatMode)
        assertTrue(restored.shuffleEnabled)
        assertEquals(0, restored.prunedCount)
    }

    @Test
    fun prunesDeletedItemsAndShiftsIndexWithoutLosingPosition() {
        val a = track("content://media/external/audio/media/1")
        val b = track("content://media/external/audio/media/2")
        val c = track("content://media/external/audio/media/3")
        val snapshot = PlaybackSnapshot(
            queueUris = listOf("content://missing/0", a.uri, b.uri, "content://missing/9", c.uri),
            currentIndex = 2,
            positionMs = 31_000L,
            repeatMode = 1,
            shuffleEnabled = false,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(a, b, c),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )

        assertEquals(listOf(a, b, c), restored.tracks)
        assertEquals(1, restored.startIndex)
        assertEquals(31_000L, restored.startPositionMs)
        assertEquals(2, restored.prunedCount)
    }

    @Test
    fun pruningCurrentItemMovesToNextSurvivorAndResetsPosition() {
        val a = track("content://media/external/audio/media/1")
        val c = track("content://media/external/audio/media/3")
        val snapshot = PlaybackSnapshot(
            queueUris = listOf(a.uri, "content://removed/2", c.uri),
            currentIndex = 1,
            positionMs = 75_000L,
            repeatMode = 0,
            shuffleEnabled = false,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(a, c),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )

        assertEquals(listOf(a, c), restored.tracks)
        assertEquals(1, restored.startIndex)
        assertEquals(0L, restored.startPositionMs)
        assertEquals(1, restored.prunedCount)
    }

    @Test
    fun pruningTailCurrentItemFallsBackToLastSurvivorAndResetsPosition() {
        val a = track("content://media/external/audio/media/1")
        val snapshot = PlaybackSnapshot(
            queueUris = listOf(a.uri, "content://removed/2", "content://removed/3"),
            currentIndex = 2,
            positionMs = 15_000L,
            repeatMode = 0,
            shuffleEnabled = false,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(a),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )

        assertEquals(listOf(a), restored.tracks)
        assertEquals(0, restored.startIndex)
        assertEquals(0L, restored.startPositionMs)
        assertEquals(2, restored.prunedCount)
    }

    @Test
    fun pruningAllItemsReturnsEmptyQueueWhileKeepingModes() {
        val snapshot = PlaybackSnapshot(
            queueUris = listOf("lusound://srv-removed/1", "lusound://srv-removed/2"),
            currentIndex = 1,
            positionMs = 40_000L,
            repeatMode = 2,
            shuffleEnabled = true,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = emptyList(),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = false,
            fileExists = { false },
        )

        assertTrue(restored.tracks.isEmpty())
        assertEquals(0, restored.startIndex)
        assertEquals(0L, restored.startPositionMs)
        assertEquals(2, restored.repeatMode)
        assertTrue(restored.shuffleEnabled)
        assertEquals(2, restored.prunedCount)
    }

    @Test
    fun enforcesSourcePermissionsAndServerAvailability() {
        val treeUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        val docUri = "content://com.android.externalstorage.documents/document/primary%3Asong.flac"
        val cloudOk = track("lusound://srv-1/song-1", sourceKind = TrackSource.CLOUD, sourceRef = "srv-1")
        val cloudRemoved = track("lusound://srv-2/song-2", sourceKind = TrackSource.CLOUD, sourceRef = "srv-2")
        val treeOk = track("$treeUri/document/1", sourceKind = TrackSource.DOCUMENT_TREE, sourceRef = treeUri)
        val treeRevoked = track("content://revoked/tree/document/2", sourceKind = TrackSource.DOCUMENT_TREE, sourceRef = "content://revoked/tree")
        val docOk = track(docUri, sourceKind = TrackSource.DOCUMENT)
        val docRevoked = track("content://doc/revoked", sourceKind = TrackSource.DOCUMENT)
        val mediaStore = track("content://media/external/audio/media/9", sourceKind = TrackSource.MEDIASTORE)
        val fileOk = track("file:///tmp/alive.mp3", sourceKind = TrackSource.MEDIASTORE)
        val fileGone = track("file:///tmp/deleted.mp3", sourceKind = TrackSource.MEDIASTORE)

        val library = listOf(cloudOk, cloudRemoved, treeOk, treeRevoked, docOk, docRevoked, mediaStore, fileOk, fileGone)
        val snapshot = PlaybackSnapshot(
            queueUris = library.map { it.uri },
            currentIndex = 0,
            positionMs = 1_000L,
            repeatMode = 0,
            shuffleEnabled = false,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = library,
            availableServerIds = setOf("srv-1"),
            grantedUriPermissions = setOf(treeUri, docUri),
            hasMediaStorePermission = false,
            fileExists = { it == fileOk.uri },
        )

        assertEquals(listOf(cloudOk, treeOk, docOk, fileOk), restored.tracks)
        assertEquals(5, restored.prunedCount)
    }

    @Test
    fun clampsPositionAndSanitizesOutOfBoundsIndexAndRepeatMode() {
        val shortTrack = track("content://media/external/audio/media/1", durationMs = 12_000L)
        val unknownDuration = track("content://media/external/audio/media/2", durationMs = 0L)
        val snapshot = PlaybackSnapshot(
            queueUris = listOf(shortTrack.uri, unknownDuration.uri),
            currentIndex = 99,
            positionMs = 50_000L,
            repeatMode = 7,
            shuffleEnabled = false,
        )

        val clamped = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(shortTrack, unknownDuration),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )
        assertEquals(1, clamped.startIndex)
        assertEquals(50_000L, clamped.startPositionMs)
        assertEquals(0, clamped.repeatMode)

        val clampedToDuration = resolveRestoredPlayback(
            snapshot = snapshot.copy(currentIndex = 0, positionMs = 50_000L),
            libraryTracks = listOf(shortTrack, unknownDuration),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )
        assertEquals(12_000L, clampedToDuration.startPositionMs)

        val negativePosition = resolveRestoredPlayback(
            snapshot = snapshot.copy(currentIndex = -3, positionMs = -500L),
            libraryTracks = listOf(shortTrack, unknownDuration),
            availableServerIds = emptySet(),
            grantedUriPermissions = emptySet(),
            hasMediaStorePermission = true,
            fileExists = { false },
        )
        assertEquals(0, negativePosition.startIndex)
        assertEquals(0L, negativePosition.startPositionMs)
    }

    @Test
    fun retargetsShadowedDuplicateUriToRepresentativeAndAppliesMetadataCover() {
        val identity = fileIdentityKey("song.flac", "Music", 1024L, 1_700_000_000_000L)
        val mediaRow = track("content://media/external/audio/media/10", sourceKind = TrackSource.MEDIASTORE, identityKey = identity)
        val docRow = track("content://doc/imported", sourceKind = TrackSource.DOCUMENT, identityKey = identity)
        val snapshot = PlaybackSnapshot(
            queueUris = listOf(mediaRow.uri),
            currentIndex = 0,
            positionMs = 5_000L,
            repeatMode = 0,
            shuffleEnabled = false,
        )

        val restored = resolveRestoredPlayback(
            snapshot = snapshot,
            libraryTracks = listOf(mediaRow, docRow),
            availableServerIds = emptySet(),
            grantedUriPermissions = setOf(docRow.uri),
            hasMediaStorePermission = true,
            fileExists = { false },
        )
        assertEquals(listOf(docRow), restored.tracks)

        val coverMeta = TrackMetadata(
            uri = docRow.uri,
            fingerprint = metadataFingerprint(docRow),
            sourceRevision = "rev1",
            lyrics = null,
            lyricsSource = null,
            lyricsUrl = null,
            coverUri = "file:///cache/cover.jpg",
            coverSource = MetadataSource.COVER_REMOTE,
            coverUrl = "https://coverartarchive.org/release/1/front",
            checkedAt = 1L,
            error = null,
        )
        val enriched = applyMetadataCovers(restored.tracks, listOf(coverMeta))
        assertEquals("file:///cache/cover.jpg", enriched.single().artworkUri)
    }
}
