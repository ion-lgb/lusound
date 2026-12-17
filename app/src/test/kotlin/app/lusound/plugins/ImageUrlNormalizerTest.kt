package app.lusound.plugins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageUrlNormalizerTest {
    @Test
    fun `rewrites qq qpic y qq com and http scheme to https p qpic cn`() {
        assertEquals(
            "https://p.qpic.cn/music_cover/abc123/600?n=1",
            ImageUrlNormalizer.normalizeImageUrl("http://qpic.y.qq.com/music_cover/abc123/600?n=1"),
        )
        assertEquals(
            "https://p.qpic.cn/music_cover/abc123/600?n=1",
            ImageUrlNormalizer.normalizeImageUrl("https://qpic.y.qq.com/music_cover/abc123/600?n=1"),
        )
    }

    @Test
    fun `handles protocol relative kugou size and legacy kuwo host`() {
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/20200101/cover.jpg",
            ImageUrlNormalizer.normalizeImageUrl("//imge.kugou.com/stdmusic/{size}/20200101/cover.jpg"),
        )
        assertEquals(
            "https://img2.kuwo.cn/star/albumcover/500/12/34/56.jpg",
            ImageUrlNormalizer.normalizeImageUrl("http://img1.kwcdn.kuwo.cn/star/albumcover/500/12/34/56.jpg"),
        )
        assertNull(ImageUrlNormalizer.normalizeImageUrl("   "))
        assertNull(ImageUrlNormalizer.normalizeImageUrl(null))
    }

    @Test
    fun `provides referer and netease alternate cdn hosts`() {
        assertEquals("https://y.qq.com/", ImageUrlNormalizer.refererForHost("p.qpic.cn"))
        assertEquals("https://music.163.com/", ImageUrlNormalizer.refererForHost("p1.music.126.net"))
        assertEquals("https://www.kugou.com/", ImageUrlNormalizer.refererForHost("imge.kugou.com"))
        assertEquals(
            listOf("p2.music.126.net", "p3.music.126.net", "p4.music.126.net"),
            ImageUrlNormalizer.neteaseAlternateHosts("p1.music.126.net"),
        )
        assertTrue(ImageUrlNormalizer.isNeteaseImageHost("p1.music.126.net"))
        assertTrue(ImageUrlNormalizer.isNeteaseImageHost("P4.MUSIC.126.NET"))
        assertFalse(ImageUrlNormalizer.isNeteaseImageHost("p.qpic.cn"))
    }
}
