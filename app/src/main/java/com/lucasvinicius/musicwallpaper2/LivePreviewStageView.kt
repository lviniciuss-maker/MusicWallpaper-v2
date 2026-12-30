package com.lucasvinicius.musicwallpaper2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.LinearInterpolator
import java.io.File
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private data class PreviewOrbBucket(
    val h: Float,
    val s: Float,
    val v: Float,
    val score: Float
)

internal data class DecodedPreviewCover(
    val sharp: Bitmap,
    val softBlur: Bitmap,
    val heavyBlur: Bitmap,
    val trueTopEdge: Int,
    val trueBottomEdge: Int,
    val farTopEdge: Int,
    val farBottomEdge: Int,
    val dominant: Int,
    val averageColor: Int,
    val topMatteTint: Int,
    val bottomMatteTint: Int,
    val orbColors: IntArray,
    val vibrantHaloColor: Int,
    val text3Colors: IntArray
)

private fun previewOrbHueDistance(h1: Float, h2: Float): Float {
    val d = abs(h1 - h2) % 360f
    return if (d > 180f) 360f - d else d
}

internal fun extractPreviewOrbPalette(src: Bitmap): IntArray {
    val fallback = intArrayOf(
        Color.rgb(92, 122, 234),
        Color.rgb(166, 108, 255),
        Color.rgb(242, 120, 159),
        Color.rgb(64, 196, 178)
    )
    return try {
        val sampleSize = 24
        val tiny = Bitmap.createScaledBitmap(src, sampleSize, sampleSize, true)
        val pixels = IntArray(sampleSize * sampleSize)
        tiny.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
        if (tiny !== src) tiny.recycle()

        val bucketCount = IntArray(4096)
        val bucketSumR = IntArray(4096)
        val bucketSumG = IntArray(4096)
        val bucketSumB = IntArray(4096)
        val usedBuckets = IntArray(pixels.size)
        var usedSize = 0
        val hsv = FloatArray(3)
        var maxSat = 0f
        var totalLum = 0.0
        var maxPop = 1
        var domBucket = -1

        for (c in pixels) {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            totalLum += (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            Color.colorToHSV(c, hsv)
            if (hsv[2] >= 0.06f && hsv[1] > maxSat) maxSat = hsv[1]
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            if (bucketCount[key] == 0) usedBuckets[usedSize++] = key
            val nextCount = bucketCount[key] + 1
            bucketCount[key] = nextCount
            bucketSumR[key] += r
            bucketSumG[key] += g
            bucketSumB[key] += b
            if (nextCount > maxPop) {
                maxPop = nextCount
                domBucket = key
            }
        }
        if (usedSize == 0) return fallback
        if (domBucket < 0) domBucket = usedBuckets[0]

        val avgLum = (totalLum / pixels.size.toDouble()).toFloat()
        val domCnt = bucketCount[domBucket].coerceAtLeast(1)
        val domLum = (0.2126f * (bucketSumR[domBucket] / domCnt) +
                0.7152f * (bucketSumG[domBucket] / domCnt) +
                0.0722f * (bucketSumB[domBucket] / domCnt)) / 255f
        val isMonochrome = maxSat < 0.18f

        if (isMonochrome) {
            val bucketIndices = ArrayList<Int>(usedSize)
            for (i in 0 until usedSize) bucketIndices.add(usedBuckets[i])
            bucketIndices.sortByDescending { bucketCount[it] }
            val selectedVs = ArrayList<Float>(4)
            for (key in bucketIndices) {
                val cnt = bucketCount[key].coerceAtLeast(1)
                val v = ((0.2126f * (bucketSumR[key] / cnt) +
                        0.7152f * (bucketSumG[key] / cnt) +
                        0.0722f * (bucketSumB[key] / cnt)) / 255f).coerceIn(0.30f, 0.68f)
                if (selectedVs.all { abs(it - v) >= 0.08f }) {
                    selectedVs.add(v)
                    if (selectedVs.size == 4) break
                }
            }
            val grayFallbacks = floatArrayOf(0.32f, 0.44f, 0.56f, 0.68f)
            for (gv in grayFallbacks) {
                if (selectedVs.size >= 4) break
                if (selectedVs.all { abs(it - gv) >= 0.08f }) selectedVs.add(gv)
            }
            var fbIdx = 0
            while (selectedVs.size < 4) {
                selectedVs.add(grayFallbacks[fbIdx % grayFallbacks.size])
                fbIdx++
            }
            return IntArray(4) { idx -> Color.HSVToColor(floatArrayOf(0f, 0f, selectedVs[idx].coerceIn(0.30f, 0.68f))) }
        }

        if (domLum < 0.06f && avgLum < 0.08f) {
            return intArrayOf(
                Color.rgb(34, 36, 44),
                Color.rgb(48, 50, 60),
                Color.rgb(28, 30, 38),
                Color.rgb(58, 60, 72)
            )
        }

        val ranked = ArrayList<PreviewOrbBucket>(usedSize)
        for (i in 0 until usedSize) {
            val key = usedBuckets[i]
            val cnt = bucketCount[key].coerceAtLeast(1)
            Color.colorToHSV(Color.rgb(bucketSumR[key] / cnt, bucketSumG[key] / cnt, bucketSumB[key] / cnt), hsv)
            val score = hsv[1] * 0.62f + (cnt.toFloat() / maxPop.toFloat()) * 0.38f
            ranked.add(PreviewOrbBucket(hsv[0], hsv[1], hsv[2], score))
        }
        ranked.sortByDescending { it.score }

        val pickedHsv = ArrayList<FloatArray>(4)
        for (pass in 0..1) {
            val minSat = if (pass == 0) 0.14f else 0.04f
            val minVal = if (pass == 0) 0.10f else 0.04f
            for (b in ranked) {
                if (pickedHsv.size >= 4) break
                if (b.s < minSat || b.v < minVal) continue
                if (pickedHsv.all { previewOrbHueDistance(it[0], b.h) >= 28f }) {
                    val adjS = (b.s * 1.45f).coerceIn(0.55f, 1.0f)
                    val adjV = b.v.coerceAtMost(0.80f).coerceAtLeast(0.22f)
                    pickedHsv.add(floatArrayOf(b.h, adjS, adjV))
                }
            }
        }
        if (pickedHsv.isEmpty()) {
            val top = ranked.first()
            pickedHsv.add(floatArrayOf(top.h, (top.s * 1.45f).coerceIn(0.55f, 1.0f), top.v.coerceIn(0.22f, 0.80f)))
        }
        val baseHsv = pickedHsv[0]
        val harmonicOffsets = floatArrayOf(34f, -34f, 68f)
        val valueMultipliers = floatArrayOf(0.94f, 1.06f, 0.88f)
        var hIdx = 0
        while (pickedHsv.size < 4) {
            val nextH = (baseHsv[0] + harmonicOffsets[hIdx % harmonicOffsets.size] + 360f) % 360f
            val nextV = (baseHsv[2] * valueMultipliers[hIdx % valueMultipliers.size]).coerceIn(0.22f, 0.80f)
            pickedHsv.add(floatArrayOf(nextH, baseHsv[1].coerceIn(0.55f, 1.0f), nextV))
            hIdx++
        }
        IntArray(4) { idx -> Color.HSVToColor(pickedHsv[idx]) }
    } catch (_: Throwable) {
        fallback
    }
}

internal fun decodeCachedCoverForPreview(file: File?): DecodedPreviewCover? {
    if (file == null || !file.exists()) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / sample > 480) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sharp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val softBlur = createSoftPreviewBlur(sharp)
        val heavyBlur = createFastPreviewBlur(sharp)
        DecodedPreviewCover(
            sharp = sharp,
            softBlur = softBlur,
            heavyBlur = heavyBlur,
            trueTopEdge = sampleTrueHorizontalEdgeAvg(softBlur, edgeV = 0.025f),
            trueBottomEdge = sampleTrueHorizontalEdgeAvg(softBlur, edgeV = 0.975f),
            farTopEdge = sampleFarHorizontalEdgeAvg(heavyBlur, edgeY = 0.10f),
            farBottomEdge = sampleFarHorizontalEdgeAvg(heavyBlur, edgeY = 0.90f),
            dominant = sampleDominantAlbumColor(heavyBlur),
            averageColor = sampleAverageAlbumColor(heavyBlur),
            topMatteTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(softBlur, 0.09f, 0.17f)),
            bottomMatteTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(softBlur, 0.91f, 0.83f)),
            orbColors = extractPreviewOrbPalette(sharp),
            vibrantHaloColor = BlurVideoWallpaperService.extractVibrantHaloColorFromBitmap(sharp),
            text3Colors = BlurVideoWallpaperService.extractText3ColorPaletteFromBitmap(sharp)
        )
    } catch (_: Throwable) {
        null
    }
}

internal fun sampleTrueHorizontalEdgeAvg(src: Bitmap, edgeV: Float): Int {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val y = (edgeV * (h - 1)).toInt().coerceIn(0, h - 1)
    val xs = floatArrayOf(0.08f, 0.28f, 0.50f, 0.72f, 0.92f)
    var r = 0
    var g = 0
    var b = 0
    for (fx in xs) {
        val x = (fx * (w - 1)).toInt().coerceIn(0, w - 1)
        val c = src.getPixel(x, y)
        r += Color.red(c)
        g += Color.green(c)
        b += Color.blue(c)
    }
    return Color.rgb(r / xs.size, g / xs.size, b / xs.size)
}

internal fun sampleFarHorizontalEdgeAvg(src: Bitmap, edgeY: Float): Int {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val y = (edgeY * (h - 1)).toInt().coerceIn(0, h - 1)
    val xs = floatArrayOf(0.20f, 0.50f, 0.80f)
    var r = 0
    var g = 0
    var b = 0
    for (fx in xs) {
        val x = (fx * (w - 1)).toInt().coerceIn(0, w - 1)
        val c = src.getPixel(x, y)
        r += Color.red(c)
        g += Color.green(c)
        b += Color.blue(c)
    }
    return Color.rgb(r / xs.size, g / xs.size, b / xs.size)
}

internal fun sampleDominantAlbumColor(src: Bitmap): Int {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val points = arrayOf(
        Pair((w * 0.50f).toInt().coerceIn(0, w - 1), (h * 0.50f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.25f).toInt().coerceIn(0, w - 1), (h * 0.35f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.75f).toInt().coerceIn(0, w - 1), (h * 0.35f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.25f).toInt().coerceIn(0, w - 1), (h * 0.65f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.75f).toInt().coerceIn(0, w - 1), (h * 0.65f).toInt().coerceIn(0, h - 1))
    )
    var bestColor = src.getPixel(points[0].first, points[0].second)
    var bestChroma = -1
    for ((px, py) in points) {
        val c = src.getPixel(px, py)
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        val chroma = max(r, max(g, b)) - min(r, min(g, b))
        if (chroma > bestChroma) {
            bestChroma = chroma
            bestColor = c
        }
    }
    return bestColor
}

internal fun sampleAverageAlbumColor(src: Bitmap): Int {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val points = arrayOf(
        Pair((w * 0.50f).toInt().coerceIn(0, w - 1), (h * 0.50f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.25f).toInt().coerceIn(0, w - 1), (h * 0.35f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.75f).toInt().coerceIn(0, w - 1), (h * 0.35f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.25f).toInt().coerceIn(0, w - 1), (h * 0.65f).toInt().coerceIn(0, h - 1)),
        Pair((w * 0.75f).toInt().coerceIn(0, w - 1), (h * 0.65f).toInt().coerceIn(0, h - 1))
    )
    var r = 0
    var g = 0
    var b = 0
    for ((px, py) in points) {
        val c = src.getPixel(px, py)
        r += Color.red(c)
        g += Color.green(c)
        b += Color.blue(c)
    }
    return Color.rgb(r / points.size, g / points.size, b / points.size)
}

internal fun sampleHorizontalEdgeTone(src: Bitmap, yNear: Float, yInner: Float): Int {
    val w = src.width.coerceAtLeast(1)
    val h = src.height.coerceAtLeast(1)
    val nearY = (yNear * (h - 1)).toInt().coerceIn(0, h - 1)
    val innerY = (yInner * (h - 1)).toInt().coerceIn(0, h - 1)
    val nearXs = floatArrayOf(0.12f, 0.31f, 0.50f, 0.69f, 0.88f)
    val innerXs = floatArrayOf(0.22f, 0.50f, 0.78f)

    var nr = 0f
    var ng = 0f
    var nb = 0f
    for (fx in nearXs) {
        val x = (fx * (w - 1)).toInt().coerceIn(0, w - 1)
        val c = src.getPixel(x, nearY)
        nr += Color.red(c)
        ng += Color.green(c)
        nb += Color.blue(c)
    }
    nr /= nearXs.size
    ng /= nearXs.size
    nb /= nearXs.size

    var ir = 0f
    var ig = 0f
    var ib = 0f
    for (fx in innerXs) {
        val x = (fx * (w - 1)).toInt().coerceIn(0, w - 1)
        val c = src.getPixel(x, innerY)
        ir += Color.red(c)
        ig += Color.green(c)
        ib += Color.blue(c)
    }
    ir /= innerXs.size
    ig /= innerXs.size
    ib /= innerXs.size

    return Color.rgb(
        (nr * 0.65f + ir * 0.35f).toInt().coerceIn(0, 255),
        (ng * 0.65f + ig * 0.35f).toInt().coerceIn(0, 255),
        (nb * 0.65f + ib * 0.35f).toInt().coerceIn(0, 255)
    )
}

internal fun toAppleMusicMatteTone(color: Int): Int {
    val r0 = Color.red(color) / 255f
    val g0 = Color.green(color) / 255f
    val b0 = Color.blue(color) / 255f
    val luma = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * b0
    val ch = max(r0, max(g0, b0)) - min(r0, min(g0, b0))
    val tCh = ((ch - 0.16f) / (0.55f - 0.16f)).coerceIn(0f, 1f)
    val highChromaMask = tCh * tCh * (3f - 2f * tCh)
    val satScale = 0.92f + (0.74f - 0.92f) * highChromaMask

    val mr = (luma + (r0 - luma) * satScale).coerceIn(0f, 1f)
    val mg = (luma + (g0 - luma) * satScale).coerceIn(0f, 1f)
    val mb = (luma + (b0 - luma) * satScale).coerceIn(0f, 1f)

    val mLuma = 0.2126f * mr + 0.7152f * mg + 0.0722f * mb
    val targetLuma = if (mLuma > 0.22f) {
        val excess = mLuma - 0.22f
        0.22f + 0.24f * (excess / (excess + 0.26f))
    } else {
        mLuma
    }
    val lumaScale = if (mLuma > 0.002f) targetLuma / mLuma else 1f
    return Color.rgb(
        (mr * lumaScale * 255f).toInt().coerceIn(0, 255),
        (mg * lumaScale * 255f).toInt().coerceIn(0, 255),
        (mb * lumaScale * 255f).toInt().coerceIn(0, 255)
    )
}

internal fun createSoftPreviewBlur(src: Bitmap): Bitmap {
    val tinyW = 54
    val tinyH = 54
    val tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
    val pixels = IntArray(tinyW * tinyH)
    tiny.getPixels(pixels, 0, tinyW, 0, 0, tinyW, tinyH)
    val out = IntArray(tinyW * tinyH)

    for (y in 0 until tinyH) {
        for (x in 0 until tinyW) {
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (dy in -1..1) {
                val ny = (y + dy).coerceIn(0, tinyH - 1)
                for (dx in -1..1) {
                    val nx = (x + dx).coerceIn(0, tinyW - 1)
                    val c = pixels[ny * tinyW + nx]
                    r += Color.red(c)
                    g += Color.green(c)
                    b += Color.blue(c)
                    count++
                }
            }
            out[y * tinyW + x] = Color.rgb(r / count, g / count, b / count)
        }
    }

    val blurredTiny = Bitmap.createBitmap(tinyW, tinyH, Bitmap.Config.ARGB_8888)
    blurredTiny.setPixels(out, 0, tinyW, 0, 0, tinyW, tinyH)
    return Bitmap.createScaledBitmap(blurredTiny, 160, 160, true)
}

internal fun createFastPreviewBlur(src: Bitmap): Bitmap {
    val tinyW = 18
    val tinyH = 18
    val tiny = Bitmap.createScaledBitmap(src, tinyW, tinyH, true)
    val pixels = IntArray(tinyW * tinyH)
    tiny.getPixels(pixels, 0, tinyW, 0, 0, tinyW, tinyH)
    val out = IntArray(tinyW * tinyH)

    var cur = pixels
    var dst = out
    repeat(2) {
        for (y in 0 until tinyH) {
            for (x in 0 until tinyW) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, tinyH - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, tinyW - 1)
                        val c = cur[ny * tinyW + nx]
                        r += Color.red(c)
                        g += Color.green(c)
                        b += Color.blue(c)
                        count++
                    }
                }
                dst[y * tinyW + x] = Color.rgb(r / count, g / count, b / count)
            }
        }
        val tmp = cur
        cur = dst
        dst = tmp
    }

    val blurredTiny = Bitmap.createBitmap(tinyW, tinyH, Bitmap.Config.ARGB_8888)
    blurredTiny.setPixels(cur, 0, tinyW, 0, 0, tinyW, tinyH)
    return Bitmap.createScaledBitmap(blurredTiny, 160, 260, true)
}

