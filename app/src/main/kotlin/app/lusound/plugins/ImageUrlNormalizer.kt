package app.lusound.plugins

import java.util.Locale

/**
 * Normalizes remote album/playlist artwork URLs across streaming platforms and provides CDN
 * request metadata (Referer headers and alternate edge hosts) for resilient image fetching.
 */
object ImageUrlNormalizer {
    private val AUTHORITY_REGEX = Regex("""^(https?)://([^/?#]+)(.*)$""", RegexOption.IGNORE_CASE)
    private val NETEASE_IMAGE_HOST_REGEX = Regex("""^p[1-4]\.music\.126\.net$""", RegexOption.IGNORE_CASE)

    fun normalizeImageUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        val sized = trimmed.replace("{size}", "400")
        val httpsUrl = when {
            sized.startsWith("//") -> "https:$sized"
            sized.startsWith("http://", ignoreCase = true) -> "https://${sized.drop(7)}"
            else -> sized
        }

        val match = AUTHORITY_REGEX.matchEntire(httpsUrl) ?: return httpsUrl
        val scheme = match.groupValues[1].lowercase(Locale.US)
        val authority = match.groupValues[2]
        val rest = match.groupValues[3]
        val normalizedAuthority = when (authority.lowercase(Locale.US)) {
            "qpic.y.qq.com" -> "p.qpic.cn"
            "img1.kwcdn.kuwo.cn" -> "img2.kuwo.cn"
            else -> authority
        }
        return "$scheme://$normalizedAuthority$rest"
    }

    fun refererForHost(host: String): String? {
        val lower = host.lowercase(Locale.US)
        return when {
            lower == "p.qpic.cn" || lower.endsWith(".qpic.cn") ||
                lower == "y.gtimg.cn" || lower.endsWith(".gtimg.cn") ||
                lower.endsWith(".y.qq.com") -> "https://y.qq.com/"
            lower.endsWith(".music.126.net") -> "https://music.163.com/"
            lower.endsWith(".kugou.com") -> "https://www.kugou.com/"
            lower.endsWith(".kuwo.cn") -> "https://www.kuwo.cn/"
            lower.endsWith(".migu.cn") -> "https://music.migu.cn/"
            else -> null
        }
    }

    fun isNeteaseImageHost(host: String): Boolean = NETEASE_IMAGE_HOST_REGEX.matches(host)

    fun neteaseAlternateHosts(host: String): List<String> {
        if (!NETEASE_IMAGE_HOST_REGEX.matches(host)) return emptyList()
        val lower = host.lowercase(Locale.US)
        return listOf(
            "p2.music.126.net",
            "p3.music.126.net",
            "p4.music.126.net",
            "p1.music.126.net",
        ).filter { it != lower }
    }
}
