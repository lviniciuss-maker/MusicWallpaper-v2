package com.lucasvinicius.musicwallpaper2

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class FarFboPaletteSample(
    val dynamicColor: Int? = null,
    val vibrantHaloColor: Int? = null,
    val text3Colors: IntArray? = null,
    val orbColors: IntArray? = null,
    val metadataBgLuma: Float? = null,
    val lyricsBgLuma: Float? = null
)

internal object CoverPaletteExtractor {

    const val DEFAULT_VIBRANT_HALO_COLOR = 0xFFE6ECF7.toInt()

    fun defaultText3ColorsCopy(): IntArray = intArrayOf(
        0xFFFFFFFF.toInt(),
        0xFFDCE7F9.toInt(),
        0xFFB9CBE6.toInt()
    )

    fun isHaloColorMonochrome(rawColor: Int): Boolean {
        if ((rawColor and 0x00FFFFFF) == (DEFAULT_VIBRANT_HALO_COLOR and 0x00FFFFFF)) return true
        val r = Color.red(rawColor)
        val g = Color.green(rawColor)
        val b = Color.blue(rawColor)
        val rgbDelta = max(r, max(g, b)) - min(r, min(g, b))
        if (rgbDelta < 20) return true
        val hsv = FloatArray(3)
        Color.colorToHSV(rawColor, hsv)
        return hsv[1] < 0.16f
    }

    fun clampVibrantHaloColor(rawColor: Int, glowMode: Int = 1): Int {
        val r = Color.red(rawColor)
        val g = Color.green(rawColor)
        val b = Color.blue(rawColor)
        val rgbDelta = max(r, max(g, b)) - min(r, min(g, b))
        val hsv = FloatArray(3)
        Color.colorToHSV(rawColor, hsv)
        if (rgbDelta < 20 || hsv[1] < 0.16f) {
            return DEFAULT_VIBRANT_HALO_COLOR
        }
        when (glowMode) {
            3 -> {
                hsv[1] = hsv[1].coerceIn(0.80f, 0.96f)
                hsv[2] = hsv[2].coerceIn(0.90f, 0.98f)
            }
            2 -> {
                hsv[1] = hsv[1].coerceIn(0.72f, 0.93f)
                hsv[2] = hsv[2].coerceIn(0.84f, 0.95f)
            }
            else -> {
                hsv[1] = hsv[1].coerceIn(0.62f, 0.88f)
                hsv[2] = hsv[2].coerceIn(0.80f, 0.92f)
            }
        }
        return Color.HSVToColor(hsv)
    }

    private fun buildMonochromeText3Palette(
        validCount: Int,
        sumR: Long,
        sumG: Long,
        sumB: Long
    ): IntArray {
        val pureWhite = 0xFFFFFFFF.toInt()
        val lightSilver = 0xFFD8DCE2.toInt()
        if (validCount <= 0) {
            return intArrayOf(pureWhite, lightSilver, 0xFFB8C0CC.toInt())
        }
        val avgR = (sumR / validCount).toInt().coerceIn(0, 255)
        val avgG = (sumG / validCount).toInt().coerceIn(0, 255)
        val avgB = (sumB / validCount).toInt().coerceIn(0, 255)
        val avgDelta = max(avgR, max(avgG, avgB)) - min(avgR, min(avgG, avgB))
        val hsv = FloatArray(3)
        Color.colorToHSV(Color.rgb(avgR, avgG, avgB), hsv)
        val safeS = if (avgDelta < 8 || hsv[1] < 0.04f) 0f else hsv[1].coerceAtMost(0.14f)
        val safeV = hsv[2].coerceIn(0.80f, 0.90f)
        val subtleTone = Color.HSVToColor(floatArrayOf(hsv[0], safeS, safeV))
        return intArrayOf(pureWhite, lightSilver, subtleTone)
    }

