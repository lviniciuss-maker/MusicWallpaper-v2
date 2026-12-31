package com.lucasvinicius.musicwallpaper2

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class LyricsRenderRequest(
    val lines: List<LyricLine>,
    val activeIndices: List<Int>,
    val effectiveIdx: Int,
    val posMs: Long,
    val surfaceWidth: Int,
    val displayMetrics: DisplayMetrics,
    val fontStyle: Int,
    val textSizePercent: Int,
    val widthPercent: Int,
    val alignmentMode: Int,
    val layoutLines: Int,
    val glowMode: Int,
    val vibrantHaloColor: Int,
    val bgLuma: Float,
    val allowKaraoke: Boolean,
    val syllableAnimMode: Int,
    val karaokeTailMs: Long,
    val isAnyKaraokeFrame: Boolean,
    val isTransitioning: Boolean,
    val transEase: Float,
    val slideDirection: Float
)

internal data class LyricsRenderOutput(
    val bitmap: Bitmap,
    val texWidth: Int,
    val texHeight: Int,
    val renderedHeightPx: Float
)

internal class LyricsOverlayRenderer {

    private data class LyricGlowCacheEntry(
        val key: String,
        val bitmap: Bitmap,
        val padX: Int,
        val padY: Int
    )

    private data class LyricWaveGlyph(
        val row: Int,
        val text: String,
        val x: Float,
        val advance: Float,
        val baselineY: Float,
        val lineTop: Float,
        val lineBottom: Float,
        val pivotX: Float,
        val pivotY: Float,
        val startMs: Long,
        val animDurMs: Long,
        val isFirstInRow: Boolean,
        val isLastInRow: Boolean
    )

    private data class LyricWaveLayoutEntry(
        val key: String,
        val glyphs: List<LyricWaveGlyph>,
        val lineCount: Int,
        val layoutHeight: Int
    )

    private val lyricsGlowCache = LinkedHashMap<String, LyricGlowCacheEntry>(8, 0.75f, true)
    private val lyricsWaveLayoutCache = LinkedHashMap<String, LyricWaveLayoutEntry>(8, 0.75f, true)

