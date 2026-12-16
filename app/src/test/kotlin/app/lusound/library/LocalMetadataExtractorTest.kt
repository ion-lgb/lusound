package app.lusound.library

import app.lusound.core.model.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMetadataExtractorTest {
    @Test
    fun parseFilenameFallbackHandlesTrackNumberAndArtistTitleSplit() {
        assertEquals("周杰伦" to "青花瓷", parseFilenameFallback("01. 周杰伦 - 青花瓷.flac"))
        assertEquals("陈奕迅" to "十年 - Live", parseFilenameFallback("02 - 陈奕迅 - 十年 - Live.mp3"))
        assertEquals("未知艺人" to "纯音乐", parseFilenameFallback("纯音乐.wav"))
    }

    @Test
    fun normalizeCodecHandlesMimeTypesAndExtensions() {
        assertEquals("mp3", normalizeCodec("audio/mpeg"))
        assertEquals("flac", normalizeCodec("audio/x-flac"))
        assertEquals("aac", normalizeCodec("audio/mp4a-latm"))
        assertEquals("ape", normalizeCodec("ape"))
        assertEquals("wv", normalizeCodec("wavpack"))
        assertEquals("dsf", normalizeCodec("dsf"))
    }

    @Test
    fun inferAvailableQualitiesMatchesUpstream() {
        assertEquals(
            listOf(AudioQuality.DSD, AudioQuality.ORIGINAL),
            inferAvailableQualities("dsf", 2_822_400, 1, null),
        )
        assertEquals(
            listOf(AudioQuality.HI_RES_24BIT, AudioQuality.ORIGINAL),
            inferAvailableQualities("flac", 96_000, 24, null),
        )
        assertEquals(
            listOf(AudioQuality.LOSSLESS_FLAC, AudioQuality.ORIGINAL),
            inferAvailableQualities("flac", 44_100, 16, null),
        )
        assertEquals(
            listOf(AudioQuality.HIGH_320),
            inferAvailableQualities("mp3", 44_100, null, 320),
        )
        assertEquals(
            listOf(AudioQuality.STANDARD_128),
            inferAvailableQualities("mp3", 44_100, null, 128),
        )
    }

    @Test
    fun canonicalTextNormalizesTraditionalAndSimplifiedChinese() {
        assertEquals(canonicalText("周杰倫 - 晴天"), canonicalText("周杰伦 - 晴天"))
        assertEquals(canonicalText("　ＦＬＡＣ　"), canonicalText("flac"))
        assertTrue(isEncryptedAudio("qmcflac"))
        assertTrue(isEncryptedAudio("ncm"))
        assertFalse(isEncryptedAudio("flac"))
    }
}
