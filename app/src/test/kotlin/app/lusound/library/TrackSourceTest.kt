package app.lusound.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** The single container vocabulary and the two labels derived from it. */
class TrackSourceTest {
    @Test
    fun mediaStoreMimeSubtypesNormaliseToContainers() {
        // MediaStore reports a MIME subtype; the extension is what users recognise.
        assertEquals("mp3", audioContainer("mpeg"))
        assertEquals("m4a", audioContainer("mp4"))
        assertEquals("wav", audioContainer("x-wav"))
        assertEquals("aiff", audioContainer("x-aiff"))
        assertEquals("wma", audioContainer("x-ms-wma"))
    }

    @Test
    fun valuesThatAreAlreadyContainersPassThroughCaseInsensitively() {
        listOf("mp3", "flac", "ogg", "opus", "aac", "amr").forEach {
            assertEquals(it, audioContainer(it))
            assertEquals(it, audioContainer(it.uppercase()))
        }
    }

    @Test
    fun surroundingWhitespaceAndTheNcmContainerAreHandled() {
        assertEquals("flac", audioContainer("  FLAC  "))
        assertEquals(NCM_CONTAINER, audioContainer("NCM"))
    }

    @Test
    fun anUnknownContainerIsLowercasedRatherThanGuessed() {
        // Guessing a codec from an unrecognised value is exactly what must not happen here.
        assertEquals("weird-codec", audioContainer("Weird-Codec"))
        assertEquals("", audioContainer(""))
    }

    @Test
    fun containerLabelShowsUnknownInsteadOfNothing() {
        assertEquals("FLAC", containerLabel("flac"))
        assertEquals("未知格式", containerLabel(""))
    }

    @Test
    fun sourceLabelComesFromStoredFieldsNotFromTheUriShape() {
        assertEquals("在线", sourceLabel(track("lusound://srv1/1", "mp3", TrackSource.CLOUD, "srv1")))
        assertEquals("来源：网易云", sourceLabel(track("content://tree/document/1", NCM_CONTAINER, TrackSource.DOCUMENT_TREE, "content://tree/1")))
        assertEquals("本地", sourceLabel(track("content://media/1", "flac", TrackSource.MEDIASTORE, null)))
        // A cloud track whose URI is not the usual shape must still read as online.
        assertEquals("在线", sourceLabel(track("https://example.com/a.mp3", "mp3", TrackSource.CLOUD, "srv1")))
        // And a local track must not be mistaken for a server one by its URI.
        assertEquals("本地", sourceLabel(track("content://media/2", "mp3", TrackSource.DOCUMENT, null)))
    }

    @Test
    fun offlineAvailabilityDistinguishesOfflineOnlineAndRevokedPermissions() {
        val treeUri = "content://tree/1"
        val docUri = "content://doc/1"
        val cloudTrack = track("lusound://srv1/1", "mp3", TrackSource.CLOUD, "srv1")
        val mediaTrack = track("content://media/1", "flac", TrackSource.MEDIASTORE, null)
        val fileMediaTrack = track("file:///sdcard/Music/a.flac", "flac", TrackSource.MEDIASTORE, null)
        val treeTrack = track("$treeUri/document/1", "ncm", TrackSource.DOCUMENT_TREE, treeUri)
        val docTrack = track(docUri, "mp3", TrackSource.DOCUMENT, null)

        assertEquals(OfflineAvailability.ONLINE_ONLY, offlineAvailability(cloudTrack, true, setOf(treeUri, docUri)))
        assertEquals(OfflineAvailability.AVAILABLE_OFFLINE, offlineAvailability(mediaTrack, true, emptySet()))
        assertEquals(OfflineAvailability.PERMISSION_REQUIRED, offlineAvailability(mediaTrack, false, emptySet()))
        assertEquals(OfflineAvailability.AVAILABLE_OFFLINE, offlineAvailability(fileMediaTrack, false, emptySet()))
        assertEquals(OfflineAvailability.AVAILABLE_OFFLINE, offlineAvailability(treeTrack, false, setOf(treeUri)))
        assertEquals(OfflineAvailability.PERMISSION_REQUIRED, offlineAvailability(treeTrack, true, emptySet()))
        assertEquals(OfflineAvailability.AVAILABLE_OFFLINE, offlineAvailability(docTrack, false, setOf(docUri)))
        assertEquals(OfflineAvailability.PERMISSION_REQUIRED, offlineAvailability(docTrack, true, emptySet()))
    }

    @Test
    fun trackSubtitleAndPlayerInfoLineIncludeAvailabilityAndHonestQuality() {
        val cloud = track("lusound://srv1/1", "flac", TrackSource.CLOUD, "srv1")
            .copy(bitrateKbps = 900, sampleRateHz = 44_100, bitDepth = 16)
        assertEquals("歌手 · FLAC · 在线 · 需联网", trackSubtitle(cloud, OfflineAvailability.ONLINE_ONLY))
        assertEquals("在线 · 需联网 · FLAC · 900 kbps · 44.1 kHz · 16 bit", playerInfoLine(cloud, OfflineAvailability.ONLINE_ONLY))

        val ncmFlac = track("content://doc/1", NCM_CONTAINER, TrackSource.DOCUMENT, null)
            .copy(sampleRateHz = 96_000, bitDepth = 24)
        assertEquals("歌手 · NCM · 来源：网易云 · 可离线", trackSubtitle(ncmFlac, OfflineAvailability.AVAILABLE_OFFLINE))
        assertEquals("来源：网易云 · 可离线 · NCM · 96 kHz · 24 bit", playerInfoLine(ncmFlac, OfflineAvailability.AVAILABLE_OFFLINE))

        val unknownQuality = track("content://tree/1/doc/1", "mp3", TrackSource.DOCUMENT_TREE, "content://tree/1")
        assertEquals("本地 · 需重新授权 · MP3 · 音质未知", playerInfoLine(unknownQuality, OfflineAvailability.PERMISSION_REQUIRED))
    }

    private fun track(uri: String, container: String, sourceKind: String, sourceRef: String?) =
        Track(uri, "标题", "歌手", "专辑", "Music", 1_000, null, container, sourceKind, sourceRef)
}