    private val lyricsGlowRevealMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val lyricsGlowBlitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Pool reutilizável de TextPaints (zero alocação de Paint por frame)
    private val prevPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val nextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val activeLinePaintPool = Array(2) { TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) }
    private val bgVocalPaintPool = Array(6) { TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) }
    private val sungPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val glyphPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val glowBuildPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    // Bitmap + Canvas reutilizáveis para a textura de letras (zero alocação de Bitmap por frame)
    private var reusableBitmap: Bitmap? = null
    private var reusableCanvas: Canvas? = null

    fun clearCache() {
        for (entry in lyricsGlowCache.values) {
            try {
                if (!entry.bitmap.isRecycled) entry.bitmap.recycle()
            } catch (_: Throwable) {}
        }
        lyricsGlowCache.clear()
        lyricsWaveLayoutCache.clear()
    }

    fun release() {
        clearCache()
        try {
            val bmp = reusableBitmap
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        } catch (_: Throwable) {}
        reusableBitmap = null
        reusableCanvas = null
    }

    private fun acquireReusableCanvas(targetW: Int, texH: Int): Pair<Bitmap, Canvas> {
        val existing = reusableBitmap
        if (existing != null && !existing.isRecycled && existing.width == targetW && existing.height == texH) {
            existing.eraseColor(Color.TRANSPARENT)
            val c = reusableCanvas ?: Canvas(existing).also { reusableCanvas = it }
            return Pair(existing, c)
        }
        try {
            if (existing != null && !existing.isRecycled) {
                existing.recycle()
            }
        } catch (_: Throwable) {}
        val freshBmp = Bitmap.createBitmap(targetW, texH, Bitmap.Config.ARGB_8888)
        val freshCanvas = Canvas(freshBmp)
        reusableBitmap = freshBmp
        reusableCanvas = freshCanvas
        return Pair(freshBmp, freshCanvas)
    }

    private fun getOrBuildLyricGlowEntry(
        displayText: String,
        boxWidthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        textSizePx: Float,
        typeface: Typeface,
        letterSpacing: Float,
        fontStyle: Int,
        haloColor: Int,
        glowMode: Int,
        density: Float,
        isBgVocal: Boolean
    ): LyricGlowCacheEntry? {
        if (glowMode == 0 || displayText.isEmpty() || boxWidthPx <= 0) return null
        val isMonoCover = CoverPaletteExtractor.isHaloColorMonochrome(haloColor)
        val monoAtten = if (isMonoCover) 0.50f else 1.0f
        val resolvedHalo = CoverPaletteExtractor.clampVibrantHaloColor(haloColor, glowMode)
        val cacheKey = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${textSizePx.toInt()}|$fontStyle|$resolvedHalo|$glowMode|$isMonoCover|$isBgVocal"
        val cached = lyricsGlowCache[cacheKey]
        if (cached != null && !cached.bitmap.isRecycled) {
            return cached
        }
        return try {
            val strengthScale = if (isBgVocal) 0.78f else 1.0f
            val (outerDp, coreDp, baseOuterA, baseCoreA) = when (glowMode) {
                1 -> floatArrayOf(9.0f, 3.6f, 118f, 105f)
                2 -> floatArrayOf(13.0f, 5.0f, 152f, 135f)
                else -> floatArrayOf(17.5f, 6.2f, 186f, 165f)
            }
            val outerRadius = (outerDp * density * strengthScale).coerceAtLeast(1f)
            val coreRadius = (coreDp * density * strengthScale).coerceAtLeast(1f)
            val outerAlpha = (baseOuterA * strengthScale * monoAtten).toInt().coerceIn(0, 225)
            val coreAlpha = (baseCoreA * strengthScale * monoAtten).toInt().coerceIn(0, 210)
            // Padding generoso (~1.95x o raio externo) para o blur esmaecer até zero sem nunca cortar em borda reta
            val padX = (outerRadius * 1.95f).toInt().coerceIn((16f * density).toInt(), (64f * density).toInt())
            val padY = (outerRadius * 1.95f).toInt().coerceIn((16f * density).toInt(), (64f * density).toInt())

            val hr = Color.red(resolvedHalo)
            val hg = Color.green(resolvedHalo)
            val hb = Color.blue(resolvedHalo)

            glowBuildPaint.apply {
                reset()
                isAntiAlias = true
                isSubpixelText = true
                textSize = textSizePx
                this.typeface = typeface
                this.letterSpacing = letterSpacing
                color = Color.argb(outerAlpha, hr, hg, hb)
                maskFilter = BlurMaskFilter(outerRadius, BlurMaskFilter.Blur.NORMAL)
            }
            val outerLayout = buildStaticLayout(displayText, glowBuildPaint, boxWidthPx, alignment, maxLines)
            val bmpW = (boxWidthPx + padX * 2).coerceIn(16, 2048)
            val bmpH = (outerLayout.height + padY * 2).coerceIn(16, 1280)
            val glowBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val glowCanvas = Canvas(glowBmp)

            glowCanvas.save()
            glowCanvas.translate(padX.toFloat(), padY.toFloat())
            // 1. Halo externo suave (degradê orgânico sem platô opaco)
            outerLayout.draw(glowCanvas)
            // 2. Núcleo interno macio
            glowBuildPaint.color = Color.argb(coreAlpha, hr, hg, hb)
            glowBuildPaint.maskFilter = BlurMaskFilter(coreRadius, BlurMaskFilter.Blur.NORMAL)
            val coreLayout = buildStaticLayout(displayText, glowBuildPaint, boxWidthPx, alignment, maxLines)
            coreLayout.draw(glowCanvas)
            glowCanvas.restore()
            glowBuildPaint.maskFilter = null

            while (lyricsGlowCache.size >= 6) {
                val oldestKey = lyricsGlowCache.entries.firstOrNull()?.key ?: break
                val removed = lyricsGlowCache.remove(oldestKey)
                if (removed != null && !removed.bitmap.isRecycled) {
                    removed.bitmap.recycle()
                }
            }
            LyricGlowCacheEntry(cacheKey, glowBmp, padX, padY).also {
                lyricsGlowCache[cacheKey] = it
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun getOrBuildLyricWaveLayout(
        displayText: String,
        baseLayout: StaticLayout,
        measurePaint: TextPaint,
        words: List<LyricWord>,
        boxWidthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        fontStyle: Int,
        locale: Locale,
        isBgVocal: Boolean
    ): LyricWaveLayoutEntry {
        val firstStart = words.firstOrNull()?.startMs ?: 0L
        val lastEnd = words.lastOrNull()?.endMs ?: 0L
        val cacheKey = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${measurePaint.textSize.toInt()}|$fontStyle|$firstStart|$lastEnd|$isBgVocal"
        lyricsWaveLayoutCache[cacheKey]?.let { return it }

        val textLen = displayText.length
        val charSylId = IntArray(textLen) { -1 }
        val sylStarts = ArrayList<Long>(words.size * 2 + 2)
        val sylEnds = ArrayList<Long>(words.size * 2 + 2)

        var cursorChar = 0
        for (wi in words.indices) {
            val word = words[wi]
            val wStart = cursorChar.coerceAtMost(textLen)
            val wEnd = (cursorChar + word.text.length).coerceAtMost(textLen)
            if (word.syllables.isNotEmpty()) {
                for (syl in word.syllables) {
                    val sStart = (wStart + syl.startChar).coerceIn(wStart, wEnd)
                    val sEnd = (wStart + syl.endChar).coerceIn(sStart, wEnd)
                    val sId = sylStarts.size
                    sylStarts.add(syl.startMs)
                    sylEnds.add(syl.endMs.coerceAtLeast(syl.startMs + 60L))
                    for (c in sStart until sEnd) {
                        charSylId[c] = sId
                    }
                }
                // Garante cobertura caso algum caractere da palavra tenha ficado fora das subsílabas
                var fallbackWordSylId = -1
                for (c in wStart until wEnd) {
                    if (charSylId[c] == -1) {
                        if (fallbackWordSylId == -1) {
                            fallbackWordSylId = sylStarts.size
                            sylStarts.add(word.startMs)
                            sylEnds.add(word.endMs.coerceAtLeast(word.startMs + 60L))
                        }
                        charSylId[c] = fallbackWordSylId
                    }
                }
            } else {
                val sId = sylStarts.size
                sylStarts.add(word.startMs)
                sylEnds.add(word.endMs.coerceAtLeast(word.startMs + 60L))
                for (c in wStart until wEnd) {
                    charSylId[c] = sId
                }
            }
            cursorChar += word.text.length
            if (wi < words.lastIndex) {
                if (cursorChar < textLen && charSylId[cursorChar] == -1) {
                    charSylId[cursorChar] = (sylStarts.size - 1).coerceAtLeast(0)
                }
                cursorChar += 1
            }
        }
        if (sylStarts.isNotEmpty()) {
            var lastValidId = 0
            for (c in 0 until textLen) {
                if (charSylId[c] >= 0) {
                    lastValidId = charSylId[c]
                } else {
                    charSylId[c] = lastValidId
                }
            }
        }

        // Pré-segmenta grafemas com BreakIterator por linha visual do StaticLayout preservando kerning e acentos/emojis
        val rawRowGlyphs = ArrayList<MutableList<Triple<Int, Int, Int>>>(baseLayout.lineCount)
        val sylGlyphTotal = IntArray(sylStarts.size.coerceAtLeast(1))
        val breakIter = BreakIterator.getCharacterInstance(locale)

        for (row in 0 until baseLayout.lineCount) {
            val rowStart = baseLayout.getLineStart(row)
            val rowEnd = baseLayout.getLineEnd(row)
            val rowText = displayText.substring(rowStart, rowEnd)
            breakIter.setText(rowText)
            val rowList = ArrayList<Triple<Int, Int, Int>>(rowText.length)
            var start = breakIter.first()
            var end = breakIter.next()
            while (end != BreakIterator.DONE) {
                val seg = rowText.substring(start, end)
                if (seg.isNotBlank()) {
                    val globalStart = (rowStart + start).coerceIn(0, (textLen - 1).coerceAtLeast(0))
                    val sId = if (sylStarts.isNotEmpty()) charSylId[globalStart].coerceIn(0, sylStarts.lastIndex) else 0
                    val idxInSyl = sylGlyphTotal[sId]
                    sylGlyphTotal[sId] = idxInSyl + 1
                    rowList.add(Triple(start, end, (sId shl 12) or (idxInSyl and 0xFFF)))
                }
                start = end
                end = breakIter.next()
            }
            rawRowGlyphs.add(rowList)
        }

        val fm = measurePaint.fontMetrics
        val glyphs = ArrayList<LyricWaveGlyph>(textLen)
        for (row in 0 until baseLayout.lineCount) {
            val rowStart = baseLayout.getLineStart(row)
            val rowEnd = baseLayout.getLineEnd(row)
            val rowText = displayText.substring(rowStart, rowEnd)
            val lineLeft = baseLayout.getLineLeft(row)
            val baselineY = baseLayout.getLineBaseline(row).toFloat()
            val lineTop = baseLayout.getLineTop(row).toFloat()
            val lineBottom = baseLayout.getLineBottom(row).toFloat()
            val pivotY = baselineY + (fm.ascent + fm.descent) * 0.42f
            val isRtl = baseLayout.getParagraphDirection(row) < 0
            val rowList = rawRowGlyphs[row]

            for (gi in rowList.indices) {
                val (localStart, localEnd, packedSyl) = rowList[gi]
                val sId = (packedSyl ushr 12).coerceIn(0, (sylStarts.size - 1).coerceAtLeast(0))
                val idxInSyl = packedSyl and 0xFFF
                val glyphStr = rowText.substring(localStart, localEnd)

                val charX: Float
                val advance: Float
                if (!isRtl) {
                    val prefixW = if (localStart > 0) measurePaint.measureText(rowText, 0, localStart) else 0f
                    val nextPrefixW = measurePaint.measureText(rowText, 0, localEnd)
                    charX = lineLeft + prefixW
                    advance = (nextPrefixW - prefixW).coerceAtLeast(measurePaint.measureText(glyphStr))
                } else {
                    val gStart = (rowStart + localStart).coerceIn(0, textLen)
                    val gEnd = (rowStart + localEnd).coerceIn(gStart, textLen)
                    val x0 = baseLayout.getPrimaryHorizontal(gStart)
                    val x1 = if (gEnd < rowEnd) baseLayout.getPrimaryHorizontal(gEnd) else baseLayout.getLineLeft(row)
                    charX = min(x0, x1)
                    advance = abs(x1 - x0).coerceAtLeast(measurePaint.measureText(glyphStr))
                }

                val sylStartMs = sylStarts.getOrElse(sId) { 0L }
                val sylEndMs = sylEnds.getOrElse(sId) { sylStartMs + 180L }
                val sylDurMs = (sylEndMs - sylStartMs).coerceAtLeast(60L)
                val charsInSyl = sylGlyphTotal.getOrElse(sId) { 1 }.coerceAtLeast(1)
                val staggerMs = if (charsInSyl > 1) {
                    min(28f, (sylDurMs * 0.56f) / (charsInSyl - 1).toFloat())
                } else {
                    0f
                }
                val charStartMs = sylStartMs + (idxInSyl * staggerMs).toLong()
                val animDurMs = (sylDurMs * 0.72f).toLong().coerceIn(130L, 230L)

                glyphs.add(
                    LyricWaveGlyph(
                        row = row,
                        text = glyphStr,
                        x = charX,
                        advance = advance,
                        baselineY = baselineY,
                        lineTop = lineTop,
                        lineBottom = lineBottom,
                        pivotX = charX + advance * 0.5f,
                        pivotY = pivotY,
                        startMs = charStartMs,
                        animDurMs = animDurMs,
                        isFirstInRow = (gi == 0),
                        isLastInRow = (gi == rowList.lastIndex)
                    )
                )
            }
        }

        while (lyricsWaveLayoutCache.size >= 8) {
            val oldestKey = lyricsWaveLayoutCache.entries.firstOrNull()?.key ?: break
            lyricsWaveLayoutCache.remove(oldestKey)
        }
        return LyricWaveLayoutEntry(
            key = cacheKey,
            glyphs = glyphs,
            lineCount = baseLayout.lineCount,
            layoutHeight = baseLayout.height
        ).also {
            lyricsWaveLayoutCache[cacheKey] = it
        }
    }

    private fun evaluateZoomWaveCurve(uRaw: Float, fontSizePx: Float): Triple<Float, Float, Float> {
        val u = uRaw.coerceIn(0f, 1f)
        // 1. Opacidade: sobe suavemente de 0.32 (próximas palavras) -> 1.0 (cantada)
        val aLin = (u / 0.54f).coerceIn(0f, 1f)
        val alphaEase = aLin * aLin * (3f - 2f * aLin)
        val alphaFrac = 0.32f + 0.68f * alphaEase
        // 2. Escala (pop suave): 0.90 -> 1.10 -> 1.0
        val scale = if (u < 0.52f) {
            val p = (u / 0.52f).coerceIn(0f, 1f)
            val inv = 1f - p
            val easeOut = 1f - inv * inv * inv
            0.90f + (1.10f - 0.90f) * easeOut
        } else {
            val p = ((u - 0.52f) / 0.48f).coerceIn(0f, 1f)
            val settle = p * p * (3f - 2f * p)
            1.10f + (1.00f - 1.10f) * settle
        }
        // 3. Leve elevação vertical (+5.5% da altura da fonte -> 0)
        val invY = 1f - u
        val offsetY = (invY * invY * invY) * (fontSizePx * 0.055f)
        return Triple(alphaFrac, scale, offsetY)
    }

    private fun drawSoftRevealedGlowRow(
        canvas: Canvas,
        glowEntry: LyricGlowCacheEntry,
        boxWidthPx: Int,
        layoutHeight: Int,
        rowTop: Float,
        rowBot: Float,
        isFirstRow: Boolean,
        isLastRow: Boolean,
        nextRowAlsoSung: Boolean,
        fullRow: Boolean,
        splitX: Float,
        isRtl: Boolean,
        featherPx: Float,
        glowAlpha: Int
    ) {
        val padX = glowEntry.padX.toFloat()
        val padY = glowEntry.padY.toFloat()
        val glowLeft = -padX
        val glowRight = boxWidthPx.toFloat() + padX
        val clipTop = if (isFirstRow) -padY else rowTop
        val softBottomExtend = if (!isLastRow && !nextRowAlsoSung) padY * 0.65f else 0f
        val clipBot = if (isLastRow) (layoutHeight.toFloat() + padY) else (rowBot + softBottomExtend)

        lyricsGlowBlitPaint.alpha = glowAlpha.coerceIn(0, 255)
        val needsHorizontalFade = !fullRow
        val needsVerticalFade = (!isLastRow && !nextRowAlsoSung && softBottomExtend > 1f)

        if (!needsHorizontalFade && !needsVerticalFade) {
            canvas.save()
            canvas.clipRect(glowLeft, clipTop, glowRight, clipBot)
            canvas.drawBitmap(glowEntry.bitmap, -padX, -padY, lyricsGlowBlitPaint)
            canvas.restore()
            return
        }

        val layerId = canvas.saveLayer(glowLeft, clipTop, glowRight, clipBot, null)
        canvas.drawBitmap(glowEntry.bitmap, -padX, -padY, lyricsGlowBlitPaint)
        if (needsHorizontalFade) {
            val glowFeather = max(featherPx * 1.55f, padX * 0.85f).coerceAtLeast(14f)
            lyricsGlowRevealMaskPaint.shader = if (!isRtl) {
                LinearGradient(
                    splitX - glowFeather * 0.70f,
                    0f,
                    splitX + glowFeather * 0.55f,
                    0f,
                    Color.BLACK,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    splitX + glowFeather * 0.70f,
                    0f,
                    splitX - glowFeather * 0.55f,
                    0f,
                    Color.BLACK,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(glowLeft, clipTop, glowRight, clipBot, lyricsGlowRevealMaskPaint)
            lyricsGlowRevealMaskPaint.shader = null
        }
        if (needsVerticalFade) {
            lyricsGlowRevealMaskPaint.shader = LinearGradient(
                0f,
                rowBot - 4f,
                0f,
                clipBot,
                Color.BLACK,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(glowLeft, clipTop, glowRight, clipBot, lyricsGlowRevealMaskPaint)
            lyricsGlowRevealMaskPaint.shader = null
        }
        canvas.restoreToCount(layerId)
    }

    private fun drawZoomWaveTextLayout(
        canvas: Canvas,
        waveEntry: LyricWaveLayoutEntry,
        baseLayout: StaticLayout,
        basePaint: TextPaint,
        posMs: Long,
        boxWidthPx: Int,
        fullColor: Int,
        featherPx: Float,
        shadowRadius: Float,
        shadowDy: Float,
        shadowAlpha: Int,
        glowEntry: LyricGlowCacheEntry?,
        glowAlpha: Int
    ) {
        val glyphs = waveEntry.glyphs
        if (glyphs.isEmpty()) return

        val baseFullAlpha = Color.alpha(fullColor)
        val baseR = Color.red(fullColor)
        val baseG = Color.green(fullColor)
        val baseB = Color.blue(fullColor)
        val futureR = 216
        val futureG = 220
        val futureB = 228
        val futureAlpha = (baseFullAlpha * 0.32f).toInt().coerceIn(0, 92)
        val futureShadowAlpha = (shadowAlpha * 0.45f).toInt().coerceIn(0, 120)
        val fontSizePx = basePaint.textSize

        // 1. Halo colorido pré-renderizado em cache revelado continuamente por degradê suave (zero recortes quadrados!)
        if (glowEntry != null && !glowEntry.bitmap.isRecycled && glowAlpha > 2) {
            val lineCount = waveEntry.lineCount.coerceAtLeast(1)
            val rowHasStarted = BooleanArray(lineCount)
            val rowAllDone = BooleanArray(lineCount) { true }
            val rowFrontierX = FloatArray(lineCount)
            val rowTopArr = FloatArray(lineCount)
            val rowBotArr = FloatArray(lineCount)
            val rowSeen = BooleanArray(lineCount)

            for (g in glyphs) {
                val r = g.row.coerceIn(0, lineCount - 1)
                if (!rowSeen[r]) {
                    rowSeen[r] = true
                    rowTopArr[r] = g.lineTop
                    rowBotArr[r] = g.lineBottom
                    val isRtlRow = r < baseLayout.lineCount && baseLayout.getParagraphDirection(r) < 0
                    rowFrontierX[r] = if (isRtlRow) (boxWidthPx.toFloat() + glowEntry.padX.toFloat()) else -glowEntry.padX.toFloat()
                }
                val elapsed = posMs - g.startMs
                if (elapsed > 0L) {
                    rowHasStarted[r] = true
                    val u = (elapsed.toFloat() / g.animDurMs.toFloat()).coerceIn(0f, 1f)
                    val smoothU = u * u * (3f - 2f * u)
                    val isRtlRow = r < baseLayout.lineCount && baseLayout.getParagraphDirection(r) < 0
                    if (!isRtlRow) {
                        val gxEnd = g.x + g.advance * smoothU
                        if (gxEnd > rowFrontierX[r]) rowFrontierX[r] = gxEnd
                    } else {
                        val gxStart = g.x + g.advance * (1f - smoothU)
                        if (gxStart < rowFrontierX[r]) rowFrontierX[r] = gxStart
                    }
                    if (elapsed < g.animDurMs) {
                        rowAllDone[r] = false
                    }
                } else {
                    rowAllDone[r] = false
                }
            }

            for (r in 0 until lineCount) {
                if (!rowSeen[r] || !rowHasStarted[r]) break
                val isRtlRow = r < baseLayout.lineCount && baseLayout.getParagraphDirection(r) < 0
                val nextRowSung = (r + 1 < lineCount) && rowHasStarted[r + 1]
                drawSoftRevealedGlowRow(
                    canvas = canvas,
                    glowEntry = glowEntry,
                    boxWidthPx = boxWidthPx,
                    layoutHeight = waveEntry.layoutHeight,
                    rowTop = rowTopArr[r],
                    rowBot = rowBotArr[r],
                    isFirstRow = (r == 0),
                    isLastRow = (r == lineCount - 1),
                    nextRowAlsoSung = nextRowSung,
                    fullRow = rowAllDone[r],
                    splitX = rowFrontierX[r],
                    isRtl = isRtlRow,
                    featherPx = featherPx,
                    glowAlpha = glowAlpha
                )
            }
        }

        // 2. Caracteres nítidos por cima: futuras palavras em cinza translúcido (~32%) e escala reduzida (0.90x)
        glyphPaint.set(basePaint)
        glyphPaint.shader = null
        glyphPaint.color = Color.argb(baseFullAlpha, baseR, baseG, baseB)

        for (g in glyphs) {
            val elapsed = posMs - g.startMs
            if (elapsed < 0L) {
                // Próximas palavras ainda não cantadas: cinza suave (~32%) e 0.90x de escala na posição fixa
                glyphPaint.color = Color.argb(futureAlpha, futureR, futureG, futureB)
                glyphPaint.setShadowLayer(shadowRadius, 0f, shadowDy, Color.argb(futureShadowAlpha, 0, 0, 0))
                canvas.save()
                canvas.scale(0.90f, 0.90f, g.pivotX, g.pivotY)
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
                canvas.restore()
            } else if (elapsed >= g.animDurMs) {
                glyphPaint.color = Color.argb(baseFullAlpha, baseR, baseG, baseB)
                glyphPaint.setShadowLayer(shadowRadius, 0f, shadowDy, Color.argb(shadowAlpha, 0, 0, 0))
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
            } else {
                val u = (elapsed.toFloat() / g.animDurMs.toFloat()).coerceIn(0f, 1f)
                val (alphaFrac, scale, offsetY) = evaluateZoomWaveCurve(u, fontSizePx)
                val colorBlend = ((alphaFrac - 0.32f) / 0.68f).coerceIn(0f, 1f)
                val gr = (futureR + (baseR - futureR) * colorBlend).toInt().coerceIn(0, 255)
                val gg = (futureG + (baseG - futureG) * colorBlend).toInt().coerceIn(0, 255)
                val gb = (futureB + (baseB - futureB) * colorBlend).toInt().coerceIn(0, 255)
                val gAlpha = (baseFullAlpha * alphaFrac).toInt().coerceIn(0, 255)
                val gShadowAlpha = (futureShadowAlpha + (shadowAlpha - futureShadowAlpha) * colorBlend).toInt().coerceIn(0, 255)
                glyphPaint.color = Color.argb(gAlpha, gr, gg, gb)
                glyphPaint.setShadowLayer(shadowRadius, 0f, shadowDy, Color.argb(gShadowAlpha, 0, 0, 0))
                canvas.save()
                canvas.translate(0f, offsetY)
                canvas.scale(scale, scale, g.pivotX, g.pivotY)
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
                canvas.restore()
            }
        }
    }

    private fun drawKaraokeTextLayout(
        canvas: Canvas,
        displayText: String,
        baseLayout: StaticLayout,
        basePaint: TextPaint,
        words: List<LyricWord>,
        posMs: Long,
        boxWidthPx: Int,
        boxLeftPx: Int,
        sideMarginPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        fullColor: Int,
        transparentColor: Int,
        featherPx: Float,
        shadowRadius: Float,
        shadowDy: Float,
        shadowAlpha: Int,
        useExtraHalo: Boolean,
        glowEntry: LyricGlowCacheEntry?,
        glowAlpha: Int
    ) {
        var totalSungChars = 0f
        if (words.isNotEmpty() && displayText.isNotEmpty()) {
            var cursorChar = 0
            for (wi in words.indices) {
                val word = words[wi]
                val wordLen = word.text.length
                if (posMs >= word.endMs) {
                    cursorChar += wordLen
                    totalSungChars = cursorChar.toFloat()
                    if (wi < words.lastIndex) {
                        cursorChar += 1
                        totalSungChars = cursorChar.toFloat()
                    }
                } else if (posMs > word.startMs) {
                    totalSungChars = cursorChar.toFloat() + word.charsSungAt(posMs)
                    break
                } else {
                    totalSungChars = cursorChar.toFloat()
                    break
                }
            }
        }
        val clampedSung = totalSungChars.coerceIn(0f, displayText.length.toFloat())

        // 1. Halo colorido pré-renderizado em cache (atrás do texto, revelado suavemente junto com o sweep)
        if (glowEntry != null && !glowEntry.bitmap.isRecycled && clampedSung > 0.001f && glowAlpha > 2) {
            val lastRow = baseLayout.lineCount - 1
            for (row in 0 until baseLayout.lineCount) {
                val rowStart = baseLayout.getLineStart(row)
                val rowEnd = baseLayout.getLineEnd(row)
                if (clampedSung <= rowStart.toFloat()) break
                val fullRow = clampedSung >= rowEnd.toFloat()
                val nextRowSung = (row + 1 < baseLayout.lineCount) && (clampedSung > baseLayout.getLineStart(row + 1).toFloat())
                val isRtl = baseLayout.getParagraphDirection(row) < 0
                val splitX = if (fullRow) {
                    0f
                } else {
                    val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                    val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                    val x0 = baseLayout.getPrimaryHorizontal(wholeIdx)
                    val nextIdx = (wholeIdx + 1).coerceAtMost(displayText.length)
                    val x1 = if (nextIdx < rowEnd) {
                        baseLayout.getPrimaryHorizontal(nextIdx)
                    } else {
                        baseLayout.getLineRight(row)
                    }
                    x0 + (x1 - x0) * frac
                }
                drawSoftRevealedGlowRow(
                    canvas = canvas,
                    glowEntry = glowEntry,
                    boxWidthPx = boxWidthPx,
                    layoutHeight = baseLayout.height,
                    rowTop = baseLayout.getLineTop(row).toFloat(),
                    rowBot = baseLayout.getLineBottom(row).toFloat(),
                    isFirstRow = (row == 0),
                    isLastRow = (row == lastRow),
                    nextRowAlsoSung = nextRowSung,
                    fullRow = fullRow,
                    splitX = splitX,
                    isRtl = isRtl,
                    featherPx = featherPx,
                    glowAlpha = glowAlpha
                )
                if (!fullRow) break
            }
        }

        // 2. Sílabas futuras / base translúcida com micro-sombra escura sutil
        if (useExtraHalo) {
            baseLayout.draw(canvas)
        }
        baseLayout.draw(canvas)

        if (words.isEmpty() || displayText.isEmpty() || clampedSung <= 0.001f) return

        // 3. Sílabas cantadas nítidas por cima (com micro-sombra escura sutil quando o halo colorido estiver ativo)
        sungPaint.set(basePaint)
        sungPaint.shader = null
        sungPaint.color = fullColor
        if (glowEntry != null) {
            sungPaint.clearShadowLayer()
        } else {
            sungPaint.setShadowLayer(shadowRadius, 0f, shadowDy, Color.argb(shadowAlpha, 0, 0, 0))
        }

        for (row in 0 until baseLayout.lineCount) {
            val rowStart = baseLayout.getLineStart(row)
            val rowEnd = baseLayout.getLineEnd(row)
            if (clampedSung <= rowStart.toFloat()) break

            val rowTop = baseLayout.getLineTop(row).toFloat() - 4f
            val rowBot = baseLayout.getLineBottom(row).toFloat() + 4f

            if (clampedSung >= rowEnd.toFloat()) {
                sungPaint.shader = null
                val fullRowLayout = buildStaticLayout(displayText, sungPaint, boxWidthPx, alignment, maxLines)
                canvas.save()
                canvas.clipRect((-boxLeftPx).toFloat(), rowTop, (boxWidthPx + sideMarginPx).toFloat(), rowBot)
                fullRowLayout.draw(canvas)
                canvas.restore()
            } else {
                val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                val x0 = baseLayout.getPrimaryHorizontal(wholeIdx)
                val nextIdx = (wholeIdx + 1).coerceAtMost(displayText.length)
                val x1 = if (nextIdx < rowEnd) {
                    baseLayout.getPrimaryHorizontal(nextIdx)
                } else {
                    baseLayout.getLineRight(row)
                }
                val splitX = x0 + (x1 - x0) * frac
                val isRtl = baseLayout.getParagraphDirection(row) < 0
                sungPaint.shader = if (!isRtl) {
                    LinearGradient(
                        splitX - featherPx,
                        0f,
                        splitX + featherPx * 0.35f,
                        0f,
                        fullColor,
                        transparentColor,
                        Shader.TileMode.CLAMP
                    )
                } else {
                    LinearGradient(
                        splitX + featherPx,
                        0f,
                        splitX - featherPx * 0.35f,
                        0f,
                        fullColor,
                        transparentColor,
                        Shader.TileMode.CLAMP
                    )
                }
                val sweepLayout = buildStaticLayout(displayText, sungPaint, boxWidthPx, alignment, maxLines)
                canvas.save()
                canvas.clipRect((-boxLeftPx).toFloat(), rowTop, (boxWidthPx + sideMarginPx).toFloat(), rowBot)
                sweepLayout.draw(canvas)
                canvas.restore()
                sungPaint.shader = null
                break
            }
        }
    }

    fun renderLyricsFrame(req: LyricsRenderRequest): LyricsRenderOutput? {
        return try {
            val lines = req.lines
            val activeIndices = req.activeIndices
            val effectiveIdx = req.effectiveIdx
            val posMs = req.posMs
            val targetW = req.surfaceWidth.coerceIn(320, 2048)

            val (typefaces, fontLetterSpacing, useUppercase) = resolveFontSpec(req.fontStyle)
            val (activeTypeface, secondaryTypeface) = typefaces
            val locale = Locale.getDefault()

            val texScale = targetW.toFloat() / req.surfaceWidth.coerceAtLeast(1).toFloat()
            val dm = req.displayMetrics
            val density = dm.density * texScale
            val scale = req.textSizePercent / 100f
            val activeSp = 18.5f * scale
            val secondarySp = activeSp * 0.82f
            val bgSp = activeSp * 0.78f
            val minLyrMarginDp = when (req.glowMode) {
                3 -> 32f
                2 -> 28f
                else -> 24f
            }
            val sideMarginPx = (minLyrMarginDp * density).toInt().coerceAtLeast(8)
            val availWidthPx = (targetW - sideMarginPx * 2).coerceAtLeast(64)
            val boxWidthPx = (availWidthPx * (req.widthPercent / 100f)).toInt().coerceAtLeast(64)
            val padVPx = (10f * density).toInt().coerceAtLeast(4)
            val lineGapPx = (6f * density).toInt().coerceAtLeast(3)
            val bgGapPx = (3f * density).toInt().coerceAtLeast(2)

            // Se houver 2 linhas ativas simultâneas, não duplica o verso anterior
            val hasDualActive = activeIndices.size == 2
            val firstActiveIdx = activeIndices.firstOrNull() ?: effectiveIdx
            val lastActiveIdx = activeIndices.lastOrNull() ?: effectiveIdx
            val prevLine = if (!hasDualActive && req.layoutLines == 3 && firstActiveIdx - 1 in lines.indices) {
                lines[firstActiveIdx - 1]
            } else null
            val nextLine = if (req.layoutLines >= 2) {
                val nextIdx = if (effectiveIdx < 0) 0 else lastActiveIdx + 1
                if (nextIdx in lines.indices) lines[nextIdx] else null
            } else null

            // Inversão de dueto (isOppositeVoice): só inverte de lado quando largura >= 85%
            val allowOppositeFlip = (req.widthPercent >= 85)
            fun resolveAlignmentForVoice(isOppositeVoice: Boolean): Layout.Alignment {
                return when {
                    allowOppositeFlip && isOppositeVoice && req.alignmentMode == 0 -> Layout.Alignment.ALIGN_OPPOSITE
                    allowOppositeFlip && isOppositeVoice && req.alignmentMode == 2 -> Layout.Alignment.ALIGN_NORMAL
                    req.alignmentMode == 0 -> Layout.Alignment.ALIGN_NORMAL
                    req.alignmentMode == 2 -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_CENTER
                }
            }
            fun resolveBoxLeft(al: Layout.Alignment): Int {
                return when (al) {
                    Layout.Alignment.ALIGN_NORMAL -> sideMarginPx
                    Layout.Alignment.ALIGN_OPPOSITE -> targetW - sideMarginPx - boxWidthPx
                    else -> sideMarginPx + (availWidthPx - boxWidthPx) / 2
                }
            }

            val activeMaxLines = if (req.widthPercent <= 70) 3 else 2
            val secondaryMaxLines = if (req.widthPercent <= 70 && req.layoutLines <= 2) 2 else 1

            // Cor do texto nas letras: branco padrão ou branco puro para o gradiente animado no shader GPU
            val baseAccentColor = Color.WHITE
            val baseR = Color.red(baseAccentColor)
            val baseG = Color.green(baseAccentColor)
            val baseB = Color.blue(baseAccentColor)

            val bgLuma = req.bgLuma.coerceIn(0f, 1f)
            val brightBoost = ((bgLuma - 0.42f) / 0.34f).coerceIn(0f, 1f)
            val useExtraHalo = brightBoost > 0.25f

            val activeAlpha = if (!req.isTransitioning) {
                255
            } else if (req.isAnyKaraokeFrame) {
                (210f + 45f * req.transEase).toInt().coerceIn(0, 255)
            } else {
                (120f + 135f * req.transEase).toInt().coerceIn(0, 255)
            }
            val karaokeUnsungAlpha = if (!req.isTransitioning) {
                90
            } else {
                (74f + 16f * req.transEase).toInt().coerceIn(0, 255)
            }
            val prevAlpha = if (!req.isTransitioning) {
                90
            } else if (req.slideDirection >= 0f) {
                (210f - 120f * req.transEase).toInt().coerceIn(0, 255)
            } else {
                (90f * req.transEase).toInt().coerceIn(0, 255)
            }
            val nextAlpha = if (!req.isTransitioning) {
                115
            } else if (req.slideDirection >= 0f) {
                (115f * req.transEase).toInt().coerceIn(0, 255)
            } else {
                (210f - 95f * req.transEase).toInt().coerceIn(0, 255)
            }
            val bgActiveAlpha = (activeAlpha * 0.74f).toInt().coerceIn(0, 255)
            val bgUnsungAlpha = (karaokeUnsungAlpha * 0.82f).toInt().coerceIn(0, 255)

            val fullColor = Color.argb(activeAlpha, baseR, baseG, baseB)
            val karaokeUnsungColor = Color.argb(karaokeUnsungAlpha, baseR, baseG, baseB)
            val bgFullColor = Color.argb(bgActiveAlpha, baseR, baseG, baseB)
            val bgUnsungColor = Color.argb(bgUnsungAlpha, baseR, baseG, baseB)
            val transparentColor = Color.argb(0, baseR, baseG, baseB)
            val nextColor = Color.argb(nextAlpha, baseR, baseG, baseB)
            val prevColor = Color.argb(prevAlpha, baseR, baseG, baseB)

            val activeSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, activeSp, dm) * texScale
            val secondarySizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, secondarySp, dm) * texScale
            val bgSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, bgSp, dm) * texScale

            val prevShadowAlpha = ((150f + 50f * brightBoost) * (prevAlpha / 90f).coerceIn(0f, 1.3f)).toInt().coerceIn(0, 225)
            val nextShadowAlpha = ((160f + 50f * brightBoost) * (nextAlpha / 115f).coerceIn(0f, 1.25f)).toInt().coerceIn(0, 225)
            val activeShadowAlpha = ((195f + 55f * brightBoost) * (activeAlpha / 255f).coerceIn(0.45f, 1f)).toInt().coerceIn(0, 250)
            val bgShadowAlpha = ((165f + 55f * brightBoost) * (bgActiveAlpha / 200f).coerceIn(0.45f, 1f)).toInt().coerceIn(0, 230)

            val hasLyricsColorGlow = (req.glowMode != 0)
            // Micro-sombra escura super justa (1.2-2.0 px) quando o halo colorido está ativo
            val activeShadowRadius = if (hasLyricsColorGlow) (1.4f + 0.6f * brightBoost) else (5.0f + 4.5f * brightBoost) * density
            val activeShadowDy = if (hasLyricsColorGlow) 0.9f else (1.6f + 0.6f * brightBoost) * density
            val secShadowRadius = (3.5f + 3.5f * brightBoost) * density
            val secShadowDy = (1.2f + 0.5f * brightBoost) * density
            val bgShadowRadius = if (hasLyricsColorGlow) (1.2f + 0.5f * brightBoost) else (3.8f + 3.5f * brightBoost) * density
            val bgShadowDy = if (hasLyricsColorGlow) 0.8f else (1.2f + 0.5f * brightBoost) * density

            prevPaint.apply {
                shader = null
                color = prevColor
                textSize = secondarySizePx
                typeface = secondaryTypeface
                letterSpacing = fontLetterSpacing
                setShadowLayer(secShadowRadius, 0f, secShadowDy, Color.argb(prevShadowAlpha, 0, 0, 0))
            }
            nextPaint.apply {
                shader = null
                color = nextColor
                textSize = secondarySizePx
                typeface = secondaryTypeface
                letterSpacing = fontLetterSpacing
                setShadowLayer(secShadowRadius, 0f, secShadowDy, Color.argb(nextShadowAlpha, 0, 0, 0))
            }

            fun fmtText(raw: String): String = if (useUppercase) raw.uppercase(locale) else raw

            val prevAlignment = resolveAlignmentForVoice(prevLine?.isOppositeVoice == true)
            val nextAlignment = resolveAlignmentForVoice(nextLine?.isOppositeVoice == true)
            val prevLayout = prevLine?.text?.takeIf { it.isNotBlank() }?.let {
                buildStaticLayout(fmtText(it), prevPaint, boxWidthPx, prevAlignment, secondaryMaxLines)
            }
            val nextLayout = nextLine?.text?.takeIf { it.isNotBlank() }?.let {
                buildStaticLayout(fmtText(it), nextPaint, boxWidthPx, nextAlignment, secondaryMaxLines)
            }

            // Pré-monta layouts das 1 ou 2 linhas ativas + seus backing vocals (x-bg)
            val preparedActiveLines = ArrayList<Triple<LyricLine, StaticLayout, Pair<TextPaint, Layout.Alignment>>>(2)
            val preparedActiveTexts = ArrayList<String>(2)
            val preparedActiveKaraoke = ArrayList<Boolean>(2)
            val preparedBgsPerLine = ArrayList<List<Pair<LyricBackgroundVocal, Triple<String, StaticLayout, TextPaint>>>>(2)

            var bgPaintCursor = 0
            for (slotIdx in activeIndices.indices) {
                val aIdx = activeIndices[slotIdx]
                val line = lines[aIdx]
                val dispText = fmtText(line.text).takeIf { it.isNotBlank() } ?: continue
                val lineKaraoke = req.allowKaraoke && line.isWordSynced && posMs in line.timeMs..(line.endMs + req.karaokeTailMs)
                val lineAlignment = resolveAlignmentForVoice(line.isOppositeVoice)
                val linePaint = if (slotIdx < activeLinePaintPool.size) {
                    activeLinePaintPool[slotIdx]
                } else {
                    TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
                }.apply {
                    shader = null
                    color = if (lineKaraoke) karaokeUnsungColor else fullColor
                    textSize = activeSizePx
                    typeface = activeTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(activeShadowRadius, 0f, activeShadowDy, Color.argb(activeShadowAlpha, 0, 0, 0))
                }
                val lineLayout = buildStaticLayout(dispText, linePaint, boxWidthPx, lineAlignment, activeMaxLines)
                preparedActiveLines.add(Triple(line, lineLayout, Pair(linePaint, lineAlignment)))
                preparedActiveTexts.add(dispText)
                preparedActiveKaraoke.add(lineKaraoke)

                val visibleBgs = line.backgroundVocals.filter { bg ->
                    bg.text.isNotBlank() && (
                            posMs in (bg.startMs - 180L)..(bg.endMs + 240L) ||
                                    (bg.startMs >= line.timeMs - 150L && bg.endMs <= line.endMs + 250L)
                            )
                }
                val bgEntries = ArrayList<Pair<LyricBackgroundVocal, Triple<String, StaticLayout, TextPaint>>>(visibleBgs.size)
                for (bg in visibleBgs) {
                    val bgDisp = fmtText(bg.text)
                    val bgKaraoke = req.allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + req.karaokeTailMs)
                    val bgPaint = if (bgPaintCursor < bgVocalPaintPool.size) {
                        bgVocalPaintPool[bgPaintCursor++]
                    } else {
                        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
                    }.apply {
                        shader = null
                        color = if (bgKaraoke) bgUnsungColor else bgFullColor
                        textSize = bgSizePx
                        typeface = secondaryTypeface
                        letterSpacing = fontLetterSpacing
                        setShadowLayer(bgShadowRadius, 0f, bgShadowDy, Color.argb(bgShadowAlpha, 0, 0, 0))
                    }
                    val bgLayout = buildStaticLayout(bgDisp, bgPaint, boxWidthPx, lineAlignment, 2)
                    bgEntries.add(Pair(bg, Triple(bgDisp, bgLayout, bgPaint)))
                }
                preparedBgsPerLine.add(bgEntries)
            }

            var contentH = 0
            if (prevLayout != null) contentH += prevLayout.height
            for (i in preparedActiveLines.indices) {
                val (_, aLayout, _) = preparedActiveLines[i]
                if (contentH > 0) contentH += lineGapPx
                contentH += aLayout.height
                for ((_, bgTriple) in preparedBgsPerLine[i]) {
                    contentH += bgGapPx + bgTriple.second.height
                }
            }
            if (nextLayout != null) {
                if (contentH > 0) contentH += lineGapPx
                contentH += nextLayout.height
            }

            if (contentH <= 0) {
                return null
            }

            val lineStepPx = (secondarySizePx * 1.25f + lineGapPx).coerceAtLeast(14f * density)
            val glowPadExtraV = when (req.glowMode) {
                3 -> (32f * density).toInt()
                2 -> (24f * density).toInt()
                1 -> (16f * density).toInt()
                else -> 0
            }
            val extraSlidePadPx = max((lineStepPx * 0.55f).toInt().coerceAtLeast((10f * density).toInt()), glowPadExtraV)
            val slideOffsetPx = if (req.isTransitioning) {
                (1f - req.transEase) * (lineStepPx * 0.48f) * req.slideDirection
            } else {
                0f
            }

            val texH = (contentH + padVPx * 2 + extraSlidePadPx * 2).coerceIn(16, 1280)
            val (bmp, canvas) = acquireReusableCanvas(targetW, texH)
            var drawY = padVPx.toFloat() + extraSlidePadPx.toFloat() + slideOffsetPx
            val featherPx = (18f * texScale).coerceAtLeast(6f)

            if (prevLayout != null) {
                val pLeft = resolveBoxLeft(prevAlignment)
                canvas.save()
                canvas.translate(pLeft.toFloat(), drawY)
                if (useExtraHalo) prevLayout.draw(canvas)
                prevLayout.draw(canvas)
                canvas.restore()
                drawY += prevLayout.height + lineGapPx
            }

            for (i in preparedActiveLines.indices) {
                val (line, aLayout, paintAndAlign) = preparedActiveLines[i]
                val (linePaint, lineAlign) = paintAndAlign
                val dispText = preparedActiveTexts[i]
                val lineKaraoke = preparedActiveKaraoke[i]
                val aLeft = resolveBoxLeft(lineAlign)
                val lineGlowEntry = if (hasLyricsColorGlow) {
                    getOrBuildLyricGlowEntry(
                        displayText = dispText,
                        boxWidthPx = boxWidthPx,
                        alignment = lineAlign,
                        maxLines = activeMaxLines,
                        textSizePx = activeSizePx,
                        typeface = activeTypeface,
                        letterSpacing = fontLetterSpacing,
                        fontStyle = req.fontStyle,
                        haloColor = req.vibrantHaloColor,
                        glowMode = req.glowMode,
                        density = density,
                        isBgVocal = false
                    )
                } else null

                canvas.save()
                canvas.translate(aLeft.toFloat(), drawY)
                if (lineKaraoke && req.syllableAnimMode == 1 && line.words.isNotEmpty()) {
                    val waveEntry = getOrBuildLyricWaveLayout(
                        displayText = dispText,
                        baseLayout = aLayout,
                        measurePaint = linePaint,
                        words = line.words,
                        boxWidthPx = boxWidthPx,
                        alignment = lineAlign,
                        maxLines = activeMaxLines,
                        fontStyle = req.fontStyle,
                        locale = locale,
                        isBgVocal = false
                    )
                    drawZoomWaveTextLayout(
                        canvas = canvas,
                        waveEntry = waveEntry,
                        baseLayout = aLayout,
                        basePaint = linePaint,
                        posMs = posMs,
                        boxWidthPx = boxWidthPx,
                        fullColor = fullColor,
                        featherPx = featherPx,
                        shadowRadius = activeShadowRadius,
                        shadowDy = activeShadowDy,
                        shadowAlpha = activeShadowAlpha,
                        glowEntry = lineGlowEntry,
                        glowAlpha = activeAlpha
                    )
                } else if (lineKaraoke) {
                    drawKaraokeTextLayout(
                        canvas = canvas,
                        displayText = dispText,
                        baseLayout = aLayout,
                        basePaint = linePaint,
                        words = line.words,
                        posMs = posMs,
                        boxWidthPx = boxWidthPx,
                        boxLeftPx = aLeft,
                        sideMarginPx = sideMarginPx,
                        alignment = lineAlign,
                        maxLines = activeMaxLines,
                        fullColor = fullColor,
                        transparentColor = transparentColor,
                        featherPx = featherPx,
                        shadowRadius = activeShadowRadius * 0.92f,
                        shadowDy = activeShadowDy,
                        shadowAlpha = (activeShadowAlpha * 0.90f).toInt().coerceIn(0, 235),
                        useExtraHalo = !hasLyricsColorGlow && useExtraHalo,
                        glowEntry = lineGlowEntry,
                        glowAlpha = activeAlpha
                    )
                } else {
                    if (lineGlowEntry != null && !lineGlowEntry.bitmap.isRecycled && activeAlpha > 2) {
                        lyricsGlowBlitPaint.alpha = activeAlpha.coerceIn(0, 255)
                        canvas.drawBitmap(lineGlowEntry.bitmap, -lineGlowEntry.padX.toFloat(), -lineGlowEntry.padY.toFloat(), lyricsGlowBlitPaint)
                    }
                    if (!hasLyricsColorGlow && useExtraHalo) aLayout.draw(canvas)
                    aLayout.draw(canvas)
                }
                canvas.restore()
                drawY += aLayout.height

                val bgEntries = preparedBgsPerLine[i]
                for ((bg, bgTriple) in bgEntries) {
                    val (bgDisp, bgLayout, bgPaint) = bgTriple
                    drawY += bgGapPx
                    val bgKaraoke = req.allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + req.karaokeTailMs)
                    val bgGlowEntry = if (hasLyricsColorGlow) {
                        getOrBuildLyricGlowEntry(
                            displayText = bgDisp,
                            boxWidthPx = boxWidthPx,
                            alignment = lineAlign,
                            maxLines = 2,
                            textSizePx = bgSizePx,
                            typeface = secondaryTypeface,
                            letterSpacing = fontLetterSpacing,
                            fontStyle = req.fontStyle,
                            haloColor = req.vibrantHaloColor,
                            glowMode = req.glowMode,
                            density = density,
                            isBgVocal = true
                        )
                    } else null
                    canvas.save()
                    canvas.translate(aLeft.toFloat(), drawY)
                    if (bgKaraoke && req.syllableAnimMode == 1 && bg.words.isNotEmpty()) {
                        val bgWaveEntry = getOrBuildLyricWaveLayout(
                            displayText = bgDisp,
                            baseLayout = bgLayout,
                            measurePaint = bgPaint,
                            words = bg.words,
                            boxWidthPx = boxWidthPx,
                            alignment = lineAlign,
                            maxLines = 2,
                            fontStyle = req.fontStyle,
                            locale = locale,
                            isBgVocal = true
                        )
                        drawZoomWaveTextLayout(
                            canvas = canvas,
                            waveEntry = bgWaveEntry,
                            baseLayout = bgLayout,
                            basePaint = bgPaint,
                            posMs = posMs,
                            boxWidthPx = boxWidthPx,
                            fullColor = bgFullColor,
                            featherPx = featherPx * 0.85f,
                            shadowRadius = bgShadowRadius,
                            shadowDy = bgShadowDy,
                            shadowAlpha = bgShadowAlpha,
                            glowEntry = bgGlowEntry,
                            glowAlpha = bgActiveAlpha
                        )
                    } else if (bgKaraoke) {
                        drawKaraokeTextLayout(
                            canvas = canvas,
                            displayText = bgDisp,
                            baseLayout = bgLayout,
                            basePaint = bgPaint,
                            words = bg.words,
                            posMs = posMs,
                            boxWidthPx = boxWidthPx,
                            boxLeftPx = aLeft,
                            sideMarginPx = sideMarginPx,
                            alignment = lineAlign,
                            maxLines = 2,
                            fullColor = bgFullColor,
                            transparentColor = transparentColor,
                            featherPx = featherPx * 0.82f,
                            shadowRadius = bgShadowRadius,
                            shadowDy = bgShadowDy,
                            shadowAlpha = bgShadowAlpha,
                            useExtraHalo = !hasLyricsColorGlow && useExtraHalo,
                            glowEntry = bgGlowEntry,
                            glowAlpha = bgActiveAlpha
                        )
                    } else {
                        if (bgGlowEntry != null && !bgGlowEntry.bitmap.isRecycled && bgActiveAlpha > 2) {
                            lyricsGlowBlitPaint.alpha = bgActiveAlpha.coerceIn(0, 255)
                            canvas.drawBitmap(bgGlowEntry.bitmap, -bgGlowEntry.padX.toFloat(), -bgGlowEntry.padY.toFloat(), lyricsGlowBlitPaint)
                        }
                        if (!hasLyricsColorGlow && useExtraHalo) bgLayout.draw(canvas)
                        bgLayout.draw(canvas)
                    }
                    canvas.restore()
                    drawY += bgLayout.height
                }
                drawY += lineGapPx
            }

            if (nextLayout != null) {
                val nLeft = resolveBoxLeft(nextAlignment)
                canvas.save()
                canvas.translate(nLeft.toFloat(), drawY)
                if (useExtraHalo) nextLayout.draw(canvas)
                nextLayout.draw(canvas)
                canvas.restore()
            }

            LyricsRenderOutput(
                bitmap = bmp,
                texWidth = targetW,
                texHeight = texH,
                renderedHeightPx = texH.toFloat() / texScale
            )
        } catch (e: Throwable) {
            Log.e("BlurWallpaper", "Erro ao renderizar textura de letras", e)
            null
        }
    }

    companion object {

        fun buildStaticLayout(
            text: String,
            paint: TextPaint,
            widthPx: Int,
            alignment: Layout.Alignment,
            maxLines: Int
        ): StaticLayout {
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx)
                .setAlignment(alignment)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        }

        fun resolveFontSpec(fontStyle: Int): Triple<Pair<Typeface, Typeface>, Float, Boolean> {
            return when (fontStyle) {
                1 -> Triple(
                    Pair(
                        Typeface.create("sans-serif-light", Typeface.NORMAL),
                        Typeface.create("sans-serif-light", Typeface.NORMAL)
                    ),
                    0.03f,
                    false
                )
                2 -> Triple(
                    Pair(
                        Typeface.create(Typeface.SERIF, Typeface.BOLD),
                        Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                    ),
                    0.0f,
                    false
                )
                3 -> Triple(
                    Pair(
                        Typeface.create(Typeface.SERIF, Typeface.ITALIC),
                        Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                    ),
                    0.0f,
                    false
                )
                4 -> Triple(
                    Pair(
                        Typeface.create("sans-serif-condensed", Typeface.BOLD),
                        Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                    ),
                    0.0f,
                    false
                )
                5 -> Triple(
                    Pair(
                        Typeface.create(Typeface.MONOSPACE, Typeface.BOLD),
                        Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    ),
                    0.0f,
                    false
                )
                6 -> Triple(
                    Pair(
                        Typeface.create("sans-serif-medium", Typeface.BOLD),
                        Typeface.create("sans-serif-medium", Typeface.BOLD)
                    ),
                    0.12f,
                    true
                )
                else -> Triple(
                    Pair(
                        Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD),
                        Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    ),
                    0.0f,
                    false
                )
            }
        }
    }
}