    fun extractText3ColorPaletteFromPixels(pixels: IntArray): IntArray {
        if (pixels.isEmpty()) return defaultText3ColorsCopy()
        val binCount = 18
        val binWeights = FloatArray(binCount)
        val binCounts = IntArray(binCount)
        val binR = FloatArray(binCount)
        val binG = FloatArray(binCount)
        val binB = FloatArray(binCount)
        val hsv = FloatArray(3)
        var satCount = 0
        var validCount = 0
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L

        for (c in pixels) {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val rgbDelta = maxC - minC
            Color.colorToHSV(c, hsv)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]

            if (v >= 0.06f) {
                validCount++
                sumR += r
                sumG += g
                sumB += b
            }

            // Filtro rigoroso anti-ruído JPEG: elimina pixels cinza/acromáticos antes de pontuar
            if (rgbDelta < 22 || s < 0.16f || v < 0.16f || (v > 0.96f && s < 0.22f)) continue
            satCount++
            val bin = ((h / 20f).toInt()).coerceIn(0, binCount - 1)
            val chromaNorm = (rgbDelta / 255f).coerceIn(0f, 1f)
            val w = (0.35f + 0.65f * s) * (0.45f + 0.55f * v) * (0.50f + 0.50f * chromaNorm)
            binWeights[bin] += w
            binCounts[bin]++
            binR[bin] += r * w
            binG[bin] += g * w
            binB[bin] += b * w
        }

        // Se menos de 7% dos pixels válidos tiverem croma real, trata fielmente como capa monocromática
        val denom = max(validCount, 1)
        val minChromaticPixels = max((denom * 0.07f).toInt(), 4)
        if (satCount < minChromaticPixels) {
            return buildMonochromeText3Palette(validCount, sumR, sumG, sumB)
        }

        val rankedBins = (0 until binCount)
            .filter { binWeights[it] > 0.001f }
            .sortedByDescending { binWeights[it] }
        if (rankedBins.isEmpty()) {
            return buildMonochromeText3Palette(validCount, sumR, sumG, sumB)
        }

        val topWeight = binWeights[rankedBins[0]]
        val minSecondaryPixels = max((satCount * 0.06f).toInt(), 3)
        val minSecondaryWeight = topWeight * 0.12f

        val pickedHsv = ArrayList<FloatArray>(3)
        fun hueDist(h1: Float, h2: Float): Float {
            val d = abs(h1 - h2) % 360f
            return if (d > 180f) 360f - d else d
        }

        for (minDist in floatArrayOf(34f, 22f)) {
            for (b in rankedBins) {
                if (pickedHsv.size >= 3) break
                if (pickedHsv.isNotEmpty() && (binCounts[b] < minSecondaryPixels || binWeights[b] < minSecondaryWeight)) {
                    continue
                }
                val r = (binR[b] / binWeights[b]).toInt().coerceIn(0, 255)
                val g = (binG[b] / binWeights[b]).toInt().coerceIn(0, 255)
                val bl = (binB[b] / binWeights[b]).toInt().coerceIn(0, 255)
                if (max(r, max(g, bl)) - min(r, min(g, bl)) < 18) continue
                val candidate = FloatArray(3)
                Color.colorToHSV(Color.rgb(r, g, bl), candidate)
                if (candidate[1] < 0.15f) continue
                if (pickedHsv.all { hueDist(it[0], candidate[0]) >= minDist }) {
                    // Preserva o matiz original e garante legibilidade (V >= 0.78) sem saturar artificialmente
                    val liftedS = candidate[1].coerceIn(0.26f, 0.88f)
                    val liftedV = candidate[2].coerceIn(0.80f, 1.0f)
                    pickedHsv.add(floatArrayOf(candidate[0], liftedS, liftedV))
                }
            }
        }

        if (pickedHsv.isEmpty()) {
            return buildMonochromeText3Palette(validCount, sumR, sumG, sumB)
        }

