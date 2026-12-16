package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deciding which rows are the same file or split CUE disc, and which one is shown.
 */
class FileIdentityTest {
    private val name = "track.flac"
    private val folder = "Music/Album"
    private val size = 31_457_280L
    private val modified = 1_725_000_123_456L

    @Test
    fun theSameFileIdentifiedFromEitherProviderHasOneIdentity() {
        assertEquals(
            fileIdentityKey(name, folder, size, modified),
            fileIdentityKey(name, folder, size, modified),
        )
    }

    @Test
    fun everyPartOfTheIdentityMatters() {
        val base = fileIdentityKey(name, folder, size, modified)

        assertNotEquals(base, fileIdentityKey("other.flac", folder, size, modified))
        assertNotEquals(base, fileIdentityKey(name, "Music/Other", size, modified))
        assertNotEquals(base, fileIdentityKey(name, folder, size + 1, modified))
        assertNotEquals(base, fileIdentityKey(name, folder, size, modified + 1_000))
    }

    @Test
    fun subSecondTimestampsAgreeBecauseTheMediaIndexOnlyReportsSeconds() {
        assertEquals(
            fileIdentityKey(name, folder, size, 1_725_000_123_456L),
            fileIdentityKey(name, folder, size, 1_725_000_123_000L),
        )
    }

    @Test
    fun folderSpellingDifferencesThatProvidersDifferOnAreIgnored() {
        val base = fileIdentityKey(name, folder, size, modified)

        assertEquals(base, fileIdentityKey(name, "/Music/Album/", size, modified))
        assertEquals(base, fileIdentityKey(name, "  Music/Album  ", size, modified))
        assertEquals(base, fileIdentityKey(name, "Music/Album///", size, modified))
    }

    @Test
    fun anIncompleteIdentityIsRefusedRatherThanGuessed() {
        assertNull(fileIdentityKey("", folder, size, modified))
        assertNull(fileIdentityKey("   ", folder, size, modified))
        assertNull(fileIdentityKey(name, folder, 0, modified))
        assertNull(fileIdentityKey(name, folder, -1, modified))
        assertNull(fileIdentityKey(name, folder, size, 0))
        assertNull(fileIdentityKey(name, folder, size, -1))
    }

    @Test
    fun aFolderIsNotRequiredButStillDistinguishes() {
        val withoutFolder = fileIdentityKey(name, "", size, modified)
        assertEquals(withoutFolder, fileIdentityKey(name, "/", size, modified))
        assertNotEquals(withoutFolder, fileIdentityKey(name, folder, size, modified))
    }

    @Test
    fun safOutranksMediaStoreAndTieBreaksById() {
        val saf = localTrack("saf-1", LocalOriginKind.SAF, "content://tree", identity = "same")
        val mediaStore = localTrack("ms-1", LocalOriginKind.MEDIASTORE, null, identity = "same")

        assertEquals(saf.id, representativeTrack(listOf(mediaStore, saf))?.id)
        assertEquals(saf.id, representativeTrack(listOf(saf, mediaStore))?.id)

        val safA = localTrack("saf-a", LocalOriginKind.SAF, "content://tree-a", identity = "same")
        val safB = localTrack("saf-b", LocalOriginKind.SAF, "content://tree-b", identity = "same")
        assertEquals(representativeTrack(listOf(safA, safB)), representativeTrack(listOf(safB, safA)))
        assertNull(representativeTrack(emptyList()))
    }

    @Test
    fun hiddenLocalDuplicatePointsToSafRepresentative() {
        val indexed = localTrack("ms-1", LocalOriginKind.MEDIASTORE, null, identity = "same")
        val saf = localTrack("saf-1", LocalOriginKind.SAF, "content://tree", identity = "same")

        assertEquals(mapOf(indexed.id to saf.id), representativeById(listOf(indexed, saf)))
        assertEquals(setOf(indexed.id), shadowedTrackIds(listOf(indexed, saf)))
    }

    @Test
    fun safCueSplitTracksHideMatchingUnsplitWholeDiscLocalTrackWithoutHidingEachOther() {
        val wholeMediaStore = localTrack("ms-whole", LocalOriginKind.MEDIASTORE, null, identity = "disc-1")
        val wholeSaf = localTrack("saf-whole", LocalOriginKind.SAF, "content://tree", identity = "disc-1")
        val cue1 = cueTrack("cue-1", trackNumber = 1, identity = "disc-1")
        val cue2 = cueTrack("cue-2", trackNumber = 2, identity = "disc-1")

        val shadowed = shadowedTrackIds(listOf(wholeMediaStore, wholeSaf, cue1, cue2))
        assertEquals(setOf("ms-whole", "saf-whole"), shadowed)

        val redirects = representativeById(listOf(wholeMediaStore, wholeSaf, cue1, cue2))
        assertEquals(mapOf("ms-whole" to "cue-1", "saf-whole" to "cue-1"), redirects)
    }

    @Test
    fun rowsWithoutIdentityAndSingletonsHideNothing() {
        val a = localTrack("a", LocalOriginKind.MEDIASTORE, null, identity = null)
        val b = localTrack("b", LocalOriginKind.SAF, "content://tree", identity = null)
        val single = localTrack("c", LocalOriginKind.MEDIASTORE, null, identity = "only")

        assertTrue(representativeById(listOf(a, b, single)).isEmpty())
        assertTrue(shadowedTrackIds(listOf(a, b, single)).isEmpty())
    }

    private fun localTrack(id: String, originKind: LocalOriginKind, originRef: String?, identity: String?): Track = Track(
        id = id,
        title = "标题",
        artist = "歌手",
        album = "专辑",
        sourceKind = TrackSourceKind.LOCAL,
        sourceKey = "local",
        fileUri = "content://audio/$id",
        originKind = originKind,
        originRef = originRef,
        identityKey = identity,
    )

    private fun cueTrack(id: String, trackNumber: Int, identity: String): Track = Track(
        id = id,
        title = "Track $trackNumber",
        artist = "歌手",
        album = "专辑",
        trackNumber = trackNumber,
        sourceKind = TrackSourceKind.CUE,
        sourceKey = "local",
        fileUri = "content://audio/disc.flac",
        cueFileUri = "content://audio/disc.cue",
        cueStartTimeSec = (trackNumber - 1) * 180.0,
        cueEndTimeSec = trackNumber * 180.0,
        originKind = LocalOriginKind.SAF,
        originRef = "content://tree",
        identityKey = identity,
    )
}
