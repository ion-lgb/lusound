package app.lusound.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.scale
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import java.io.File
import java.util.Collections
import java.util.LinkedHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class AlbumAuraColors(
    val primary: Color = Color(DEFAULT_PRIMARY_ARGB),
    val secondary: Color = Color(DEFAULT_SECONDARY_ARGB),
    val deep: Color = Color(DEFAULT_DEEP_ARGB),
) {
    companion object {
        const val DEFAULT_PRIMARY_ARGB: Int = 0xFF3A1E30.toInt()
        const val DEFAULT_SECONDARY_ARGB: Int = 0xFF1D2C44.toInt()
        const val DEFAULT_DEEP_ARGB: Int = 0xFF0E1018.toInt()
    }
}

/**
 * Pure Kotlin dominant-aura extractor that buckets pixel hues weighted by saturation and
 * clamps luminance so white foreground text and lyric lines always maintain high contrast.
 */
object AlbumAuraExtractor {
    private const val HUE_BUCKETS = 24
    private const val MAX_LUMINANCE = 0.34f

    fun extractAuraArgb(pixels: IntArray): Triple<Int, Int, Int> {
        if (pixels.isEmpty()) {
            return Triple(
                AlbumAuraColors.DEFAULT_PRIMARY_ARGB,
                AlbumAuraColors.DEFAULT_SECONDARY_ARGB,
                AlbumAuraColors.DEFAULT_DEEP_ARGB,
            )
        }

        val weights = DoubleArray(HUE_BUCKETS)
        val sumR = DoubleArray(HUE_BUCKETS)
        val sumG = DoubleArray(HUE_BUCKETS)
        val sumB = DoubleArray(HUE_BUCKETS)
        var totalR = 0.0
        var totalG = 0.0
        var totalB = 0.0
        var totalCount = 0

        for (pixel in pixels) {
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha < 64) continue
            val r = ((pixel ushr 16) and 0xFF) / 255f
            val g = ((pixel ushr 8) and 0xFF) / 255f
            val b = (pixel and 0xFF) / 255f

            totalR += r
            totalG += g
            totalB += b
            totalCount++

            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val delta = maxC - minC
            if (delta < 0.08f || maxC < 0.08f) continue

            val sat = if (maxC > 0f) delta / maxC else 0f
            val rawHue = when (maxC) {
                r -> 60f * (((g - b) / delta) % 6f)
                g -> 60f * (((b - r) / delta) + 2f)
                else -> 60f * (((r - g) / delta) + 4f)
            }
            val hueDeg = if (rawHue < 0f) rawHue + 360f else rawHue
            val bucket = ((hueDeg / 360f) * HUE_BUCKETS).toInt().coerceIn(0, HUE_BUCKETS - 1)
            val weight = (sat * sat * 2.5f + 0.15f).toDouble()
            weights[bucket] += weight
            sumR[bucket] += r * weight
            sumG[bucket] += g * weight
            sumB[bucket] += b * weight
        }

        if (totalCount == 0) {
            return Triple(
                AlbumAuraColors.DEFAULT_PRIMARY_ARGB,
                AlbumAuraColors.DEFAULT_SECONDARY_ARGB,
                AlbumAuraColors.DEFAULT_DEEP_ARGB,
            )
        }

        val ranked = (0 until HUE_BUCKETS)
            .filter { weights[it] > 0.0 }
            .sortedByDescending { weights[it] }

        if (ranked.isEmpty()) {
            val avgR = (totalR / totalCount).toFloat()
            val avgG = (totalG / totalCount).toFloat()
            val avgB = (totalB / totalCount).toFloat()
            val primary = clampAuraArgb(avgR, avgG, avgB, maxLum = 0.22f, boostSat = 1.0f)
            val secondary = clampAuraArgb(avgR * 0.7f, avgG * 0.75f, avgB * 0.9f, maxLum = 0.16f, boostSat = 1.0f)
            val deep = clampAuraArgb(avgR * 0.35f, avgG * 0.35f, avgB * 0.45f, maxLum = 0.08f, boostSat = 1.0f)
            return Triple(primary, secondary, deep)
        }

        val topIdx = ranked[0]
        val pR = (sumR[topIdx] / weights[topIdx]).toFloat()
        val pG = (sumG[topIdx] / weights[topIdx]).toFloat()
        val pB = (sumB[topIdx] / weights[topIdx]).toFloat()

        // Find a secondary bucket separated by at least 2 hue steps if available
        val secIdx = ranked.firstOrNull { idx ->
            val diff = kotlin.math.abs(idx - topIdx)
            val circular = min(diff, HUE_BUCKETS - diff)
            circular >= 2
        } ?: ranked.getOrElse(1) { topIdx }