internal class LivePreviewStageView(
    context: Context,
    frameBorderColor: Int,
    private val fallbackAccentColor: Int
) : View(context) {

    private var lockTopOffsetFrac = 0.20f
    private var homeTopOffsetFrac = 0.20f
    private var lockBlurFrac = 1.00f
    private var homeBlurFrac = 1.00f
    private var lockEdgeSoftnessFrac = 0.35f
    private var homeEdgeSoftnessFrac = 0.35f
    private var bgToneBalanceFrac = 0.50f
    private var progressiveFarBlurEnabled = false
    private var forceSquareCoverEnabled = false
    private var lockExpansionFrac = 0.00f
    private var homeExpansionFrac = 0.00f
    private var dimFrac = 0.00f
    private var clockGradientEnabled = false
    private var bottomGradientEnabled = false
    private var tintedGradientsEnabled = false
    private var filmGrainEnabled = false
    private var isHomePreview = false
    private var isAodPreview = false
    private var aodBrightnessPercent = AodPreferences.DEFAULT_BRIGHTNESS_PERCENT
    private var homeUseAlbumBlur = false
    private var homeBlurStyle = 0
    private var homeBlurFluidFrosted = false
    private var lockStaticFluidBg = false
    private var lockStaticBgStyle = 0
    private var lockStaticFluidFrosted = false
    private var homeCoverFluidBg = false
    private var homeCoverBgStyle = 0
    private var homeCoverFluidFrosted = false
    private var showTrackMetadata = false
    private var metadataScreenTarget = 0
    private var metadataLockVerticalFrac = 0.78f
    private var metadataHomeVerticalFrac = 0.22f
    private var metadataAlignment = 1
    private var metadataTextSizePercent = 100
    private var metadataWidthPercent = 100
    private var metadataFontStyle = 0
    private var metadataAnimation = 0
    private var metadataColorMode = 0
    private var metadataCustomColor = Color.WHITE
    private var metadataTextColorMode = 0
    private var metadataTextColorSpeed = 1
    private var metadataCustomColor1 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
    private var metadataCustomColor2 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
    private var metadataCustomColor3 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
    private var metadataGlowMode = 0
    private var showSyncedLyrics = false
    private var lyricsScreenTarget = 0
    private var lyricsLayoutLines = 2
    private var lyricsSyncMode = 0
    private var lyricsSyllableAnim = 0
    private var lyricsLockVerticalFrac = 0.76f
    private var lyricsHomeVerticalFrac = 0.22f
    private var lyricsHideMetadata = true
    private var lyricsAlignment = 1
    private var lyricsTextSizePercent = 100
    private var lyricsWidthPercent = 100
    private var lyricsFontStyle = 0
    private var lyricsColorMode = 0
    private var lyricsCustomColor = Color.WHITE
    private var lyricsTextColorMode = 0
    private var lyricsTextColorSpeed = 1
    private var lyricsCustomColor1 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
    private var lyricsCustomColor2 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
    private var lyricsCustomColor3 = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
    private var lyricsGlowMode = 0
    private var homeBlurBrightnessFrac = 0.82f
    private var lockscreenOnlyMode = false

    private var sharpCoverBitmap: Bitmap? = null
    private var softBlurredCoverBitmap: Bitmap? = null
    private var blurredCoverBitmap: Bitmap? = null
    private var trueTopEdgeAvgColor: Int? = null
    private var trueBottomEdgeAvgColor: Int? = null
    private var farTopEdgeAvgColor: Int? = null
    private var farBottomEdgeAvgColor: Int? = null
    private var dominantAlbumColor: Int? = null
    private var averageAlbumColor: Int? = null
    private var topMatteTintColor: Int? = null
    private var bottomMatteTintColor: Int? = null
    private var orbPaletteColors: IntArray? = null
    private var vibrantHaloColor: Int? = null
    private var text3Colors: IntArray? = null
    private var customHomeBitmap: Bitmap? = null

    private var altSharpCoverBitmap: Bitmap? = null
    private var altSoftBlurredCoverBitmap: Bitmap? = null
    private var altBlurredCoverBitmap: Bitmap? = null
    private var altTrueTopEdgeAvgColor: Int? = null
    private var altTrueBottomEdgeAvgColor: Int? = null
    private var altFarTopEdgeAvgColor: Int? = null
    private var altFarBottomEdgeAvgColor: Int? = null
    private var altDominantAlbumColor: Int? = null
    private var altAverageAlbumColor: Int? = null
    private var altTopMatteTintColor: Int? = null
    private var altBottomMatteTintColor: Int? = null
    private var altOrbPaletteColors: IntArray? = null
    private var altVibrantHaloColor: Int? = null
    private var altText3Colors: IntArray? = null

    private var previewMetaColorPhase = 0f
    private var previewLyricsColorPhase = 0f
    private var lastPreviewColorTickMs = 0L
    private var textColorAnimator: ValueAnimator? = null

    // Estado da demonstração interativa das 8 transições entre músicas
    private var useAlternateDemoCover = false
    private var isDemoTransitionRunning = false
    private var demoTransitionStyle = 0
    private var demoProgress = 1f
    private var demoAnimator: ValueAnimator? = null
    private var prevDemoBitmap: Bitmap? = null
    private var nextDemoBitmap: Bitmap? = null

    // Buffers reutilizáveis para Fusão Orgânica (estilo 3) e Ondulação Líquida (estilo 7)
    private val organicMaskW = 48
    private val organicMaskH = 96
    private var organicOrderMap: FloatArray? = null
    private val organicPixels = IntArray(organicMaskW * organicMaskH)
    private val organicMaskBitmap: Bitmap by lazy {
        Bitmap.createBitmap(organicMaskW, organicMaskH, Bitmap.Config.ARGB_8888)
    }
    private val organicNoiseField: FloatArray by lazy {
        val field = FloatArray(organicMaskW * organicMaskH)
        for (y in 0 until organicMaskH) {
            val ny = y.toFloat() / organicMaskH.toFloat() - 0.5f
            for (x in 0 until organicMaskW) {
                val nx = (x.toFloat() / organicMaskW.toFloat() - 0.5f) * 0.475f
                val n1 = demoValueNoise(nx * 2.8f + 1.7f, ny * 2.8f + 3.1f)
                val n2 = demoValueNoise(nx * 5.6f + 7.3f, ny * 5.6f + 2.9f)
                field[y * organicMaskW + x] = n1 * 0.65f + n2 * 0.35f
            }
        }
        field
    }
    private val rippleMeshCols = 16
    private val rippleMeshRows = 28
    private val rippleVerts = FloatArray((rippleMeshCols + 1) * (rippleMeshRows + 1) * 2)
    private val demoRedPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val demoBluePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    0f, 0f, 0f, 0f, 0f,
                    0f, 0.25f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val demoMaskBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val stageClipPath = Path()
    private val phoneClipPath = Path()
    private val stageRect = RectF()
    private val phoneRect = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val screenOrbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = frameBorderColor
    }
    private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#E6101014")
    }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val metaTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val metaArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.argb(217, 255, 255, 255)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val metaAlbumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = Color.argb(166, 255, 255, 255)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AAFFFFFF")
    }
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44141418")
    }
    private val glassStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#40FFFFFF")
    }
    private val grainPaint: Paint by lazy {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = java.util.Random(42L)
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            val v = rng.nextInt(256)
            pixels[i] = Color.argb(15, v, v, v)
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    private val frostedGlassPaint: Paint by lazy {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = java.util.Random(1337L)
        val heightGrid = FloatArray(size * size) { rng.nextFloat() }
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            val ny = (y + 1) % size
            for (x in 0 until size) {
                val nx = (x + 1) % size
                val h0 = heightGrid[y * size + x]
                val hx = heightGrid[y * size + nx]
                val hy = heightGrid[ny * size + x]
                val bevel = (h0 - hx) * 0.5f + (h0 - hy) * 0.5f
                val alpha = (abs(bevel) * 72f).toInt().coerceIn(0, 44)
                val tone = if (bevel >= 0f) 255 else 0
                pixels[y * size + x] = Color.argb(alpha, tone, tone, tone)
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    private fun demoHash(ix: Int, iy: Int): Float {
        var n = ix * 374761393 + iy * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return ((n and 0x7FFFFFFF).toFloat()) / 2147483647f
    }

    private fun demoValueNoise(x: Float, y: Float): Float {
        val ix = kotlin.math.floor(x.toDouble()).toInt()
        val iy = kotlin.math.floor(y.toDouble()).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val a = demoHash(ix, iy)
        val b = demoHash(ix + 1, iy)
        val c = demoHash(ix, iy + 1)
        val d = demoHash(ix + 1, iy + 1)
        return lerp(lerp(a, b, ux), lerp(c, d, ux), uy)
    }

    private fun previewColorSpeedMul(speed: Int): Float = when (speed) {
        BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC -> 0f
        0 -> 0.55f
        2 -> 1.85f
        else -> 1.0f
    }

    private fun shouldRunPreviewTextColorAnim(): Boolean {
        if (!isAttachedToWindow || visibility != VISIBLE) return false
        if (isAodPreview) {
            return lyricsTextColorMode != 0 &&
                    lyricsTextColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC
        }
        val metaAnim = shouldDrawPreviewMetadataNow() &&
                metadataTextColorMode != 0 &&
                metadataTextColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC
        val lyrAnim = shouldDrawPreviewLyricsNow() &&
                lyricsTextColorMode != 0 &&
                lyricsTextColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC
        return metaAnim || lyrAnim
    }

    private fun syncPreviewTextColorAnimator() {
        if (shouldRunPreviewTextColorAnim()) {
            if (textColorAnimator?.isRunning != true) {
                lastPreviewColorTickMs = android.os.SystemClock.elapsedRealtime()
                textColorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1000L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        if (!shouldRunPreviewTextColorAnim()) {
                            cancel()
                            return@addUpdateListener
                        }
                        val now = android.os.SystemClock.elapsedRealtime()
                        val dtSec = ((now - lastPreviewColorTickMs) / 1000f).coerceIn(0f, 0.1f)
                        lastPreviewColorTickMs = now
                        if (metadataTextColorMode != 0 && metadataTextColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC) {
                            previewMetaColorPhase = (previewMetaColorPhase + dtSec * previewColorSpeedMul(metadataTextColorSpeed)) % 312.5f
                        }
                        if (lyricsTextColorMode != 0 && lyricsTextColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC) {
                            previewLyricsColorPhase = (previewLyricsColorPhase + dtSec * previewColorSpeedMul(lyricsTextColorSpeed)) % 312.5f
                        }
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            textColorAnimator?.cancel()
            textColorAnimator = null
            lastPreviewColorTickMs = 0L
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPreviewTextColorAnimator()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncPreviewTextColorAnimator()
    }

    override fun onDetachedFromWindow() {
        demoAnimator?.cancel()
        demoAnimator = null
        isDemoTransitionRunning = false
        textColorAnimator?.cancel()
        textColorAnimator = null
        lastPreviewColorTickMs = 0L
        super.onDetachedFromWindow()
    }

    fun setArtwork(
        sharp: Bitmap?,
        softBlurred: Bitmap?,
        heavyBlurred: Bitmap?,
        trueTopAvg: Int?,
        trueBottomAvg: Int?,
        farTopAvg: Int?,
        farBottomAvg: Int?,
        dominantColor: Int?,
        averageColor: Int? = null,
        topMatteTint: Int?,
        bottomMatteTint: Int?,
        orbColors: IntArray? = null,
        vibrantHaloColor: Int? = null,
        text3Colors: IntArray? = null,
        homePhoto: Bitmap?,
        altSharp: Bitmap? = null,
        altSoftBlurred: Bitmap? = null,
        altHeavyBlurred: Bitmap? = null,
        altTrueTopAvg: Int? = null,
        altTrueBottomAvg: Int? = null,
        altFarTopAvg: Int? = null,
        altFarBottomAvg: Int? = null,
        altDominantColor: Int? = null,
        altAverageColor: Int? = null,
        altTopMatteTint: Int? = null,
        altBottomMatteTint: Int? = null,
        altOrbColors: IntArray? = null,
        altVibrantHaloColor: Int? = null,
        altText3Colors: IntArray? = null
    ) {
        sharpCoverBitmap = sharp
        softBlurredCoverBitmap = softBlurred
        blurredCoverBitmap = heavyBlurred
        trueTopEdgeAvgColor = trueTopAvg
        trueBottomEdgeAvgColor = trueBottomAvg
        farTopEdgeAvgColor = farTopAvg
        farBottomEdgeAvgColor = farBottomAvg
        dominantAlbumColor = dominantColor
        averageAlbumColor = averageColor
        topMatteTintColor = topMatteTint
        bottomMatteTintColor = bottomMatteTint
        orbPaletteColors = orbColors
        this.vibrantHaloColor = vibrantHaloColor
        this.text3Colors = text3Colors
        customHomeBitmap = homePhoto
        altSharpCoverBitmap = altSharp
        altSoftBlurredCoverBitmap = altSoftBlurred
        altBlurredCoverBitmap = altHeavyBlurred
        altTrueTopEdgeAvgColor = altTrueTopAvg
        altTrueBottomEdgeAvgColor = altTrueBottomAvg
        altFarTopEdgeAvgColor = altFarTopAvg
        altFarBottomEdgeAvgColor = altFarBottomAvg
        altDominantAlbumColor = altDominantColor
        altAverageAlbumColor = altAverageColor
        altTopMatteTintColor = altTopMatteTint
        altBottomMatteTintColor = altBottomMatteTint
        altOrbPaletteColors = altOrbColors
        this.altVibrantHaloColor = altVibrantHaloColor
        this.altText3Colors = altText3Colors
        invalidate()
    }

    private fun resolveDemoTransitionDurationMs(style: Int, speed: Int): Long {
        return when (style) {
            3, 7 -> when (speed) {
                0 -> 750L
                2 -> 1850L
                else -> 1250L
            }
            4, 5, 6 -> when (speed) {
                0 -> 500L
                2 -> 1300L
                else -> 850L
            }
            else -> when (speed) {
                0 -> 380L
                2 -> 1000L
                else -> 650L
            }
        }
    }

    private fun buildOrganicOrderMap(prevBmp: Bitmap, nextBmp: Bitmap) {
        val prevSmall = Bitmap.createScaledBitmap(prevBmp, organicMaskW, organicMaskH, true)
        val nextSmall = Bitmap.createScaledBitmap(nextBmp, organicMaskW, organicMaskH, true)
        val pPix = IntArray(organicMaskW * organicMaskH)
        val nPix = IntArray(organicMaskW * organicMaskH)
        prevSmall.getPixels(pPix, 0, organicMaskW, 0, 0, organicMaskW, organicMaskH)
        nextSmall.getPixels(nPix, 0, organicMaskW, 0, 0, organicMaskW, organicMaskH)
        prevSmall.recycle()
        nextSmall.recycle()

        val order = organicOrderMap ?: FloatArray(organicMaskW * organicMaskH).also { organicOrderMap = it }
        val noise = organicNoiseField
        for (i in order.indices) {
            val pLuma = colorLuma(pPix[i])
            val nLuma = colorLuma(nPix[i])
            order[i] = (noise[i] * 0.56f + pLuma * 0.32f + (1f - nLuma) * 0.12f).coerceIn(0f, 1f)
        }
    }

    fun playTransitionDemo(style: Int, speed: Int) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val density = resources.displayMetrics.density
        val phoneH = h - 18f * density
        val phoneW = phoneH * 0.475f
        val capW = phoneW.toInt().coerceAtLeast(16)
        val capH = phoneH.toInt().coerceAtLeast(32)
        val localRect = RectF(0f, 0f, capW.toFloat(), capH.toFloat())

        demoAnimator?.cancel()
        demoAnimator = null

        val prevBmp = if (prevDemoBitmap?.width == capW && prevDemoBitmap?.height == capH && prevDemoBitmap?.isRecycled == false) {
            prevDemoBitmap!!
        } else {
            prevDemoBitmap?.recycle()
            Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888).also { prevDemoBitmap = it }
        }
        val nextBmp = if (nextDemoBitmap?.width == capW && nextDemoBitmap?.height == capH && nextDemoBitmap?.isRecycled == false) {
            nextDemoBitmap!!
        } else {
            nextDemoBitmap?.recycle()
            Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888).also { nextDemoBitmap = it }
        }

        // Captura quadro anterior (com metadados atuais)
        val prevCanvas = Canvas(prevBmp)
        prevCanvas.drawColor(Color.BLACK)
        drawPhoneScreenContent(prevCanvas, localRect, density, drawOverlays = false, includeMetadata = true)

        // Alterna entre Capa A e Capa B (ou paleta complementar sintética)
        useAlternateDemoCover = !useAlternateDemoCover

        // Captura quadro de destino (se animação independente estiver ativa, desenha os metadados por cima durante o demo)
        val bakeNextMetadata = (metadataAnimation == 0)
        val nextCanvas = Canvas(nextBmp)
        nextCanvas.drawColor(Color.BLACK)
        drawPhoneScreenContent(nextCanvas, localRect, density, drawOverlays = false, includeMetadata = bakeNextMetadata)

        val safeStyle = style.coerceIn(0, 7)
        if (safeStyle == 3) {
            buildOrganicOrderMap(prevBmp, nextBmp)
        }

        demoTransitionStyle = safeStyle
        demoProgress = 0f
        isDemoTransitionRunning = true

        demoAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = resolveDemoTransitionDurationMs(safeStyle, speed.coerceIn(0, 2))
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                demoProgress = (anim.animatedValue as Float).coerceIn(0f, 1f)
                if (demoProgress >= 0.999f) {
                    demoProgress = 1f
                    isDemoTransitionRunning = false
                }
                invalidate()
            }
            start()
        }
    }

    fun updateParams(
        lockTopOffsetPercent: Int,
        homeTopOffsetPercent: Int,
        lockBlurPercent: Int,
        homeBlurPercent: Int,
        lockEdgeSoftnessPercent: Int = 35,
        homeEdgeSoftnessPercent: Int = 35,
        bgToneBalancePercent: Int,
        progressiveFarBlur: Boolean,
        forceSquareCover: Boolean,
        lockExpansionPercent: Int,
        homeExpansionPercent: Int,
        dimPercent: Int,
        clockGradient: Boolean,
        bottomGradient: Boolean,
        tintedGradients: Boolean,
        filmGrainEnabled: Boolean,
        isHomeMode: Boolean,
        homeUseAlbumBlur: Boolean,
        homeBlurStyle: Int,
        homeBlurFluidFrosted: Boolean,
        lockStaticFluidBg: Boolean,
        lockStaticBgStyle: Int,
        lockStaticFluidFrosted: Boolean,
        homeCoverFluidBg: Boolean = false,
        homeCoverBgStyle: Int = 0,
        homeCoverFluidFrosted: Boolean = false,
        showTrackMetadata: Boolean,
        metadataScreenTarget: Int = 0,
        metadataLockVerticalPercent: Int = 78,
        metadataHomeVerticalPercent: Int = 22,
        metadataAlignment: Int,
        metadataTextSizePercent: Int,
        metadataWidthPercent: Int = 100,
        metadataFontStyle: Int,
        metadataAnimation: Int,
        metadataColorMode: Int,
        metadataCustomColor: Int,
        metadataTextColorMode: Int = 0,
        metadataTextColorSpeed: Int = 1,
        metadataCustomColor1: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1,
        metadataCustomColor2: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2,
        metadataCustomColor3: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3,
        metadataGlowMode: Int = 0,
        showSyncedLyrics: Boolean,
        lyricsScreenTarget: Int,
        lyricsLayoutLines: Int,
        lyricsSyncMode: Int,
        lyricsSyllableAnim: Int = 0,
        lyricsLockVerticalPercent: Int,
        lyricsHomeVerticalPercent: Int,
        lyricsHideMetadata: Boolean,
        lyricsAlignment: Int = 1,
        lyricsTextSizePercent: Int = 100,
        lyricsWidthPercent: Int = 100,
        lyricsFontStyle: Int = 0,
        lyricsColorMode: Int = 0,
        lyricsCustomColor: Int = Color.WHITE,
        lyricsTextColorMode: Int = 0,
        lyricsTextColorSpeed: Int = 1,
        lyricsCustomColor1: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1,
        lyricsCustomColor2: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2,
        lyricsCustomColor3: Int = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3,
        lyricsGlowMode: Int = 0,
        homeBlurBrightnessPercent: Int,
        lockscreenOnlyMode: Boolean,
        isAodMode: Boolean = false,
        aodBrightnessPercent: Int = AodPreferences.DEFAULT_BRIGHTNESS_PERCENT
    ) {
        lockTopOffsetFrac = lockTopOffsetPercent.coerceIn(0, 60) / 100f
        homeTopOffsetFrac = homeTopOffsetPercent.coerceIn(0, 60) / 100f
        lockBlurFrac = lockBlurPercent.coerceIn(20, 100) / 100f
        homeBlurFrac = homeBlurPercent.coerceIn(20, 100) / 100f
        lockEdgeSoftnessFrac = lockEdgeSoftnessPercent.coerceIn(0, 100) / 100f
        homeEdgeSoftnessFrac = homeEdgeSoftnessPercent.coerceIn(0, 100) / 100f
        bgToneBalanceFrac = bgToneBalancePercent.coerceIn(0, 100) / 100f
        progressiveFarBlurEnabled = progressiveFarBlur
        forceSquareCoverEnabled = forceSquareCover
        lockExpansionFrac = lockExpansionPercent.coerceIn(0, 100) / 100f
        homeExpansionFrac = homeExpansionPercent.coerceIn(0, 100) / 100f
        dimFrac = dimPercent.coerceIn(0, 40) / 100f
        clockGradientEnabled = clockGradient
        bottomGradientEnabled = bottomGradient
        tintedGradientsEnabled = tintedGradients
        this.filmGrainEnabled = filmGrainEnabled
        isHomePreview = isHomeMode
        this.homeUseAlbumBlur = homeUseAlbumBlur
        this.homeBlurStyle = homeBlurStyle.coerceIn(0, 4)
        this.homeBlurFluidFrosted = homeBlurFluidFrosted
        this.lockStaticFluidBg = lockStaticFluidBg
        this.lockStaticBgStyle = lockStaticBgStyle.coerceIn(0, 3)
        this.lockStaticFluidFrosted = lockStaticFluidFrosted
        this.homeCoverFluidBg = homeCoverFluidBg
        this.homeCoverBgStyle = homeCoverBgStyle.coerceIn(0, 3)
        this.homeCoverFluidFrosted = homeCoverFluidFrosted
        this.showTrackMetadata = showTrackMetadata
        this.metadataScreenTarget = metadataScreenTarget.coerceIn(0, 2)
        this.metadataLockVerticalFrac = metadataLockVerticalPercent.coerceIn(0, 100) / 100f
        this.metadataHomeVerticalFrac = metadataHomeVerticalPercent.coerceIn(0, 100) / 100f
        this.metadataAlignment = metadataAlignment.coerceIn(0, 2)
        this.metadataTextSizePercent = BlurVideoWallpaperService.normalizeTextSizePercent(metadataTextSizePercent)
        this.metadataWidthPercent = metadataWidthPercent.coerceIn(40, 100)
        this.metadataFontStyle = metadataFontStyle.coerceIn(0, 6)
        this.metadataAnimation = metadataAnimation.coerceIn(0, 2)
        this.metadataColorMode = metadataColorMode.coerceIn(0, 2)
        this.metadataCustomColor = metadataCustomColor
        this.metadataTextColorMode = metadataTextColorMode.coerceIn(0, 3)
        this.metadataTextColorSpeed = metadataTextColorSpeed.coerceIn(0, 3)
        this.metadataCustomColor1 = metadataCustomColor1 or (0xFF shl 24)
        this.metadataCustomColor2 = metadataCustomColor2 or (0xFF shl 24)
        this.metadataCustomColor3 = metadataCustomColor3 or (0xFF shl 24)
        this.metadataGlowMode = metadataGlowMode.coerceIn(0, 3)
        this.showSyncedLyrics = showSyncedLyrics
        this.lyricsScreenTarget = lyricsScreenTarget.coerceIn(0, 2)
        this.lyricsLayoutLines = lyricsLayoutLines.coerceIn(1, 3)
        this.lyricsSyncMode = lyricsSyncMode.coerceIn(0, 1)
        this.lyricsSyllableAnim = lyricsSyllableAnim.coerceIn(0, 1)
        this.lyricsLockVerticalFrac = lyricsLockVerticalPercent.coerceIn(0, 100) / 100f
        this.lyricsHomeVerticalFrac = lyricsHomeVerticalPercent.coerceIn(0, 100) / 100f
        this.lyricsHideMetadata = lyricsHideMetadata
        this.lyricsAlignment = lyricsAlignment.coerceIn(0, 2)
        this.lyricsTextSizePercent = BlurVideoWallpaperService.normalizeTextSizePercent(lyricsTextSizePercent)
        this.lyricsWidthPercent = lyricsWidthPercent.coerceIn(40, 100)
        this.lyricsFontStyle = lyricsFontStyle.coerceIn(0, 6)
        this.lyricsColorMode = lyricsColorMode.coerceIn(0, 2)
        this.lyricsCustomColor = lyricsCustomColor
        this.lyricsTextColorMode = lyricsTextColorMode.coerceIn(0, 3)
        this.lyricsTextColorSpeed = lyricsTextColorSpeed.coerceIn(0, 3)
        this.lyricsCustomColor1 = lyricsCustomColor1 or (0xFF shl 24)
        this.lyricsCustomColor2 = lyricsCustomColor2 or (0xFF shl 24)
        this.lyricsCustomColor3 = lyricsCustomColor3 or (0xFF shl 24)
        this.lyricsGlowMode = lyricsGlowMode.coerceIn(0, 3)
        homeBlurBrightnessFrac = homeBlurBrightnessPercent.coerceIn(40, 100) / 100f
        this.lockscreenOnlyMode = lockscreenOnlyMode
        this.isAodPreview = isAodMode
        this.aodBrightnessPercent = AodPreferences.sanitizeBrightnessPercent(aodBrightnessPercent)
        if (isDemoTransitionRunning) {
            demoAnimator?.cancel()
            isDemoTransitionRunning = false
            demoProgress = 1f
        }
        syncPreviewTextColorAnimator()
        invalidate()
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun colorLuma(c: Int): Float {
        return 0.2126f * (Color.red(c) / 255f) +
                0.7152f * (Color.green(c) / 255f) +
                0.0722f * (Color.blue(c) / 255f)
    }

    private fun getEffectiveBlurCurve(rawBlurFrac: Float): Float {
        val t = ((rawBlurFrac - 0.20f) / 0.80f).coerceIn(0f, 1f)
        return t * t
    }

    private fun mixRgb(c1: Int, c2: Int, t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val inv = 1f - clamped
        val r = (Color.red(c1) * inv + Color.red(c2) * clamped).toInt().coerceIn(0, 255)
        val g = (Color.green(c1) * inv + Color.green(c2) * clamped).toInt().coerceIn(0, 255)
        val b = (Color.blue(c1) * inv + Color.blue(c2) * clamped).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun applyLinearSatBoost(color: Int, boost: Float): Int {
        if (boost <= 0.001f) return color
        val r0 = Color.red(color) / 255f
        val g0 = Color.green(color) / 255f
        val b0 = Color.blue(color) / 255f
        val luma = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * b0
        val r = (luma + (r0 - luma) * (1f + boost)).coerceIn(0f, 1f)
        val g = (luma + (g0 - luma) * (1f + boost)).coerceIn(0f, 1f)
        val b = (luma + (b0 - luma) * (1f + boost)).coerceIn(0f, 1f)
        return Color.rgb((r * 255f).toInt(), (g * 255f).toInt(), (b * 255f).toInt())
    }

    private fun toMatteTintColor(trueEdgeColor: Int, farEdgeColor: Int, dominantColor: Int?, alpha: Int): Int {
        val trueEdgeLuma = colorLuma(trueEdgeColor)
        val brightEdgeWeight = smoothstep(0.04f, 0.20f, trueEdgeLuma)
        val edgeRef = mixRgb(trueEdgeColor, farEdgeColor, brightEdgeWeight)
        val domMix = lerp(0.08f, 0.35f, brightEdgeWeight)
        val baseColor = if (dominantColor != null) mixRgb(edgeRef, dominantColor, domMix) else edgeRef

        val satBoost = lerp(0.14f, 0.32f, brightEdgeWeight)
        val boosted = applyLinearSatBoost(baseColor, satBoost)
        val r = Color.red(boosted) / 255f
        val g = Color.green(boosted) / 255f
        val b = Color.blue(boosted) / 255f
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val darkCap = max(trueEdgeLuma * 1.15f, 0.045f)
        val targetLuma = min(luma, lerp(darkCap, 0.34f, brightEdgeWeight))
        val scale = if (luma > 0.001f) (targetLuma / luma) * lerp(0.75f, 0.84f, brightEdgeWeight) else 0f
        return Color.argb(
            alpha.coerceIn(0, 255),
            (r * scale * 255f).toInt().coerceIn(0, 255),
            (g * scale * 255f).toInt().coerceIn(0, 255),
            (b * scale * 255f).toInt().coerceIn(0, 255)
        )
    }

    private fun drawBitmapCenterCrop(canvas: Canvas, bmp: Bitmap, target: RectF, paint: Paint) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val tw = target.width()
        val th = target.height()
        if (bw <= 0f || bh <= 0f || tw <= 0f || th <= 0f) return

        val bmpAspect = bw / bh
        val targetAspect = tw / th
        if (bmpAspect > targetAspect) {
            val cropW = (bh * targetAspect).toInt().coerceIn(1, bmp.width)
            val left = (bmp.width - cropW) / 2
            srcRect.set(left, 0, left + cropW, bmp.height)
        } else {
            val cropH = (bw / targetAspect).toInt().coerceIn(1, bmp.height)
            val top = (bmp.height - cropH) / 2
            srcRect.set(0, top, bmp.width, top + cropH)
        }
        canvas.drawBitmap(bmp, srcRect, target, paint)
    }

    private fun drawReactiveBlurBackground(
        canvas: Canvas,
        target: RectF,
        rawBlurFrac: Float,
        soft: Bitmap?,
        heavy: Bitmap?
    ) {
        if (heavy == null || heavy.isRecycled) return
        val heavyWeight = getEffectiveBlurCurve(rawBlurFrac)

        bitmapPaint.colorFilter = null

        if (soft != null && !soft.isRecycled && heavyWeight < 0.999f) {
            bitmapPaint.alpha = 255
            drawBitmapCenterCrop(canvas, soft, target, bitmapPaint)
            val heavyAlpha = (heavyWeight * 255f).toInt().coerceIn(0, 255)
            if (heavyAlpha > 0 && !heavy.isRecycled) {
                bitmapPaint.alpha = heavyAlpha
                drawBitmapCenterCrop(canvas, heavy, target, bitmapPaint)
            }
        } else if (!heavy.isRecycled) {
            bitmapPaint.alpha = 255
            drawBitmapCenterCrop(canvas, heavy, target, bitmapPaint)
        }

        bitmapPaint.alpha = 255
    }

    private fun applyBgToneBalanceToRgb(rgb: Int, avgCoverColor: Int): Int {
        return when {
            bgToneBalanceFrac < 0.499f -> {
                val darkFactor = ((0.5f - bgToneBalanceFrac) * 2f).coerceIn(0f, 1f)
                val mul = lerp(1f, 0.28f, darkFactor)
                Color.rgb(
                    (Color.red(rgb) * mul).toInt().coerceIn(0, 255),
                    (Color.green(rgb) * mul).toInt().coerceIn(0, 255),
                    (Color.blue(rgb) * mul).toInt().coerceIn(0, 255)
                )
            }
            bgToneBalanceFrac > 0.501f -> {
                val tintFactor = ((bgToneBalanceFrac - 0.5f) * 2f).coerceIn(0f, 1f)
                mixRgb(rgb, avgCoverColor, tintFactor * 0.87f)
            }
            else -> rgb
        }
    }

    private fun drawBgToneBalanceOverlay(canvas: Canvas, target: RectF, avgCoverColor: Int) {
        fillPaint.shader = null
        if (bgToneBalanceFrac < 0.499f) {
            val darkFactor = ((0.5f - bgToneBalanceFrac) * 2f).coerceIn(0f, 1f)
            val blackAlpha = ((1f - 0.28f) * darkFactor * 255f).toInt().coerceIn(0, 255)
            if (blackAlpha > 0) {
                fillPaint.color = Color.argb(blackAlpha, 0, 0, 0)
                canvas.drawRect(target, fillPaint)
            }
        } else if (bgToneBalanceFrac > 0.501f) {
            val tintFactor = ((bgToneBalanceFrac - 0.5f) * 2f).coerceIn(0f, 1f)
            val tintAlpha = (tintFactor * 0.87f * 255f).toInt().coerceIn(0, 255)
            if (tintAlpha > 0) {
                fillPaint.color = Color.argb(
                    tintAlpha,
                    Color.red(avgCoverColor),
                    Color.green(avgCoverColor),
                    Color.blue(avgCoverColor)
                )
                canvas.drawRect(target, fillPaint)
            }
        }
    }

    private fun drawPulsingOrbsPreview(canvas: Canvas, rect: RectF, paletteColors: IntArray) {
        val px = rect.left
        val py = rect.top
        val pw = rect.width()
        val ph = rect.height()
        val layerId = canvas.saveLayer(rect, null)
        fillPaint.shader = null
        fillPaint.color = Color.parseColor("#050506")
        canvas.drawRect(rect, fillPaint)

        val coords = arrayOf(
            floatArrayOf(0.24f, 0.22f, 0.56f, 218f),
            floatArrayOf(0.78f, 0.26f, 0.54f, 206f),
            floatArrayOf(0.26f, 0.78f, 0.58f, 212f),
            floatArrayOf(0.76f, 0.74f, 0.52f, 202f)
        )
        for (i in 0 until 4) {
            val rgb = paletteColors[i % paletteColors.size]
            val cx = px + pw * coords[i][0]
            val cy = py + ph * coords[i][1]
            val r = (max(pw, ph) * coords[i][2]).coerceAtLeast(1f)
            val peakAlpha = coords[i][3].toInt()
            val cCenter = Color.argb(peakAlpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            val cMid = Color.argb((peakAlpha * 0.50f).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
            screenOrbPaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, screenOrbPaint)
            screenOrbPaint.shader = null
        }

        // Vinheta central sutil (0.16)
        val vR = (max(pw, ph) * 0.55f).coerceAtLeast(1f)
        fillPaint.shader = RadialGradient(
            px + pw * 0.5f, py + ph * 0.5f, vR,
            intArrayOf(Color.argb(41, 0, 0, 0), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, fillPaint)
        fillPaint.shader = null
        canvas.restoreToCount(layerId)
    }



    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val stageRadius = 16f * density
        stageRect.set(0f, 0f, w, h)

        // 1. Fundo ambiente desfocado atrás do celular
        canvas.save()
        stageClipPath.reset()
        stageClipPath.addRoundRect(stageRect, stageRadius, stageRadius, Path.Direction.CW)
        canvas.clipPath(stageClipPath)

        val useAltStage = useAlternateDemoCover
        val stageBlur = if (useAltStage) altBlurredCoverBitmap else blurredCoverBitmap
        if (isAodPreview) {
            fillPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.parseColor("#0A0B10"),
                    Color.parseColor("#131520"),
                    Color.parseColor("#08090D")
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(stageRect, fillPaint)
            fillPaint.shader = null
        } else if (stageBlur != null && !stageBlur.isRecycled) {
            bitmapPaint.colorFilter = null
            bitmapPaint.alpha = 255
            drawBitmapCenterCrop(canvas, stageBlur, stageRect, bitmapPaint)

            fillPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    Color.parseColor("#38000000"),
                    Color.parseColor("#14000000"),
                    Color.parseColor("#44000000")
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(stageRect, fillPaint)
            fillPaint.shader = null
        } else {
            val stageColors = if (useAltStage) {
                intArrayOf(
                    Color.parseColor("#6B2D5C"),
                    Color.parseColor("#D95D39"),
                    Color.parseColor("#1E3A4C")
                )
            } else {
                intArrayOf(
                    Color.parseColor("#354A75"),
                    fallbackAccentColor,
                    Color.parseColor("#2B2640")
                )
            }
            fillPaint.shader = LinearGradient(
                0f, 0f, w, h,
                stageColors,
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(stageRect, fillPaint)
            fillPaint.shader = null
        }

        // 2. Frame central do smartphone
        val phoneH = h - 18f * density
        val phoneW = phoneH * 0.475f
        val phoneL = (w - phoneW) * 0.5f
        val phoneT = (h - phoneH) * 0.5f
        phoneRect.set(phoneL, phoneT, phoneL + phoneW, phoneT + phoneH)
        val phoneRadius = 14f * density

        // Sombra suave atrás do frame do celular
        fillPaint.color = Color.parseColor("#66000000")
        canvas.drawRoundRect(
            RectF(phoneL - 2f * density, phoneT + 3f * density, phoneL + phoneW + 2f * density, phoneT + phoneH + 4f * density),
            phoneRadius + 2f * density,
            phoneRadius + 2f * density,
            fillPaint
        )

        canvas.save()
        phoneClipPath.reset()
        phoneClipPath.addRoundRect(phoneRect, phoneRadius, phoneRadius, Path.Direction.CW)
        canvas.clipPath(phoneClipPath)

        val prevBmp = prevDemoBitmap
        val nextBmp = nextDemoBitmap
        if (!isAodPreview &&
            isDemoTransitionRunning &&
            demoProgress < 0.999f &&
            prevBmp != null && !prevBmp.isRecycled &&
            nextBmp != null && !nextBmp.isRecycled
        ) {
            drawTransitionDemo(canvas, phoneRect, prevBmp, nextBmp, demoTransitionStyle, demoProgress)
            if (shouldDrawPreviewMetadataNow() && metadataAnimation != 0) {
                val ft = demoProgress.coerceIn(0f, 1f)
                val (animAlpha, animOffsetFrac) = when (metadataAnimation) {
                    1 -> {
                        val inv = 1f - ft
                        val easeOut = 1f - inv * inv * inv
                        val aLin = ((ft - 0.12f) / 0.72f).coerceIn(0f, 1f)
                        Pair(aLin * aLin * (3f - 2f * aLin), (1f - easeOut) * 0.042f)
                    }
                    else -> {
                        val aLin = ((ft - 0.18f) / 0.80f).coerceIn(0f, 1f)
                        Pair(aLin * aLin * (3f - 2f * aLin), 0f)
                    }
                }
                drawPreviewTrackMetadata(canvas, phoneRect, density, useAlternateDemoCover, animAlpha, animOffsetFrac)
            }
            if (isHomePreview) {
                drawSimulatedHomeIcons(canvas, phoneRect, density)
            } else {
                drawSimulatedMiniPlayer(canvas, phoneRect, density)
            }
            drawPhoneChrome(canvas, phoneRect, density, showClock = !isHomePreview)
        } else {
            drawPhoneScreenContent(canvas, phoneRect, density, drawOverlays = true)
        }

        canvas.restore()

        // Moldura preta + borda metálica sutil
        bezelPaint.strokeWidth = 2.6f * density
        canvas.drawRoundRect(phoneRect, phoneRadius, phoneRadius, bezelPaint)
        framePaint.strokeWidth = 1f * density
        canvas.drawRoundRect(phoneRect, phoneRadius, phoneRadius, framePaint)

        canvas.restore()
    }

    private fun computeDemoCoverCenter(rect: RectF): Pair<Float, Float> {
        val pw = rect.width()
        val ph = rect.height()
        if (isHomePreview && (homeUseAlbumBlur || lockscreenOnlyMode)) {
            return Pair(rect.left + pw * 0.5f, rect.top + ph * 0.5f)
        }
        val activeTopOffsetFrac = if (isHomePreview) homeTopOffsetFrac else lockTopOffsetFrac
        val activeExpansionFrac = if (isHomePreview) homeExpansionFrac else lockExpansionFrac
        val baseBoxAspect = if (forceSquareCoverEnabled) 1f else (3f / 4f)
        val minHeightRatio = if (forceSquareCoverEnabled) 0.38f else 0.45f
        val baseHeightRatio = ((pw / baseBoxAspect) / ph).coerceIn(minHeightRatio, 0.68f)
        val targetHeightRatio = lerp(baseHeightRatio, 0.95f, activeExpansionFrac)
        val topOffset = lerp(activeTopOffsetFrac, 0.025f, activeExpansionFrac)
        return Pair(rect.left + pw * 0.5f, rect.top + (topOffset + targetHeightRatio * 0.5f) * ph)
    }

    private fun drawFastBlurredBitmap(canvas: Canvas, src: Bitmap, target: RectF, blurFactor: Float, alpha: Int) {
        bitmapPaint.colorFilter = null
        bitmapPaint.alpha = alpha.coerceIn(0, 255)
        val scale = lerp(1f, 0.13f, blurFactor.coerceIn(0f, 1f))
        if (scale >= 0.92f) {
            canvas.drawBitmap(src, null, target, bitmapPaint)
            return
        }
        val bw = (src.width * scale).toInt().coerceAtLeast(8)
        val bh = (src.height * scale).toInt().coerceAtLeast(14)
        val small = Bitmap.createScaledBitmap(src, bw, bh, true)
        canvas.drawBitmap(small, null, target, bitmapPaint)
        small.recycle()
    }

    private fun drawTransitionDemo(
        canvas: Canvas,
        rect: RectF,
        prevBmp: Bitmap,
        nextBmp: Bitmap,
        style: Int,
        t: Float
    ) {
        val tc = t.coerceIn(0f, 1f)
        val e = smoothstep(0f, 1f, tc)
        val peak = sin(tc * PI).toFloat()
        val px = rect.left
        val py = rect.top
        val pw = rect.width()
        val ph = rect.height()
        val (coverCx, coverCy) = computeDemoCoverCenter(rect)

        when (style) {
            1 -> {
                // 1 — Blur Dissolve: blur rápido via downscale/upscale proporcional a sin(t * PI) + crossfade
                drawFastBlurredBitmap(canvas, prevBmp, rect, peak, 255)
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = (e * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                bitmapPaint.alpha = 255
            }
            2 -> {
                // 2 — Scale / Slide Suave: escala 1.0 -> 1.04 + deslocamento vertical suave em prevDemoBitmap
                canvas.save()
                val prevScale = 1f + 0.04f * e
                canvas.scale(prevScale, prevScale, px + pw * 0.5f, py + ph * 0.5f)
                canvas.translate(0f, -ph * 0.022f * e)
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(prevBmp, null, rect, bitmapPaint)
                canvas.restore()

                bitmapPaint.alpha = (e * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                bitmapPaint.alpha = 255
            }
            3 -> {
                // 3 — Fusão Orgânica (Apple Music): máscara orgânica ponderada por luminância + leve deslocamento líquido
                canvas.save()
                val liqScale = 1f + 0.025f * peak
                canvas.scale(liqScale, liqScale, px + pw * 0.5f, py + ph * 0.5f)
                canvas.translate(pw * 0.022f * peak, -ph * 0.014f * peak)
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(prevBmp, null, rect, bitmapPaint)
                canvas.restore()

                val order = organicOrderMap
                if (order != null) {
                    val edgeSoft = 0.28f
                    val sweep = tc * (1f + 2f * edgeSoft) - edgeSoft
                    for (i in order.indices) {
                        val m = smoothstep(order[i] - edgeSoft, order[i] + edgeSoft, sweep)
                        val a = (m * 255f).toInt().coerceIn(0, 255)
                        organicPixels[i] = (a shl 24)
                    }
                    organicMaskBitmap.setPixels(organicPixels, 0, organicMaskW, 0, 0, organicMaskW, organicMaskH)

                    val layerId = canvas.saveLayer(rect, null)
                    bitmapPaint.alpha = 255
                    canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                    canvas.drawBitmap(organicMaskBitmap, null, rect, demoMaskBitmapPaint)
                    canvas.restoreToCount(layerId)
                } else {
                    bitmapPaint.alpha = (e * 255f).toInt().coerceIn(0, 255)
                    canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                    bitmapPaint.alpha = 255
                }
            }
            4 -> {
                // 4 — Expansão Radial (Iris Bloom): círculo a partir do centro da capa + borda difusa + anel luminoso
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(prevBmp, null, rect, bitmapPaint)

                val maxR = hypot(pw, ph) * 1.05f
                val feather = maxR * 0.18f
                val radius = lerp(-feather, maxR + feather, e)
                val outerR = (radius + feather).coerceAtLeast(1f)

                if (radius + feather > 0.5f) {
                    val innerStop = ((radius - feather) / outerR).coerceIn(0f, 0.99f)
                    val layerId = canvas.saveLayer(rect, null)
                    canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                    maskPaint.shader = RadialGradient(
                        coverCx, coverCy, outerR,
                        intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                        floatArrayOf(0f, innerStop, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, maskPaint)
                    maskPaint.shader = null
                    canvas.restoreToCount(layerId)
                }

                if (radius > 1f && peak > 0.01f) {
                    val ringOuter = (radius + feather * 0.65f).coerceAtLeast(2f)
                    val ringInner = ((radius - feather * 0.65f) / ringOuter).coerceIn(0f, 0.96f)
                    val ringMid = (radius / ringOuter).coerceIn(ringInner, 0.99f)
                    val glowAlpha = (peak * 64f).toInt().coerceIn(0, 90)
                    fillPaint.shader = RadialGradient(
                        coverCx, coverCy, ringOuter,
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.argb(glowAlpha, 255, 250, 245),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(ringInner, ringMid, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, fillPaint)
                    fillPaint.shader = null
                }
            }
            5 -> {
                // 5 — Varredura de Prisma (Light Sweep): corte diagonal com feixe luminoso + aberração cromática R/G/B
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(prevBmp, null, rect, bitmapPaint)

                if (peak > 0.02f) {
                    val shiftPx = pw * 0.032f * peak
                    val chromaAlpha = (peak * 95f).toInt().coerceIn(0, 110)
                    demoRedPaint.alpha = chromaAlpha
                    canvas.save()
                    canvas.translate(shiftPx, shiftPx * 0.5f)
                    canvas.drawBitmap(prevBmp, null, rect, demoRedPaint)
                    canvas.restore()

                    demoBluePaint.alpha = chromaAlpha
                    canvas.save()
                    canvas.translate(-shiftPx, -shiftPx * 0.5f)
                    canvas.drawBitmap(prevBmp, null, rect, demoBluePaint)
                    canvas.restore()
                }

                val sweepPos = lerp(-0.22f, 1.22f, e)
                val feather = 0.18f
                val s0 = (sweepPos - feather).coerceIn(0f, 1f)
                val s1 = (sweepPos + feather).coerceIn(s0 + 0.001f, 1.001f)
                val gx1 = px + pw * 0.65f
                val gy1 = py + ph * 0.35f
                // Projetado sobre a diagonal completa (px,py) -> (px+pw, py+ph) com ponderação 0.65 / 0.35
                val endX = px + pw
                val endY = py + ph * (0.35f / 0.65f)

                val layerId = canvas.saveLayer(rect, null)
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                maskPaint.shader = LinearGradient(
                    px, py, endX, endY,
                    intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                    floatArrayOf(0f, s0, min(s1, 1f)),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, maskPaint)
                maskPaint.shader = null
                canvas.restoreToCount(layerId)

                if (peak > 0.01f) {
                    val beamCenter = sweepPos.coerceIn(0f, 1f)
                    val b0 = (beamCenter - 0.14f).coerceIn(0f, 1f)
                    val b1 = (beamCenter + 0.14f).coerceIn(b0 + 0.002f, 1f)
                    val beamAlpha = (peak * 115f).toInt().coerceIn(0, 140)
                    fillPaint.shader = LinearGradient(
                        px, py, endX, endY,
                        intArrayOf(
                            Color.TRANSPARENT,
                            Color.argb(beamAlpha, 255, 248, 238),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(b0, beamCenter.coerceIn(b0, b1), b1),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, fillPaint)
                    fillPaint.shader = null
                }
                // Mantém referência limpa de direção auxiliar sem aviso de variável não usada
                if (gx1 < -9999f && gy1 < -9999f) Unit
            }
            6 -> {
                // 6 — Rack Focus: prevDemoBitmap avança (1.0 -> 1.055) desfocando enquanto nextDemoBitmap recua (1.05 -> 1.0) entrando em foco
                canvas.save()
                val prevScale = 1f + 0.055f * e
                canvas.scale(prevScale, prevScale, px + pw * 0.5f, py + ph * 0.5f)
                drawFastBlurredBitmap(canvas, prevBmp, rect, e, 255)
                canvas.restore()

                canvas.save()
                val nextScale = lerp(1.05f, 1.0f, e)
                canvas.scale(nextScale, nextScale, px + pw * 0.5f, py + ph * 0.5f)
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = (e * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                canvas.restore()
                bitmapPaint.alpha = 255
            }
            7 -> {
                // 7 — Ondulação Líquida (Ripple): drawBitmapMesh 16x28 com senoide radial amortecida a partir do centro da capa
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)

                val aspect = pw / max(ph, 1f)
                val cxNorm = ((coverCx - px) / max(pw, 1f)).coerceIn(0f, 1f)
                val cyNorm = ((coverCy - py) / max(ph, 1f)).coerceIn(0f, 1f)
                var vIdx = 0
                for (row in 0..rippleMeshRows) {
                    val fy = row.toFloat() / rippleMeshRows.toFloat()
                    val edgeY = if (row == 0 || row == rippleMeshRows) 0f else 1f
                    for (col in 0..rippleMeshCols) {
                        val fx = col.toFloat() / rippleMeshCols.toFloat()
                        val edgeX = if (col == 0 || col == rippleMeshCols) 0f else 1f
                        val dxIso = (fx - cxNorm) * aspect
                        val dyIso = (fy - cyNorm)
                        val dist = hypot(dxIso, dyIso)
                        var ox = 0f
                        var oy = 0f
                        if (dist > 0.0001f) {
                            val wave = (sin(dist * 26.0 - tc * 14.0) * peak * exp(-dist * 2.4) * 0.032).toFloat()
                            ox = (dxIso / dist) * (wave / max(aspect, 0.01f)) * pw * edgeX
                            oy = (dyIso / dist) * wave * ph * edgeY
                        }
                        rippleVerts[vIdx++] = px + fx * pw + ox
                        rippleVerts[vIdx++] = py + fy * ph + oy
                    }
                }

                val prevAlpha = ((1f - e) * 255f).toInt().coerceIn(0, 255)
                bitmapPaint.alpha = prevAlpha
                canvas.drawBitmapMesh(
                    prevBmp,
                    rippleMeshCols,
                    rippleMeshRows,
                    rippleVerts,
                    0,
                    null,
                    0,
                    bitmapPaint
                )
                bitmapPaint.alpha = 255
            }
            else -> {
                // 0 — Fade Clássico: crossfade smoothstep
                bitmapPaint.colorFilter = null
                bitmapPaint.alpha = 255
                canvas.drawBitmap(prevBmp, null, rect, bitmapPaint)
                bitmapPaint.alpha = (e * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(nextBmp, null, rect, bitmapPaint)
                bitmapPaint.alpha = 255
            }
        }
    }

    private fun drawPhoneScreenContent(
        canvas: Canvas,
        rect: RectF,
        density: Float,
        drawOverlays: Boolean = true,
        includeMetadata: Boolean = true
    ) {
        val pw = rect.width()
        val ph = rect.height()
        val px = rect.left
        val py = rect.top

        val useAlt = useAlternateDemoCover
        if (isAodPreview) {
            drawAodPreviewContent(canvas, rect, density, useAlt)
            return
        }
        val realSharp = if (useAlt) altSharpCoverBitmap else sharpCoverBitmap
        val realSoftBlur = if (useAlt) altSoftBlurredCoverBitmap else softBlurredCoverBitmap
        val realBlur = if (useAlt) altBlurredCoverBitmap else blurredCoverBitmap

        val activeBlurFrac = if (isHomePreview) homeBlurFrac else lockBlurFrac
        val blurSoftness = getEffectiveBlurCurve(activeBlurFrac)
        val fallbackTopColor = if (useAlt) {
            Color.rgb(
                (126 + blurSoftness * 18).toInt(),
                (58 + blurSoftness * 14).toInt(),
                (86 + blurSoftness * 14).toInt()
            )
        } else {
            Color.rgb(
                (52 + blurSoftness * 18).toInt(),
                (76 + blurSoftness * 16).toInt(),
                (118 + blurSoftness * 14).toInt()
            )
        }
        val fallbackBotColor = if (useAlt) {
            Color.rgb(
                (32 + blurSoftness * 12).toInt(),
                (78 + blurSoftness * 14).toInt(),
                (88 + blurSoftness * 14).toInt()
            )
        } else {
            Color.rgb(
                (38 + blurSoftness * 12).toInt(),
                (44 + blurSoftness * 14).toInt(),
                (72 + blurSoftness * 14).toInt()
            )
        }
        val activeTrueTopEdge = (if (useAlt) altTrueTopEdgeAvgColor else trueTopEdgeAvgColor) ?: fallbackTopColor
        val activeTrueBotEdge = (if (useAlt) altTrueBottomEdgeAvgColor else trueBottomEdgeAvgColor) ?: fallbackBotColor
        val activeFarTopEdge = (if (useAlt) altFarTopEdgeAvgColor else farTopEdgeAvgColor) ?: activeTrueTopEdge
        val activeFarBotEdge = (if (useAlt) altFarBottomEdgeAvgColor else farBottomEdgeAvgColor) ?: activeTrueBotEdge
        val activeDominantColor = if (useAlt) altDominantAlbumColor else dominantAlbumColor
        val activeAverageColor = (if (useAlt) altAverageAlbumColor else averageAlbumColor)
            ?: activeDominantColor
            ?: if (useAlt) Color.rgb(198, 102, 128) else Color.rgb(138, 114, 212)
        val fallbackOrbPalette = if (useAlt) {
            intArrayOf(
                Color.parseColor("#FF7A59"),
                Color.parseColor("#E83E8C"),
                Color.parseColor("#2EC4B6"),
                Color.parseColor("#FFB703")
            )
        } else {
            intArrayOf(
                Color.parseColor("#5C7AEA"),
                Color.parseColor("#A66CFF"),
                Color.parseColor("#F2789F"),
                Color.parseColor("#40C4B2")
            )
        }
        val activeOrbPalette = (if (useAlt) altOrbPaletteColors else orbPaletteColors) ?: fallbackOrbPalette

        // Caso 1: Prévia da Tela Inicial com Difusão (0 = Clássico | 1 = Fluido | 2 = Giro Suave | 3 = Aurora | 4 = Orbes)
        if (isHomePreview && homeUseAlbumBlur) {
            if (homeBlurStyle == 4) {
                drawPulsingOrbsPreview(canvas, rect, activeOrbPalette)
            } else {
                if (realBlur != null && !realBlur.isRecycled) {
                    drawReactiveBlurBackground(canvas, rect, homeBlurFrac, realSoftBlur, realBlur)
                } else {
                    fillPaint.shader = LinearGradient(
                        px, py, px + pw, py + ph,
                        intArrayOf(fallbackTopColor, fallbackBotColor),
                        null, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, fillPaint)
                    fillPaint.shader = null
                }
                if (homeBlurStyle != 0) {
                    val blob1Rgb = applyLinearSatBoost(activeDominantColor ?: activeFarTopEdge, 0.42f)
                    val blob2Rgb = applyLinearSatBoost(activeFarBotEdge, 0.36f)
                    val blob3Rgb = applyLinearSatBoost(mixRgb(activeTrueTopEdge, activeFarBotEdge, 0.45f), 0.38f)

                    fun drawFluidBlob(cxFrac: Float, cyFrac: Float, radiusFrac: Float, rgb: Int, peakAlpha: Int) {
                        val cx = px + pw * cxFrac
                        val cy = py + ph * cyFrac
                        val r = (max(pw, ph) * radiusFrac).coerceAtLeast(1f)
                        val cCenter = Color.argb(peakAlpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                        val cMid = Color.argb((peakAlpha * 0.48f).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                        fillPaint.shader = RadialGradient(
                            cx, cy, r,
                            intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                            floatArrayOf(0f, 0.52f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        canvas.drawRect(rect, fillPaint)
                        fillPaint.shader = null
                    }

                    when (homeBlurStyle) {
                        2 -> {
                            // 2 — Giro Suave (Diffuse Spin)
                            canvas.save()
                            canvas.rotate(24f, px + pw * 0.5f, py + ph * 0.5f)
                            drawFluidBlob(0.32f, 0.20f, 0.68f, blob1Rgb, 215)
                            drawFluidBlob(0.68f, 0.80f, 0.68f, blob2Rgb, 205)
                            canvas.restore()
                            drawFluidBlob(0.50f, 0.50f, 0.52f, blob3Rgb, 115)
                        }
                        3 -> {
                            // 3 — Aurora Radial (anéis concêntricos a partir do centro da tela)
                            val aCx = px + pw * 0.5f
                            val aCy = py + ph * 0.5f
                            val maxR = hypot(pw, ph) * 0.85f
                            val ring1 = Color.argb(195, Color.red(blob1Rgb), Color.green(blob1Rgb), Color.blue(blob1Rgb))
                            val ring2 = Color.argb(175, Color.red(blob3Rgb), Color.green(blob3Rgb), Color.blue(blob3Rgb))
                            val ring3 = Color.argb(190, Color.red(blob2Rgb), Color.green(blob2Rgb), Color.blue(blob2Rgb))
                            fillPaint.shader = RadialGradient(
                                aCx, aCy, maxR.coerceAtLeast(1f),
                                intArrayOf(ring1, ring2, ring3, ring1, Color.TRANSPARENT),
                                floatArrayOf(0.18f, 0.42f, 0.66f, 0.86f, 1f),
                                Shader.TileMode.CLAMP
                            )
                            canvas.drawRect(rect, fillPaint)
                            fillPaint.shader = null
                        }
                        else -> {
                            // 1 — Fluido
                            drawFluidBlob(0.22f, 0.24f, 0.62f, blob1Rgb, 210)
                            drawFluidBlob(0.84f, 0.52f, 0.58f, blob2Rgb, 200)
                            drawFluidBlob(0.30f, 0.82f, 0.56f, blob3Rgb, 195)
                            drawFluidBlob(0.76f, 0.16f, 0.42f, blob3Rgb, 130)
                        }
                    }
                }
            }
            drawBgToneBalanceOverlay(canvas, rect, activeAverageColor)
            val darkOverlay = ((1f - homeBlurBrightnessFrac) * 255f).toInt().coerceIn(0, 210)
            if (darkOverlay > 0) {
                fillPaint.color = Color.argb(darkOverlay, 0, 0, 0)
                canvas.drawRect(rect, fillPaint)
            }
            if (homeBlurFluidFrosted) {
                // Textura pura de vidro fosco acetinado (sem película branca) para todos os estilos
                canvas.drawRect(rect, frostedGlassPaint)
            } else if (filmGrainEnabled) {
                canvas.drawRect(rect, grainPaint)
            }
            if (includeMetadata && shouldDrawPreviewMetadataNow()) {
                drawPreviewTrackMetadata(canvas, rect, density, useAlt)
            }
            if (shouldDrawPreviewLyricsNow()) {
                drawPreviewSyncedLyrics(canvas, rect, density, useAlt)
            }
            if (drawOverlays) {
                drawSimulatedHomeIcons(canvas, rect, density)
                drawPhoneChrome(canvas, rect, density, showClock = false)
            }
            return
        }

        // Caso 2: Prévia da Tela Inicial com Foto Fixa ("Apenas Tela de Bloqueio")
        if (isHomePreview && lockscreenOnlyMode) {
            val homeBmp = customHomeBitmap
            if (homeBmp != null && !homeBmp.isRecycled) {
                bitmapPaint.alpha = 255
                bitmapPaint.colorFilter = null
                drawBitmapCenterCrop(canvas, homeBmp, rect, bitmapPaint)
            } else {
                fillPaint.shader = LinearGradient(
                    px, py, px, py + ph,
                    intArrayOf(Color.parseColor("#2A3A4F"), Color.parseColor("#1A222E")),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, fillPaint)
                fillPaint.shader = null
            }
            if (drawOverlays) {
                drawSimulatedHomeIcons(canvas, rect, density)
                drawPhoneChrome(canvas, rect, density, showClock = false)
            }
            return
        }

        // Caso 3: Tela de Bloqueio OU Tela Inicial com capa visível (posição, blur e expansão independentes)
        val activeTopOffsetFrac = if (isHomePreview) homeTopOffsetFrac else lockTopOffsetFrac
        val activeExpansionFrac = if (isHomePreview) homeExpansionFrac else lockExpansionFrac
        val baseBoxAspect = if (forceSquareCoverEnabled) 1f else (3f / 4f)
        val minHeightRatio = if (forceSquareCoverEnabled) 0.38f else 0.45f
        val baseHeightRatio = ((pw / baseBoxAspect) / ph).coerceIn(minHeightRatio, 0.68f)
        val targetHeightRatio = lerp(baseHeightRatio, 0.95f, activeExpansionFrac)
        val topOffset = lerp(activeTopOffsetFrac, 0.025f, activeExpansionFrac)

        val coverTop = py + topOffset * ph
        val coverHeight = targetHeightRatio * ph
        val coverBottom = coverTop + coverHeight

        val activeEdgeSoftnessFrac = if (isHomePreview) homeEdgeSoftnessFrac else lockEdgeSoftnessFrac
        fun computePreviewEdgeBand(baseBand: Float, maxBand: Float): Float {
            val s = activeEdgeSoftnessFrac.coerceIn(0f, 1f)
            return if (s <= 0.35f) {
                lerp(0.002f, baseBand, s / 0.35f)
            } else {
                lerp(baseBand, max(baseBand, maxBand), (s - 0.35f) / 0.65f)
            }
        }
        val baseTopBand = lerp(0.15f, 0.045f, activeExpansionFrac)
        val baseBotBand = lerp(0.18f, 0.06f, activeExpansionFrac)
        val fadeBand = computePreviewEdgeBand(baseTopBand, 0.25f) * coverHeight
        val bottomFadeBand = computePreviewEdgeBand(baseBotBand, 0.25f) * coverHeight

        val showLockFluidPreview = if (isHomePreview) homeCoverFluidBg else lockStaticFluidBg
        val activeCoverFluidStyle = if (isHomePreview) homeCoverBgStyle else lockStaticBgStyle
        val showLockFluidFrosted = showLockFluidPreview && (if (isHomePreview) homeCoverFluidFrosted else lockStaticFluidFrosted)
        if (realSharp != null && !realSharp.isRecycled && realBlur != null && !realBlur.isRecycled) {
            drawReactiveBlurBackground(canvas, rect, activeBlurFrac, realSoftBlur, realBlur)

            if (showLockFluidPreview && activeCoverFluidStyle == 3) {
                // 3 — Orbes Pulsantes sobre #050506 (Screen Blend)
                drawPulsingOrbsPreview(canvas, rect, activeOrbPalette)
            } else if (showLockFluidPreview) {
                // Fundo Animado na Tela de Bloqueio (0 = Fluido | 1 = Giro Suave | 2 = Aurora Radial | 3 = Orbes)
                // Reativo ao slider de Intensidade do Blur para refletir a definição de sBlurTexture/sSoftBlurTexture
                val fluidAlphaScale = (0.38f + 0.24f * blurSoftness + if (showLockFluidFrosted) 0.10f else 0f).coerceIn(0.32f, 0.76f)
                val blob1Rgb = applyLinearSatBoost(activeDominantColor ?: activeFarTopEdge, 0.42f)
                val blob2Rgb = applyLinearSatBoost(activeFarBotEdge, 0.36f)
                val blob3Rgb = applyLinearSatBoost(mixRgb(activeTrueTopEdge, activeFarBotEdge, 0.45f), 0.38f)

                fun drawLockFluidBlob(cxFrac: Float, cyFrac: Float, radiusFrac: Float, rgb: Int, peakAlpha: Int) {
                    val scaledAlpha = (peakAlpha * fluidAlphaScale).toInt().coerceIn(0, 255)
                    val cx = px + pw * cxFrac
                    val cy = py + ph * cyFrac
                    val r = (max(pw, ph) * radiusFrac).coerceAtLeast(1f)
                    val cCenter = Color.argb(scaledAlpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                    val cMid = Color.argb((scaledAlpha * 0.48f).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                    fillPaint.shader = RadialGradient(
                        cx, cy, r,
                        intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, fillPaint)
                    fillPaint.shader = null
                }

                when (activeCoverFluidStyle) {
                    1 -> {
                        // 1 — Giro Suave (Diffuse Spin)
                        canvas.save()
                        canvas.rotate(24f, px + pw * 0.5f, py + ph * 0.5f)
                        drawLockFluidBlob(0.32f, 0.20f, 0.68f, blob1Rgb, 215)
                        drawLockFluidBlob(0.68f, 0.80f, 0.68f, blob2Rgb, 205)
                        canvas.restore()
                        drawLockFluidBlob(0.50f, 0.50f, 0.52f, blob3Rgb, 110)
                    }
                    2 -> {
                        // 2 — Aurora Radial (anéis concêntricos a partir do centro da capa)
                        val aCx = px + pw * 0.5f
                        val aCy = coverTop + coverHeight * 0.5f
                        val maxR = hypot(pw, ph) * 0.85f
                        val r1a = (195f * fluidAlphaScale).toInt().coerceIn(0, 255)
                        val r2a = (175f * fluidAlphaScale).toInt().coerceIn(0, 255)
                        val r3a = (190f * fluidAlphaScale).toInt().coerceIn(0, 255)
                        val ring1 = Color.argb(r1a, Color.red(blob1Rgb), Color.green(blob1Rgb), Color.blue(blob1Rgb))
                        val ring2 = Color.argb(r2a, Color.red(blob3Rgb), Color.green(blob3Rgb), Color.blue(blob3Rgb))
                        val ring3 = Color.argb(r3a, Color.red(blob2Rgb), Color.green(blob2Rgb), Color.blue(blob2Rgb))
                        fillPaint.shader = RadialGradient(
                            aCx, aCy, maxR.coerceAtLeast(1f),
                            intArrayOf(ring1, ring2, ring3, ring1, Color.TRANSPARENT),
                            floatArrayOf(0.18f, 0.42f, 0.66f, 0.86f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        canvas.drawRect(rect, fillPaint)
                        fillPaint.shader = null
                    }
                    else -> {
                        drawLockFluidBlob(0.22f, 0.14f, 0.58f, blob1Rgb, 210)
                        drawLockFluidBlob(0.84f, 0.48f, 0.56f, blob2Rgb, 195)
                        drawLockFluidBlob(0.28f, 0.86f, 0.58f, blob3Rgb, 200)
                        drawLockFluidBlob(0.76f, 0.12f, 0.44f, blob3Rgb, 135)
                    }
                }
            } else {
                val topDarkBorderMask = 1f - smoothstep(0.04f, 0.20f, colorLuma(activeTrueTopEdge))
                val botDarkBorderMask = 1f - smoothstep(0.04f, 0.20f, colorLuma(activeTrueBotEdge))

                if (progressiveFarBlurEnabled) {
                    val mistAlpha = (215f * blurSoftness).toInt().coerceIn(0, 215)
                    if (mistAlpha > 0) {
                        if (topOffset > 0.005f) {
                            val mistTop = mixRgb(activeFarTopEdge, activeTrueTopEdge, topDarkBorderMask * 0.85f)
                            val mistColorFull = Color.argb(mistAlpha, Color.red(mistTop), Color.green(mistTop), Color.blue(mistTop))
                            fillPaint.shader = LinearGradient(
                                px, py, px, coverTop,
                                mistColorFull, Color.TRANSPARENT, Shader.TileMode.CLAMP
                            )
                            canvas.drawRect(px, py, px + pw, coverTop, fillPaint)
                            fillPaint.shader = null
                        }
                        if ((topOffset + targetHeightRatio) < 0.995f) {
                            val mistBot = mixRgb(activeFarBotEdge, activeTrueBotEdge, botDarkBorderMask * 0.85f)
                            val mistColorFull = Color.argb(mistAlpha, Color.red(mistBot), Color.green(mistBot), Color.blue(mistBot))
                            fillPaint.shader = LinearGradient(
                                px, coverBottom, px, py + ph,
                                Color.TRANSPARENT, mistColorFull, Shader.TileMode.CLAMP
                            )
                            canvas.drawRect(px, coverBottom, px + pw, py + ph, fillPaint)
                            fillPaint.shader = null
                        }
                    }
                }

                // Amortecimento adaptativo do reflexo distante em capas com bordas escuras/pretas
                if (topOffset > 0.005f && topDarkBorderMask > 0.001f) {
                    val dampAlpha = (topDarkBorderMask * 0.86f * 255f).toInt().coerceIn(0, 255)
                    val anchorFull = Color.argb(dampAlpha, Color.red(activeTrueTopEdge), Color.green(activeTrueTopEdge), Color.blue(activeTrueTopEdge))
                    fillPaint.shader = LinearGradient(
                        px, coverTop, px, coverTop - ph * 0.18f,
                        Color.TRANSPARENT, anchorFull, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(px, py, px + pw, coverTop, fillPaint)
                    fillPaint.shader = null
                }
                if ((topOffset + targetHeightRatio) < 0.995f && botDarkBorderMask > 0.001f) {
                    val dampAlpha = (botDarkBorderMask * 0.86f * 255f).toInt().coerceIn(0, 255)
                    val anchorFull = Color.argb(dampAlpha, Color.red(activeTrueBotEdge), Color.green(activeTrueBotEdge), Color.blue(activeTrueBotEdge))
                    fillPaint.shader = LinearGradient(
                        px, coverBottom, px, coverBottom + ph * 0.18f,
                        Color.TRANSPARENT, anchorFull, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(px, coverBottom, px + pw, py + ph, fillPaint)
                    fillPaint.shader = null
                }

            }

            drawBgToneBalanceOverlay(canvas, rect, activeAverageColor)

            if (showLockFluidFrosted) {
                canvas.drawRect(rect, frostedGlassPaint)
            } else if (filmGrainEnabled) {
                canvas.drawRect(rect, grainPaint)
            }

            dstRect.set(px, coverTop, px + pw, coverBottom)
            val layerId = canvas.saveLayer(dstRect, null)
            bitmapPaint.alpha = 255
            bitmapPaint.colorFilter = null
            drawBitmapCenterCrop(canvas, realSharp, dstRect, bitmapPaint)

            val topFadeEndFrac = if (topOffset > 0.005f && activeEdgeSoftnessFrac > 0.005f) {
                (fadeBand / coverHeight).coerceIn(0.004f, 0.45f)
            } else 0f
            val bottomFadeStartFrac = if ((topOffset + targetHeightRatio) < 0.995f && activeEdgeSoftnessFrac > 0.005f) {
                (1f - (bottomFadeBand / coverHeight)).coerceIn(0.55f, 0.996f)
            } else 1f
            val midAlpha = if (activeEdgeSoftnessFrac > 0.35f) {
                val tHigh = ((activeEdgeSoftnessFrac - 0.35f) / 0.65f).coerceIn(0f, 1f)
                (lerp(0.55f, 0.72f, tHigh) * 255f).toInt().coerceIn(0, 255)
            } else 140
            val midBlack = Color.argb(midAlpha, 0, 0, 0)

            val colors = when {
                topFadeEndFrac > 0f && bottomFadeStartFrac < 1f ->
                    intArrayOf(Color.TRANSPARENT, midBlack, Color.BLACK, Color.BLACK, midBlack, Color.TRANSPARENT)
                topFadeEndFrac > 0f ->
                    intArrayOf(Color.TRANSPARENT, midBlack, Color.BLACK, Color.BLACK)
                bottomFadeStartFrac < 1f ->
                    intArrayOf(Color.BLACK, Color.BLACK, midBlack, Color.TRANSPARENT)
                else ->
                    intArrayOf(Color.BLACK, Color.BLACK)
            }
            val positions = when {
                topFadeEndFrac > 0f && bottomFadeStartFrac < 1f ->
                    floatArrayOf(0f, topFadeEndFrac * 0.48f, topFadeEndFrac, bottomFadeStartFrac, 1f - (1f - bottomFadeStartFrac) * 0.48f, 1f)
                topFadeEndFrac > 0f ->
                    floatArrayOf(0f, topFadeEndFrac * 0.48f, topFadeEndFrac, 1f)
                bottomFadeStartFrac < 1f ->
                    floatArrayOf(0f, bottomFadeStartFrac, 1f - (1f - bottomFadeStartFrac) * 0.48f, 1f)
                else ->
                    floatArrayOf(0f, 1f)
            }

            maskPaint.shader = LinearGradient(
                px, coverTop, px, coverBottom,
                colors, positions, Shader.TileMode.CLAMP
            )
            canvas.drawRect(dstRect, maskPaint)
            maskPaint.shader = null
            canvas.restoreToCount(layerId)
        } else {
            val bgMidColor = if (useAlt) {
                Color.rgb(
                    (134 + blurSoftness * 10).toInt(),
                    (68 + blurSoftness * 12).toInt(),
                    (76 + blurSoftness * 10).toInt()
                )
            } else {
                Color.rgb(
                    (96 + blurSoftness * 10).toInt(),
                    (64 + blurSoftness * 12).toInt(),
                    (108 + blurSoftness * 10).toInt()
                )
            }
            val topBg = applyBgToneBalanceToRgb(fallbackTopColor, activeAverageColor)
            val midBg = applyBgToneBalanceToRgb(bgMidColor, activeAverageColor)
            val botBg = applyBgToneBalanceToRgb(fallbackBotColor, activeAverageColor)

            fillPaint.shader = LinearGradient(
                px, py, px + pw, py + ph,
                intArrayOf(topBg, midBg, botBg),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, fillPaint)
            fillPaint.shader = null

            if (showLockFluidPreview && activeCoverFluidStyle == 3) {
                drawPulsingOrbsPreview(canvas, rect, activeOrbPalette)
            } else if (showLockFluidPreview) {
                val fbFluidAlphaScale = (0.38f + 0.24f * blurSoftness + if (showLockFluidFrosted) 0.10f else 0f).coerceIn(0.32f, 0.76f)
                fun drawFallbackFluidBlob(cxFrac: Float, cyFrac: Float, radiusFrac: Float, rgb: Int, peakAlpha: Int) {
                    val scaledAlpha = (peakAlpha * fbFluidAlphaScale).toInt().coerceIn(0, 255)
                    val cx = px + pw * cxFrac
                    val cy = py + ph * cyFrac
                    val r = (max(pw, ph) * radiusFrac).coerceAtLeast(1f)
                    val cCenter = Color.argb(scaledAlpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                    val cMid = Color.argb((scaledAlpha * 0.48f).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
                    fillPaint.shader = RadialGradient(
                        cx, cy, r,
                        intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                        floatArrayOf(0f, 0.52f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(rect, fillPaint)
                    fillPaint.shader = null
                }
                val fb1 = if (useAlt) Color.parseColor("#FF7A59") else Color.parseColor("#5C7AEA")
                val fb2 = if (useAlt) Color.parseColor("#2EC4B6") else Color.parseColor("#F2789F")
                val fb3 = if (useAlt) Color.parseColor("#E83E8C") else Color.parseColor("#A66CFF")
                when (activeCoverFluidStyle) {
                    1 -> {
                        drawFallbackFluidBlob(0.32f, 0.20f, 0.64f, fb1, 195)
                        drawFallbackFluidBlob(0.68f, 0.80f, 0.64f, fb2, 195)
                        drawFallbackFluidBlob(0.50f, 0.50f, 0.48f, fb3, 120)
                    }
                    2 -> {
                        val aCx = px + pw * 0.5f
                        val aCy = coverTop + coverHeight * 0.5f
                        val maxR = hypot(pw, ph) * 0.85f
                        val r1a = (185f * fbFluidAlphaScale).toInt().coerceIn(0, 255)
                        val r2a = (165f * fbFluidAlphaScale).toInt().coerceIn(0, 255)
                        val r3a = (185f * fbFluidAlphaScale).toInt().coerceIn(0, 255)
                        val r1 = Color.argb(r1a, Color.red(fb1), Color.green(fb1), Color.blue(fb1))
                        val r2 = Color.argb(r2a, Color.red(fb3), Color.green(fb3), Color.blue(fb3))
                        val r3 = Color.argb(r3a, Color.red(fb2), Color.green(fb2), Color.blue(fb2))
                        fillPaint.shader = RadialGradient(
                            aCx, aCy, maxR.coerceAtLeast(1f),
                            intArrayOf(r1, r2, r3, r1, Color.TRANSPARENT),
                            floatArrayOf(0.18f, 0.42f, 0.66f, 0.86f, 1f),
                            Shader.TileMode.CLAMP
                        )
                        canvas.drawRect(rect, fillPaint)
                        fillPaint.shader = null
                    }
                    else -> {
                        drawFallbackFluidBlob(0.24f, 0.14f, 0.55f, fb1, 185)
                        drawFallbackFluidBlob(0.80f, 0.86f, 0.55f, fb2, 185)
                        drawFallbackFluidBlob(0.78f, 0.16f, 0.42f, fb3, 145)
                    }
                }
            }

            if (showLockFluidPreview) {
                drawBgToneBalanceOverlay(canvas, rect, activeAverageColor)
            }

            if (showLockFluidFrosted) {
                canvas.drawRect(rect, frostedGlassPaint)
            } else if (filmGrainEnabled) {
                canvas.drawRect(rect, grainPaint)
            }

            canvas.save()
            canvas.clipRect(px, coverTop, px + pw, coverBottom)
            val coverGradColors = if (useAlt) {
                intArrayOf(
                    Color.parseColor("#FF7A59"),
                    Color.parseColor("#E83E8C"),
                    Color.parseColor("#2EC4B6")
                )
            } else {
                intArrayOf(
                    Color.parseColor("#5C7AEA"),
                    Color.parseColor("#A66CFF"),
                    Color.parseColor("#F2789F")
                )
            }
            fillPaint.shader = LinearGradient(
                px, coverTop, px + pw, coverBottom,
                coverGradColors,
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(px, coverTop, px + pw, coverBottom, fillPaint)
            fillPaint.shader = null
            if (useAlt) {
                // Detalhe geométrico sutil na arte sintética B para evidenciar deslocamento/ondulação nas transições
                fillPaint.color = Color.argb(60, 255, 255, 255)
                canvas.drawCircle(px + pw * 0.68f, coverTop + coverHeight * 0.34f, pw * 0.24f, fillPaint)
                fillPaint.color = Color.argb(46, 18, 22, 36)
                canvas.drawCircle(px + pw * 0.32f, coverTop + coverHeight * 0.66f, pw * 0.28f, fillPaint)
            }
            canvas.restore()

            if (topOffset > 0.005f && activeEdgeSoftnessFrac > 0.005f) {
                fillPaint.shader = LinearGradient(
                    px, coverTop - 1f, px, coverTop + fadeBand,
                    topBg, Color.TRANSPARENT, Shader.TileMode.CLAMP
                )
                canvas.drawRect(px, coverTop - 1f, px + pw, coverTop + fadeBand, fillPaint)
            }
            if ((topOffset + targetHeightRatio) < 0.995f && activeEdgeSoftnessFrac > 0.005f) {
                fillPaint.shader = LinearGradient(
                    px, coverBottom - bottomFadeBand, px, coverBottom + 1f,
                    Color.TRANSPARENT, botBg, Shader.TileMode.CLAMP
                )
                canvas.drawRect(px, coverBottom - bottomFadeBand, px + pw, coverBottom + 1f, fillPaint)
            }
            fillPaint.shader = null
        }

        if (dimFrac > 0.001f) {
            fillPaint.color = Color.argb((dimFrac * 255f).toInt().coerceIn(0, 255), 0, 0, 0)
            canvas.drawRect(rect, fillPaint)
        }

        if (clockGradientEnabled) {
            val topEndY = py + ph * (if (tintedGradientsEnabled) 0.40f else 0.34f)
            val topGradColor = if (tintedGradientsEnabled) {
                toMatteTintColor(activeTrueTopEdge, activeFarTopEdge, activeDominantColor, 199)
            } else {
                Color.argb((0.42f * 255f).toInt(), 0, 0, 0)
            }
            fillPaint.shader = LinearGradient(
                px, py, px, topEndY,
                topGradColor, Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            canvas.drawRect(px, py, px + pw, topEndY, fillPaint)
            fillPaint.shader = null
        }

        if (bottomGradientEnabled) {
            val botStartY = py + ph * (if (tintedGradientsEnabled) 0.78f else 0.85f)
            val botGradColor = if (tintedGradientsEnabled) {
                toMatteTintColor(activeTrueBotEdge, activeFarBotEdge, activeDominantColor, 199)
            } else {
                Color.argb((0.42f * 255f).toInt(), 0, 0, 0)
            }
            fillPaint.shader = LinearGradient(
                px, botStartY, px, py + ph,
                Color.TRANSPARENT, botGradColor, Shader.TileMode.CLAMP
            )
            canvas.drawRect(px, botStartY, px + pw, py + ph, fillPaint)
            fillPaint.shader = null
        }

        if (includeMetadata && shouldDrawPreviewMetadataNow()) {
            drawPreviewTrackMetadata(canvas, rect, density, useAlt)
        }

        if (shouldDrawPreviewLyricsNow()) {
            drawPreviewSyncedLyrics(canvas, rect, density, useAlt)
        }

        if (drawOverlays) {
            if (isHomePreview) {
                drawSimulatedHomeIcons(canvas, rect, density)
            } else {
                drawSimulatedMiniPlayer(canvas, rect, density)
            }

            drawPhoneChrome(canvas, rect, density, showClock = !isHomePreview)
        }
    }

    private fun buildPreviewStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(16))
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun samplePreviewTextGradientColor(
        normX: Float,
        mode: Int,
        phase: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        alpha: Int
    ): Int {
        val raw = normX * 0.85f - phase * 0.32f
        val f = raw - kotlin.math.floor(raw.toDouble()).toFloat()
        val rgb = if (mode == 1) {
            Color.HSVToColor(floatArrayOf((f * 360f) % 360f, 0.78f, 1.0f))
        } else {
            val p = f * 3f
            when {
                p < 1f -> mixRgb(c0, c1, smoothstep(0f, 1f, p))
                p < 2f -> mixRgb(c1, c2, smoothstep(0f, 1f, p - 1f))
                else -> mixRgb(c2, c0, smoothstep(0f, 1f, p - 2f))
            }
        }
        return Color.argb(alpha.coerceIn(0, 255), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
    }

    private fun buildPreviewAnimatedTextShader(
        spanWidth: Float,
        mode: Int,
        phase: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        alpha: Int
    ): Shader? {
        if (mode == 0 || spanWidth <= 1f) return null
        val stops = 7
        val colors = IntArray(stops)
        val positions = FloatArray(stops)
        for (i in 0 until stops) {
            val frac = i.toFloat() / (stops - 1).toFloat()
            positions[i] = frac
            colors[i] = samplePreviewTextGradientColor(frac, mode, phase, c0, c1, c2, alpha)
        }
        return LinearGradient(0f, 0f, spanWidth, 0f, colors, positions, Shader.TileMode.CLAMP)
    }

    private fun drawPreviewTrackMetadata(
        canvas: Canvas,
        rect: RectF,
        density: Float,
        useAlt: Boolean,
        alphaScale: Float = 1f,
        offsetYFrac: Float = 0f
    ) {
        val safeAlpha = alphaScale.coerceIn(0f, 1f)
        if (safeAlpha <= 0.005f) return

        val pw = rect.width()
        val ph = rect.height()
        val px = rect.left
        val py = rect.top

        val rawTitle = if (useAlt) "Midnight Echo" else "Super Shy"
        val rawArtist = if (useAlt) "Aurora Wave" else "NewJeans"
        val rawAlbum = if (useAlt) "Neon Nights" else "Get Up"

        val scale = metadataTextSizePercent / 100f
        val resolvedTitleTf: Typeface
        val resolvedBodyTf: Typeface
        val resolvedSpacing: Float
        val resolvedUpper: Boolean
        when (metadataFontStyle) {
            1 -> {
                resolvedTitleTf = Typeface.create("sans-serif-light", Typeface.NORMAL)
                resolvedBodyTf = Typeface.create("sans-serif-light", Typeface.NORMAL)
                resolvedSpacing = 0.03f
                resolvedUpper = false
            }
            2 -> {
                resolvedTitleTf = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            3 -> {
                resolvedTitleTf = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                resolvedBodyTf = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            4 -> {
                resolvedTitleTf = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                resolvedBodyTf = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            5 -> {
                resolvedTitleTf = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            6 -> {
                resolvedTitleTf = Typeface.create("sans-serif-medium", Typeface.BOLD)
                resolvedBodyTf = Typeface.create("sans-serif-medium", Typeface.BOLD)
                resolvedSpacing = 0.12f
                resolvedUpper = true
            }
            else -> {
                resolvedTitleTf = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
        }

        val locale = Locale.getDefault()
        val titleText = if (resolvedUpper) rawTitle.uppercase(locale) else rawTitle
        val artistText = if (resolvedUpper) rawArtist.uppercase(locale) else rawArtist
        val albumText = if (resolvedUpper) rawAlbum.uppercase(locale) else rawAlbum

        val baseMediumTitle = (ph * 0.044f).coerceIn(4.5f * density, 9.5f * density)
        val titleSize = baseMediumTitle * scale
        val artistSize = baseMediumTitle * (13.5f / 17.5f) * scale
        val albumSize = baseMediumTitle * (12f / 17.5f) * scale
        val lineGap1 = (titleSize * 0.20f).coerceAtLeast(1f)
        val lineGap2 = (titleSize * 0.14f).coerceAtLeast(1f)

        val sideMargin = pw * 0.085f
        val availWidth = (pw - sideMargin * 2f).coerceAtLeast(16f)
        val boxWidthPx = (availWidth * (metadataWidthPercent / 100f)).toInt().coerceAtLeast(16)
        val alignment = when (metadataAlignment) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val boxLeftX = when (alignment) {
            Layout.Alignment.ALIGN_NORMAL -> px + sideMargin
            Layout.Alignment.ALIGN_OPPOSITE -> px + pw - sideMargin - boxWidthPx
            else -> px + sideMargin + (availWidth - boxWidthPx) * 0.5f
        }

        val activeCover3 = (if (useAlt) altText3Colors else text3Colors)
            ?: if (useAlt) {
                intArrayOf(Color.parseColor("#FF8C6B"), Color.parseColor("#FF66B2"), Color.parseColor("#6CF0E4"))
            } else {
                intArrayOf(Color.parseColor("#8FA8FF"), Color.parseColor("#C896FF"), Color.parseColor("#FF9CC2"))
            }

        val shadowR = if (metadataGlowMode != 0) 0.65f * density else 1.6f * density
        val shadowDy = if (metadataGlowMode != 0) 0.30f * density else 0.6f * density
        val shadowCol = Color.argb((195f * safeAlpha).toInt().coerceIn(0, 255), 0, 0, 0)

        val effMetaPhase = if (metadataTextColorSpeed == BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC) 0f else previewMetaColorPhase
        val metaShaderTitle = buildPreviewAnimatedTextShader(
            spanWidth = boxWidthPx.toFloat(),
            mode = metadataTextColorMode,
            phase = effMetaPhase,
            c0 = if (metadataTextColorMode == 3) activeCover3[0] else metadataCustomColor1,
            c1 = if (metadataTextColorMode == 3) activeCover3[1] else metadataCustomColor2,
            c2 = if (metadataTextColorMode == 3) activeCover3[2] else metadataCustomColor3,
            alpha = (255f * safeAlpha).toInt().coerceIn(0, 255)
        )
        val metaShaderArtist = buildPreviewAnimatedTextShader(
            spanWidth = boxWidthPx.toFloat(),
            mode = metadataTextColorMode,
            phase = effMetaPhase + 0.25f,
            c0 = if (metadataTextColorMode == 3) activeCover3[0] else metadataCustomColor1,
            c1 = if (metadataTextColorMode == 3) activeCover3[1] else metadataCustomColor2,
            c2 = if (metadataTextColorMode == 3) activeCover3[2] else metadataCustomColor3,
            alpha = (224f * safeAlpha).toInt().coerceIn(0, 255)
        )
        val metaShaderAlbum = buildPreviewAnimatedTextShader(
            spanWidth = boxWidthPx.toFloat(),
            mode = metadataTextColorMode,
            phase = effMetaPhase + 0.50f,
            c0 = if (metadataTextColorMode == 3) activeCover3[0] else metadataCustomColor1,
            c1 = if (metadataTextColorMode == 3) activeCover3[1] else metadataCustomColor2,
            c2 = if (metadataTextColorMode == 3) activeCover3[2] else metadataCustomColor3,
            alpha = (176f * safeAlpha).toInt().coerceIn(0, 255)
        )

        metaTitlePaint.typeface = resolvedTitleTf
        metaTitlePaint.letterSpacing = resolvedSpacing
        metaTitlePaint.textSize = titleSize
        metaTitlePaint.textAlign = Paint.Align.LEFT
        metaTitlePaint.shader = metaShaderTitle
        metaTitlePaint.color = Color.argb((255f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
        metaTitlePaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

        metaArtistPaint.typeface = resolvedBodyTf
        metaArtistPaint.letterSpacing = resolvedSpacing
        metaArtistPaint.textSize = artistSize
        metaArtistPaint.textAlign = Paint.Align.LEFT
        metaArtistPaint.shader = metaShaderArtist
        metaArtistPaint.color = Color.argb((217f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
        metaArtistPaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

        metaAlbumPaint.typeface = resolvedBodyTf
        metaAlbumPaint.letterSpacing = resolvedSpacing
        metaAlbumPaint.textSize = albumSize
        metaAlbumPaint.textAlign = Paint.Align.LEFT
        metaAlbumPaint.shader = metaShaderAlbum
        metaAlbumPaint.color = Color.argb((166f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
        metaAlbumPaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

        val titleMaxLines = if (metadataWidthPercent <= 65) 3 else 2
        val artistMaxLines = if (metadataWidthPercent <= 65) 2 else 1
        val titleLayout = buildPreviewStaticLayout(titleText, metaTitlePaint, boxWidthPx, alignment, titleMaxLines)
        val artistLayout = buildPreviewStaticLayout(artistText, metaArtistPaint, boxWidthPx, alignment, artistMaxLines)
        val albumLayout = buildPreviewStaticLayout(albumText, metaAlbumPaint, boxWidthPx, alignment, 1)

        val totalBlockH = titleLayout.height + lineGap1 + artistLayout.height + lineGap2 + albumLayout.height
        val metaVFrac = if (isHomePreview) metadataHomeVerticalFrac else metadataLockVerticalFrac
        val minTop = ph * 0.06f
        val maxTop = (ph * 0.94f - totalBlockH).coerceAtLeast(minTop)
        var curY = py + minTop + (maxTop - minTop) * metaVFrac + ph * offsetYFrac

        val rawMetaHalo = (if (useAlt) altVibrantHaloColor else vibrantHaloColor)
            ?: (if (useAlt) altDominantAlbumColor else dominantAlbumColor)
            ?: if (useAlt) Color.parseColor("#FF6B57") else Color.parseColor("#6D8BFF")
        val isMetaMono = BlurVideoWallpaperService.isHaloColorMonochrome(rawMetaHalo)
        val metaMonoAtten = if (isMetaMono) 0.50f else 1.0f
        val activeHaloRgb = BlurVideoWallpaperService.clampVibrantHaloColor(rawMetaHalo, metadataGlowMode.coerceAtLeast(1))

        fun drawPreviewGlowBehind(
            textStr: String,
            refPaint: TextPaint,
            maxLines: Int,
            yPos: Float,
            strengthScale: Float
        ) {
            if (metadataGlowMode == 0 || textStr.isEmpty()) return
            val hr = Color.red(activeHaloRgb)
            val hg = Color.green(activeHaloRgb)
            val hb = Color.blue(activeHaloRgb)
            val (outerDp, coreDp, baseOuterA, baseCoreA) = when (metadataGlowMode) {
                1 -> floatArrayOf(2.6f, 1.1f, 118f, 105f)
                2 -> floatArrayOf(3.8f, 1.5f, 152f, 135f)
                else -> floatArrayOf(5.0f, 1.9f, 186f, 165f)
            }
            val outerR = (outerDp * density * strengthScale).coerceAtLeast(1f)
            val coreR = (coreDp * density * strengthScale).coerceAtLeast(0.75f)
            val outerA = (baseOuterA * strengthScale * safeAlpha * metaMonoAtten).toInt().coerceIn(0, 225)
            val coreA = (baseCoreA * strengthScale * safeAlpha * metaMonoAtten).toInt().coerceIn(0, 210)

            val gp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = refPaint.textSize
                typeface = refPaint.typeface
                letterSpacing = refPaint.letterSpacing
                color = Color.argb(outerA, hr, hg, hb)
                maskFilter = BlurMaskFilter(outerR, BlurMaskFilter.Blur.NORMAL)
            }
            val outerL = buildPreviewStaticLayout(textStr, gp, boxWidthPx, alignment, maxLines)
            canvas.save()
            canvas.translate(boxLeftX, yPos)
            outerL.draw(canvas)
            gp.color = Color.argb(coreA, hr, hg, hb)
            gp.maskFilter = BlurMaskFilter(coreR, BlurMaskFilter.Blur.NORMAL)
            val coreL = buildPreviewStaticLayout(textStr, gp, boxWidthPx, alignment, maxLines)
            coreL.draw(canvas)
            canvas.restore()
        }

        drawPreviewGlowBehind(titleText, metaTitlePaint, titleMaxLines, curY, 1.0f)
        canvas.save()
        canvas.translate(boxLeftX, curY)
        titleLayout.draw(canvas)
        canvas.restore()
        curY += titleLayout.height + lineGap1

        drawPreviewGlowBehind(artistText, metaArtistPaint, artistMaxLines, curY, 0.80f)
        canvas.save()
        canvas.translate(boxLeftX, curY)
        artistLayout.draw(canvas)
        canvas.restore()
        curY += artistLayout.height + lineGap2

        drawPreviewGlowBehind(albumText, metaAlbumPaint, 1, curY, 0.68f)
        canvas.save()
        canvas.translate(boxLeftX, curY)
        albumLayout.draw(canvas)
        canvas.restore()
    }

    private fun shouldDrawPreviewMetadataNow(): Boolean {
        if (!showTrackMetadata) return false
        if (lyricsHideMetadata && shouldDrawPreviewLyricsNow()) return false
        if (isHomePreview) {
            if (lockscreenOnlyMode) return false
            return metadataScreenTarget == 1 || metadataScreenTarget == 2
        }
        return metadataScreenTarget == 0 || metadataScreenTarget == 2
    }

    private fun shouldDrawPreviewLyricsNow(): Boolean {
        if (!showSyncedLyrics) return false
        if (isHomePreview) {
            if (lockscreenOnlyMode) return false
            return lyricsScreenTarget == 1 || lyricsScreenTarget == 2
        }
        return lyricsScreenTarget == 0 || lyricsScreenTarget == 2
    }

    private fun drawPreviewSyncedLyrics(
        canvas: Canvas,
        rect: RectF,
        density: Float,
        useAlt: Boolean
    ) {
        val pw = rect.width()
        val ph = rect.height()
        val px = rect.left
        val py = rect.top

        val rawPrev = if (useAlt) "Under neon lights we fade" else "I'm super shy, super shy"
        val rawActive = if (useAlt) "Echoes dancing in the rain" else "But wait a minute while I make you mine"
        val rawNext = if (useAlt) "Till the morning calls our name" else "Trembling heart, you're on my mind"

        val resolvedTitleTf: Typeface
        val resolvedBodyTf: Typeface
        val resolvedSpacing: Float
        val resolvedUpper: Boolean
        when (lyricsFontStyle) {
            1 -> {
                resolvedTitleTf = Typeface.create("sans-serif-light", Typeface.NORMAL)
                resolvedBodyTf = Typeface.create("sans-serif-light", Typeface.NORMAL)
                resolvedSpacing = 0.03f
                resolvedUpper = false
            }
            2 -> {
                resolvedTitleTf = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            3 -> {
                resolvedTitleTf = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                resolvedBodyTf = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            4 -> {
                resolvedTitleTf = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                resolvedBodyTf = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            5 -> {
                resolvedTitleTf = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
            6 -> {
                resolvedTitleTf = Typeface.create("sans-serif-medium", Typeface.BOLD)
                resolvedBodyTf = Typeface.create("sans-serif-medium", Typeface.BOLD)
                resolvedSpacing = 0.12f
                resolvedUpper = true
            }
            else -> {
                resolvedTitleTf = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                resolvedBodyTf = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                resolvedSpacing = 0f
                resolvedUpper = false
            }
        }

        val locale = Locale.getDefault()
        val prevText = if (resolvedUpper) rawPrev.uppercase(locale) else rawPrev
        val activeText = if (resolvedUpper) rawActive.uppercase(locale) else rawActive
        val nextText = if (resolvedUpper) rawNext.uppercase(locale) else rawNext

        val scale = lyricsTextSizePercent / 100f
        val activeSize = (ph * 0.042f).coerceIn(4.8f * density, 9.5f * density) * scale
        val secSize = activeSize * 0.82f
        val lineGap = (activeSize * 0.28f).coerceAtLeast(1.5f)

        val sideMargin = pw * 0.085f
        val availWidth = (pw - sideMargin * 2f).coerceAtLeast(16f)
        val boxWidthPx = (availWidth * (lyricsWidthPercent / 100f)).toInt().coerceAtLeast(16)
        val alignment = when (lyricsAlignment) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val boxLeftX = when (alignment) {
            Layout.Alignment.ALIGN_NORMAL -> px + sideMargin
            Layout.Alignment.ALIGN_OPPOSITE -> px + pw - sideMargin - boxWidthPx
            else -> px + sideMargin + (availWidth - boxWidthPx) * 0.5f
        }

        val activeMaxLines = if (lyricsWidthPercent <= 70) 3 else 2
        val secondaryMaxLines = if (lyricsWidthPercent <= 70 && lyricsLayoutLines <= 2) 2 else 1

        val activeCover3 = (if (useAlt) altText3Colors else text3Colors)
            ?: if (useAlt) {
                intArrayOf(Color.parseColor("#FF8C6B"), Color.parseColor("#FF66B2"), Color.parseColor("#6CF0E4"))
            } else {
                intArrayOf(Color.parseColor("#8FA8FF"), Color.parseColor("#C896FF"), Color.parseColor("#FF9CC2"))
            }
        val lyrC0 = if (lyricsTextColorMode == 3) activeCover3[0] else lyricsCustomColor1
        val lyrC1 = if (lyricsTextColorMode == 3) activeCover3[1] else lyricsCustomColor2
        val lyrC2 = if (lyricsTextColorMode == 3) activeCover3[2] else lyricsCustomColor3

        val br = 255
        val bg = 255
        val bb = 255

        val shadowR = if (lyricsGlowMode != 0) 0.65f * density else 1.6f * density
        val shadowDy = if (lyricsGlowMode != 0) 0.30f * density else 0.6f * density
        val hasPrev = (lyricsLayoutLines == 3)
        val hasNext = (lyricsLayoutLines >= 2)

        metaAlbumPaint.typeface = resolvedBodyTf
        metaAlbumPaint.letterSpacing = resolvedSpacing
        metaAlbumPaint.textSize = secSize
        metaAlbumPaint.textAlign = Paint.Align.LEFT
        metaAlbumPaint.shader = null
        metaAlbumPaint.color = Color.argb(90, br, bg, bb)
        metaAlbumPaint.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(150, 0, 0, 0))

        metaTitlePaint.typeface = resolvedTitleTf
        metaTitlePaint.letterSpacing = resolvedSpacing
        metaTitlePaint.textSize = activeSize
        metaTitlePaint.textAlign = Paint.Align.LEFT
        val effLyricsPhase = if (lyricsTextColorSpeed == BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC) 0f else previewLyricsColorPhase
        metaTitlePaint.shader = if (lyricsSyncMode == 0) {
            buildPreviewAnimatedTextShader(boxWidthPx.toFloat(), lyricsTextColorMode, effLyricsPhase, lyrC0, lyrC1, lyrC2, 255)
        } else {
            null
        }
        metaTitlePaint.color = if (lyricsSyncMode == 1) Color.argb(90, br, bg, bb) else Color.argb(255, br, bg, bb)
        metaTitlePaint.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(195, 0, 0, 0))

        metaArtistPaint.typeface = resolvedBodyTf
        metaArtistPaint.letterSpacing = resolvedSpacing
        metaArtistPaint.textSize = secSize
        metaArtistPaint.textAlign = Paint.Align.LEFT
        metaArtistPaint.shader = null
        metaArtistPaint.color = Color.argb(110, br, bg, bb)
        metaArtistPaint.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(160, 0, 0, 0))

        val showPreviewBgVocal = (lyricsSyncMode == 1 && lyricsLayoutLines >= 2)
        val rawBgVocal = if (useAlt) "(in the rain)" else "(super shy)"
        val bgVocalText = if (resolvedUpper) rawBgVocal.uppercase(locale) else rawBgVocal
        val bgVocalPaint = if (showPreviewBgVocal) {
            TextPaint(metaArtistPaint).apply {
                textSize = activeSize * 0.78f
                shader = buildPreviewAnimatedTextShader(boxWidthPx.toFloat(), lyricsTextColorMode, effLyricsPhase + 0.3f, lyrC0, lyrC1, lyrC2, 185)
                color = Color.argb(178, br, bg, bb)
                setShadowLayer(shadowR, 0f, shadowDy, Color.argb(165, 0, 0, 0))
            }
        } else null
        val bgGap = (activeSize * 0.14f).coerceAtLeast(1f)

        val prevLayout = if (hasPrev) buildPreviewStaticLayout(prevText, metaAlbumPaint, boxWidthPx, alignment, secondaryMaxLines) else null
        val activeLayout = buildPreviewStaticLayout(activeText, metaTitlePaint, boxWidthPx, alignment, activeMaxLines)
        val bgVocalLayout = if (bgVocalPaint != null) buildPreviewStaticLayout(bgVocalText, bgVocalPaint, boxWidthPx, alignment, 1) else null
        val nextLayout = if (hasNext) buildPreviewStaticLayout(nextText, metaArtistPaint, boxWidthPx, alignment, secondaryMaxLines) else null

        var totalH = activeLayout.height.toFloat()
        if (prevLayout != null) totalH += prevLayout.height + lineGap
        if (bgVocalLayout != null) totalH += bgGap + bgVocalLayout.height
        if (nextLayout != null) totalH += nextLayout.height + lineGap

        val vFrac = if (isHomePreview) lyricsHomeVerticalFrac else lyricsLockVerticalFrac
        val minTop = ph * 0.06f
        val maxTop = (ph * 0.94f - totalH).coerceAtLeast(minTop)
        var curY = py + minTop + (maxTop - minTop) * vFrac

        if (prevLayout != null) {
            canvas.save()
            canvas.translate(boxLeftX, curY)
            prevLayout.draw(canvas)
            canvas.restore()
            curY += prevLayout.height + lineGap
        }

        val rawLyrHalo = (if (useAlt) altVibrantHaloColor else vibrantHaloColor)
            ?: (if (useAlt) altDominantAlbumColor else dominantAlbumColor)
            ?: if (useAlt) Color.parseColor("#FF6B57") else Color.parseColor("#6D8BFF")
        val isLyrMono = BlurVideoWallpaperService.isHaloColorMonochrome(rawLyrHalo)
        val lyrMonoAtten = if (isLyrMono) 0.50f else 1.0f
        val activeHaloRgb = BlurVideoWallpaperService.clampVibrantHaloColor(rawLyrHalo, lyricsGlowMode.coerceAtLeast(1))
        val hr = Color.red(activeHaloRgb)
        val hg = Color.green(activeHaloRgb)
        val hb = Color.blue(activeHaloRgb)

        fun drawPreviewLyricsGlowPass(
            textStr: String,
            refPaint: TextPaint,
            maxLines: Int,
            strengthScale: Float
        ) {
            if (lyricsGlowMode == 0 || textStr.isEmpty()) return
            val (outerDp, coreDp, baseOuterA, baseCoreA) = when (lyricsGlowMode) {
                1 -> floatArrayOf(2.6f, 1.1f, 118f, 105f)
                2 -> floatArrayOf(3.8f, 1.5f, 152f, 135f)
                else -> floatArrayOf(5.0f, 1.9f, 186f, 165f)
            }
            val outerR = (outerDp * density * strengthScale).coerceAtLeast(1f)
            val coreR = (coreDp * density * strengthScale).coerceAtLeast(0.75f)
            val outerA = (baseOuterA * strengthScale * lyrMonoAtten).toInt().coerceIn(0, 225)
            val coreA = (baseCoreA * strengthScale * lyrMonoAtten).toInt().coerceIn(0, 210)
            val gp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = refPaint.textSize
                typeface = refPaint.typeface
                letterSpacing = refPaint.letterSpacing
                color = Color.argb(outerA, hr, hg, hb)
                maskFilter = BlurMaskFilter(outerR, BlurMaskFilter.Blur.NORMAL)
            }
            buildPreviewStaticLayout(textStr, gp, boxWidthPx, alignment, maxLines).draw(canvas)
            gp.color = Color.argb(coreA, hr, hg, hb)
            gp.maskFilter = BlurMaskFilter(coreR, BlurMaskFilter.Blur.NORMAL)
            buildPreviewStaticLayout(textStr, gp, boxWidthPx, alignment, maxLines).draw(canvas)
        }

        fun drawPreviewSmoothRevealedGlow(clampedSung: Float, feather: Float, clipLeft: Float, clipRight: Float) {
            if (lyricsGlowMode == 0 || clampedSung <= 0.01f) return
            val glowPad = 12f * density
            val lastRow = activeLayout.lineCount - 1
            for (row in 0 until activeLayout.lineCount) {
                val rowStart = activeLayout.getLineStart(row)
                val rowEnd = activeLayout.getLineEnd(row)
                if (clampedSung <= rowStart.toFloat()) break
                val gTop = if (row == 0) -glowPad else activeLayout.getLineTop(row).toFloat()
                val nextRowSung = (row + 1 < activeLayout.lineCount) && (clampedSung > activeLayout.getLineStart(row + 1).toFloat())
                val gBot = if (row == lastRow) {
                    activeLayout.height.toFloat() + glowPad
                } else if (!nextRowSung) {
                    activeLayout.getLineBottom(row).toFloat() + glowPad * 0.55f
                } else {
                    activeLayout.getLineBottom(row).toFloat()
                }
                if (clampedSung >= rowEnd.toFloat()) {
                    if (!nextRowSung && row < lastRow) {
                        val layerId = canvas.saveLayer(clipLeft, gTop, clipRight, gBot, null)
                        drawPreviewLyricsGlowPass(activeText, metaTitlePaint, activeMaxLines, 1.0f)
                        maskPaint.shader = LinearGradient(
                            0f, activeLayout.getLineBottom(row).toFloat() - 2f, 0f, gBot,
                            Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP
                        )
                        canvas.drawRect(clipLeft, gTop, clipRight, gBot, maskPaint)
                        maskPaint.shader = null
                        canvas.restoreToCount(layerId)
                    } else {
                        canvas.save()
                        canvas.clipRect(clipLeft, gTop, clipRight, gBot)
                        drawPreviewLyricsGlowPass(activeText, metaTitlePaint, activeMaxLines, 1.0f)
                        canvas.restore()
                    }
                } else {
                    val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                    val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                    val x0 = activeLayout.getPrimaryHorizontal(wholeIdx)
                    val nextIdx = (wholeIdx + 1).coerceAtMost(activeText.length)
                    val x1 = if (nextIdx < rowEnd) activeLayout.getPrimaryHorizontal(nextIdx) else activeLayout.getLineRight(row)
                    val splitX = x0 + (x1 - x0) * frac
                    val layerId = canvas.saveLayer(clipLeft, gTop, clipRight, gBot, null)
                    drawPreviewLyricsGlowPass(activeText, metaTitlePaint, activeMaxLines, 1.0f)
                    maskPaint.shader = LinearGradient(
                        splitX - feather * 1.4f, 0f, splitX + feather * 0.65f, 0f,
                        Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(clipLeft, gTop, clipRight, gBot, maskPaint)
                    maskPaint.shader = null
                    canvas.restoreToCount(layerId)
                    break
                }
            }
        }

        canvas.save()
        canvas.translate(boxLeftX, curY)
        if (lyricsSyncMode == 1 && lyricsSyllableAnim == 1 && activeText.isNotEmpty()) {
            // Demonstração visual de "Onda com zoom": futuras palavras em cinza (~32%) e 0.90x + onda letra por letra
            val waveHeadIdx = (activeText.length * 0.64f).toInt().coerceIn(4, activeText.length)
            val waveWindow = 5
            val feather = (8f * density).coerceAtLeast(3f)
            val clipLeft = -(boxLeftX - px)
            val clipRight = boxWidthPx + sideMargin
            drawPreviewSmoothRevealedGlow(waveHeadIdx.toFloat(), feather, clipLeft, clipRight)

            val fm = metaTitlePaint.fontMetrics
            val glyphPaint = TextPaint(metaTitlePaint).apply {
                shader = null
            }
            val breakIter = BreakIterator.getCharacterInstance(locale)
            val spanW = boxWidthPx.toFloat().coerceAtLeast(1f)
            for (row in 0 until activeLayout.lineCount) {
                val rowStart = activeLayout.getLineStart(row)
                val rowEnd = activeLayout.getLineEnd(row)
                val rowText = activeText.substring(rowStart, rowEnd)
                val lineLeft = activeLayout.getLineLeft(row)
                val baselineY = activeLayout.getLineBaseline(row).toFloat()
                val pivotY = baselineY + (fm.ascent + fm.descent) * 0.42f
                breakIter.setText(rowText)
                var s = breakIter.first()
                var e = breakIter.next()
                while (e != BreakIterator.DONE) {
                    val gIdx = rowStart + s
                    val gStr = rowText.substring(s, e)
                    if (gStr.isNotBlank()) {
                        val prefixW = if (s > 0) metaTitlePaint.measureText(rowText, 0, s) else 0f
                        val nextW = metaTitlePaint.measureText(rowText, 0, e)
                        val gx = lineLeft + prefixW
                        val adv = (nextW - prefixW).coerceAtLeast(1f)
                        val pxCenter = gx + adv * 0.5f

                        if (gIdx >= waveHeadIdx) {
                            // Próximas palavras em cinza suave (~32%) e escala 0.90x
                            glyphPaint.color = Color.argb(82, 216, 220, 228)
                            glyphPaint.setShadowLayer(shadowR, 0f, shadowDy, Color.argb(88, 0, 0, 0))
                            canvas.save()
                            canvas.scale(0.90f, 0.90f, pxCenter, pivotY)
                            canvas.drawText(gStr, gx, baselineY, glyphPaint)
                            canvas.restore()
                        } else {
                            val distFromHead = waveHeadIdx - 1 - gIdx
                            val u = if (distFromHead >= waveWindow) 1f else ((distFromHead + 1).toFloat() / (waveWindow + 1).toFloat()).coerceIn(0.18f, 1f)
                            val aLin = (u / 0.55f).coerceIn(0f, 1f)
                            val alphaEase = aLin * aLin * (3f - 2f * aLin)
                            val alphaFrac = 0.32f + 0.68f * alphaEase
                            val scaleG = if (u < 0.52f) {
                                0.90f + (1.10f - 0.90f) * (u / 0.52f)
                            } else {
                                1.10f + (1.0f - 1.10f) * ((u - 0.52f) / 0.48f)
                            }
                            val invU = 1f - u
                            val dyG = invU * invU * (activeSize * 0.11f)
                            val gAlpha = (255f * alphaFrac).toInt().coerceIn(0, 255)
                            val activeGlyphColor = if (lyricsTextColorMode != 0) {
                                samplePreviewTextGradientColor(
                                    (pxCenter / spanW).coerceIn(0f, 1f),
                                    lyricsTextColorMode,
                                    effLyricsPhase,
                                    lyrC0,
                                    lyrC1,
                                    lyrC2,
                                    gAlpha
                                )
                            } else {
                                Color.argb(gAlpha, br, bg, bb)
                            }
                            glyphPaint.color = activeGlyphColor
                            glyphPaint.setShadowLayer(shadowR, 0f, shadowDy, Color.argb((190f * alphaFrac).toInt().coerceIn(0, 255), 0, 0, 0))
                            canvas.save()
                            canvas.translate(0f, dyG)
                            canvas.scale(scaleG, scaleG, pxCenter, pivotY)
                            canvas.drawText(gStr, gx, baselineY, glyphPaint)
                            canvas.restore()
                        }
                    }
                    s = e
                    e = breakIter.next()
                }
            }
        } else if (lyricsSyncMode == 1 && activeText.isNotEmpty()) {
            // Simula karaokê sílaba-a-sílaba por linha (~62% do verso ativo cantado)
            val fullColor = Color.argb(255, br, bg, bb)
            val clampedSung = (activeText.length * 0.62f).coerceIn(0f, activeText.length.toFloat())
            val feather = (8f * density).coerceAtLeast(3f)
            val clipLeft = -(boxLeftX - px)
            val clipRight = boxWidthPx + sideMargin

            // Halo colorido contínuo e suave atrás apenas do trecho já cantado
            drawPreviewSmoothRevealedGlow(clampedSung, feather, clipLeft, clipRight)

            activeLayout.draw(canvas)

            val sungShaderFull = buildPreviewAnimatedTextShader(boxWidthPx.toFloat(), lyricsTextColorMode, effLyricsPhase, lyrC0, lyrC1, lyrC2, 255)
            val sungPaint = TextPaint(metaTitlePaint).apply {
                color = fullColor
                if (lyricsGlowMode != 0) {
                    clearShadowLayer()
                } else {
                    setShadowLayer(shadowR, 0f, shadowDy, Color.argb(175, 0, 0, 0))
                }
            }
            for (row in 0 until activeLayout.lineCount) {
                val rowStart = activeLayout.getLineStart(row)
                val rowEnd = activeLayout.getLineEnd(row)
                if (clampedSung <= rowStart.toFloat()) break
                val rowTop = activeLayout.getLineTop(row).toFloat() - 2f
                val rowBot = activeLayout.getLineBottom(row).toFloat() + 2f
                if (clampedSung >= rowEnd.toFloat()) {
                    sungPaint.shader = sungShaderFull
                    val fullRowLayout = buildPreviewStaticLayout(activeText, sungPaint, boxWidthPx, alignment, activeMaxLines)
                    canvas.save()
                    canvas.clipRect(clipLeft, rowTop, clipRight, rowBot)
                    fullRowLayout.draw(canvas)
                    canvas.restore()
                } else {
                    val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                    val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                    val x0 = activeLayout.getPrimaryHorizontal(wholeIdx)
                    val nextIdx = (wholeIdx + 1).coerceAtMost(activeText.length)
                    val x1 = if (nextIdx < rowEnd) activeLayout.getPrimaryHorizontal(nextIdx) else activeLayout.getLineRight(row)
                    val splitX = x0 + (x1 - x0) * frac
                    val sweepLayerId = canvas.saveLayer(clipLeft, rowTop, clipRight, rowBot, null)
                    sungPaint.shader = sungShaderFull
                    val sweepLayout = buildPreviewStaticLayout(activeText, sungPaint, boxWidthPx, alignment, activeMaxLines)
                    sweepLayout.draw(canvas)
                    maskPaint.shader = LinearGradient(
                        splitX - feather, 0f, splitX + feather * 0.35f, 0f,
                        Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(clipLeft, rowTop, clipRight, rowBot, maskPaint)
                    maskPaint.shader = null
                    canvas.restoreToCount(sweepLayerId)
                    break
                }
            }
        } else {
            drawPreviewLyricsGlowPass(activeText, metaTitlePaint, activeMaxLines, 1.0f)
            activeLayout.draw(canvas)
        }
        canvas.restore()
        curY += activeLayout.height
        if (bgVocalLayout != null && bgVocalPaint != null) {
            curY += bgGap
            canvas.save()
            canvas.translate(boxLeftX, curY)
            drawPreviewLyricsGlowPass(bgVocalText, bgVocalPaint, 1, 0.72f)
            bgVocalLayout.draw(canvas)
            canvas.restore()
            curY += bgVocalLayout.height
        }
        curY += lineGap

        if (nextLayout != null) {
            canvas.save()
            canvas.translate(boxLeftX, curY)
            nextLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawSimulatedMiniPlayer(canvas: Canvas, rect: RectF, density: Float) {
        val pw = rect.width()
        val ph = rect.height()
        val marginX = pw * 0.11f
        val cardH = ph * 0.145f
        val cardBottom = rect.bottom - ph * 0.08f
        val cardTop = cardBottom - cardH
        val cardRect = RectF(rect.left + marginX, cardTop, rect.right - marginX, cardBottom)
        val r = 5.5f * density

        canvas.drawRoundRect(cardRect, r, r, glassPaint)
        glassStrokePaint.strokeWidth = 0.7f * density
        canvas.drawRoundRect(cardRect, r, r, glassStrokePaint)

        val cy = cardRect.centerY() + cardH * 0.12f
        val cx = cardRect.centerX()
        fillPaint.color = Color.parseColor("#E6FFFFFF")
        canvas.drawCircle(cx, cy, 3.6f * density, fillPaint)
        fillPaint.color = Color.parseColor("#A6FFFFFF")
        canvas.drawCircle(cx - 10f * density, cy, 2f * density, fillPaint)
        canvas.drawCircle(cx + 10f * density, cy, 2f * density, fillPaint)

        val barY = cardTop + cardH * 0.28f
        val barL = cardRect.left + 6f * density
        val barR = cardRect.right - 6f * density
        fillPaint.color = Color.parseColor("#55FFFFFF")
        canvas.drawRoundRect(RectF(barL, barY, barR, barY + 1.4f * density), density, density, fillPaint)
        fillPaint.color = Color.parseColor("#E6FFFFFF")
        canvas.drawRoundRect(RectF(barL, barY, barL + (barR - barL) * 0.45f, barY + 1.4f * density), density, density, fillPaint)
    }

    private fun drawSimulatedHomeIcons(canvas: Canvas, rect: RectF, density: Float) {
        val pw = rect.width()
        val ph = rect.height()
        val iconR = 3.2f * density
        val cols = 4
        val stepX = (pw * 0.72f) / (cols - 1)
        val startX = rect.left + pw * 0.14f

        val widgetRect = RectF(
            rect.left + pw * 0.14f,
            rect.top + ph * 0.13f,
            rect.right - pw * 0.14f,
            rect.top + ph * 0.19f
        )
        fillPaint.color = Color.parseColor("#44FFFFFF")
        canvas.drawRoundRect(widgetRect, 5f * density, 5f * density, fillPaint)

        val rowYs = floatArrayOf(rect.top + ph * 0.68f, rect.top + ph * 0.78f, rect.top + ph * 0.89f)
        rowYs.forEachIndexed { rIdx, ry ->
            fillPaint.color = if (rIdx == 2) Color.parseColor("#CCFFFFFF") else Color.parseColor("#88FFFFFF")
            for (c in 0 until cols) {
                val cx = startX + c * stepX
                canvas.drawRoundRect(
                    RectF(cx - iconR, ry - iconR, cx + iconR, ry + iconR),
                    2f * density, 2f * density, fillPaint
                )
            }
        }
    }

    private fun drawPhoneChrome(canvas: Canvas, rect: RectF, density: Float, showClock: Boolean) {
        val pw = rect.width()
        val ph = rect.height()
        val cx = rect.centerX()

        fillPaint.color = Color.parseColor("#CC0A0A0E")
        canvas.drawCircle(cx, rect.top + 5.5f * density, 1.8f * density, fillPaint)

        if (showClock) {
            clockPaint.textSize = 14.5f * density
            clockPaint.setShadowLayer(3f * density, 0f, 1f * density, Color.parseColor("#66000000"))
            canvas.drawText("10:00", cx, rect.top + ph * 0.22f, clockPaint)
        }

        val pillW = pw * 0.34f
        val pillH = 1.6f * density
        val pillTop = rect.bottom - 4.5f * density
        canvas.drawRoundRect(
            RectF(cx - pillW * 0.5f, pillTop, cx + pillW * 0.5f, pillTop + pillH),
            pillH, pillH, pillPaint
        )
    }

    private fun dimAodPreviewRgb(rgb: Int, dimFactor: Float, alpha: Int): Int {
        val f = dimFactor.coerceIn(0.40f, 1.0f)
        return Color.argb(
            alpha.coerceIn(0, 255),
            (Color.red(rgb) * f).toInt().coerceIn(0, 255),
            (Color.green(rgb) * f).toInt().coerceIn(0, 255),
            (Color.blue(rgb) * f).toInt().coerceIn(0, 255)
        )
    }

    private fun drawAodPreviewContent(
        canvas: Canvas,
        rect: RectF,
        density: Float,
        useAlt: Boolean
    ) {
        val pw = rect.width()
        val ph = rect.height()
        val px = rect.left
        val py = rect.top
        val cx = rect.centerX()

        // Fundo AMOLED preto absoluto (#000000)
        fillPaint.shader = null
        fillPaint.color = Color.BLACK
        canvas.drawRect(rect, fillPaint)

        // Câmera discreta no topo
        fillPaint.color = Color.parseColor("#FF101014")
        canvas.drawCircle(cx, py + 5.5f * density, 1.8f * density, fillPaint)

        val dimFactor = AodPreferences.brightnessPercentToContentDimFactor(aodBrightnessPercent)

        // 1. Relógio minimalista + data/bateria compacta
        clockPaint.typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        clockPaint.clearShadowLayer()
        clockPaint.textSize = (ph * 0.135f).coerceIn(11f * density, 22f * density)
        clockPaint.color = dimAodPreviewRgb(Color.WHITE, dimFactor, 236)
        val clockY = py + ph * 0.23f
        canvas.drawText("10:00", cx, clockY, clockPaint)

        clockPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        clockPaint.textSize = (ph * 0.036f).coerceIn(3.5f * density, 6.2f * density)
        clockPaint.color = dimAodPreviewRgb(Color.rgb(200, 206, 216), dimFactor, 188)
        val dateSample = try {
            context.getString(R.string.preview_date_sample)
        } catch (_: Throwable) {
            "Sat, Nov 21"
        }
        canvas.drawText("$dateSample • 84%", cx, clockY + ph * 0.055f, clockPaint)

        // Restaura typeface padrão do relógio da prévia normal
        clockPaint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

        // 2. Bloco central de letras sincronizadas respeitando estilo + brilho do AOD
        val lyricsLayerAlpha = (dimFactor * 255f).toInt().coerceIn(95, 255)
        val lyrLayerId = canvas.saveLayerAlpha(rect, lyricsLayerAlpha)
        val savedLockV = lyricsLockVerticalFrac
        val savedHomeFlag = isHomePreview
        val savedShowLyr = showSyncedLyrics
        val savedTarget = lyricsScreenTarget
        lyricsLockVerticalFrac = 0.56f
        isHomePreview = false
        showSyncedLyrics = true
        lyricsScreenTarget = 0
        drawPreviewSyncedLyrics(canvas, rect, density, useAlt)
        lyricsLockVerticalFrac = savedLockV
        isHomePreview = savedHomeFlag
        showSyncedLyrics = savedShowLyr
        lyricsScreenTarget = savedTarget
        canvas.restoreToCount(lyrLayerId)

        // 3. Metadados discretos na base (título + artista pequenos)
        val titleText = if (useAlt) "Midnight Echo" else "Super Shy"
        val artistText = if (useAlt) "Aurora Wave" else "NewJeans"
        val sidePad = pw * 0.10f
        val metaW = (pw - sidePad * 2f).toInt().coerceAtLeast(16)

        metaTitlePaint.apply {
            shader = null
            clearShadowLayer()
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            textSize = (ph * 0.036f).coerceIn(3.6f * density, 6.4f * density)
            color = dimAodPreviewRgb(Color.WHITE, dimFactor, 178)
        }
        metaArtistPaint.apply {
            shader = null
            clearShadowLayer()
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            letterSpacing = 0f
            textSize = (ph * 0.030f).coerceIn(3.1f * density, 5.4f * density)
            color = dimAodPreviewRgb(Color.rgb(200, 206, 216), dimFactor, 128)
        }

        val tLayout = buildPreviewStaticLayout(titleText, metaTitlePaint, metaW, Layout.Alignment.ALIGN_CENTER, 1)
        val aLayout = buildPreviewStaticLayout(artistText, metaArtistPaint, metaW, Layout.Alignment.ALIGN_CENTER, 1)
        val blockH = tLayout.height + aLayout.height + 1.5f * density
        val baseTop = rect.bottom - ph * 0.10f - blockH

        canvas.save()
        canvas.translate(px + sidePad, baseTop)
        tLayout.draw(canvas)
        canvas.translate(0f, tLayout.height + 1.5f * density)
        aLayout.draw(canvas)
        canvas.restore()
    }
}
