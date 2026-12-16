package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rules deciding whether a stored library row is stale after a completed scan.
 */
class LibraryReconciliationTest {
    private val mediaStore = track("ms-1", TrackSourceKind.LOCAL, LocalOriginKind.MEDIASTORE, null)
    private val mediaStoreOther = track("ms-2", TrackSourceKind.LOCAL, LocalOriginKind.MEDIASTORE, null)
    private val treeA = track("saf-a-1", TrackSourceKind.LOCAL, LocalOriginKind.SAF, "content://tree-a")
    private val treeB = track("saf-b-1", TrackSourceKind.LOCAL, LocalOriginKind.SAF, "content://tree-b")
    private val remote = track("wy-1", TrackSourceKind.REMOTE_PLUGIN, null, null)
    private val all = listOf(mediaStore, mediaStoreOther, treeA, treeB, remote)

    @Test
    fun aTrackThatVanishedFromAMountedVolumeIsRemoved() {
        val removed = staleMediaStoreTracks(all, scannedIds = setOf(mediaStoreOther.id), volumeMounted = { true })
        assertEquals(listOf(mediaStore.id), removed)
    }

    @Test
    fun aTrackOnAnUnmountedVolumeIsKeptEvenThoughTheScanCannotSeeIt() {
        val removed = staleMediaStoreTracks(all, scannedIds = emptySet(), volumeMounted = { false })
        assertEquals(emptyList<String>(), removed)
    }

    @Test
    fun onlyTheUnmountedVolumeLosesItsProtection() {
        val mounted = track("ms-3", TrackSourceKind.LOCAL, LocalOriginKind.MEDIASTORE, null)
        val removed = staleMediaStoreTracks(
            listOf(mediaStore, mounted),
            scannedIds = emptySet(),
            volumeMounted = { it.id == mediaStore.id },
        )
        assertEquals(listOf(mediaStore.id), removed)
    }

    @Test
    fun aMediaStoreScanNeverTouchesSafOrRemoteRows() {
        val removed = staleMediaStoreTracks(all, scannedIds = emptySet(), volumeMounted = { true })
        assertEquals(listOf(mediaStore.id, mediaStoreOther.id), removed)
        assertTrue(treeA.id !in removed && treeB.id !in removed && remote.id !in removed)
    }

    @Test
    fun theVolumeProbeIsNotConsultedForTracksThatAreStillPresent() {
        val probed = mutableListOf<String>()
        staleMediaStoreTracks(all, scannedIds = setOf(mediaStore.id, mediaStoreOther.id)) {
            probed += it.id
            true
        }
        assertEquals(emptyList<String>(), probed)
    }

    @Test
    fun aSafTreeRescanOnlyTouchesThatTree() {
        val removed = staleSafTreeTracks(all, treeUri = "content://tree-a", scannedIds = emptySet())
        assertEquals(listOf(treeA.id), removed)
    }

    @Test
    fun aReferenceThatDoesNotMatchExactlyDeletesNothing() {
        assertEquals(emptyList<String>(), staleSafTreeTracks(all, treeUri = "content://tree-a/", scannedIds = emptySet()))
    }

    @Test
    fun nothingIsRemovedWhenLibraryIsEmpty() {
        assertEquals(emptyList<String>(), staleMediaStoreTracks(emptyList(), emptySet()) { true })
        assertEquals(emptyList<String>(), staleSafTreeTracks(emptyList(), "content://tree-a", emptySet()))
    }

    private fun track(
        id: String,
        sourceKind: TrackSourceKind,
        originKind: LocalOriginKind?,
        originRef: String?,
    ): Track = Track(
        id = id,
        title = "标题",
        artist = "歌手",
        album = "专辑",
        sourceKind = sourceKind,
        sourceKey = if (sourceKind == TrackSourceKind.REMOTE_PLUGIN) "wy" else "local",
        originKind = originKind,
        originRef = originRef,
    )
}
