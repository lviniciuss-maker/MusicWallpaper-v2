package com.lucasvinicius.musicwallpaper2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class AodStageView(context: Context) : View(context) {

    private data class AodGlowCacheEntry(
        val key: String,
        val bitmap: Bitmap,
        val padX: Int,
        val padY: Int
    )

    private data class AodWaveGlyph(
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
        val animDurMs: Long
    )

    private data class AodWaveLayoutEntry(
        val key: String,
        val glyphs: List<AodWaveGlyph>,
        val lineCount: Int,
        val layoutHeight: Int
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val scaledDensity = context.resources.displayMetrics.scaledDensity

    private var state: AodNowPlayingState = AodNowPlayingState()
    private var lyricsConfig: AodLyricsVisualConfig = AodPreferences.loadLyricsVisualConfig(context)
    private var richAnimationsEnabled: Boolean = false
    private var pixelShiftEnabled: Boolean = true
    private var contentDimFactor: Float = 0.60f
    private var batteryPercent: Int = -1
    private var isCharging: Boolean = false
    private var isActive: Boolean = false

    private var safeLeftPx: Int = 0
    private var safeTopPx: Int = 0
    private var safeRightPx: Int = 0
    private var safeBottomPx: Int = 0

    // Pixel shift anti-burn-in: 16 posições suaves em elipse/grade dentro de ±11 dp a cada 60s
    private val pixelShiftOffsets = arrayOf(
        floatArrayOf(0.0f, 0.0f),
        floatArrayOf(0.50f, -0.35f),
        floatArrayOf(0.92f, -0.15f),
        floatArrayOf(1.00f, 0.35f),
        floatArrayOf(0.70f, 0.80f),
        floatArrayOf(0.25f, 1.00f),
        floatArrayOf(-0.25f, 0.92f),
        floatArrayOf(-0.72f, 0.70f),
        floatArrayOf(-1.00f, 0.30f),
        floatArrayOf(-0.92f, -0.25f),
        floatArrayOf(-0.62f, -0.75f),
        floatArrayOf(-0.18f, -1.00f),
        floatArrayOf(0.30f, -0.88f),
        floatArrayOf(0.68f, -0.55f),
        floatArrayOf(0.32f, 0.25f),
        floatArrayOf(-0.35f, 0.15f)
    )
    private var pixelShiftStep: Int = 0
    private var currentShiftXPx: Float = 0f
    private var currentShiftYPx: Float = 0f

    // Estado de animação e relógio interno das letras
    private var activeLyricIndex: Int = -1
    private var activeSecondaryIndex: Int = -1
    private var mediaVisibilityAlpha: Float = 0f
    private var mediaFadeAnimator: ValueAnimator? = null

    private var colorPhaseSec: Float = 0f
    private var lastColorTickMs: Long = 0L
    private var isRichLoopRunning: Boolean = false

    // Dica temporária no modo de teste
    private var testHintText: String? = null
    private var testHintAlpha: Float = 0f
    private var testHintAnimator: ValueAnimator? = null

    // Caches offscreen (reaproveitando o padrão anti-recorte quadrado da v4.3)
    private val glowCache = LinkedHashMap<String, AodGlowCacheEntry>(6, 0.75f, true)
    private val waveLayoutCache = LinkedHashMap<String, AodWaveLayoutEntry>(8, 0.75f, true)

    // Paints reutilizáveis
    private val bgPaint = Paint().apply { color = Color.BLACK }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val batteryStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val batteryFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val metaTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val metaArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val glowRevealMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val glowBlitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sweepMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val tempRectF = RectF()
    private val boltPath = Path()

    private val pixelShiftRunnable = object : Runnable {
        override fun run() {
            if (!isActive || !pixelShiftEnabled) return
            pixelShiftStep = (pixelShiftStep + 1) % pixelShiftOffsets.size
            applyCurrentPixelShift()
            invalidate()
            mainHandler.postDelayed(this, PIXEL_SHIFT_INTERVAL_MS)
        }
    }

    private val nextVerseWakeRunnable = Runnable {
        if (!isActive) return@Runnable
        updateLyricsTimingAndSchedulers(triggerInvalidate = true)
    }

    private val richFrameLoopRunnable = object : Runnable {
        override fun run() {
            if (!isActive || !shouldRunRichFrameLoop()) {
                isRichLoopRunning = false
                lastColorTickMs = 0L
                scheduleExactNextVerseIfNeeded()
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (isAnimatedTextColorRunningNow()) {
                if (lastColorTickMs == 0L) {
                    lastColorTickMs = now
                } else {
                    val dtSec = ((now - lastColorTickMs) / 1000f).coerceIn(0f, 0.1f)
                    lastColorTickMs = now
                    colorPhaseSec = (colorPhaseSec + dtSec * getTextColorSpeedMultiplier(lyricsConfig.textColorSpeed)) % 312.5f
                }
            } else {
                lastColorTickMs = 0L
            }

            syncActiveIndicesAt(state.estimatedPositionMs(now, lyricsConfig.offsetMs))
            invalidate()

            if (shouldRunRichFrameLoop()) {
                mainHandler.postDelayed(this, getFrameIntervalMs())
            } else {
                isRichLoopRunning = false
                lastColorTickMs = 0L
                scheduleExactNextVerseIfNeeded()
            }
        }
    }

    private val hideHintRunnable = Runnable {
        if (testHintText == null) return@Runnable
        if (!richAnimationsEnabled) {
            testHintText = null
            testHintAlpha = 0f
            invalidate()
            return@Runnable
        }
        testHintAnimator?.cancel()
        testHintAnimator = ValueAnimator.ofFloat(testHintAlpha, 0f).apply {
            duration = 450L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                testHintAlpha = (anim.animatedValue as Float).coerceIn(0f, 1f)
                if (testHintAlpha <= 0.01f) {
                    testHintText = null
                    testHintAlpha = 0f
                }
                invalidate()
            }
            start()
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = false
        isFocusable = false
    }

    fun setSafeInsets(left: Int, top: Int, right: Int, bottom: Int) {
        if (safeLeftPx != left || safeTopPx != top || safeRightPx != right || safeBottomPx != bottom) {
            safeLeftPx = left.coerceAtLeast(0)
            safeTopPx = top.coerceAtLeast(0)
            safeRightPx = right.coerceAtLeast(0)
            safeBottomPx = bottom.coerceAtLeast(0)
            invalidate()
        }
    }

    fun setRichAnimationsEnabled(enabled: Boolean) {
        if (richAnimationsEnabled != enabled) {
            richAnimationsEnabled = enabled
            if (!enabled) {
                stopRichLoop()
                clearOffscreenCaches()
            }
            updateLyricsTimingAndSchedulers(triggerInvalidate = true)
        }
    }

    fun setPixelShiftEnabled(enabled: Boolean) {
        if (pixelShiftEnabled != enabled) {
            pixelShiftEnabled = enabled
            if (!enabled) {
                mainHandler.removeCallbacks(pixelShiftRunnable)
                currentShiftXPx = 0f
                currentShiftYPx = 0f
            } else if (isActive) {
                applyCurrentPixelShift()
                mainHandler.removeCallbacks(pixelShiftRunnable)
                mainHandler.postDelayed(pixelShiftRunnable, PIXEL_SHIFT_INTERVAL_MS)
            }
            invalidate()
        }
    }

    fun setContentDimFactor(factor: Float) {
        val clamped = factor.coerceIn(0.40f, 1.0f)
        if (abs(contentDimFactor - clamped) > 0.005f) {
            contentDimFactor = clamped
            clearOffscreenCaches()
            invalidate()
        }
    }

    fun setBatteryStatus(percent: Int, charging: Boolean) {
        val changed = (batteryPercent != percent) || (isCharging != charging)
        batteryPercent = percent
        isCharging = charging
        if (changed) {
            invalidate()
        }
    }

    fun setLyricsVisualConfig(config: AodLyricsVisualConfig) {
        val prev = lyricsConfig
        lyricsConfig = config
        if (prev.fontStyle != config.fontStyle ||
            prev.textSizePercent != config.textSizePercent ||
            prev.widthPercent != config.widthPercent ||
            prev.alignment != config.alignment ||
            prev.glowMode != config.glowMode ||
            prev.syllableAnim != config.syllableAnim
        ) {
            clearOffscreenCaches()
        }
        updateLyricsTimingAndSchedulers(triggerInvalidate = true)
    }

    fun updateNowPlayingState(newState: AodNowPlayingState) {
        val prev = state
        val trackChanged = prev.trackKey != newState.trackKey
        val haloChanged = prev.vibrantHaloColor != newState.vibrantHaloColor
        val linesChanged = prev.lines !== newState.lines
        state = newState
        if (trackChanged || haloChanged || linesChanged) {
            if (trackChanged) {
                activeLyricIndex = -1
                activeSecondaryIndex = -1
            }
            clearOffscreenCaches()
        }

        val shouldShowMedia = newState.isPlaying && newState.trackKey.isNotEmpty()
        updateMediaVisibility(shouldShowMedia)
        updateLyricsTimingAndSchedulers(triggerInvalidate = true)
    }

    fun refreshClock() {
        invalidate()
    }

    fun showTemporaryTestHint(text: String, durationMs: Long = 3_000L) {
        mainHandler.removeCallbacks(hideHintRunnable)
        testHintAnimator?.cancel()
        testHintText = text
        testHintAlpha = 1f
        invalidate()
        mainHandler.postDelayed(hideHintRunnable, durationMs)
    }

    fun setActive(active: Boolean) {
        if (isActive == active) return
        isActive = active
        if (active) {
            if (pixelShiftEnabled) {
                applyCurrentPixelShift()
                mainHandler.removeCallbacks(pixelShiftRunnable)
                mainHandler.postDelayed(pixelShiftRunnable, PIXEL_SHIFT_INTERVAL_MS)
            }
            updateLyricsTimingAndSchedulers(triggerInvalidate = true)
        } else {
            stopAllSchedulers()
            clearOffscreenCaches()
        }
    }

    override fun onDetachedFromWindow() {
        isActive = false
        stopAllSchedulers()
        clearOffscreenCaches()
        super.onDetachedFromWindow()
    }

    private fun stopRichLoop() {
        isRichLoopRunning = false
        lastColorTickMs = 0L
        mainHandler.removeCallbacks(richFrameLoopRunnable)
    }

    private fun stopAllSchedulers() {
        stopRichLoop()
        mainHandler.removeCallbacks(nextVerseWakeRunnable)
        mainHandler.removeCallbacks(pixelShiftRunnable)
        mainHandler.removeCallbacks(hideHintRunnable)
        mediaFadeAnimator?.cancel()
        mediaFadeAnimator = null
        testHintAnimator?.cancel()
        testHintAnimator = null
    }

    private fun clearOffscreenCaches() {
        for (entry in glowCache.values) {
            try {
                if (!entry.bitmap.isRecycled) entry.bitmap.recycle()
            } catch (_: Throwable) {}
        }
        glowCache.clear()
        waveLayoutCache.clear()
    }

    private fun applyCurrentPixelShift() {
        val maxShiftPx = PIXEL_SHIFT_MAX_DP * density
        val pair = pixelShiftOffsets[pixelShiftStep % pixelShiftOffsets.size]
        currentShiftXPx = pair[0] * maxShiftPx
        currentShiftYPx = pair[1] * maxShiftPx
    }

    private fun updateMediaVisibility(visible: Boolean) {
        val target = if (visible) 1f else 0f
        if (abs(mediaVisibilityAlpha - target) <= 0.01f) {
            mediaVisibilityAlpha = target
            return
        }
        mediaFadeAnimator?.cancel()
        mediaFadeAnimator = null
        if (!richAnimationsEnabled || !isActive) {
            // Na bateria, alternância limpa imediata sem acordar animação de 60 fps
            mediaVisibilityAlpha = target
            invalidate()
            return
        }
        mediaFadeAnimator = ValueAnimator.ofFloat(mediaVisibilityAlpha, target).apply {
            duration = 320L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                mediaVisibilityAlpha = (anim.animatedValue as Float).coerceIn(0f, 1f)
                invalidate()
            }
            start()
        }
    }

    private fun getFrameIntervalMs(): Long = when (lyricsConfig.animationFpsCap) {
        0 -> 50L
        2 -> 16L
        else -> 33L
    }

    private fun getTextColorSpeedMultiplier(speed: Int): Float = when (speed) {
        BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC -> 0f
        0 -> 0.55f
        2 -> 1.85f
        else -> 1.0f
    }

    private fun getKaraokeTailMs(): Long = if (lyricsConfig.syllableAnim == 1) 340L else 140L

    private fun isLineKaraokeActiveAt(line: LyricLine, posMs: Long): Boolean {
        val tail = getKaraokeTailMs()
        if (line.isWordSynced && posMs in line.timeMs..(line.endMs + tail)) return true
        for (bg in line.backgroundVocals) {
            if (bg.isWordSynced && posMs in bg.startMs..(bg.endMs + tail)) return true
        }
        return false
    }

    private fun isAnimatedTextColorRunningNow(): Boolean {
        if (!richAnimationsEnabled) return false
        if (!state.isPlaying || state.lines.isEmpty()) return false
        return lyricsConfig.textColorMode != 0 &&
                lyricsConfig.textColorSpeed != BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC
    }

    private fun shouldRunRichFrameLoop(): Boolean {
        if (!isActive || !richAnimationsEnabled) return false
        if (!state.isPlaying || state.lines.isEmpty()) return false
        if (isAnimatedTextColorRunningNow()) return true
        if (lyricsConfig.syncMode != 1) return false
        val posMs = state.estimatedPositionMs(overrideOffsetMs = lyricsConfig.offsetMs)
        val lines = state.lines
        val (primaryIdx, secondaryIdx) = findActiveIndicesAt(posMs, applyHysteresis = true)
        val primaryKaraoke = primaryIdx in lines.indices && isLineKaraokeActiveAt(lines[primaryIdx], posMs)
        val secondaryKaraoke = secondaryIdx in lines.indices && isLineKaraokeActiveAt(lines[secondaryIdx], posMs)
        return primaryKaraoke || secondaryKaraoke
    }

    private fun findActiveIndicesAt(posMs: Long, applyHysteresis: Boolean): Pair<Int, Int> {
        val lines = state.lines
        if (lines.isEmpty()) return Pair(-1, -1)
        var rawPrimary = -1
        if (posMs >= lines[0].timeMs) {
            var lo = 0
            var hi = lines.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (lines[mid].timeMs <= posMs) {
                    rawPrimary = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
        }
        val prev = activeLyricIndex
        val primary = if (applyHysteresis &&
            prev in lines.indices &&
            rawPrimary < prev &&
            posMs >= lines[prev].timeMs - 180L
        ) {
            prev
        } else {
            rawPrimary
        }

        var secondary = -1
        if (primary > 0 && primary in lines.indices) {
            val primaryLine = lines[primary]
            val lookbackStart = (primary - 2).coerceAtLeast(0)
            for (candIdx in (primary - 1) downTo lookbackStart) {
                val cand = lines[candIdx]
                if (cand.endMs > primaryLine.timeMs + 250L && posMs <= cand.endMs + 140L) {
                    secondary = candIdx
                    break
                }
            }
        }
        return Pair(primary, secondary)
    }

    private fun syncActiveIndicesAt(posMs: Long): Pair<Int, Int> {
        val (p, s) = findActiveIndicesAt(posMs, applyHysteresis = true)
        activeLyricIndex = p
        activeSecondaryIndex = s
        return Pair(p, s)
    }

    private fun scheduleExactNextVerseIfNeeded() {
        mainHandler.removeCallbacks(nextVerseWakeRunnable)
        if (!isActive || !state.isPlaying || state.lines.isEmpty()) return
        val lines = state.lines
        val posMs = state.estimatedPositionMs(overrideOffsetMs = lyricsConfig.offsetMs)
        val (primaryIdx, secondaryIdx) = syncActiveIndicesAt(posMs)

        val nextWakeIdx = if (primaryIdx < 0) 0 else primaryIdx + 1
        var earliestMs = if (nextWakeIdx in lines.indices) lines[nextWakeIdx].timeMs else Long.MAX_VALUE
        if (secondaryIdx in lines.indices) {
            val secEnd = lines[secondaryIdx].endMs + 150L
            if (secEnd > posMs && secEnd < earliestMs) {
                earliestMs = secEnd
            }
        }
        if (earliestMs != Long.MAX_VALUE) {
            val speed = state.playbackSpeed.coerceAtLeast(0.25f)
            val waitMs = ((earliestMs - posMs) / speed).toLong().coerceAtLeast(40L)
            mainHandler.postDelayed(nextVerseWakeRunnable, waitMs)
        }
    }

    private fun updateLyricsTimingAndSchedulers(triggerInvalidate: Boolean) {
        mainHandler.removeCallbacks(nextVerseWakeRunnable)
        if (!isActive) {
            stopRichLoop()
            return
        }
        val posMs = state.estimatedPositionMs(overrideOffsetMs = lyricsConfig.offsetMs)
        syncActiveIndicesAt(posMs)

        if (shouldRunRichFrameLoop()) {
            if (!isRichLoopRunning) {
                isRichLoopRunning = true
                lastColorTickMs = SystemClock.elapsedRealtime()
                mainHandler.removeCallbacks(richFrameLoopRunnable)
                mainHandler.postDelayed(richFrameLoopRunnable, getFrameIntervalMs())
            }
            // Mesmo no loop rico, agenda o próximo verso para acordar caso a faixa fique em interlúdio
            scheduleExactNextVerseIfNeeded()
        } else {
            stopRichLoop()
            scheduleExactNextVerseIfNeeded()
        }

        if (triggerInvalidate) {
            invalidate()
        }
    }

    // --- Cores e Dimming AMOLED ---

    private fun dimRgb(color: Int, alphaOverride: Int? = null): Int {
        val f = contentDimFactor.coerceIn(0.40f, 1.0f)
        val a = (alphaOverride ?: Color.alpha(color)).coerceIn(0, 255)
        val r = (Color.red(color) * f).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * f).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * f).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun mixRgb(c1: Int, c2: Int, t: Float): Int {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return Color.rgb(
            (Color.red(c1) * inv + Color.red(c2) * c).toInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * c).toInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * c).toInt().coerceIn(0, 255)
        )
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun sampleGradientColor(
        normX: Float,
        mode: Int,
        phase: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        alpha: Int
    ): Int {
        val raw = normX * 0.85f - phase * 0.32f
        val f = raw - floor(raw.toDouble()).toFloat()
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
        return dimRgb(rgb, alpha)
    }

    private fun buildTextColorShader(
        spanWidth: Float,
        mode: Int,
        phase: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        alpha: Int
    ): Shader? {
        if (!richAnimationsEnabled || mode == 0 || spanWidth <= 1f) return null
        val stops = 7
        val colors = IntArray(stops)
        val positions = FloatArray(stops)
        for (i in 0 until stops) {
            val frac = i.toFloat() / (stops - 1).toFloat()
            positions[i] = frac
            colors[i] = sampleGradientColor(frac, mode, phase, c0, c1, c2, alpha)
        }
        return LinearGradient(0f, 0f, spanWidth, 0f, colors, positions, Shader.TileMode.CLAMP)
    }

    private fun resolveFontSpec(fontStyle: Int): Triple<Pair<Typeface, Typeface>, Float, Boolean> {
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

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(32))
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    // --- Halo offscreen em cache (somente modo rico / carregando) ---

    private fun getOrBuildGlowEntry(
        displayText: String,
        boxWidthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        textSizePx: Float,
        typeface: Typeface,
        letterSpacing: Float,
        haloColor: Int,
        glowMode: Int,
        isBgVocal: Boolean
    ): AodGlowCacheEntry? {
        if (!richAnimationsEnabled || glowMode == 0 || displayText.isEmpty() || boxWidthPx <= 0) return null
        val isMono = BlurVideoWallpaperService.isHaloColorMonochrome(haloColor)
        val monoAtten = if (isMono) 0.50f else 1.0f
        val clampedHalo = BlurVideoWallpaperService.clampVibrantHaloColor(haloColor, glowMode)
        val dimHalo = dimRgb(clampedHalo, 255)
        val key = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${textSizePx.toInt()}|${lyricsConfig.fontStyle}|$dimHalo|$glowMode|$isMono|$isBgVocal"
        val cached = glowCache[key]
        if (cached != null && !cached.bitmap.isRecycled) return cached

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
            val padX = (outerRadius * 1.95f).toInt().coerceIn((16f * density).toInt(), (64f * density).toInt())
            val padY = (outerRadius * 1.95f).toInt().coerceIn((16f * density).toInt(), (64f * density).toInt())

            val hr = Color.red(dimHalo)
            val hg = Color.green(dimHalo)
            val hb = Color.blue(dimHalo)

            val glowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = textSizePx
                this.typeface = typeface
                this.letterSpacing = letterSpacing
                color = Color.argb(outerAlpha, hr, hg, hb)
                maskFilter = BlurMaskFilter(outerRadius, BlurMaskFilter.Blur.NORMAL)
            }
            val outerLayout = buildStaticLayout(displayText, glowPaint, boxWidthPx, alignment, maxLines)
            val bmpW = (boxWidthPx + padX * 2).coerceIn(16, 2048)
            val bmpH = (outerLayout.height + padY * 2).coerceIn(16, 1280)
            val glowBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val gCanvas = Canvas(glowBmp)
            gCanvas.save()
            gCanvas.translate(padX.toFloat(), padY.toFloat())
            outerLayout.draw(gCanvas)
            glowPaint.color = Color.argb(coreAlpha, hr, hg, hb)
            glowPaint.maskFilter = BlurMaskFilter(coreRadius, BlurMaskFilter.Blur.NORMAL)
            buildStaticLayout(displayText, glowPaint, boxWidthPx, alignment, maxLines).draw(gCanvas)
            gCanvas.restore()

            while (glowCache.size >= 6) {
                val oldestKey = glowCache.entries.firstOrNull()?.key ?: break
                val removed = glowCache.remove(oldestKey)
                if (removed != null && !removed.bitmap.isRecycled) {
                    removed.bitmap.recycle()
                }
            }
            AodGlowCacheEntry(key, glowBmp, padX, padY).also { glowCache[key] = it }
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawSoftRevealedGlowRow(
        canvas: Canvas,
        glowEntry: AodGlowCacheEntry,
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

        glowBlitPaint.alpha = glowAlpha.coerceIn(0, 255)
        val needsHorizontalFade = !fullRow
        val needsVerticalFade = (!isLastRow && !nextRowAlsoSung && softBottomExtend > 1f)

        if (!needsHorizontalFade && !needsVerticalFade) {
            canvas.save()
            canvas.clipRect(glowLeft, clipTop, glowRight, clipBot)
            canvas.drawBitmap(glowEntry.bitmap, -padX, -padY, glowBlitPaint)
            canvas.restore()
            return
        }

        val layerId = canvas.saveLayer(glowLeft, clipTop, glowRight, clipBot, null)
        canvas.drawBitmap(glowEntry.bitmap, -padX, -padY, glowBlitPaint)
        if (needsHorizontalFade) {
            val glowFeather = max(featherPx * 1.55f, padX * 0.85f).coerceAtLeast(14f)
            glowRevealMaskPaint.shader = if (!isRtl) {
                LinearGradient(
                    splitX - glowFeather * 0.70f, 0f,
                    splitX + glowFeather * 0.55f, 0f,
                    Color.BLACK, Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    splitX + glowFeather * 0.70f, 0f,
                    splitX - glowFeather * 0.55f, 0f,
                    Color.BLACK, Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(glowLeft, clipTop, glowRight, clipBot, glowRevealMaskPaint)
            glowRevealMaskPaint.shader = null
        }
        if (needsVerticalFade) {
            glowRevealMaskPaint.shader = LinearGradient(
                0f, rowBot - 4f,
                0f, clipBot,
                Color.BLACK, Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(glowLeft, clipTop, glowRight, clipBot, glowRevealMaskPaint)
            glowRevealMaskPaint.shader = null
        }
        canvas.restoreToCount(layerId)
    }

    // --- Layout e curva de Onda com Zoom (carregando) ---

    private fun getOrBuildWaveLayout(
        displayText: String,
        baseLayout: StaticLayout,
        measurePaint: TextPaint,
        words: List<LyricWord>,
        boxWidthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        locale: Locale,
        isBgVocal: Boolean
    ): AodWaveLayoutEntry {
        val firstStart = words.firstOrNull()?.startMs ?: 0L
        val lastEnd = words.lastOrNull()?.endMs ?: 0L
        val key = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${measurePaint.textSize.toInt()}|${lyricsConfig.fontStyle}|$firstStart|$lastEnd|$isBgVocal"
        waveLayoutCache[key]?.let { return it }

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
                    for (c in sStart until sEnd) charSylId[c] = sId
                }
                var fallbackId = -1
                for (c in wStart until wEnd) {
                    if (charSylId[c] == -1) {
                        if (fallbackId == -1) {
                            fallbackId = sylStarts.size
                            sylStarts.add(word.startMs)
                            sylEnds.add(word.endMs.coerceAtLeast(word.startMs + 60L))
                        }
                        charSylId[c] = fallbackId
                    }
                }
            } else {
                val sId = sylStarts.size
                sylStarts.add(word.startMs)
                sylEnds.add(word.endMs.coerceAtLeast(word.startMs + 60L))
                for (c in wStart until wEnd) charSylId[c] = sId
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
            var lastValid = 0
            for (c in 0 until textLen) {
                if (charSylId[c] >= 0) lastValid = charSylId[c] else charSylId[c] = lastValid
            }
        }

        val rawRowGlyphs = ArrayList<MutableList<Triple<Int, Int, Int>>>(baseLayout.lineCount)
        val sylGlyphTotal = IntArray(sylStarts.size.coerceAtLeast(1))
        val breakIter = BreakIterator.getCharacterInstance(locale)

        for (row in 0 until baseLayout.lineCount) {
            val rowStart = baseLayout.getLineStart(row)
            val rowEnd = baseLayout.getLineEnd(row)
            val rowText = displayText.substring(rowStart, rowEnd)
            breakIter.setText(rowText)
            val rowList = ArrayList<Triple<Int, Int, Int>>(rowText.length)
            var s = breakIter.first()
            var e = breakIter.next()
            while (e != BreakIterator.DONE) {
                val seg = rowText.substring(s, e)
                if (seg.isNotBlank()) {
                    val globalStart = (rowStart + s).coerceIn(0, (textLen - 1).coerceAtLeast(0))
                    val sId = if (sylStarts.isNotEmpty()) charSylId[globalStart].coerceIn(0, sylStarts.lastIndex) else 0
                    val idxInSyl = sylGlyphTotal[sId]
                    sylGlyphTotal[sId] = idxInSyl + 1
                    rowList.add(Triple(s, e, (sId shl 12) or (idxInSyl and 0xFFF)))
                }
                s = e
                e = breakIter.next()
            }
            rawRowGlyphs.add(rowList)
        }

        val fm = measurePaint.fontMetrics
        val glyphs = ArrayList<AodWaveGlyph>(textLen)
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
                    AodWaveGlyph(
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
                        animDurMs = animDurMs
                    )
                )
            }
        }

        while (waveLayoutCache.size >= 8) {
            val oldest = waveLayoutCache.entries.firstOrNull()?.key ?: break
            waveLayoutCache.remove(oldest)
        }
        return AodWaveLayoutEntry(key, glyphs, baseLayout.lineCount, baseLayout.height).also {
            waveLayoutCache[key] = it
        }
    }

    private fun evaluateZoomWaveCurve(uRaw: Float, fontSizePx: Float): Triple<Float, Float, Float> {
        val u = uRaw.coerceIn(0f, 1f)
        val aLin = (u / 0.54f).coerceIn(0f, 1f)
        val alphaEase = aLin * aLin * (3f - 2f * aLin)
        val alphaFrac = 0.32f + 0.68f * alphaEase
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
        val invY = 1f - u
        val offsetY = (invY * invY * invY) * (fontSizePx * 0.055f)
        return Triple(alphaFrac, scale, offsetY)
    }

    private fun drawZoomWaveLine(
        canvas: Canvas,
        waveEntry: AodWaveLayoutEntry,
        baseLayout: StaticLayout,
        basePaint: TextPaint,
        posMs: Long,
        boxWidthPx: Int,
        fullAlpha: Int,
        colorMode: Int,
        colorPhase: Float,
        c0: Int,
        c1: Int,
        c2: Int,
        featherPx: Float,
        glowEntry: AodGlowCacheEntry?
    ) {
        val glyphs = waveEntry.glyphs
        if (glyphs.isEmpty()) return

        if (glowEntry != null && !glowEntry.bitmap.isRecycled && fullAlpha > 2) {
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
                    if (elapsed < g.animDurMs) rowAllDone[r] = false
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
                    glowAlpha = fullAlpha
                )
            }
        }

        val glyphPaint = TextPaint(basePaint).apply { shader = null }
        val futureAlpha = (fullAlpha * 0.32f).toInt().coerceIn(0, 92)
        val futureColor = dimRgb(Color.rgb(216, 220, 228), futureAlpha)
        val spanW = boxWidthPx.toFloat().coerceAtLeast(1f)
        val fontSizePx = basePaint.textSize

        for (g in glyphs) {
            val elapsed = posMs - g.startMs
            val normX = (g.pivotX / spanW).coerceIn(0f, 1f)
            val sungTargetRgb = if (colorMode != 0) {
                sampleGradientColor(normX, colorMode, colorPhase, c0, c1, c2, 255)
            } else {
                dimRgb(Color.WHITE, 255)
            }
            if (elapsed < 0L) {
                glyphPaint.color = futureColor
                canvas.save()
                canvas.scale(0.90f, 0.90f, g.pivotX, g.pivotY)
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
                canvas.restore()
            } else if (elapsed >= g.animDurMs) {
                glyphPaint.color = Color.argb(fullAlpha, Color.red(sungTargetRgb), Color.green(sungTargetRgb), Color.blue(sungTargetRgb))
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
            } else {
                val u = (elapsed.toFloat() / g.animDurMs.toFloat()).coerceIn(0f, 1f)
                val (alphaFrac, scale, offsetY) = evaluateZoomWaveCurve(u, fontSizePx)
                val blend = ((alphaFrac - 0.32f) / 0.68f).coerceIn(0f, 1f)
                val blended = mixRgb(futureColor, sungTargetRgb, blend)
                val gAlpha = (fullAlpha * alphaFrac).toInt().coerceIn(0, 255)
                glyphPaint.color = Color.argb(gAlpha, Color.red(blended), Color.green(blended), Color.blue(blended))
                canvas.save()
                canvas.translate(0f, offsetY)
                canvas.scale(scale, scale, g.pivotX, g.pivotY)
                canvas.drawText(g.text, g.x, g.baselineY, glyphPaint)
                canvas.restore()
            }
        }
    }

    private fun drawSmoothSweepLine(
        canvas: Canvas,
        displayText: String,
        baseLayout: StaticLayout,
        basePaint: TextPaint,
        words: List<LyricWord>,
        posMs: Long,
        boxWidthPx: Int,
        alignment: Layout.Alignment,
        maxLines: Int,
        fullAlpha: Int,
        sungShader: Shader?,
        featherPx: Float,
        glowEntry: AodGlowCacheEntry?
    ) {
        var totalSungChars = 0f
        if (words.isNotEmpty() && displayText.isNotEmpty()) {
            var cursorChar = 0
            for (wi in words.indices) {
                val word = words[wi]
                val wLen = word.text.length
                if (posMs >= word.endMs) {
                    cursorChar += wLen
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

        if (glowEntry != null && !glowEntry.bitmap.isRecycled && clampedSung > 0.001f && fullAlpha > 2) {
            val lastRow = baseLayout.lineCount - 1
            for (row in 0 until baseLayout.lineCount) {
                val rowStart = baseLayout.getLineStart(row)
                val rowEnd = baseLayout.getLineEnd(row)
                if (clampedSung <= rowStart.toFloat()) break
                val fullRow = clampedSung >= rowEnd.toFloat()
                val nextRowSung = (row + 1 < baseLayout.lineCount) && (clampedSung > baseLayout.getLineStart(row + 1).toFloat())
                val isRtl = baseLayout.getParagraphDirection(row) < 0
                val splitX = if (fullRow) 0f else {
                    val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                    val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                    val x0 = baseLayout.getPrimaryHorizontal(wholeIdx)
                    val nextIdx = (wholeIdx + 1).coerceAtMost(displayText.length)
                    val x1 = if (nextIdx < rowEnd) baseLayout.getPrimaryHorizontal(nextIdx) else baseLayout.getLineRight(row)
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
                    glowAlpha = fullAlpha
                )
                if (!fullRow) break
            }
        }

        // Base não cantada
        baseLayout.draw(canvas)
        if (words.isEmpty() || displayText.isEmpty() || clampedSung <= 0.001f) return

        val sungPaint = TextPaint(basePaint).apply {
            color = dimRgb(Color.WHITE, fullAlpha)
            shader = sungShader
        }
        val sungLayout = buildStaticLayout(displayText, sungPaint, boxWidthPx, alignment, maxLines)
        val clipLeft = -16f * density
        val clipRight = boxWidthPx.toFloat() + 16f * density

        for (row in 0 until baseLayout.lineCount) {
            val rowStart = baseLayout.getLineStart(row)
            val rowEnd = baseLayout.getLineEnd(row)
            if (clampedSung <= rowStart.toFloat()) break
            val rowTop = baseLayout.getLineTop(row).toFloat() - 3f
            val rowBot = baseLayout.getLineBottom(row).toFloat() + 3f

            if (clampedSung >= rowEnd.toFloat()) {
                canvas.save()
                canvas.clipRect(clipLeft, rowTop, clipRight, rowBot)
                sungLayout.draw(canvas)
                canvas.restore()
            } else {
                val wholeIdx = clampedSung.toInt().coerceIn(rowStart, (rowEnd - 1).coerceAtLeast(rowStart))
                val frac = (clampedSung - wholeIdx.toFloat()).coerceIn(0f, 1f)
                val x0 = baseLayout.getPrimaryHorizontal(wholeIdx)
                val nextIdx = (wholeIdx + 1).coerceAtMost(displayText.length)
                val x1 = if (nextIdx < rowEnd) baseLayout.getPrimaryHorizontal(nextIdx) else baseLayout.getLineRight(row)
                val splitX = x0 + (x1 - x0) * frac
                val isRtl = baseLayout.getParagraphDirection(row) < 0

                val layerId = canvas.saveLayer(clipLeft, rowTop, clipRight, rowBot, null)
                sungLayout.draw(canvas)
                sweepMaskPaint.shader = if (!isRtl) {
                    LinearGradient(
                        splitX - featherPx, 0f,
                        splitX + featherPx * 0.35f, 0f,
                        Color.BLACK, Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                } else {
                    LinearGradient(
                        splitX + featherPx, 0f,
                        splitX - featherPx * 0.35f, 0f,
                        Color.BLACK, Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(clipLeft, rowTop, clipRight, rowBot, sweepMaskPaint)
                sweepMaskPaint.shader = null
                canvas.restoreToCount(layerId)
                break
            }
        }
    }

    // --- Desenho Principal (AMOLED #000000 + Retrato / Paisagem) ---

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Fundo AMOLED preto absoluto (#000000)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val maxShiftPx = if (pixelShiftEnabled) PIXEL_SHIFT_MAX_DP * density else 0f
        val basePadH = 20f * density
        val basePadV = 20f * density
        val contentLeft = safeLeftPx.toFloat() + basePadH + maxShiftPx
        val contentTop = safeTopPx.toFloat() + basePadV + maxShiftPx
        val contentRight = (w - safeRightPx.toFloat() - basePadH - maxShiftPx).coerceAtLeast(contentLeft + 64f)
        val contentBottom = (h - safeBottomPx.toFloat() - basePadV - maxShiftPx).coerceAtLeast(contentTop + 64f)

        val isLandscape = (w > h)

        canvas.save()
        canvas.translate(currentShiftXPx, currentShiftYPx)

        if (isLandscape) {
            drawLandscapeLayout(canvas, contentLeft, contentTop, contentRight, contentBottom)
        } else {
            drawPortraitLayout(canvas, contentLeft, contentTop, contentRight, contentBottom)
        }

        canvas.restore()

        // Dica discreta temporária no modo de teste
        val hint = testHintText
        if (!hint.isNullOrEmpty() && testHintAlpha > 0.01f) {
            val hintAlphaInt = (210f * testHintAlpha).toInt().coerceIn(0, 255)
            hintPaint.textSize = 12.5f * scaledDensity
            hintPaint.color = Color.argb(hintAlphaInt, 220, 224, 232)
            val hintY = h - safeBottomPx.toFloat() - 22f * density
            canvas.drawText(hint, w * 0.5f, hintY, hintPaint)
        }
    }

    private fun drawClockAndStatusBlock(
        canvas: Canvas,
        centerX: Float,
        topY: Float,
        maxWidth: Float,
        clockSp: Float,
        infoSp: Float
    ): Float {
        val nowDate = Date()
        val is24h = DateFormat.is24HourFormat(context)
        val clockPattern = if (is24h) "HH:mm" else "h:mm"
        val clockText = SimpleDateFormat(clockPattern, Locale.getDefault()).format(nowDate)
        val datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM")
        val dateText = SimpleDateFormat(datePattern, Locale.getDefault()).format(nowDate)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

        clockPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, clockSp, resources.displayMetrics)
        clockPaint.color = dimRgb(Color.WHITE, 238)
        val clockFm = clockPaint.fontMetrics
        val clockBaseline = topY - clockFm.ascent
        canvas.drawText(clockText, centerX, clockBaseline, clockPaint)

        val infoTop = clockBaseline + clockFm.descent + 6f * density
        infoPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, infoSp, resources.displayMetrics)
        infoPaint.color = dimRgb(Color.rgb(200, 206, 216), 192)
        val infoFm = infoPaint.fontMetrics
        val infoBaseline = infoTop - infoFm.ascent

        val hasBat = batteryPercent in 0..100
        val sepStr = if (hasBat) "  •  " else ""
        val batStr = if (hasBat) "$batteryPercent%" else ""
        val dateW = infoPaint.measureText(dateText)
        val sepW = if (hasBat) infoPaint.measureText(sepStr) else 0f
        val iconW = if (hasBat) 16f * density else 0f
        val iconGap = if (hasBat) 4.5f * density else 0f
        val batTextW = if (hasBat) infoPaint.measureText(batStr) else 0f
        val totalW = (dateW + sepW + iconW + iconGap + batTextW).coerceAtMost(maxWidth)
        var curX = centerX - totalW * 0.5f

        canvas.drawText(dateText, curX, infoBaseline, infoPaint)
        curX += dateW

        if (hasBat) {
            canvas.drawText(sepStr, curX, infoBaseline, infoPaint)
            curX += sepW
            val iconH = 9.5f * density
            val iconCy = infoBaseline + (infoFm.ascent + infoFm.descent) * 0.5f
            drawBatteryIcon(canvas, curX, iconCy - iconH * 0.5f, iconW - 2f * density, iconH, batteryPercent, isCharging)
            curX += iconW + iconGap
            canvas.drawText(batStr, curX, infoBaseline, infoPaint)
        }

        return infoBaseline + infoFm.descent
    }

    private fun drawBatteryIcon(
        canvas: Canvas,
        left: Float,
        top: Float,
        bodyW: Float,
        bodyH: Float,
        percent: Int,
        charging: Boolean
    ) {
        val strokeW = 1.25f * density
        val batTint = when {
            charging -> dimRgb(Color.rgb(122, 232, 160), 220)
            percent in 0..15 -> dimRgb(Color.rgb(242, 139, 130), 220)
            else -> dimRgb(Color.rgb(200, 206, 216), 192)
        }
        batteryStrokePaint.color = batTint
        batteryStrokePaint.strokeWidth = strokeW
        batteryFillPaint.color = batTint

        val r = 2.0f * density
        tempRectF.set(left, top, left + bodyW, top + bodyH)
        canvas.drawRoundRect(tempRectF, r, r, batteryStrokePaint)

        // Pino positivo
        val capW = 1.8f * density
        val capH = bodyH * 0.44f
        val capLeft = left + bodyW + 0.8f * density
        val capTop = top + (bodyH - capH) * 0.5f
        tempRectF.set(capLeft, capTop, capLeft + capW, capTop + capH)
        canvas.drawRoundRect(tempRectF, 1f * density, 1f * density, batteryFillPaint)

        // Preenchimento proporcional
        val inset = strokeW + 1.0f * density
        val innerW = (bodyW - inset * 2f).coerceAtLeast(1f)
        val fillW = innerW * (percent.coerceIn(0, 100) / 100f)
        if (fillW > 0.5f) {
            tempRectF.set(left + inset, top + inset, left + inset + fillW, top + bodyH - inset)
            canvas.drawRoundRect(tempRectF, 0.8f * density, 0.8f * density, batteryFillPaint)
        }

        // Raio sutil se carregando
        if (charging) {
            val cx = left + bodyW * 0.5f
            val cy = top + bodyH * 0.5f
            val bh = bodyH * 0.72f
            val bw = bodyW * 0.24f
            boltPath.reset()
            boltPath.moveTo(cx + bw * 0.2f, cy - bh * 0.55f)
            boltPath.lineTo(cx - bw * 0.65f, cy + bh * 0.08f)
            boltPath.lineTo(cx + bw * 0.05f, cy + bh * 0.08f)
            boltPath.lineTo(cx - bw * 0.2f, cy + bh * 0.55f)
            boltPath.lineTo(cx + bw * 0.65f, cy - bh * 0.08f)
            boltPath.lineTo(cx - bw * 0.05f, cy - bh * 0.08f)
            boltPath.close()
            boltPaint.color = Color.BLACK
            canvas.drawPath(boltPath, boltPaint)
        }
    }

    private fun drawDiscreteMetadataBlock(
        canvas: Canvas,
        left: Float,
        right: Float,
        centerY: Float,
        alignment: Layout.Alignment,
        alphaFrac: Float,
        titleSp: Float,
        artistSp: Float
    ) {
        if (alphaFrac <= 0.01f) return
        val title = state.title.trim()
        val artist = state.artist.trim()
        if (title.isEmpty() && artist.isEmpty()) return

        val boxW = (right - left).toInt().coerceAtLeast(48)
        val titleAlpha = (182f * alphaFrac).toInt().coerceIn(0, 255)
        val artistAlpha = (128f * alphaFrac).toInt().coerceIn(0, 255)

        metaTitlePaint.apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, titleSp, resources.displayMetrics)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            color = dimRgb(Color.WHITE, titleAlpha)
        }
        metaArtistPaint.apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, artistSp, resources.displayMetrics)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            color = dimRgb(Color.rgb(200, 206, 216), artistAlpha)
        }

        val tLayout = if (title.isNotEmpty()) buildStaticLayout(title, metaTitlePaint, boxW, alignment, 1) else null
        val aLayout = if (artist.isNotEmpty()) buildStaticLayout(artist, metaArtistPaint, boxW, alignment, 1) else null
        val gap = 2f * density
        var totalH = 0f
        if (tLayout != null) totalH += tLayout.height
        if (aLayout != null) {
            if (totalH > 0f) totalH += gap
            totalH += aLayout.height
        }
        var curY = centerY - totalH * 0.5f
        if (tLayout != null) {
            canvas.save()
            canvas.translate(left, curY)
            tLayout.draw(canvas)
            canvas.restore()
            curY += tLayout.height + gap
        }
        if (aLayout != null) {
            canvas.save()
            canvas.translate(left, curY)
            aLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawLyricsBlock(
        canvas: Canvas,
        areaLeft: Float,
        areaTop: Float,
        areaRight: Float,
        areaBottom: Float,
        baseActiveSp: Float,
        alphaFrac: Float
    ) {
        if (alphaFrac <= 0.01f) return
        val lines = state.lines
        if (lines.isEmpty()) return

        val posMs = state.estimatedPositionMs(overrideOffsetMs = lyricsConfig.offsetMs)
        val (currentIdx, secondaryIdx) = syncActiveIndicesAt(posMs)

        val effectiveIdx = when {
            currentIdx in lines.indices -> currentIdx
            lines.isNotEmpty() && (lines[0].timeMs - posMs) in 0L..2_500L -> -1
            else -> -2
        }
        if (effectiveIdx == -2) return

        val activeIndices = ArrayList<Int>(2)
        if (secondaryIdx in lines.indices && secondaryIdx != effectiveIdx) {
            activeIndices.add(secondaryIdx)
        }
        if (effectiveIdx in lines.indices) {
            activeIndices.add(effectiveIdx)
        }

        val areaW = (areaRight - areaLeft).coerceAtLeast(64f)
        val areaH = (areaBottom - areaTop).coerceAtLeast(48f)
        val boxWidthPx = (areaW * (lyricsConfig.widthPercent / 100f)).toInt().coerceAtLeast(64)

        val (typefaces, fontLetterSpacing, useUppercase) = resolveFontSpec(lyricsConfig.fontStyle)
        val (activeTypeface, secondaryTypeface) = typefaces
        val locale = Locale.getDefault()
        fun fmtText(raw: String): String = if (useUppercase) raw.uppercase(locale) else raw

        val scale = (lyricsConfig.textSizePercent / 100f).coerceIn(0.65f, 1.35f)
        val activeSp = baseActiveSp * scale
        val secondarySp = activeSp * 0.78f
        val bgSp = activeSp * 0.74f

        val activeSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, activeSp, resources.displayMetrics)
        val secondarySizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, secondarySp, resources.displayMetrics)
        val bgSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, bgSp, resources.displayMetrics)

        val lineGapPx = (10f * density).coerceAtLeast(4f)
        val bgGapPx = (4f * density).coerceAtLeast(2f)

        val hasDualActive = activeIndices.size == 2
        val firstActiveIdx = activeIndices.firstOrNull() ?: effectiveIdx
        val lastActiveIdx = activeIndices.lastOrNull() ?: effectiveIdx
        val prevLine = if (!hasDualActive && lyricsConfig.layoutLines == 3 && firstActiveIdx - 1 in lines.indices) {
            lines[firstActiveIdx - 1]
        } else null
        val nextLine = if (lyricsConfig.layoutLines >= 2) {
            val nextIdx = if (effectiveIdx < 0) 0 else lastActiveIdx + 1
            if (nextIdx in lines.indices) lines[nextIdx] else null
        } else null

        val allowOppositeFlip = (lyricsConfig.widthPercent >= 85)
        fun resolveAlignmentForVoice(isOpposite: Boolean): Layout.Alignment {
            return when {
                allowOppositeFlip && isOpposite && lyricsConfig.alignment == 0 -> Layout.Alignment.ALIGN_OPPOSITE
                allowOppositeFlip && isOpposite && lyricsConfig.alignment == 2 -> Layout.Alignment.ALIGN_NORMAL
                lyricsConfig.alignment == 0 -> Layout.Alignment.ALIGN_NORMAL
                lyricsConfig.alignment == 2 -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_CENTER
            }
        }
        fun resolveBoxLeft(al: Layout.Alignment): Float {
            return when (al) {
                Layout.Alignment.ALIGN_NORMAL -> areaLeft
                Layout.Alignment.ALIGN_OPPOSITE -> areaRight - boxWidthPx
                else -> areaLeft + (areaW - boxWidthPx) * 0.5f
            }
        }

        val activeMaxLines = if (lyricsConfig.widthPercent <= 70) 3 else 2
        val secondaryMaxLines = 2

        val allowKaraoke = richAnimationsEnabled && (lyricsConfig.syncMode == 1)
        val allowGlow = richAnimationsEnabled && (lyricsConfig.glowMode != 0)
        val activeColorMode = if (richAnimationsEnabled) lyricsConfig.textColorMode else 0
        val effColorPhase = if (lyricsConfig.textColorSpeed == BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC) 0f else colorPhaseSec
        val c0 = if (activeColorMode == 3) state.text3Colors[0] else lyricsConfig.customColors[0]
        val c1 = if (activeColorMode == 3) state.text3Colors[1] else lyricsConfig.customColors[1]
        val c2 = if (activeColorMode == 3) state.text3Colors[2] else lyricsConfig.customColors[2]

        val activeAlpha = (242f * alphaFrac).toInt().coerceIn(0, 255)
        val unsungAlpha = (84f * alphaFrac).toInt().coerceIn(0, 255)
        val prevAlpha = (78f * alphaFrac).toInt().coerceIn(0, 255)
        val nextAlpha = (96f * alphaFrac).toInt().coerceIn(0, 255)
        val bgActiveAlpha = (activeAlpha * 0.72f).toInt().coerceIn(0, 255)
        val bgUnsungAlpha = (unsungAlpha * 0.82f).toInt().coerceIn(0, 255)

        val prevPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = dimRgb(Color.WHITE, prevAlpha)
            textSize = secondarySizePx
            typeface = secondaryTypeface
            letterSpacing = fontLetterSpacing
        }
        val nextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = dimRgb(Color.WHITE, nextAlpha)
            textSize = secondarySizePx
            typeface = secondaryTypeface
            letterSpacing = fontLetterSpacing
        }

        val prevAlign = resolveAlignmentForVoice(prevLine?.isOppositeVoice == true)
        val nextAlign = resolveAlignmentForVoice(nextLine?.isOppositeVoice == true)
        val prevLayout = prevLine?.text?.takeIf { it.isNotBlank() }?.let {
            buildStaticLayout(fmtText(it), prevPaint, boxWidthPx, prevAlign, secondaryMaxLines)
        }
        val nextLayout = nextLine?.text?.takeIf { it.isNotBlank() }?.let {
            buildStaticLayout(fmtText(it), nextPaint, boxWidthPx, nextAlign, secondaryMaxLines)
        }

        val preparedActive = ArrayList<Triple<LyricLine, StaticLayout, Pair<TextPaint, Layout.Alignment>>>(2)
        val preparedTexts = ArrayList<String>(2)
        val preparedKaraoke = ArrayList<Boolean>(2)
        val preparedBgs = ArrayList<List<Pair<LyricBackgroundVocal, Triple<String, StaticLayout, TextPaint>>>>(2)

        val karaokeTail = getKaraokeTailMs()
        for (aIdx in activeIndices) {
            val line = lines[aIdx]
            val dispText = fmtText(line.text).takeIf { it.isNotBlank() } ?: continue
            val isLineKaraoke = allowKaraoke && line.isWordSynced && posMs in line.timeMs..(line.endMs + karaokeTail)
            val lineAlign = resolveAlignmentForVoice(line.isOppositeVoice)
            val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                textSize = activeSizePx
                typeface = activeTypeface
                letterSpacing = fontLetterSpacing
                if (isLineKaraoke) {
                    color = dimRgb(Color.WHITE, unsungAlpha)
                } else {
                    color = dimRgb(Color.WHITE, activeAlpha)
                    shader = buildTextColorShader(boxWidthPx.toFloat(), activeColorMode, effColorPhase, c0, c1, c2, activeAlpha)
                }
            }
            val lineLayout = buildStaticLayout(dispText, linePaint, boxWidthPx, lineAlign, activeMaxLines)
            preparedActive.add(Triple(line, lineLayout, Pair(linePaint, lineAlign)))
            preparedTexts.add(dispText)
            preparedKaraoke.add(isLineKaraoke)

            val visibleBgs = line.backgroundVocals.filter { bg ->
                bg.text.isNotBlank() && (
                        posMs in (bg.startMs - 180L)..(bg.endMs + 240L) ||
                                (bg.startMs >= line.timeMs - 150L && bg.endMs <= line.endMs + 250L)
                        )
            }
            val bgList = ArrayList<Pair<LyricBackgroundVocal, Triple<String, StaticLayout, TextPaint>>>(visibleBgs.size)
            for (bg in visibleBgs) {
                val bgDisp = fmtText(bg.text)
                val bgKaraoke = allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + karaokeTail)
                val bgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    textSize = bgSizePx
                    typeface = secondaryTypeface
                    letterSpacing = fontLetterSpacing
                    if (bgKaraoke) {
                        color = dimRgb(Color.WHITE, bgUnsungAlpha)
                    } else {
                        color = dimRgb(Color.WHITE, bgActiveAlpha)
                        shader = buildTextColorShader(boxWidthPx.toFloat(), activeColorMode, effColorPhase + 0.25f, c0, c1, c2, bgActiveAlpha)
                    }
                }
                val bgLayout = buildStaticLayout(bgDisp, bgPaint, boxWidthPx, lineAlign, 2)
                bgList.add(Pair(bg, Triple(bgDisp, bgLayout, bgPaint)))
            }
            preparedBgs.add(bgList)
        }

        var totalH = 0f
        if (prevLayout != null) totalH += prevLayout.height
        for (i in preparedActive.indices) {
            if (totalH > 0f) totalH += lineGapPx
            totalH += preparedActive[i].second.height
            for ((_, bgTriple) in preparedBgs[i]) {
                totalH += bgGapPx + bgTriple.second.height
            }
        }
        if (nextLayout != null) {
            if (totalH > 0f) totalH += lineGapPx
            totalH += nextLayout.height
        }
        if (totalH <= 0f) return

        var drawY = areaTop + ((areaH - totalH) * 0.5f).coerceAtLeast(0f)
        val featherPx = (18f * density).coerceAtLeast(8f)

        if (prevLayout != null) {
            canvas.save()
            canvas.translate(resolveBoxLeft(prevAlign), drawY)
            prevLayout.draw(canvas)
            canvas.restore()
            drawY += prevLayout.height + lineGapPx
        }

        for (i in preparedActive.indices) {
            val (line, aLayout, paintAndAlign) = preparedActive[i]
            val (linePaint, lineAlign) = paintAndAlign
            val dispText = preparedTexts[i]
            val lineKaraoke = preparedKaraoke[i]
            val aLeft = resolveBoxLeft(lineAlign)
            val lineGlow = if (allowGlow) {
                getOrBuildGlowEntry(
                    displayText = dispText,
                    boxWidthPx = boxWidthPx,
                    alignment = lineAlign,
                    maxLines = activeMaxLines,
                    textSizePx = activeSizePx,
                    typeface = activeTypeface,
                    letterSpacing = fontLetterSpacing,
                    haloColor = state.vibrantHaloColor,
                    glowMode = lyricsConfig.glowMode,
                    isBgVocal = false
                )
            } else null

            canvas.save()
            canvas.translate(aLeft, drawY)
            if (lineKaraoke && lyricsConfig.syllableAnim == 1 && line.words.isNotEmpty()) {
                val waveEntry = getOrBuildWaveLayout(
                    displayText = dispText,
                    baseLayout = aLayout,
                    measurePaint = linePaint,
                    words = line.words,
                    boxWidthPx = boxWidthPx,
                    alignment = lineAlign,
                    maxLines = activeMaxLines,
                    locale = locale,
                    isBgVocal = false
                )
                drawZoomWaveLine(
                    canvas = canvas,
                    waveEntry = waveEntry,
                    baseLayout = aLayout,
                    basePaint = linePaint,
                    posMs = posMs,
                    boxWidthPx = boxWidthPx,
                    fullAlpha = activeAlpha,
                    colorMode = activeColorMode,
                    colorPhase = effColorPhase,
                    c0 = c0,
                    c1 = c1,
                    c2 = c2,
                    featherPx = featherPx,
                    glowEntry = lineGlow
                )
            } else if (lineKaraoke) {
                val sungShader = buildTextColorShader(boxWidthPx.toFloat(), activeColorMode, effColorPhase, c0, c1, c2, activeAlpha)
                drawSmoothSweepLine(
                    canvas = canvas,
                    displayText = dispText,
                    baseLayout = aLayout,
                    basePaint = linePaint,
                    words = line.words,
                    posMs = posMs,
                    boxWidthPx = boxWidthPx,
                    alignment = lineAlign,
                    maxLines = activeMaxLines,
                    fullAlpha = activeAlpha,
                    sungShader = sungShader,
                    featherPx = featherPx,
                    glowEntry = lineGlow
                )
            } else {
                if (lineGlow != null && !lineGlow.bitmap.isRecycled && activeAlpha > 2) {
                    glowBlitPaint.alpha = activeAlpha
                    canvas.drawBitmap(lineGlow.bitmap, -lineGlow.padX.toFloat(), -lineGlow.padY.toFloat(), glowBlitPaint)
                }
                aLayout.draw(canvas)
            }
            canvas.restore()
            drawY += aLayout.height

            for ((bg, bgTriple) in preparedBgs[i]) {
                val (bgDisp, bgLayout, bgPaint) = bgTriple
                drawY += bgGapPx
                val bgKaraoke = allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + karaokeTail)
                val bgGlow = if (allowGlow) {
                    getOrBuildGlowEntry(
                        displayText = bgDisp,
                        boxWidthPx = boxWidthPx,
                        alignment = lineAlign,
                        maxLines = 2,
                        textSizePx = bgSizePx,
                        typeface = secondaryTypeface,
                        letterSpacing = fontLetterSpacing,
                        haloColor = state.vibrantHaloColor,
                        glowMode = lyricsConfig.glowMode,
                        isBgVocal = true
                    )
                } else null
                canvas.save()
                canvas.translate(aLeft, drawY)
                if (bgKaraoke && lyricsConfig.syllableAnim == 1 && bg.words.isNotEmpty()) {
                    val bgWave = getOrBuildWaveLayout(
                        displayText = bgDisp,
                        baseLayout = bgLayout,
                        measurePaint = bgPaint,
                        words = bg.words,
                        boxWidthPx = boxWidthPx,
                        alignment = lineAlign,
                        maxLines = 2,
                        locale = locale,
                        isBgVocal = true
                    )
                    drawZoomWaveLine(
                        canvas = canvas,
                        waveEntry = bgWave,
                        baseLayout = bgLayout,
                        basePaint = bgPaint,
                        posMs = posMs,
                        boxWidthPx = boxWidthPx,
                        fullAlpha = bgActiveAlpha,
                        colorMode = activeColorMode,
                        colorPhase = effColorPhase + 0.25f,
                        c0 = c0,
                        c1 = c1,
                        c2 = c2,
                        featherPx = featherPx * 0.85f,
                        glowEntry = bgGlow
                    )
                } else if (bgKaraoke) {
                    val bgShader = buildTextColorShader(boxWidthPx.toFloat(), activeColorMode, effColorPhase + 0.25f, c0, c1, c2, bgActiveAlpha)
                    drawSmoothSweepLine(
                        canvas = canvas,
                        displayText = bgDisp,
                        baseLayout = bgLayout,
                        basePaint = bgPaint,
                        words = bg.words,
                        posMs = posMs,
                        boxWidthPx = boxWidthPx,
                        alignment = lineAlign,
                        maxLines = 2,
                        fullAlpha = bgActiveAlpha,
                        sungShader = bgShader,
                        featherPx = featherPx * 0.82f,
                        glowEntry = bgGlow
                    )
                } else {
                    if (bgGlow != null && !bgGlow.bitmap.isRecycled && bgActiveAlpha > 2) {
                        glowBlitPaint.alpha = bgActiveAlpha
                        canvas.drawBitmap(bgGlow.bitmap, -bgGlow.padX.toFloat(), -bgGlow.padY.toFloat(), glowBlitPaint)
                    }
                    bgLayout.draw(canvas)
                }
                canvas.restore()
                drawY += bgLayout.height
            }
            drawY += lineGapPx
        }

        if (nextLayout != null) {
            canvas.save()
            canvas.translate(resolveBoxLeft(nextAlign), drawY)
            nextLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawPortraitLayout(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val availW = right - left
        val availH = bottom - top
        val centerX = (left + right) * 0.5f

        val clockTop = top + availH * 0.055f
        val clockBottom = drawClockAndStatusBlock(
            canvas = canvas,
            centerX = centerX,
            topY = clockTop,
            maxWidth = availW,
            clockSp = 54f,
            infoSp = 13f
        )

        val metaZoneH = 54f * density
        val lyricsTop = clockBottom + 24f * density
        val lyricsBottom = (bottom - metaZoneH - 12f * density).coerceAtLeast(lyricsTop + 48f)

        drawLyricsBlock(
            canvas = canvas,
            areaLeft = left,
            areaTop = lyricsTop,
            areaRight = right,
            areaBottom = lyricsBottom,
            baseActiveSp = 22f,
            alphaFrac = mediaVisibilityAlpha
        )

        val metaCenterY = bottom - metaZoneH * 0.5f
        drawDiscreteMetadataBlock(
            canvas = canvas,
            left = left + 12f * density,
            right = right - 12f * density,
            centerY = metaCenterY,
            alignment = Layout.Alignment.ALIGN_CENTER,
            alphaFrac = mediaVisibilityAlpha,
            titleSp = 13f,
            artistSp = 11.5f
        )
    }

    private fun drawLandscapeLayout(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val availW = right - left
        val availH = bottom - top
        val hasLyrics = mediaVisibilityAlpha > 0.01f && state.lines.isNotEmpty()

        if (!hasLyrics) {
            // Sem música ou sem letra: centraliza relógio + metadados discretos no modo StandBy paisagem
            val clockSp = (availH * 0.24f / scaledDensity).coerceIn(44f, 76f)
            val clockTop = top + availH * 0.26f
            val clockBottom = drawClockAndStatusBlock(
                canvas = canvas,
                centerX = (left + right) * 0.5f,
                topY = clockTop,
                maxWidth = availW * 0.8f,
                clockSp = clockSp,
                infoSp = 13.5f
            )
            drawDiscreteMetadataBlock(
                canvas = canvas,
                left = left + availW * 0.15f,
                right = right - availW * 0.15f,
                centerY = clockBottom + 36f * density,
                alignment = Layout.Alignment.ALIGN_CENTER,
                alphaFrac = mediaVisibilityAlpha,
                titleSp = 14f,
                artistSp = 12f
            )
            return
        }

        val leftColW = availW * 0.38f
        val leftColRight = left + leftColW
        val rightColLeft = leftColRight + 20f * density
        val leftCenterX = (left + leftColRight) * 0.5f

        val clockSp = (availH * 0.20f / scaledDensity).coerceIn(38f, 58f)
        val clockTop = top + availH * 0.24f
        val clockBottom = drawClockAndStatusBlock(
            canvas = canvas,
            centerX = leftCenterX,
            topY = clockTop,
            maxWidth = leftColW - 8f * density,
            clockSp = clockSp,
            infoSp = 12f
        )

        val metaCenterY = (clockBottom + 34f * density).coerceAtMost(bottom - 26f * density)
        drawDiscreteMetadataBlock(
            canvas = canvas,
            left = left + 4f * density,
            right = leftColRight - 4f * density,
            centerY = metaCenterY,
            alignment = Layout.Alignment.ALIGN_CENTER,
            alphaFrac = mediaVisibilityAlpha,
            titleSp = 12.5f,
            artistSp = 11f
        )

        val activeSp = (availH * 0.082f / scaledDensity).coerceIn(17f, 24f)
        drawLyricsBlock(
            canvas = canvas,
            areaLeft = rightColLeft,
            areaTop = top + 8f * density,
            areaRight = right,
            areaBottom = bottom - 8f * density,
            baseActiveSp = activeSp,
            alphaFrac = mediaVisibilityAlpha
        )
    }

    companion object {
        private const val PIXEL_SHIFT_INTERVAL_MS = 60_000L
        private const val PIXEL_SHIFT_MAX_DP = 11f
    }
}