        val sR = (sumR[secIdx] / weights[secIdx]).toFloat()
        val sG = (sumG[secIdx] / weights[secIdx]).toFloat()
        val sB = (sumB[secIdx] / weights[secIdx]).toFloat()

        val primary = clampAuraArgb(pR, pG, pB, maxLum = MAX_LUMINANCE, boostSat = 1.15f)
        val secondary = clampAuraArgb(sR, sG, sB, maxLum = 0.24f, boostSat = 1.10f)
        val deep = clampAuraArgb(
            (pR + sR) * 0.22f,
            (pG + sG) * 0.22f,
            (pB + sB) * 0.22f,
            maxLum = 0.10f,
            boostSat = 1.0f,
        )
        return Triple(primary, secondary, deep)
    }

    internal fun relativeLuminance(argb: Int): Float {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    private fun clampAuraArgb(
        rawR: Float,
        rawG: Float,
        rawB: Float,
        maxLum: Float,
        boostSat: Float,
    ): Int {
        val mid = (rawR + rawG + rawB) / 3f
        var r = (mid + (rawR - mid) * boostSat).coerceIn(0f, 1f)
        var g = (mid + (rawG - mid) * boostSat).coerceIn(0f, 1f)
        var b = (mid + (rawB - mid) * boostSat).coerceIn(0f, 1f)

        val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
        if (lum > maxLum && lum > 1e-4f) {
            val scale = maxLum / lum
            r *= scale
            g *= scale
            b *= scale
        } else if (lum < 0.04f) {
            r = max(r, 0.04f)
            g = max(g, 0.04f)
            b = max(b, 0.07f)
        }

        val ri = (r * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}

private const val AURA_CACHE_CAPACITY = 64

private val auraCache: MutableMap<String, AlbumAuraColors> = Collections.synchronizedMap(
    object : LinkedHashMap<String, AlbumAuraColors>(AURA_CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlbumAuraColors>?): Boolean =
            size > AURA_CACHE_CAPACITY
    },
)

@Composable
fun rememberAlbumAura(artworkUri: String?): AlbumAuraColors {
    val context = LocalContext.current
    var target by remember(artworkUri) {
        mutableStateOf(artworkUri?.let { auraCache[it] } ?: AlbumAuraColors())
    }

    LaunchedEffect(artworkUri) {
        if (artworkUri.isNullOrBlank()) {
            target = AlbumAuraColors()
            return@LaunchedEffect
        }
        auraCache[artworkUri]?.let { cached ->
            target = cached
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            val bitmap: Bitmap? = runCatching {
                val localFile = File(artworkUri)
                if (localFile.isFile) {
                    BitmapFactory.decodeFile(
                        localFile.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = 4 },
                    )
                } else {
                    val loader = SingletonImageLoader.get(context)
                    val request = ImageRequest.Builder(context)
                        .data(artworkUri)
                        .size(48, 48)
                        .allowHardware(false)
                        .build()
                    val result = loader.execute(request) as? SuccessResult
                    (result?.image as? BitmapImage)?.bitmap
                }
            }.getOrNull()

            if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) {
                AlbumAuraColors()
            } else {
                val scaled = bitmap.scale(24, 24)
                val pixels = IntArray(scaled.width * scaled.height)
                scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                if (scaled !== bitmap) scaled.recycle()
                val (p, s, d) = AlbumAuraExtractor.extractAuraArgb(pixels)
                AlbumAuraColors(Color(p), Color(s), Color(d))
            }
        }
        auraCache[artworkUri] = extracted
        target = extracted
    }

    val primary by animateColorAsState(target.primary, tween(600), label = "aura_primary")
    val secondary by animateColorAsState(target.secondary, tween(600), label = "aura_secondary")
    val deep by animateColorAsState(target.deep, tween(600), label = "aura_deep")
    return AlbumAuraColors(primary, secondary, deep)
}

@Composable
fun AlbumAuraBackground(aura: AlbumAuraColors, modifier: Modifier = Modifier) {
    Box(modifier.background(aura.deep)) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(aura.primary, aura.secondary, aura.deep),
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(aura.primary.copy(alpha = 0.72f), Color.Transparent),
                    center = Offset(size.width * 0.2f, size.height * 0.22f),
                    radius = size.maxDimension * 0.62f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(aura.secondary.copy(alpha = 0.68f), Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.68f),
                    radius = size.maxDimension * 0.58f,
                ),
            )
            drawRect(color = Color.Black.copy(alpha = 0.24f))
        }
    }
}
