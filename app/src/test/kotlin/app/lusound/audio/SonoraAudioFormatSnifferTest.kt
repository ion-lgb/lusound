package app.lusound.audio

import app.lusound.library.normalizeCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SonoraAudioFormatSnifferTest {
    @Test
    fun detectsAudiophileContainersAndRejectsStandardContainers() {
        // APE ("MAC ")
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("MAC 012345678901".toByteArray()))
        // WavPack ("wvpk")
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("wvpk012345678901".toByteArray()))
        // Sony DSF ("DSD ")
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("DSD \u001c\u0000\u0000\u0000".toByteArray()))
        // AIFF & AIFC ("FORM" + 4-byte size + "AIFF"/"AIFC")
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("FORM\u0000\u0000\u0001\u0000AIFF0000".toByteArray()))
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("FORM\u0000\u0000\u0001\u0000AIFC0000".toByteArray()))
        // DSDIFF / DFF ("FRM8" + 8-byte size + "DSD ")
        assertTrue(SonoraAudioFormatSniffer.matchesAudiophileMagic("FRM800000000DSD ".toByteArray()))

        // Negative cases
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic(ByteArray(0)))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic(byteArrayOf('M'.code.toByte(), 'A'.code.toByte())))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic("fLaC000000000000".toByteArray()))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray()))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic("OggS\u0000\u00020000000000".toByteArray()))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic("ID3\u0003\u000000000000000".toByteArray()))
        assertFalse(SonoraAudioFormatSniffer.matchesAudiophileMagic("FRM800000000AIFF".toByteArray()))
    }

    @Test
    fun normalizesFfmpegCodecNamesConsistently() {
        assertEquals("dsd", normalizeCodec("dsd_lsbf"))
        assertEquals("dsd", normalizeCodec("dsd_lsbf_planar"))
        assertEquals("dsd", normalizeCodec("dsd_msbf_planar"))
        assertEquals("wv", normalizeCodec("wavpack"))
        assertEquals("ape", normalizeCodec("monkeysaudio"))
        assertEquals("pcm", normalizeCodec("pcm_s16be"))
        assertEquals("aiff", normalizeCodec("audio/x-aiff"))
    }
}