        // Nunca gira o matiz para o lado oposto (+120°/+240°): preenche slots restantes com variações
        // reais de brilho/saturação ou análogo bem próximo (±14°) derivado da(s) cor(es) existentes
        if (pickedHsv.size == 1) {
            val c0 = pickedHsv[0]
            pickedHsv.add(floatArrayOf(c0[0], (c0[1] * 0.42f).coerceIn(0.12f, 0.48f), 0.98f))
            val nearH = (c0[0] + 14f) % 360f
            val nearS = (c0[1] * 0.86f).coerceIn(0.24f, 0.86f)
            val nearV = (c0[2] * 0.94f).coerceIn(0.78f, 0.96f)
            pickedHsv.add(floatArrayOf(nearH, nearS, nearV))
        } else if (pickedHsv.size == 2) {
            val c0 = pickedHsv[0]
            pickedHsv.add(floatArrayOf(c0[0], (c0[1] * 0.40f).coerceIn(0.12f, 0.45f), 0.98f))
        }

        return IntArray(3) { idx -> Color.HSVToColor(pickedHsv[idx]) }
    }

    fun extractText3ColorPaletteFromBitmap(src: Bitmap?): IntArray {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) {
            return defaultText3ColorsCopy()
        }
        return try {
            val sampleDim = 24
            val tiny = Bitmap.createScaledBitmap(src, sampleDim, sampleDim, true)
            val pixels = IntArray(sampleDim * sampleDim)
            tiny.getPixels(pixels, 0, sampleDim, 0, 0, sampleDim, sampleDim)
            if (tiny !== src) tiny.recycle()
            extractText3ColorPaletteFromPixels(pixels)
        } catch (_: Throwable) {
            defaultText3ColorsCopy()
        }
    }

    fun extractVibrantHaloColorFromPixels(pixels: IntArray): Int {
        if (pixels.isEmpty()) return DEFAULT_VIBRANT_HALO_COLOR
        val binCount = 18
        val binWeights = FloatArray(binCount)
        val binPeakScore = FloatArray(binCount)
        val binR = FloatArray(binCount)
        val binG = FloatArray(binCount)
        val binB = FloatArray(binCount)
        val hsv = FloatArray(3)
        var satPixelCount = 0
        var validCount = 0

        for (c in pixels) {
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val rgbDelta = max(r, max(g, b)) - min(r, min(g, b))
            Color.colorToHSV(c, hsv)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]
            if (v >= 0.06f) validCount++
            // Filtro duplo anti-ruído JPEG: evita amplificar cinzas/P&B para rosa/magenta
            if (rgbDelta < 26 || v < 0.20f || s < 0.22f || (v > 0.96f && s < 0.24f)) continue
            satPixelCount++
            val bin = ((h / 20f).toInt()).coerceIn(0, binCount - 1)
            val chromaNorm = (rgbDelta / 255f).coerceIn(0f, 1f)
            val vividScore = s * s * v * chromaNorm
            val weight = vividScore * (0.65f + 0.35f * s)
            binWeights[bin] += weight
            if (vividScore > binPeakScore[bin]) binPeakScore[bin] = vividScore
            binR[bin] += r * weight
            binG[bin] += g * weight
            binB[bin] += b * weight
        }

        // Capas monocromáticas / P&B (< 7% pixels com croma real) recebem halo neutro prateado
        val denom = max(validCount, 1)
        if (satPixelCount < max((denom * 0.07f).toInt(), 4)) {
            return DEFAULT_VIBRANT_HALO_COLOR
        }

        var bestBin = -1
        var bestScore = 0f
        for (b in 0 until binCount) {
            if (binWeights[b] <= 0.0001f) continue
            val combined = binWeights[b] * (0.45f + 0.55f * binPeakScore[b])
            if (combined > bestScore) {
                bestScore = combined
                bestBin = b
            }
        }
        if (bestBin < 0 || binWeights[bestBin] <= 0.0001f) {
            return DEFAULT_VIBRANT_HALO_COLOR
        }

        val avgR = (binR[bestBin] / binWeights[bestBin]).toInt().coerceIn(0, 255)
        val avgG = (binG[bestBin] / binWeights[bestBin]).toInt().coerceIn(0, 255)
        val avgB = (binB[bestBin] / binWeights[bestBin]).toInt().coerceIn(0, 255)
        if (max(avgR, max(avgG, avgB)) - min(avgR, min(avgG, avgB)) < 20) {
            return DEFAULT_VIBRANT_HALO_COLOR
        }
        return clampVibrantHaloColor(Color.rgb(avgR, avgG, avgB), glowMode = 1)
    }

    fun extractVibrantHaloColorFromBitmap(src: Bitmap?): Int {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) {
            return DEFAULT_VIBRANT_HALO_COLOR
        }
        return try {
            val sampleDim = 24
            val tiny = Bitmap.createScaledBitmap(src, sampleDim, sampleDim, true)
            val pixels = IntArray(sampleDim * sampleDim)
            tiny.getPixels(pixels, 0, sampleDim, 0, 0, sampleDim, sampleDim)
            if (tiny !== src) tiny.recycle()
            extractVibrantHaloColorFromPixels(pixels)
        } catch (_: Throwable) {
            DEFAULT_VIBRANT_HALO_COLOR
        }
    }

    fun subsampleFarFboPixels(fullPixels: IntArray, fboWidth: Int, fboHeight: Int, step: Int = 3): IntArray {
        val out = ArrayList<Int>(640)
        var y = 0
        while (y < fboHeight) {
            val rowOff = y * fboWidth
            var x = 0
            while (x < fboWidth) {
                val idx = rowOff + x
                if (idx < fullPixels.size) {
                    out.add(fullPixels[idx])
                }
                x += step
            }
            y += step
        }
        return IntArray(out.size) { out[it] }
    }

    fun extractFarFboSample(
        fullPixels: IntArray,
        fboWidth: Int,
        fboHeight: Int,
        sampleDynamicColor: Boolean,
        sampleVibrantHalo: Boolean,
        sampleText3Colors: Boolean,
        sampleOrbPalette: Boolean,
        sampleBgLuma: Boolean,
        metaCenterFrac: Float,
        lyricsCenterFrac: Float,
        dimFactor: Float
    ): FarFboPaletteSample {
        val needsSub = sampleDynamicColor || sampleVibrantHalo || sampleText3Colors || sampleOrbPalette
        val subPixels = if (needsSub) subsampleFarFboPixels(fullPixels, fboWidth, fboHeight) else null

        val dynColor = if (sampleDynamicColor && subPixels != null) {
            ArtworkFetcher.extractReadableCoverAccentColorFromPixels(subPixels)
        } else null

        val haloColor = if (sampleVibrantHalo && subPixels != null) {
            extractVibrantHaloColorFromPixels(subPixels)
        } else null

        val text3 = if (sampleText3Colors && subPixels != null) {
            extractText3ColorPaletteFromPixels(subPixels)
        } else null

        val orbs = if (sampleOrbPalette && subPixels != null) {
            ArtworkFetcher.extractOrbPaletteFromPixels(subPixels)
        } else null

        var adjMetaLuma: Float? = null
        var adjLyrLuma: Float? = null
        if (sampleBgLuma) {
            val rawMetaLuma = ArtworkFetcher.computeVerticalBandLumaFromPixels(
                fullPixels, fboWidth, fboHeight, metaCenterFrac.coerceIn(0.06f, 0.94f), halfBandFrac = 0.09f
            )
            val rawLyrLuma = ArtworkFetcher.computeVerticalBandLumaFromPixels(
                fullPixels, fboWidth, fboHeight, lyricsCenterFrac.coerceIn(0.06f, 0.94f), halfBandFrac = 0.10f
            )
            adjMetaLuma = (rawMetaLuma * dimFactor).coerceIn(0f, 1f)
            adjLyrLuma = (rawLyrLuma * dimFactor).coerceIn(0f, 1f)
        }

        return FarFboPaletteSample(
            dynamicColor = dynColor,
            vibrantHaloColor = haloColor,
            text3Colors = text3,
            orbColors = orbs,
            metadataBgLuma = adjMetaLuma,
            lyricsBgLuma = adjLyrLuma
        )
    }
}
