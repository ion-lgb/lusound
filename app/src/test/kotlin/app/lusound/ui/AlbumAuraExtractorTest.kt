package app.lusound.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumAuraExtractorTest {
    @Test
    fun extractsDominantVibrantHueAndClampsLuminanceForContrast() {
        // Pure vivid coral red + bright cream pixels
        val coral = 0xFFFF3355.toInt()
        val deepTeal = 0xFF0099AA.toInt()
        val pixels = IntArray(100) { idx -> if (idx < 75) coral else deepTeal }

        val (primary, secondary, deep) = AlbumAuraExtractor.extractAuraArgb(pixels)
        // Primary should retain reddish dominance (R > B, R > G)
        val pR = (primary ushr 16) and 0xFF
        val pG = (primary ushr 8) and 0xFF
        val pB = primary and 0xFF
        assertTrue("Expected red channel to dominate, R=$pR G=$pG B=$pB", pR > pG && pR > pB)

        // Contrast guard: all stops stay below 0.40 relative luminance for crisp white text
        assertTrue(AlbumAuraExtractor.relativeLuminance(primary) <= 0.40f)
        assertTrue(AlbumAuraExtractor.relativeLuminance(secondary) <= 0.30f)
        assertTrue(AlbumAuraExtractor.relativeLuminance(deep) <= 0.15f)
    }

    @Test
    fun handlesEmptyPureWhiteAndPureBlackGracefully() {
        val empty = AlbumAuraExtractor.extractAuraArgb(IntArray(0))
        assertEquals(AlbumAuraColors.DEFAULT_PRIMARY_ARGB, empty.first)

        val whitePixels = IntArray(64) { 0xFFFFFFFF.toInt() }
        val (pWhite, _, dWhite) = AlbumAuraExtractor.extractAuraArgb(whitePixels)
        assertTrue(AlbumAuraExtractor.relativeLuminance(pWhite) <= 0.40f)
        assertTrue(AlbumAuraExtractor.relativeLuminance(dWhite) <= 0.15f)

        val blackPixels = IntArray(64) { 0xFF000000.toInt() }
        val (pBlack, _, dBlack) = AlbumAuraExtractor.extractAuraArgb(blackPixels)
        assertTrue(AlbumAuraExtractor.relativeLuminance(pBlack) <= 0.40f)
        assertTrue(AlbumAuraExtractor.relativeLuminance(dBlack) <= 0.15f)
    }
}
