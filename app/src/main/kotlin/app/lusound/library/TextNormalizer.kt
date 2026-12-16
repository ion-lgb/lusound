package app.lusound.library

import com.github.houbb.opencc4j.util.ZhConverterUtil
import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes text with Unicode NFKC and Simplified Chinese conversion via `opencc4j`
 * for consistent local search and cross-source lyric matching.
 */
fun canonicalText(value: String): String {
    val nfkc = Normalizer.normalize(value, Normalizer.Form.NFKC)
    return ZhConverterUtil.toSimple(nfkc).trim().lowercase(Locale.ROOT)
}
