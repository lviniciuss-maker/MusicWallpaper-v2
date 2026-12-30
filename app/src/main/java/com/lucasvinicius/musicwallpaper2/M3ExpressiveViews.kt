package com.lucasvinicius.musicwallpaper2

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class AppPalette(
    val isDark: Boolean,
    val bg: Int,
    val cardBg: Int,
    val cardStroke: Int,
    val subCardBg: Int,
    val subCardStroke: Int,
    val toggleRowBg: Int,
    val secondaryBtnBg: Int,
    val secondaryBtnText: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val mutedText: Int,
    val bodyText: Int,
    val accent: Int,
    val accentSoft: Int,
    val accentOnPrimary: Int,
    val accentSoftText: Int,
    val badgeOk: Int,
    val badgeWarn: Int,
    val badgeMissing: Int,
    val warnBg: Int,
    val warnStroke: Int,
    val warnText: Int,
    val diagBg: Int,
    val diagStroke: Int,
    val diagText: Int,
    val inputBg: Int,
    val pillUnselectedBg: Int,
    val pillUnselectedStroke: Int,
    val previewPlaceholder: Int,
    val previewFrameBorder: Int,
    val adbBtnBg: Int,
    val adbBtnStroke: Int,
    val dialogStroke: Int,
    val switchOffTrack: Int,
    val switchOffStroke: Int,
    val switchOffThumb: Int,
    val sliderTrackBg: Int,
    val dividerColor: Int,
    val isLiquidGlass: Boolean = false,
    val glassSurfaceBg: Int = cardBg,
    val glassSubSurfaceBg: Int = subCardBg,
    val glassStrokeTop: Int = cardStroke,
    val glassStrokeBottom: Int = cardStroke,
    val glassInnerHighlight: Int = Color.TRANSPARENT,
    val glassPillBg: Int = toggleRowBg
)

internal data class SwitchRow(
    val container: LinearLayout,
    val switchView: M3SwitchView
)

internal enum class AccordionGroupPosition {
    STANDALONE,
    TOP,
    MIDDLE,
    BOTTOM
}

internal data class SliderCard(
    val container: LinearLayout,
    val seekBar: M3ExpressiveSliderView,
    val valueTv: TextView
)

internal data class AccordionCard(
    val container: LinearLayout,
    val contentContainer: LinearLayout,
    val summaryTv: TextView,
    val chevronView: M3ExpressiveChevronView
)

internal fun blendColors(baseColor: Int, tintColor: Int, ratio: Float): Int {
    val r = ratio.coerceIn(0f, 1f)
    val inv = 1f - r
    val red = (Color.red(baseColor) * inv + Color.red(tintColor) * r).toInt().coerceIn(0, 255)
    val green = (Color.green(baseColor) * inv + Color.green(tintColor) * r).toInt().coerceIn(0, 255)
    val blue = (Color.blue(baseColor) * inv + Color.blue(tintColor) * r).toInt().coerceIn(0, 255)
    return Color.rgb(red, green, blue)
}

internal fun withAlpha(color: Int, alphaFraction: Float): Int {
    val a = (alphaFraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
}

internal fun blendColorsWithAlpha(baseColor: Int, tintColor: Int, ratio: Float): Int {
    val r = ratio.coerceIn(0f, 1f)
    val inv = 1f - r
    val alpha = (Color.alpha(baseColor) * inv + Color.alpha(tintColor) * r).toInt().coerceIn(0, 255)
    val red = (Color.red(baseColor) * inv + Color.red(tintColor) * r).toInt().coerceIn(0, 255)
    val green = (Color.green(baseColor) * inv + Color.green(tintColor) * r).toInt().coerceIn(0, 255)
    val blue = (Color.blue(baseColor) * inv + Color.blue(tintColor) * r).toInt().coerceIn(0, 255)
    return Color.argb(alpha, red, green, blue)
}

internal fun buildPalette(isDark: Boolean, seedColor: Int?, isLiquidGlass: Boolean = false): AppPalette {
    val hasSeed = seedColor != null
    val seedHsv = FloatArray(3)
    if (seedColor != null) {
        Color.colorToHSV(seedColor, seedHsv)
    } else {
        Color.colorToHSV(Color.parseColor("#8AB4F8"), seedHsv)
    }

    val hue = seedHsv[0]
    val baseSat = seedHsv[1]

    return if (isDark) {
        val accent = if (hasSeed) {
            Color.HSVToColor(floatArrayOf(hue, baseSat.coerceIn(0.48f, 0.78f), 0.96f))
        } else {
            Color.parseColor("#8AB4F8")
        }
        val accentSoft = if (hasSeed) {
            Color.HSVToColor(floatArrayOf(hue, (baseSat * 0.50f).coerceIn(0.24f, 0.44f), 0.96f))
        } else {
            Color.parseColor("#C5DCFA")
        }
        val surfaceTint = if (hasSeed) {
            Color.HSVToColor(floatArrayOf(hue, baseSat.coerceIn(0.28f, 0.58f), 0.42f))
        } else {
            Color.parseColor("#2A354D")
        }

        val bg = blendColors(Color.parseColor("#0D0D10"), surfaceTint, if (hasSeed) 0.15f else 0.04f)
        val cardBg = blendColors(Color.parseColor("#18181D"), surfaceTint, if (hasSeed) 0.21f else 0.06f)
        val cardStroke = blendColors(Color.parseColor("#292930"), surfaceTint, if (hasSeed) 0.30f else 0.10f)
        val subCardBg = blendColors(Color.parseColor("#131317"), surfaceTint, if (hasSeed) 0.18f else 0.05f)
        val toggleRowBg = blendColors(Color.parseColor("#202026"), surfaceTint, if (hasSeed) 0.24f else 0.07f)
        val secondaryBtnBg = blendColors(Color.parseColor("#26262E"), surfaceTint, if (hasSeed) 0.28f else 0.09f)

        AppPalette(
            isDark = true,
            bg = bg,
            cardBg = cardBg,
            cardStroke = cardStroke,
            subCardBg = subCardBg,
            subCardStroke = cardStroke,
            toggleRowBg = toggleRowBg,
            secondaryBtnBg = secondaryBtnBg,
            secondaryBtnText = Color.parseColor("#F5F1EE"),
            primaryText = Color.parseColor("#F8F4F1"),
            secondaryText = blendColors(Color.parseColor("#A4A2AA"), accentSoft, 0.22f),
            mutedText = blendColors(Color.parseColor("#7E7D86"), accentSoft, 0.18f),
            bodyText = blendColors(Color.parseColor("#D8D6DE"), accentSoft, 0.14f),
            accent = accent,
            accentSoft = accentSoft,
            accentOnPrimary = Color.parseColor("#1A1310"),
            accentSoftText = Color.parseColor("#1D1512"),
            badgeOk = Color.parseColor("#6DD58C"),
            badgeWarn = Color.parseColor("#FDD663"),
            badgeMissing = Color.parseColor("#F28B82"),
            warnBg = Color.parseColor("#2A2419"),
            warnStroke = Color.parseColor("#544527"),
            warnText = Color.parseColor("#FDD663"),
            diagBg = subCardBg,
            diagStroke = cardStroke,
            diagText = Color.parseColor("#D2CEC9"),
            inputBg = secondaryBtnBg,
            pillUnselectedBg = subCardBg,
            pillUnselectedStroke = cardStroke,
            previewPlaceholder = secondaryBtnBg,
            previewFrameBorder = blendColors(Color.parseColor("#55525A"), accentSoft, 0.30f),
            adbBtnBg = toggleRowBg,
            adbBtnStroke = cardStroke,
            dialogStroke = cardStroke,
            switchOffTrack = if (isLiquidGlass) withAlpha(Color.WHITE, 0.14f) else blendColors(Color.parseColor("#2E2D35"), surfaceTint, 0.22f),
            switchOffStroke = if (isLiquidGlass) withAlpha(Color.WHITE, 0.28f) else blendColors(Color.parseColor("#55535E"), surfaceTint, 0.25f),
            switchOffThumb = blendColors(Color.parseColor("#9C9AA5"), accentSoft, 0.20f),
            sliderTrackBg = if (isLiquidGlass) withAlpha(Color.WHITE, 0.16f) else blendColors(Color.parseColor("#35333C"), surfaceTint, 0.25f),
            dividerColor = if (isLiquidGlass) withAlpha(Color.WHITE, 0.12f) else blendColors(Color.parseColor("#2A2931"), surfaceTint, 0.24f),
            isLiquidGlass = isLiquidGlass,
            glassSurfaceBg = Color.argb(
                0x58,
                Color.red(blendColors(Color.parseColor("#1A1C24"), surfaceTint, if (hasSeed) 0.26f else 0.08f)),
                Color.green(blendColors(Color.parseColor("#1A1C24"), surfaceTint, if (hasSeed) 0.26f else 0.08f)),
                Color.blue(blendColors(Color.parseColor("#1A1C24"), surfaceTint, if (hasSeed) 0.26f else 0.08f))
            ),
            glassSubSurfaceBg = Color.argb(
                0x46,
                Color.red(blendColors(Color.parseColor("#14161E"), surfaceTint, if (hasSeed) 0.22f else 0.06f)),
                Color.green(blendColors(Color.parseColor("#14161E"), surfaceTint, if (hasSeed) 0.22f else 0.06f)),
                Color.blue(blendColors(Color.parseColor("#14161E"), surfaceTint, if (hasSeed) 0.22f else 0.06f))
            ),
            glassStrokeTop = Color.parseColor("#48FFFFFF"),
            glassStrokeBottom = Color.parseColor("#14FFFFFF"),
            glassInnerHighlight = Color.parseColor("#1EFFFFFF"),
            glassPillBg = Color.argb(
                0x48,
                Color.red(blendColors(Color.parseColor("#242632"), surfaceTint, if (hasSeed) 0.24f else 0.08f)),
                Color.green(blendColors(Color.parseColor("#242632"), surfaceTint, if (hasSeed) 0.24f else 0.08f)),
                Color.blue(blendColors(Color.parseColor("#242632"), surfaceTint, if (hasSeed) 0.24f else 0.08f))
            )
        )
    } else {
        val accent = if (hasSeed) {
            Color.HSVToColor(floatArrayOf(hue, baseSat.coerceIn(0.54f, 0.82f), 0.72f))
        } else {
            Color.parseColor("#1A73E8")
        }
        val accentSoft = if (hasSeed) {
            blendColors(Color.WHITE, accent, 0.22f)
        } else {
            Color.parseColor("#DCEBFF")
        }
        val bg = if (hasSeed) blendColors(Color.parseColor("#EEF0F5"), accent, 0.06f) else Color.parseColor("#EEF0F5")
        val cardBg = Color.WHITE
        val cardStroke = if (hasSeed) blendColors(Color.parseColor("#DDE0E8"), accent, 0.14f) else Color.parseColor("#DCE1EC")
        val subCardBg = if (hasSeed) blendColors(Color.parseColor("#F1F3F8"), accent, 0.06f) else Color.parseColor("#F1F3F8")
        val toggleRowBg = if (hasSeed) blendColors(Color.parseColor("#ECEFF5"), accent, 0.08f) else Color.parseColor("#ECEFF5")
        val secondaryBtnBg = if (hasSeed) blendColors(Color.parseColor("#E4E8F1"), accent, 0.11f) else Color.parseColor("#E4E8F1")

        AppPalette(
            isDark = false,
            bg = bg,
            cardBg = cardBg,
            cardStroke = cardStroke,
            subCardBg = subCardBg,
            subCardStroke = cardStroke,
            toggleRowBg = toggleRowBg,
            secondaryBtnBg = secondaryBtnBg,
            secondaryBtnText = Color.parseColor("#1B1918"),
            primaryText = Color.parseColor("#161515"),
            secondaryText = Color.parseColor("#59565C"),
            mutedText = Color.parseColor("#75727A"),
            bodyText = Color.parseColor("#3A383E"),
            accent = accent,
            accentSoft = accentSoft,
            accentOnPrimary = Color.WHITE,
            accentSoftText = Color.parseColor("#1E1816"),
            badgeOk = Color.parseColor("#1E8E3E"),
            badgeWarn = Color.parseColor("#B06A00"),
            badgeMissing = Color.parseColor("#D93025"),
            warnBg = Color.parseColor("#FEF7E0"),
            warnStroke = Color.parseColor("#F5D67B"),
            warnText = Color.parseColor("#8C5E00"),
            diagBg = subCardBg,
            diagStroke = cardStroke,
            diagText = Color.parseColor("#242228"),
            inputBg = secondaryBtnBg,
            pillUnselectedBg = Color.WHITE,
            pillUnselectedStroke = cardStroke,
            previewPlaceholder = secondaryBtnBg,
            previewFrameBorder = Color.parseColor("#9A97A2"),
            adbBtnBg = accentSoft,
            adbBtnStroke = cardStroke,
            dialogStroke = cardStroke,
            switchOffTrack = if (isLiquidGlass) withAlpha(Color.BLACK, 0.08f) else Color.parseColor("#E1E0E6"),
            switchOffStroke = if (isLiquidGlass) withAlpha(Color.BLACK, 0.18f) else Color.parseColor("#B4B1BD"),
            switchOffThumb = Color.parseColor("#6E6B76"),
            sliderTrackBg = if (isLiquidGlass) withAlpha(Color.BLACK, 0.10f) else Color.parseColor("#D9D8E0"),
            dividerColor = if (isLiquidGlass) withAlpha(Color.BLACK, 0.09f) else cardStroke,
            isLiquidGlass = isLiquidGlass,
            glassSurfaceBg = Color.argb(
                0x88,
                Color.red(if (hasSeed) blendColors(Color.WHITE, accent, 0.04f) else Color.WHITE),
                Color.green(if (hasSeed) blendColors(Color.WHITE, accent, 0.04f) else Color.WHITE),
                Color.blue(if (hasSeed) blendColors(Color.WHITE, accent, 0.04f) else Color.WHITE)
            ),
            glassSubSurfaceBg = Color.argb(
                0x6A,
                Color.red(if (hasSeed) blendColors(Color.parseColor("#F5F7FC"), accent, 0.05f) else Color.parseColor("#F5F7FC")),
                Color.green(if (hasSeed) blendColors(Color.parseColor("#F5F7FC"), accent, 0.05f) else Color.parseColor("#F5F7FC")),
                Color.blue(if (hasSeed) blendColors(Color.parseColor("#F5F7FC"), accent, 0.05f) else Color.parseColor("#F5F7FC"))
            ),
            glassStrokeTop = Color.parseColor("#CCFFFFFF"),
            glassStrokeBottom = Color.parseColor("#38FFFFFF"),
            glassInnerHighlight = Color.parseColor("#44FFFFFF"),
            glassPillBg = Color.argb(
                0x76,
                Color.red(if (hasSeed) blendColors(Color.parseColor("#F2F5FA"), accent, 0.06f) else Color.parseColor("#F2F5FA")),
                Color.green(if (hasSeed) blendColors(Color.parseColor("#F2F5FA"), accent, 0.06f) else Color.parseColor("#F2F5FA")),
                Color.blue(if (hasSeed) blendColors(Color.parseColor("#F2F5FA"), accent, 0.06f) else Color.parseColor("#F2F5FA"))
            )
        )
    }
}


internal class LiquidGlassDrawable(
    initialFillColor: Int,
    private val strokeTopColor: Int,
    private val strokeBottomColor: Int,
    private val innerHighlightColor: Int,
    private val strokeWidthPx: Float,
    initialCornerRadiusPx: Float = 0f,
    initialCornerRadii: FloatArray? = null,
    private val drawInnerSheen: Boolean = true
) : Drawable() {

    private var fillColor: Int = initialFillColor
    private var uniformCornerRadius: Float = initialCornerRadiusPx.coerceAtLeast(0f)
    private var customCornerRadii: FloatArray? = initialCornerRadii?.copyOf()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
    }

    private val fillPath = Path()
    private val strokePath = Path()
    private val boundsF = RectF()
    private val strokeBoundsF = RectF()
    private val resolvedRadii = FloatArray(8)
    private val resolvedStrokeRadii = FloatArray(8)
    private var geometryDirty = true

    var cornerRadius: Float
        get() = uniformCornerRadius
        set(value) {
            val safe = value.coerceAtLeast(0f)
            if (customCornerRadii != null || abs(uniformCornerRadius - safe) > 0.01f) {
                customCornerRadii = null
                uniformCornerRadius = safe
                geometryDirty = true
                invalidateSelf()
            }
        }

    var cornerRadii: FloatArray?
        get() = customCornerRadii?.copyOf()
        set(value) {
            customCornerRadii = value?.copyOf()
            geometryDirty = true
            invalidateSelf()
        }

    fun setFillColor(color: Int) {
        if (fillColor != color) {
            fillColor = color
            fillPaint.color = color
            invalidateSelf()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        geometryDirty = true
    }

    private fun rebuildGeometryIfNeeded() {
        if (!geometryDirty) return
        geometryDirty = false

        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        boundsF.set(b)
        val maxR = min(w, h) * 0.5f
        val srcRadii = customCornerRadii
        if (srcRadii != null && srcRadii.size == 8) {
            for (i in 0 until 8) {
                resolvedRadii[i] = srcRadii[i].coerceIn(0f, maxR)
            }
        } else {
            val r = uniformCornerRadius.coerceIn(0f, maxR)
            for (i in 0 until 8) {
                resolvedRadii[i] = r
            }
        }

        fillPath.reset()
        fillPath.addRoundRect(boundsF, resolvedRadii, Path.Direction.CW)

        val halfStroke = strokeWidthPx * 0.5f
        strokeBoundsF.set(
            boundsF.left + halfStroke,
            boundsF.top + halfStroke,
            (boundsF.right - halfStroke).coerceAtLeast(boundsF.left + halfStroke),
            (boundsF.bottom - halfStroke).coerceAtLeast(boundsF.top + halfStroke)
        )
        for (i in 0 until 8) {
            resolvedStrokeRadii[i] = (resolvedRadii[i] - halfStroke).coerceAtLeast(0f)
        }
        strokePath.reset()
        strokePath.addRoundRect(strokeBoundsF, resolvedStrokeRadii, Path.Direction.CW)

        if (drawInnerSheen && Color.alpha(innerHighlightColor) > 0) {
            val sheenHeight = (h * 0.22f).coerceAtLeast(1f)
            sheenPaint.shader = LinearGradient(
                boundsF.left,
                boundsF.top,
                boundsF.left,
                boundsF.top + sheenHeight,
                innerHighlightColor,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        } else {
            sheenPaint.shader = null
        }

        strokePaint.shader = LinearGradient(
            strokeBoundsF.left,
            strokeBoundsF.top,
            strokeBoundsF.right,
            strokeBoundsF.bottom,
            strokeTopColor,
            strokeBottomColor,
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        rebuildGeometryIfNeeded()
        if (boundsF.width() <= 0f || boundsF.height() <= 0f) return

        // 1. Preenchimento translúcido
        canvas.drawPath(fillPath, fillPaint)

        // 2. Brilho interno superior sutil (top sheen ~22% da altura, sem esbranquiçar texto)
        if (drawInnerSheen && sheenPaint.shader != null) {
            val sheenBottom = boundsF.top + boundsF.height() * 0.22f
            canvas.save()
            canvas.clipPath(fillPath)
            canvas.drawRect(boundsF.left, boundsF.top, boundsF.right, sheenBottom, sheenPaint)
            canvas.restore()
        }

        // 3. Borda especular diagonal 1.1dp
        if (strokeWidthPx > 0f) {
            canvas.drawPath(strokePath, strokePaint)
        }
    }

    override fun getOutline(outline: Outline) {
        if (bounds.isEmpty) return
        val maxR = min(bounds.width(), bounds.height()) * 0.5f
        val r = if (customCornerRadii == null) {
            uniformCornerRadius.coerceIn(0f, maxR)
        } else {
            (customCornerRadii?.minOrNull() ?: 0f).coerceIn(0f, maxR)
        }
        outline.setRoundRect(bounds, r)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = (Color.alpha(fillColor) * alpha) / 255
        strokePaint.alpha = alpha
        sheenPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
        sheenPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal fun createGlassOrTonalBackground(
    context: Context,
    palette: AppPalette,
    fillColor: Int,
    cornerRadiusPx: Float,
    cornerRadii: FloatArray? = null,
    drawInnerSheen: Boolean = true
): Drawable {
    return if (!palette.isLiquidGlass) {
        GradientDrawable().apply {
            setColor(fillColor)
            if (cornerRadii != null) {
                this.cornerRadii = cornerRadii.copyOf()
            } else {
                this.cornerRadius = cornerRadiusPx
            }
        }
    } else {
        LiquidGlassDrawable(
            initialFillColor = fillColor,
            strokeTopColor = palette.glassStrokeTop,
            strokeBottomColor = palette.glassStrokeBottom,
            innerHighlightColor = palette.glassInnerHighlight,
            strokeWidthPx = 1.1f * context.resources.displayMetrics.density,
            initialCornerRadiusPx = cornerRadiusPx,
            initialCornerRadii = cornerRadii,
            drawInnerSheen = drawInnerSheen
        )
    }
}

internal fun updateDrawableCornerRadius(drawable: Drawable, radiusPx: Float) {
    when (drawable) {
        is GradientDrawable -> drawable.cornerRadius = radiusPx
        is LiquidGlassDrawable -> drawable.cornerRadius = radiusPx
    }
}

internal fun updateDrawableCornerRadii(drawable: Drawable, radii: FloatArray) {
    when (drawable) {
        is GradientDrawable -> drawable.cornerRadii = radii
        is LiquidGlassDrawable -> drawable.cornerRadii = radii
    }
}

internal fun updateDrawableFillColor(drawable: Drawable, color: Int) {
    when (drawable) {
        is GradientDrawable -> drawable.setColor(color)
        is LiquidGlassDrawable -> drawable.setFillColor(color)
    }
}

internal object LiquidGlassAccessibility {
    fun prefersReducedTransparency(context: Context): Boolean {
        return try {
            Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    fun prefersReducedMotion(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                !ValueAnimator.areAnimatorsEnabled()
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun isPowerSaveMode(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Throwable) {
            false
        }
    }
}

internal object LiquidGlassCaptureGuard {
    var captureDepth: Int = 0
        private set

    val isCapturing: Boolean
        get() = captureDepth > 0

    inline fun withCapture(block: () -> Unit) {
        captureDepth++
        try {
            block()
        } finally {
            captureDepth = (captureDepth - 1).coerceAtLeast(0)
        }
    }
}

internal object LiquidGlassLightController {
    const val DEFAULT_X = 0.866f
    const val DEFAULT_Y = 0.5f

    private const val SMOOTHING = 0.14f
    private const val NOTIFY_THRESHOLD = 0.004f

    private val listeners = LinkedHashSet<(Float, Float) -> Unit>()
    private var appContext: Context? = null
    private var sensorManager: SensorManager? = null
    private var gravitySensor: Sensor? = null
    private var isRegistered = false
    private var isWindowFocused = true

    var lightX: Float = DEFAULT_X
        private set
    var lightY: Float = DEFAULT_Y
        private set

    private var lastNotifiedX: Float = DEFAULT_X
    private var lastNotifiedY: Float = DEFAULT_Y

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val ctx = appContext ?: return
            if (!isWindowFocused || LiquidGlassAccessibility.isPowerSaveMode(ctx) || LiquidGlassAccessibility.prefersReducedMotion(ctx)) {
                stepToward(DEFAULT_X, DEFAULT_Y)
                return
            }

            val rawX = event.values[0]
            val rawY = event.values[1]
            val rotation = resolveDisplayRotation(ctx)
            val gx: Float
            val gy: Float
            when (rotation) {
                Surface.ROTATION_90 -> {
                    gx = -rawY
                    gy = rawX
                }
                Surface.ROTATION_180 -> {
                    gx = -rawX
                    gy = -rawY
                }
                Surface.ROTATION_270 -> {
                    gx = rawY
                    gy = -rawX
                }
                else -> {
                    gx = rawX
                    gy = rawY
                }
            }

            val planarMag = hypot(gx, gy)
            if (planarMag < 0.85f) {
                stepToward(DEFAULT_X, DEFAULT_Y)
                return
            }

            val targetX = (gx / planarMag).coerceIn(-1f, 1f)
            val targetY = (gy / planarMag).coerceIn(-1f, 1f)
            stepToward(targetX, targetY)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun resolveDisplayRotation(context: Context): Int {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
    }

    private fun stepToward(targetX: Float, targetY: Float) {
        val nextX = lightX + (targetX - lightX) * SMOOTHING
        val nextY = lightY + (targetY - lightY) * SMOOTHING
        val len = hypot(nextX, nextY)
        if (len > 0.001f) {
            lightX = nextX / len
            lightY = nextY / len
        } else {
            lightX = DEFAULT_X
            lightY = DEFAULT_Y
        }

        if (abs(lightX - lastNotifiedX) >= NOTIFY_THRESHOLD || abs(lightY - lastNotifiedY) >= NOTIFY_THRESHOLD) {
            lastNotifiedX = lightX
            lastNotifiedY = lightY
            val snapshot = listeners.toList()
            for (cb in snapshot) {
                cb(lightX, lightY)
            }
        }
    }

    fun registerListener(context: Context, listener: (Float, Float) -> Unit) {
        appContext = context.applicationContext
        listeners.add(listener)
        syncSensorRegistration()
    }

    fun unregisterListener(listener: (Float, Float) -> Unit) {
        listeners.remove(listener)
        syncSensorRegistration()
    }

    fun setWindowFocused(context: Context?, focused: Boolean) {
        if (context != null) {
            appContext = context.applicationContext
        }
        if (isWindowFocused == focused) return
        isWindowFocused = focused
        syncSensorRegistration()
    }

    private fun syncSensorRegistration() {
        val ctx = appContext
        val shouldRegister = isWindowFocused &&
                listeners.isNotEmpty() &&
                ctx != null &&
                !LiquidGlassAccessibility.isPowerSaveMode(ctx) &&
                !LiquidGlassAccessibility.prefersReducedMotion(ctx)

        if (shouldRegister && !isRegistered && ctx != null) {
            try {
                if (sensorManager == null) {
                    sensorManager = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                    gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                }
                val sensor = gravitySensor
                if (sensor != null) {
                    sensorManager?.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI)
                    isRegistered = true
                }
            } catch (_: Throwable) {
                isRegistered = false
            }
        } else if (!shouldRegister && isRegistered) {
            try {
                sensorManager?.unregisterListener(sensorListener)
            } catch (_: Throwable) {}
            isRegistered = false
        }
    }
}

internal class SharedAmbientGlassBackdrop(private val palette: AppPalette) {
    var rootView: View? = null

    private var ambientBitmap: Bitmap? = null
    private var ambientShader: BitmapShader? = null
    private var rootW: Int = 0
    private var rootH: Int = 0
    private val shaderMatrix = Matrix()
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun getShader(): BitmapShader? = ambientShader
    fun getRootWidth(): Int = rootW
    fun getRootHeight(): Int = rootH

    fun getRootLocationInWindow(outLoc: IntArray): Boolean {
        val rv = rootView ?: return false
        rv.getLocationInWindow(outLoc)
        return true
    }

    fun buildPreparedBitmap(
        rootWidth: Int,
        rootHeight: Int,
        coverBitmap: Bitmap?,
        fallbackGradient: Drawable?
    ): Bitmap? {
        val safeW = rootWidth.coerceAtLeast(1)
        val safeH = rootHeight.coerceAtLeast(1)
        val scaledW = (safeW / 4).coerceIn(64, 360)
        val scaledH = (safeH / 4).coerceIn(64, 640)
        return try {
            val bmp = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(palette.bg)

            val hasCover = coverBitmap != null && !coverBitmap.isRecycled && coverBitmap.width > 0 && coverBitmap.height > 0
            if (hasCover && coverBitmap != null) {
                val cw = coverBitmap.width.toFloat()
                val ch = coverBitmap.height.toFloat()
                val scale = max(scaledW.toFloat() / cw, scaledH.toFloat() / ch)
                val dx = (scaledW.toFloat() - cw * scale) * 0.5f
                val dy = (scaledH.toFloat() - ch * scale) * 0.5f
                val m = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                }
                val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(coverBitmap, m, bmpPaint)
                applyMultiPassBoxBlur(bmp, radius = 11, passes = 3)
            } else if (fallbackGradient != null) {
                fallbackGradient.setBounds(0, 0, scaledW, scaledH)
                fallbackGradient.draw(canvas)
                applyMultiPassBoxBlur(bmp, radius = 6, passes = 2)
            }

            // Aplica o mesmo scrim tonal do ambientScrimView para fidelidade de contraste claro/escuro
            val scrimDrawable = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (palette.isDark) {
                    intArrayOf(
                        Color.parseColor("#B60A0B10"),
                        Color.parseColor("#9A0E1018"),
                        Color.parseColor("#C2090A0F")
                    )
                } else {
                    intArrayOf(
                        Color.parseColor("#B8F4F6FB"),
                        Color.parseColor("#A4EDF1F8"),
                        Color.parseColor("#C4F1F4FA")
                    )
                }
            )
            scrimDrawable.setBounds(0, 0, scaledW, scaledH)
            scrimDrawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    fun applyPreparedBitmap(prepared: Bitmap?, rootWidth: Int, rootHeight: Int) {
        val safeW = rootWidth.coerceAtLeast(1)
        val safeH = rootHeight.coerceAtLeast(1)
        rootW = safeW
        rootH = safeH
        if (prepared == null || prepared.isRecycled || prepared.width <= 0 || prepared.height <= 0) {
            return
        }
        val shader = BitmapShader(prepared, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shaderMatrix.reset()
        shaderMatrix.setScale(
            safeW.toFloat() / prepared.width.toFloat(),
            safeH.toFloat() / prepared.height.toFloat()
        )
        shader.setLocalMatrix(shaderMatrix)
        val old = ambientBitmap
        ambientBitmap = prepared
        ambientShader = shader
        if (old != null && old !== prepared && !old.isRecycled) {
            old.recycle()
        }
    }

    fun updateSizeIfNeeded(rootWidth: Int, rootHeight: Int, fallbackGradient: Drawable?): Boolean {
        if (rootWidth <= 1 || rootHeight <= 1) return false
        val currentBmp = ambientBitmap
        if (currentBmp == null || currentBmp.isRecycled) {
            val built = buildPreparedBitmap(rootWidth, rootHeight, null, fallbackGradient)
            if (built != null) {
                applyPreparedBitmap(built, rootWidth, rootHeight)
                return true
            }
            return false
        }
        if (abs(rootWidth - rootW) > 1 || abs(rootHeight - rootH) > 1) {
            rootW = rootWidth
            rootH = rootHeight
            shaderMatrix.reset()
            shaderMatrix.setScale(
                rootW.toFloat() / currentBmp.width.toFloat(),
                rootH.toFloat() / currentBmp.height.toFloat()
            )
            ambientShader?.setLocalMatrix(shaderMatrix)
            return true
        }
        return false
    }

    fun drawIntoCanvas(canvas: Canvas, offsetX: Float, offsetY: Float, w: Float, h: Float): Boolean {
        val shader = ambientShader ?: return false
        if (w <= 0f || h <= 0f) return false
        drawPaint.shader = shader
        canvas.save()
        canvas.translate(-offsetX, -offsetY)
        canvas.drawRect(offsetX, offsetY, offsetX + w, offsetY + h, drawPaint)
        canvas.restore()
        return true
    }

    fun release() {
        ambientShader = null
        drawPaint.shader = null
        val old = ambientBitmap
        ambientBitmap = null
        if (old != null && !old.isRecycled) {
            old.recycle()
        }
        rootView = null
    }

    private fun applyMultiPassBoxBlur(bitmap: Bitmap, radius: Int, passes: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 2 || h <= 2 || radius < 1) return
        val r = radius.coerceIn(1, min(w, h) / 2)
        val div = r * 2 + 1
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        for (pass in 0 until passes) {
            // Horizontal pass: pixels -> temp
            for (y in 0 until h) {
                val rowOff = y * w
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -r..r) {
                    val sx = k.coerceIn(0, w - 1)
                    val c = pixels[rowOff + sx]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (x in 0 until w) {
                    temp[rowOff + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val removeX = (x - r).coerceIn(0, w - 1)
                    val addX = (x + r + 1).coerceIn(0, w - 1)
                    val cOut = pixels[rowOff + removeX]
                    val cIn = pixels[rowOff + addX]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
            // Vertical pass: temp -> pixels
            for (x in 0 until w) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (k in -r..r) {
                    val sy = k.coerceIn(0, h - 1)
                    val c = temp[sy * w + x]
                    sumR += (c ushr 16) and 0xFF
                    sumG += (c ushr 8) and 0xFF
                    sumB += c and 0xFF
                }
                for (y in 0 until h) {
                    pixels[y * w + x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                    val removeY = (y - r).coerceIn(0, h - 1)
                    val addY = (y + r + 1).coerceIn(0, h - 1)
                    val cOut = temp[removeY * w + x]
                    val cIn = temp[addY * w + x]
                    sumR += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                    sumG += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                    sumB += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }
}

private const val DIRECT_LENS_AGSL = """
    uniform shader content;
    uniform float2 viewSize;
    uniform float2 rootSize;
    uniform float2 screenOffset;
    uniform float4 radii1;
    uniform float2 lightDir;
    uniform float press;
    uniform float2 touchPos;
    uniform float isDark;
    uniform float4 tintColor;

    float sdRoundedBox4(float2 p, float2 b, float4 r) {
        float2 rx = (p.x >= 0.0) ? float2(r.y, r.z) : float2(r.x, r.w);
        float rad = (p.y >= 0.0) ? rx.y : rx.x;
        float maxR = min(b.x, b.y);
        rad = min(rad, maxR);
        float2 q = abs(p) - b + float2(rad);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
    }

    half4 main(float2 fragCoord) {
        if (viewSize.x <= 1.0 || viewSize.y <= 1.0) {
            return half4(0.0);
        }
        float2 halfSize = viewSize * 0.5;
        float2 p = fragCoord - halfSize;
        float dist = sdRoundedBox4(p, halfSize, radii1);

        float alphaMask = 1.0 - smoothstep(-0.75, 0.75, dist);
        if (alphaMask <= 0.001) {
            return half4(0.0);
        }

        float minDim = min(viewSize.x, viewSize.y);
        float bevel = clamp(minDim * 0.24, 10.0, 32.0);
        float dIn = max(-dist, 0.0);
        float u = clamp(1.0 - dIn / bevel, 0.0, 1.0);
        float slope = u * u;

        float dR = sdRoundedBox4(p + float2(1.0, 0.0), halfSize, radii1);
        float dL = sdRoundedBox4(p - float2(1.0, 0.0), halfSize, radii1);
        float dD = sdRoundedBox4(p + float2(0.0, 1.0), halfSize, radii1);
        float dU = sdRoundedBox4(p - float2(0.0, 1.0), halfSize, radii1);
        float2 grad = float2(dR - dL, dD - dU);
        float2 n = grad / max(length(grad), 0.0001);

        float touchRadius = clamp(minDim * 0.65, 44.0, 150.0);
        float2 toTouch = fragCoord - touchPos;
        float tDist2 = dot(toTouch, toTouch) / max(touchRadius * touchRadius, 1.0);
        float touchBubble = press * exp(-tDist2 * 2.2);
        float2 touchDir = toTouch / max(length(toTouch), 0.0001);
        float touchDisp = touchBubble * 6.0;

        float refrBase = clamp(minDim * 0.16, 6.0, 18.0) * (1.0 + press * 0.35);
        float2 baseOffset = n * (-slope * refrBase) - touchDir * touchDisp;
        float disp = 0.08;

        float2 rootCoord = screenOffset + fragCoord;
        float2 sampleLo = float2(1.0);
        float2 sampleHi = max(rootSize - float2(1.0), float2(1.0));
        float2 pR = clamp(rootCoord + baseOffset * (1.0 + disp), sampleLo, sampleHi);
        float2 pG = clamp(rootCoord + baseOffset, sampleLo, sampleHi);
        float2 pB = clamp(rootCoord + baseOffset * (1.0 - disp), sampleLo, sampleHi);

        half3 refrRgb = half3(
            content.eval(pR).r,
            content.eval(pG).g,
            content.eval(pB).b
        );

        float lum = dot(float3(refrRgb), float3(0.2126, 0.7152, 0.0722));
        float vibAmt = (1.0 - smoothstep(0.65, 0.95, lum)) * (isDark > 0.5 ? 0.22 : 0.18);
        float3 vibRgb = clamp(mix(float3(lum), float3(refrRgb), 1.0 + vibAmt), 0.0, 1.0);

        float adaptiveAlpha = tintColor.a;
        if (isDark > 0.5) {
            adaptiveAlpha = clamp(tintColor.a + smoothstep(0.45, 0.85, lum) * 0.18, 0.18, 0.82);
        } else {
            adaptiveAlpha = clamp(tintColor.a + (1.0 - smoothstep(0.15, 0.55, lum)) * 0.14, 0.38, 0.88);
        }
        float3 glassRgb = mix(vibRgb, tintColor.rgb, adaptiveAlpha);

        float facing = dot(n, -lightDir);
        float lobeF = pow(max(facing, 0.0001), 4.5) * step(0.0, facing);
        float lobeB = pow(max(-facing, 0.0001), 4.5) * step(0.0, -facing);

        float rimBand = 1.0 - smoothstep(0.0, 2.2, dIn);
        float rimSpec = rimBand * (lobeF * (isDark > 0.5 ? 0.62 : 0.92) + lobeB * (isDark > 0.5 ? 0.34 : 0.58));
        float innerGlow = (1.0 - smoothstep(0.0, bevel * 0.75, dIn)) * lobeF * (isDark > 0.5 ? 0.14 : 0.24);
        float touchGlow = touchBubble * (isDark > 0.5 ? 0.10 : 0.14);
        float faintHairline = rimBand * (isDark > 0.5 ? 0.08 : 0.18);

        float3 finalRgb = clamp(glassRgb + float3(rimSpec + innerGlow + touchGlow + faintHairline), 0.0, 1.0);
        return half4(half3(finalRgb * alphaMask), half(alphaMask));
    }
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class DirectShaderGlassRenderer {
    private var shader: RuntimeShader? = null
    private var lastBoundInput: BitmapShader? = null
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val viewLoc = IntArray(2)
    private val rootLoc = IntArray(2)

    var shaderBroken: Boolean = false
        private set

    val isAvailable: Boolean
        get() = !shaderBroken

    private fun ensureShader(): RuntimeShader? {
        if (shaderBroken) return null
        val existing = shader
        if (existing != null) return existing
        return try {
            RuntimeShader(DIRECT_LENS_AGSL).also {
                shader = it
                shaderPaint.shader = it
            }
        } catch (_: Throwable) {
            shaderBroken = true
            null
        }
    }

    fun drawDirect(
        canvas: Canvas,
        hostView: View,
        sharedBackdrop: SharedAmbientGlassBackdrop,
        radii8: FloatArray,
        tintColor: Int,
        press: Float,
        touchX: Float,
        touchY: Float,
        lightX: Float,
        lightY: Float,
        isDark: Boolean
    ): Boolean {
        if (shaderBroken) return false
        val w = hostView.width
        val h = hostView.height
        if (w <= 1 || h <= 1) return false
        val bmpShader = sharedBackdrop.getShader() ?: return false
        val s = ensureShader() ?: return false

        return try {
            if (lastBoundInput !== bmpShader) {
                s.setInputShader("content", bmpShader)
                lastBoundInput = bmpShader
            }

            hostView.getLocationInWindow(viewLoc)
            val hasRoot = sharedBackdrop.getRootLocationInWindow(rootLoc)
            val offX = if (hasRoot) (viewLoc[0] - rootLoc[0]).toFloat() else viewLoc[0].toFloat()
            val offY = if (hasRoot) (viewLoc[1] - rootLoc[1]).toFloat() else viewLoc[1].toFloat()
            val rw = sharedBackdrop.getRootWidth().coerceAtLeast(w).toFloat()
            val rh = sharedBackdrop.getRootHeight().coerceAtLeast(h).toFloat()

            val rTL = radii8.getOrElse(0) { 0f }
            val rTR = radii8.getOrElse(2) { rTL }
            val rBR = radii8.getOrElse(4) { rTL }
            val rBL = radii8.getOrElse(6) { rTL }

            s.setFloatUniform("viewSize", w.toFloat(), h.toFloat())
            s.setFloatUniform("rootSize", rw, rh)
            s.setFloatUniform("screenOffset", offX, offY)
            s.setFloatUniform("radii1", rTL, rTR, rBR, rBL)
            s.setFloatUniform("lightDir", lightX, lightY)
            s.setFloatUniform("press", press.coerceIn(0f, 1f))
            s.setFloatUniform("touchPos", touchX, touchY)
            s.setFloatUniform("isDark", if (isDark) 1f else 0f)
            s.setFloatUniform(
                "tintColor",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f
            )

            shaderPaint.shader = s
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shaderPaint)
            true
        } catch (_: Throwable) {
            shaderBroken = true
            shaderPaint.shader = null
            false
        }
    }

    fun release() {
        shaderPaint.shader = null
        lastBoundInput = null
        shader = null
    }
}

private const val LENS_AGSL = """
    uniform shader content;
    uniform float2 size;
    uniform float4 radii;
    uniform float2 lightDir;
    uniform float press;
    uniform float2 touchPos;
    uniform float isDark;
    uniform float4 tintColor;

    float sdRoundedBox4(float2 p, float2 b, float4 r) {
        float2 rx = (p.x >= 0.0) ? float2(r.y, r.z) : float2(r.x, r.w);
        float rad = (p.y >= 0.0) ? rx.y : rx.x;
        float maxR = min(b.x, b.y);
        rad = min(rad, maxR);
        float2 q = abs(p) - b + float2(rad);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
    }

    half4 main(float2 fragCoord) {
        if (size.x <= 1.0 || size.y <= 1.0) {
            return half4(0.0);
        }
        float2 halfSize = size * 0.5;
        float2 p = fragCoord - halfSize;
        float dist = sdRoundedBox4(p, halfSize, radii);

        float alphaMask = 1.0 - smoothstep(-0.75, 0.75, dist);
        if (alphaMask <= 0.001) {
            return half4(0.0);
        }

        float minDim = min(size.x, size.y);
        float bevel = clamp(minDim * 0.24, 10.0, 32.0);
        float dIn = max(-dist, 0.0);
        float u = clamp(1.0 - dIn / bevel, 0.0, 1.0);
        float slope = u * u;

        float dR = sdRoundedBox4(p + float2(1.0, 0.0), halfSize, radii);
        float dL = sdRoundedBox4(p - float2(1.0, 0.0), halfSize, radii);
        float dD = sdRoundedBox4(p + float2(0.0, 1.0), halfSize, radii);
        float dU = sdRoundedBox4(p - float2(0.0, 1.0), halfSize, radii);
        float2 grad = float2(dR - dL, dD - dU);
        float2 n = grad / max(length(grad), 0.0001);

        float touchRadius = clamp(minDim * 0.65, 44.0, 150.0);
        float2 toTouch = fragCoord - touchPos;
        float tDist2 = dot(toTouch, toTouch) / max(touchRadius * touchRadius, 1.0);
        float touchBubble = press * exp(-tDist2 * 2.2);
        float2 touchDir = toTouch / max(length(toTouch), 0.0001);
        float touchDisp = touchBubble * 6.0;

        float refrBase = clamp(minDim * 0.16, 6.0, 18.0) * (1.0 + press * 0.35);
        float2 baseOffset = n * (-slope * refrBase) - touchDir * touchDisp;
        float disp = 0.08;

        float2 sampleLo = float2(1.0);
        float2 sampleHi = max(size - float2(1.0), float2(1.0));
        float2 pR = clamp(fragCoord + baseOffset * (1.0 + disp), sampleLo, sampleHi);
        float2 pG = clamp(fragCoord + baseOffset, sampleLo, sampleHi);
        float2 pB = clamp(fragCoord + baseOffset * (1.0 - disp), sampleLo, sampleHi);

        half3 refrRgb = half3(
            content.eval(pR).r,
            content.eval(pG).g,
            content.eval(pB).b
        );

        float lum = dot(float3(refrRgb), float3(0.2126, 0.7152, 0.0722));
        float vibAmt = (1.0 - smoothstep(0.65, 0.95, lum)) * (isDark > 0.5 ? 0.22 : 0.18);
        float3 vibRgb = clamp(mix(float3(lum), float3(refrRgb), 1.0 + vibAmt), 0.0, 1.0);

        float adaptiveAlpha = tintColor.a;
        if (isDark > 0.5) {
            adaptiveAlpha = clamp(tintColor.a + smoothstep(0.45, 0.85, lum) * 0.18, 0.18, 0.82);
        } else {
            adaptiveAlpha = clamp(tintColor.a + (1.0 - smoothstep(0.15, 0.55, lum)) * 0.14, 0.38, 0.88);
        }
        float3 glassRgb = mix(vibRgb, tintColor.rgb, adaptiveAlpha);

        float facing = dot(n, -lightDir);
        float lobeF = pow(max(facing, 0.0001), 4.5) * step(0.0, facing);
        float lobeB = pow(max(-facing, 0.0001), 4.5) * step(0.0, -facing);

        float rimBand = 1.0 - smoothstep(0.0, 2.2, dIn);
        float rimSpec = rimBand * (lobeF * (isDark > 0.5 ? 0.62 : 0.92) + lobeB * (isDark > 0.5 ? 0.34 : 0.58));
        float innerGlow = (1.0 - smoothstep(0.0, bevel * 0.75, dIn)) * lobeF * (isDark > 0.5 ? 0.14 : 0.24);
        float touchGlow = touchBubble * (isDark > 0.5 ? 0.10 : 0.14);
        float faintHairline = rimBand * (isDark > 0.5 ? 0.08 : 0.18);

        float3 finalRgb = clamp(glassRgb + float3(rimSpec + innerGlow + touchGlow + faintHairline), 0.0, 1.0);
        return half4(half3(finalRgb * alphaMask), half(alphaMask));
    }
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlassLensRenderer {
    private val renderNode = RenderNode("LiquidGlassLens")
    private var shader: RuntimeShader? = null
    private var cachedEffect: RenderEffect? = null
    private val viewLoc = IntArray(2)
    private val backdropLoc = IntArray(2)
    private val rootLoc = IntArray(2)

    private var lastW = -1
    private var lastH = -1
    private var lastRTL = -1
    private var lastRTR = -1
    private var lastRBR = -1
    private var lastRBL = -1
    private var lastQPress = -1
    private var lastQTx = -1
    private var lastQTy = -1
    private var lastQLx = Int.MIN_VALUE
    private var lastQLy = Int.MIN_VALUE
    private var lastBlurPx = -1
    private var lastTint = 0
    private var lastIsDark = false

    var shaderBroken: Boolean = false
        private set

    val isAvailable: Boolean
        get() = !shaderBroken

    private fun ensureShader(): RuntimeShader? {
        if (shaderBroken) return null
        val existing = shader
        if (existing != null) return existing
        return try {
            RuntimeShader(LENS_AGSL).also { shader = it }
        } catch (_: Throwable) {
            shaderBroken = true
            null
        }
    }

    private fun updateEffectIfNeeded(
        w: Int,
        h: Int,
        rTL: Float,
        rTR: Float,
        rBR: Float,
        rBL: Float,
        press: Float,
        touchX: Float,
        touchY: Float,
        lightX: Float,
        lightY: Float,
        blurRadiusPx: Float,
        tintColor: Int,
        isDark: Boolean
    ): Boolean {
        val s = ensureShader() ?: return false
        val qRTL = (rTL * 2f).roundToInt()
        val qRTR = (rTR * 2f).roundToInt()
        val qRBR = (rBR * 2f).roundToInt()
        val qRBL = (rBL * 2f).roundToInt()
        val qPress = (press.coerceIn(0f, 1f) * 100f).roundToInt()
        val qTx = if (qPress > 0) (touchX / 2f).roundToInt() else 0
        val qTy = if (qPress > 0) (touchY / 2f).roundToInt() else 0
        val qLx = (lightX * 200f).roundToInt()
        val qLy = (lightY * 200f).roundToInt()
        val qBlur = (blurRadiusPx.coerceAtLeast(0.5f) * 2f).roundToInt()

        if (cachedEffect != null &&
            w == lastW && h == lastH &&
            qRTL == lastRTL && qRTR == lastRTR && qRBR == lastRBR && qRBL == lastRBL &&
            qPress == lastQPress && qTx == lastQTx && qTy == lastQTy &&
            qLx == lastQLx && qLy == lastQLy &&
            qBlur == lastBlurPx && tintColor == lastTint && isDark == lastIsDark
        ) {
            return true
        }

        return try {
            s.setFloatUniform("size", w.toFloat(), h.toFloat())
            s.setFloatUniform("radii", qRTL * 0.5f, qRTR * 0.5f, qRBR * 0.5f, qRBL * 0.5f)
            s.setFloatUniform("lightDir", qLx / 200f, qLy / 200f)
            s.setFloatUniform("press", qPress / 100f)
            s.setFloatUniform("touchPos", qTx * 2f, qTy * 2f)
            s.setFloatUniform("isDark", if (isDark) 1f else 0f)
            s.setFloatUniform(
                "tintColor",
                Color.red(tintColor) / 255f,
                Color.green(tintColor) / 255f,
                Color.blue(tintColor) / 255f,
                Color.alpha(tintColor) / 255f
            )

            val lens = RenderEffect.createRuntimeShaderEffect(s, "content")
            val blurVal = (qBlur * 0.5f).coerceAtLeast(0.5f)
            val blur = RenderEffect.createBlurEffect(blurVal, blurVal, Shader.TileMode.CLAMP)
            val chained = RenderEffect.createChainEffect(lens, blur)
            renderNode.setRenderEffect(chained)
            cachedEffect = chained

            lastW = w
            lastH = h
            lastRTL = qRTL
            lastRTR = qRTR
            lastRBR = qRBR
            lastRBL = qRBL
            lastQPress = qPress
            lastQTx = qTx
            lastQTy = qTy
            lastQLx = qLx
            lastQLy = qLy
            lastBlurPx = qBlur
            lastTint = tintColor
            lastIsDark = isDark
            true
        } catch (_: Throwable) {
            shaderBroken = true
            cachedEffect = null
            try {
                renderNode.setRenderEffect(null)
            } catch (_: Throwable) {}
            false
        }
    }

    private fun drawOverlaySourceInto(rec: Canvas, source: View) {
        if (source.width <= 0 || source.height <= 0) return
        source.getLocationInWindow(backdropLoc)
        val relX = (backdropLoc[0] - viewLoc[0]).toFloat()
        val relY = (backdropLoc[1] - viewLoc[1]).toFloat()
        if (source is ScrollView) {
            val child = source.getChildAt(0) ?: return
            rec.save()
            rec.clipRect(relX, relY, relX + source.width, relY + source.height)
            rec.translate(relX - source.scrollX.toFloat(), relY - source.scrollY.toFloat())
            child.draw(rec)
            rec.restore()
        } else {
            rec.save()
            rec.translate(relX, relY)
            source.draw(rec)
            rec.restore()
        }
    }

    fun drawLens(
        canvas: Canvas,
        hostView: View,
        backdropSource: View?,
        radii8: FloatArray,
        tintColor: Int,
        blurRadiusPx: Float,
        press: Float,
        touchX: Float,
        touchY: Float,
        lightX: Float,
        lightY: Float,
        isDark: Boolean,
        extraOverlaySource: View? = null,
        secondOverlaySource: View? = null,
        sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null,
        fallbackFillColor: Int = Color.TRANSPARENT
    ): Boolean {
        if (shaderBroken || !canvas.isHardwareAccelerated) return false
        val w = hostView.width
        val h = hostView.height
        if (w <= 1 || h <= 1) return false
        if (sharedAmbientBackdrop == null && backdropSource == null && extraOverlaySource == null && secondOverlaySource == null) {
            return false
        }

        val rTL = radii8.getOrElse(0) { 0f }
        val rTR = radii8.getOrElse(2) { rTL }
        val rBR = radii8.getOrElse(4) { rTL }
        val rBL = radii8.getOrElse(6) { rTL }

        if (!updateEffectIfNeeded(w, h, rTL, rTR, rBR, rBL, press, touchX, touchY, lightX, lightY, blurRadiusPx, tintColor, isDark)) {
            return false
        }

        return try {
            hostView.getLocationInWindow(viewLoc)
            renderNode.setPosition(0, 0, w, h)
            val rec = renderNode.beginRecording(w, h)
            try {
                if (Color.alpha(fallbackFillColor) > 0) {
                    rec.drawColor(fallbackFillColor)
                }
                LiquidGlassCaptureGuard.withCapture {
                    var drewAmbient = false
                    if (sharedAmbientBackdrop != null) {
                        val hasRoot = sharedAmbientBackdrop.getRootLocationInWindow(rootLoc)
                        val offX = if (hasRoot) (viewLoc[0] - rootLoc[0]).toFloat() else viewLoc[0].toFloat()
                        val offY = if (hasRoot) (viewLoc[1] - rootLoc[1]).toFloat() else viewLoc[1].toFloat()
                        drewAmbient = sharedAmbientBackdrop.drawIntoCanvas(rec, offX, offY, w.toFloat(), h.toFloat())
                    }
                    if (!drewAmbient && backdropSource != null) {
                        drawOverlaySourceInto(rec, backdropSource)
                    }
                    if (extraOverlaySource != null) {
                        drawOverlaySourceInto(rec, extraOverlaySource)
                    }
                    if (secondOverlaySource != null) {
                        drawOverlaySourceInto(rec, secondOverlaySource)
                    }
                }
            } finally {
                renderNode.endRecording()
            }
            canvas.drawRenderNode(renderNode)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun release() {
        try {
            renderNode.setRenderEffect(null)
            renderNode.discardDisplayList()
        } catch (_: Throwable) {}
        cachedEffect = null
    }
}

internal open class LiquidGlassLinearLayout(
    context: Context,
    private val palette: AppPalette,
    initialCornerRadiusPx: Float = 24f * context.resources.displayMetrics.density,
    initialCornerRadii: FloatArray? = null,
    initialTintColor: Int = if (palette.isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
) : LinearLayout(context) {

    var sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null
    var glassTintColor: Int = initialTintColor
    var enableTouchPress: Boolean = true
    var enableSensorHighlight: Boolean = true

    private val currentRadii8 = FloatArray(8)
    private val fallbackDrawable: Drawable
    private var directRenderer: Any? = null

    private var pressProgress = 0f
    private var touchX = 0f
    private var touchY = 0f
    private var pressAnimator: ValueAnimator? = null

    private var lightX = LiquidGlassLightController.DEFAULT_X
    private var lightY = LiquidGlassLightController.DEFAULT_Y
    private val lightListener: (Float, Float) -> Unit = { lx, ly ->
        lightX = lx
        lightY = ly
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            invalidate()
        }
    }

    private val highContrastFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = palette.cardBg
    }
    private val highContrastStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * context.resources.displayMetrics.density
        color = palette.cardStroke
    }
    private val highContrastPath = Path()
    private val highContrastRect = RectF()

    init {
        if (initialCornerRadii != null && initialCornerRadii.size == 8) {
            System.arraycopy(initialCornerRadii, 0, currentRadii8, 0, 8)
        } else {
            val r = initialCornerRadiusPx.coerceAtLeast(0f)
            for (i in 0 until 8) currentRadii8[i] = r
        }

        fallbackDrawable = createGlassOrTonalBackground(
            context = context,
            palette = palette,
            fillColor = initialTintColor,
            cornerRadiusPx = currentRadii8[0],
            cornerRadii = if (initialCornerRadii != null) currentRadii8.copyOf() else null,
            drawInnerSheen = true
        )

        if (palette.isLiquidGlass) {
            setWillNotDraw(false)
            background = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                directRenderer = DirectShaderGlassRenderer()
            }
        } else {
            background = fallbackDrawable
        }
    }

    fun setGlassCornerRadius(radiusPx: Float) {
        val safe = radiusPx.coerceAtLeast(0f)
        for (i in 0 until 8) currentRadii8[i] = safe
        updateDrawableCornerRadius(fallbackDrawable, safe)
        if (palette.isLiquidGlass) invalidate()
    }

    fun setGlassCornerRadii(radii8: FloatArray) {
        if (radii8.size != 8) return
        System.arraycopy(radii8, 0, currentRadii8, 0, 8)
        updateDrawableCornerRadii(fallbackDrawable, currentRadii8.copyOf())
        if (palette.isLiquidGlass) invalidate()
    }

    private fun animatePress(target: Float) {
        if (LiquidGlassAccessibility.prefersReducedMotion(context)) {
            pressAnimator?.cancel()
            if (pressProgress != 0f) {
                pressProgress = 0f
                invalidate()
            }
            return
        }
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressProgress, target).apply {
            duration = if (target > 0.5f) 180L else 320L
            interpolator = if (target > 0.5f) DecelerateInterpolator() else M3SpringInterpolator(0.65f, 18f)
            addUpdateListener { anim ->
                pressProgress = (anim.animatedValue as Float).coerceIn(0f, 1f)
                invalidate()
            }
            start()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (palette.isLiquidGlass && enableTouchPress && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchX = ev.x
                    touchY = ev.y
                    animatePress(1f)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pressProgress > 0.05f) {
                        touchX = ev.x
                        touchY = ev.y
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animatePress(0f)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (palette.isLiquidGlass && enableSensorHighlight && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lightX = LiquidGlassLightController.lightX
            lightY = LiquidGlassLightController.lightY
            LiquidGlassLightController.registerListener(context, lightListener)
        }
    }

    override fun onDetachedFromWindow() {
        pressAnimator?.cancel()
        if (palette.isLiquidGlass && enableSensorHighlight) {
            LiquidGlassLightController.unregisterListener(lightListener)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (directRenderer as? DirectShaderGlassRenderer)?.release()
        }
        super.onDetachedFromWindow()
    }

    override fun draw(canvas: Canvas) {
        if (!palette.isLiquidGlass) {
            super.draw(canvas)
            return
        }

        val w = width
        val h = height
        if (w > 0 && h > 0) {
            if (LiquidGlassAccessibility.prefersReducedTransparency(context)) {
                highContrastRect.set(0f, 0f, w.toFloat(), h.toFloat())
                highContrastPath.reset()
                highContrastPath.addRoundRect(highContrastRect, currentRadii8, Path.Direction.CW)
                canvas.drawPath(highContrastPath, highContrastFillPaint)
                canvas.drawPath(highContrastPath, highContrastStrokePaint)
            } else {
                var renderedDirect = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
                    val renderer = directRenderer as? DirectShaderGlassRenderer
                    val sharedBg = sharedAmbientBackdrop
                    if (renderer != null && renderer.isAvailable && sharedBg != null) {
                        renderedDirect = renderer.drawDirect(
                            canvas = canvas,
                            hostView = this,
                            sharedBackdrop = sharedBg,
                            radii8 = currentRadii8,
                            tintColor = glassTintColor,
                            press = pressProgress,
                            touchX = touchX,
                            touchY = touchY,
                            lightX = lightX,
                            lightY = lightY,
                            isDark = palette.isDark
                        )
                    }
                }
                if (!renderedDirect) {
                    fallbackDrawable.setBounds(0, 0, w, h)
                    fallbackDrawable.draw(canvas)
                }
            }
        }
        super.draw(canvas)
    }
}

internal class LiquidGlassDropletView(
    context: Context,
    private val palette: AppPalette,
    private val indicatorColor: Int
) : View(context) {

    var sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null
    var backdropSource: View? = null
    var liveBackdropOverlaySource: View? = null
    var labelsBackdropSource: View? = null

    private val density = context.resources.displayMetrics.density
    private val pillRadii8 = FloatArray(8) { 99f * density }
    private val fallbackDrawable: LiquidGlassDrawable
    private var lensRenderer: Any? = null
    private var pressAmount = 0f
    private var lightX = LiquidGlassLightController.DEFAULT_X
    private var lightY = LiquidGlassLightController.DEFAULT_Y

    private val lightListener: (Float, Float) -> Unit = { lx, ly ->
        lightX = lx
        lightY = ly
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            invalidate()
        }
    }

    init {
        fallbackDrawable = LiquidGlassDrawable(
            initialFillColor = indicatorColor,
            strokeTopColor = withAlpha(Color.WHITE, if (palette.isDark) 0.48f else 0.82f),
            strokeBottomColor = withAlpha(Color.WHITE, 0.14f),
            innerHighlightColor = withAlpha(Color.WHITE, if (palette.isDark) 0.24f else 0.36f),
            strokeWidthPx = 1.05f * density,
            initialCornerRadiusPx = 99f * density,
            drawInnerSheen = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lensRenderer = LiquidGlassLensRenderer()
        }
    }

    fun setPressAmount(amount: Float) {
        val clamped = amount.coerceIn(0f, 1f)
        if (abs(pressAmount - clamped) > 0.005f) {
            pressAmount = clamped
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lightX = LiquidGlassLightController.lightX
            lightY = LiquidGlassLightController.lightY
            LiquidGlassLightController.registerListener(context, lightListener)
        }
    }

    override fun onDetachedFromWindow() {
        LiquidGlassLightController.unregisterListener(lightListener)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (lensRenderer as? LiquidGlassLensRenderer)?.release()
        }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (LiquidGlassCaptureGuard.isCapturing) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        var renderedGpu = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            canvas.isHardwareAccelerated &&
            !LiquidGlassAccessibility.prefersReducedTransparency(context)
        ) {
            val renderer = lensRenderer as? LiquidGlassLensRenderer
            val hasSource = sharedAmbientBackdrop != null || backdropSource != null || labelsBackdropSource != null
            if (renderer != null && renderer.isAvailable && hasSource) {
                val dropletTint = withAlpha(indicatorColor, if (palette.isDark) 0.74f else 0.82f)
                renderedGpu = renderer.drawLens(
                    canvas = canvas,
                    hostView = this,
                    backdropSource = backdropSource,
                    radii8 = pillRadii8,
                    tintColor = dropletTint,
                    blurRadiusPx = 3.0f * density,
                    press = pressAmount,
                    touchX = w * 0.5f,
                    touchY = h * 0.5f,
                    lightX = lightX,
                    lightY = lightY,
                    isDark = palette.isDark,
                    extraOverlaySource = liveBackdropOverlaySource,
                    secondOverlaySource = labelsBackdropSource,
                    sharedAmbientBackdrop = sharedAmbientBackdrop,
                    fallbackFillColor = if (sharedAmbientBackdrop == null && backdropSource == null) palette.glassSubSurfaceBg else Color.TRANSPARENT
                )
            }
        }
        if (!renderedGpu) {
            fallbackDrawable.setBounds(0, 0, w, h)
            fallbackDrawable.draw(canvas)
        }
    }
}

internal enum class ScrollBlurEdge {
    TOP,
    BOTTOM
}

@RequiresApi(Build.VERSION_CODES.S)
internal class ScrollEdgeBlurGpuHelper(
    density: Float,
    private val edge: ScrollBlurEdge = ScrollBlurEdge.TOP
) {
    private val weakBlurNode = RenderNode("ScrollEdgeWeakBlur_${edge.name}")
    private val strongBlurNode = RenderNode("ScrollEdgeStrongBlur_${edge.name}")
    private var effectsBound = false
    private val weakRadius = 6f * density
    private val strongRadius = 18f * density
    private val weakMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val strongMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private var lastMaskH = -1

    private fun ensureEffectsAndMasks(h: Int) {
        if (!effectsBound) {
            weakBlurNode.setRenderEffect(RenderEffect.createBlurEffect(weakRadius, weakRadius, Shader.TileMode.CLAMP))
            strongBlurNode.setRenderEffect(RenderEffect.createBlurEffect(strongRadius, strongRadius, Shader.TileMode.CLAMP))
            effectsBound = true
        }
        if (h != lastMaskH && h > 0) {
            lastMaskH = h
            if (edge == ScrollBlurEdge.TOP) {
                weakMaskPaint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    Color.BLACK, Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                strongMaskPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.58f,
                    Color.BLACK, Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            } else {
                weakMaskPaint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    Color.TRANSPARENT, Color.BLACK,
                    Shader.TileMode.CLAMP
                )
                strongMaskPaint.shader = LinearGradient(
                    0f, h * 0.42f, 0f, h.toFloat(),
                    Color.TRANSPARENT, Color.BLACK,
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    fun drawEdgeBlur(canvas: Canvas, width: Int, height: Int, scrollView: ScrollView, alphaFrac: Float): Boolean {
        if (!canvas.isHardwareAccelerated || width <= 1 || height <= 1) return false
        val contentChild = scrollView.getChildAt(0) ?: return false
        return try {
            ensureEffectsAndMasks(height)
            val margin = (height * 0.45f).roundToInt().coerceAtLeast(8)
            val recH = height + margin

            weakBlurNode.setPosition(0, 0, width, recH)
            strongBlurNode.setPosition(0, 0, width, recH)

            val translateY = if (edge == ScrollBlurEdge.TOP) {
                -scrollView.scrollY.toFloat()
            } else {
                -(scrollView.scrollY + scrollView.height - height - margin).toFloat()
            }

            LiquidGlassCaptureGuard.withCapture {
                val rec1 = weakBlurNode.beginRecording(width, recH)
                try {
                    rec1.translate(-scrollView.scrollX.toFloat(), translateY)
                    contentChild.draw(rec1)
                } finally {
                    weakBlurNode.endRecording()
                }
                val rec2 = strongBlurNode.beginRecording(width, recH)
                try {
                    rec2.translate(-scrollView.scrollX.toFloat(), translateY)
                    contentChild.draw(rec2)
                } finally {
                    strongBlurNode.endRecording()
                }
            }

            val nodeOffsetY = if (edge == ScrollBlurEdge.TOP) 0f else -margin.toFloat()
            val layerAlpha = (alphaFrac.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

            val saveWeak = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), layerAlpha)
            canvas.save()
            canvas.translate(0f, nodeOffsetY)
            canvas.drawRenderNode(weakBlurNode)
            canvas.restore()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), weakMaskPaint)
            canvas.restoreToCount(saveWeak)

            val saveStrong = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), layerAlpha)
            canvas.save()
            canvas.translate(0f, nodeOffsetY)
            canvas.drawRenderNode(strongBlurNode)
            canvas.restore()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), strongMaskPaint)
            canvas.restoreToCount(saveStrong)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun release() {
        try {
            weakBlurNode.setRenderEffect(null)
            weakBlurNode.discardDisplayList()
            strongBlurNode.setRenderEffect(null)
            strongBlurNode.discardDisplayList()
        } catch (_: Throwable) {}
        effectsBound = false
    }
}

internal class ScrollEdgeBlurView(
    context: Context,
    private val isDark: Boolean,
    private val scrimColor: Int,
    private val edge: ScrollBlurEdge = ScrollBlurEdge.TOP
) : View(context) {

    private var boundScrollView: ScrollView? = null
    private var scrollListener: ViewTreeObserver.OnScrollChangedListener? = null
    private var edgeAlphaFrac: Float = 0f
    private var gpuHelper: Any? = null
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastScrimH = -1
    private var lastScrimAlpha = -1

    init {
        isClickable = false
        isFocusable = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            gpuHelper = ScrollEdgeBlurGpuHelper(context.resources.displayMetrics.density, edge)
        }
    }

    private fun computeEdgeAlphaFrac(scrollView: ScrollView): Float {
        val rampPx = (24f * resources.displayMetrics.density).coerceAtLeast(1f)
        return if (edge == ScrollBlurEdge.TOP) {
            (scrollView.scrollY.toFloat() / rampPx).coerceIn(0f, 1f)
        } else {
            val child = scrollView.getChildAt(0) ?: return 0f
            val svH = scrollView.height
            val stripH = if (height > 0) height else (72f * resources.displayMetrics.density).roundToInt()
            if (svH <= 0) return 0f
            val realContentBottom = (child.height - child.paddingBottom).coerceAtLeast(0)
            val overlapPx = (realContentBottom - scrollView.scrollY) - (svH - stripH)
            (overlapPx.toFloat() / rampPx).coerceIn(0f, 1f)
        }
    }

    fun refreshEdgeState() {
        val sv = boundScrollView ?: return
        edgeAlphaFrac = computeEdgeAlphaFrac(sv)
        invalidate()
    }

    fun bindScrollView(scrollView: ScrollView, onScrollTick: (() -> Unit)? = null) {
        unbindScrollView()
        boundScrollView = scrollView
        val listener = ViewTreeObserver.OnScrollChangedListener {
            val nextFrac = computeEdgeAlphaFrac(scrollView)
            edgeAlphaFrac = nextFrac
            if (nextFrac > 0.005f || visibility == View.VISIBLE) {
                invalidate()
            }
            onScrollTick?.invoke()
        }
        scrollListener = listener
        scrollView.viewTreeObserver.addOnScrollChangedListener(listener)
        edgeAlphaFrac = computeEdgeAlphaFrac(scrollView)
        invalidate()
    }

    private fun unbindScrollView() {
        val sv = boundScrollView
        val l = scrollListener
        if (sv != null && l != null && sv.viewTreeObserver.isAlive) {
            sv.viewTreeObserver.removeOnScrollChangedListener(l)
        }
        boundScrollView = null
        scrollListener = null
    }

    override fun onDetachedFromWindow() {
        unbindScrollView()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (gpuHelper as? ScrollEdgeBlurGpuHelper)?.release()
        }
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (LiquidGlassCaptureGuard.isCapturing) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val sv = boundScrollView
        if (sv != null) {
            edgeAlphaFrac = computeEdgeAlphaFrac(sv)
        }
        if (edgeAlphaFrac <= 0.005f) return

        var drewGpu = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            sv != null &&
            canvas.isHardwareAccelerated &&
            !LiquidGlassAccessibility.prefersReducedTransparency(context)
        ) {
            val helper = gpuHelper as? ScrollEdgeBlurGpuHelper
            if (helper != null) {
                drewGpu = helper.drawEdgeBlur(canvas, w, h, sv, edgeAlphaFrac)
            }
        }

        val targetAlpha = if (drewGpu) {
            ((if (isDark) 0.44f else 0.52f) * edgeAlphaFrac * 255f).roundToInt().coerceIn(0, 255)
        } else {
            ((if (isDark) 0.86f else 0.90f) * edgeAlphaFrac * 255f).roundToInt().coerceIn(0, 255)
        }
        if (h != lastScrimH || targetAlpha != lastScrimAlpha) {
            lastScrimH = h
            lastScrimAlpha = targetAlpha
            val edgeColor = Color.argb(targetAlpha, Color.red(scrimColor), Color.green(scrimColor), Color.blue(scrimColor))
            scrimPaint.shader = if (edge == ScrollBlurEdge.TOP) {
                LinearGradient(0f, 0f, 0f, h.toFloat(), edgeColor, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(0f, 0f, 0f, h.toFloat(), Color.TRANSPARENT, edgeColor, Shader.TileMode.CLAMP)
            }
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), scrimPaint)
    }
}

internal fun createTonalRipple(
    palette: AppPalette,
    content: Drawable?,
    rippleColor: Int = withAlpha(palette.accent, 0.14f),
    mask: Drawable? = null
): Drawable {
    return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
}

internal fun styleM3ChipPill(
    context: Context,
    palette: AppPalette,
    tv: TextView,
    selected: Boolean,
    preserveTypeface: Boolean = false
) {
    tv.setTextColor(if (selected) palette.accentOnPrimary else palette.bodyText)
    if (!preserveTypeface) {
        tv.typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
    }
    val density = context.resources.displayMetrics.density
    val radiusPx = ((if (selected) 99 else 12) * density).toInt().toFloat()
    val bgShape: Drawable = if (palette.isLiquidGlass) {
        if (selected) {
            LiquidGlassDrawable(
                initialFillColor = palette.accent,
                strokeTopColor = withAlpha(Color.WHITE, if (palette.isDark) 0.44f else 0.72f),
                strokeBottomColor = withAlpha(Color.WHITE, 0.12f),
                innerHighlightColor = withAlpha(Color.WHITE, if (palette.isDark) 0.20f else 0.30f),
                strokeWidthPx = 1.0f * density,
                initialCornerRadiusPx = radiusPx,
                drawInnerSheen = true
            )
        } else {
            LiquidGlassDrawable(
                initialFillColor = palette.glassPillBg,
                strokeTopColor = palette.glassStrokeTop,
                strokeBottomColor = palette.glassStrokeBottom,
                innerHighlightColor = palette.glassInnerHighlight,
                strokeWidthPx = 1.0f * density,
                initialCornerRadiusPx = radiusPx,
                drawInnerSheen = false
            )
        }
    } else {
        GradientDrawable().apply {
            setColor(if (selected) palette.accent else palette.toggleRowBg)
            cornerRadius = radiusPx
        }
    }
    tv.background = createTonalRipple(palette, bgShape)
}

internal fun attachPressMorph(
    view: View,
    bgDrawable: Drawable,
    restRadiusPx: Float = (99 * view.resources.displayMetrics.density).toInt().toFloat(),
    pressedRadiusPx: Float = (14 * view.resources.displayMetrics.density).toInt().toFloat()
) {
    var currentRadius = restRadiusPx
    var morphAnimator: ValueAnimator? = null
    view.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                morphAnimator?.cancel()
                morphAnimator = ValueAnimator.ofFloat(currentRadius, pressedRadiusPx).apply {
                    duration = 90L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        currentRadius = (anim.animatedValue as Float).coerceAtLeast(0f)
                        updateDrawableCornerRadius(bgDrawable, currentRadius)
                    }
                    start()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                morphAnimator?.cancel()
                morphAnimator = ValueAnimator.ofFloat(currentRadius, restRadiusPx).apply {
                    duration = 280L
                    interpolator = M3SpringInterpolator(0.65f, 18f)
                    addUpdateListener { anim ->
                        currentRadius = (anim.animatedValue as Float).coerceAtLeast(0f)
                        updateDrawableCornerRadius(bgDrawable, currentRadius)
                    }
                    start()
                }
            }
        }
        false
    }
}

private fun applyChildrenFadeAlpha(target: View, alphaValue: Float) {
    val safe = alphaValue.coerceIn(0f, 1f)
    if (target is ViewGroup) {
        target.alpha = 1f
        for (i in 0 until target.childCount) {
            target.getChildAt(i)?.alpha = safe
        }
    } else {
        target.alpha = safe
    }
}

internal fun animateExpandCollapse(
    target: View,
    expand: Boolean,
    parentWidthPx: Int,
    onStep: (() -> Unit)? = null
) {
    (target.tag as? ValueAnimator)?.cancel()
    val lp = target.layoutParams ?: LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    if (expand) {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(parentWidthPx.coerceAtLeast(1), View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        target.measure(widthSpec, heightSpec)
        val targetH = target.measuredHeight.coerceAtLeast(1)

        val startH = if (target.visibility == View.VISIBLE && target.height > 0) target.height else 0
        lp.height = startH
        target.layoutParams = lp
        if (startH == 0) {
            applyChildrenFadeAlpha(target, 0f)
        }
        target.visibility = View.VISIBLE

        var cancelled = false
        val animator = ValueAnimator.ofInt(startH, targetH).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                val curLp = target.layoutParams
                curLp.height = h
                target.layoutParams = curLp
                applyChildrenFadeAlpha(target, anim.animatedFraction)
                (target.parent as? View)?.invalidate()
                onStep?.invoke()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        val curLp = target.layoutParams
                        curLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        target.layoutParams = curLp
                        applyChildrenFadeAlpha(target, 1f)
                        (target.parent as? View)?.invalidate()
                        onStep?.invoke()
                    }
                }
            })
            start()
        }
        target.tag = animator
    } else {
        val startH = if (target.height > 0) target.height else target.measuredHeight
        if (startH <= 0) {
            target.visibility = View.GONE
            lp.height = LinearLayout.LayoutParams.WRAP_CONTENT
            target.layoutParams = lp
            applyChildrenFadeAlpha(target, 1f)
            (target.parent as? View)?.invalidate()
            onStep?.invoke()
            return
        }
        var cancelled = false
        val animator = ValueAnimator.ofInt(startH, 0).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                val curLp = target.layoutParams
                curLp.height = h
                target.layoutParams = curLp
                applyChildrenFadeAlpha(target, 1f - anim.animatedFraction)
                (target.parent as? View)?.invalidate()
                onStep?.invoke()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        target.visibility = View.GONE
                        val curLp = target.layoutParams
                        curLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        target.layoutParams = curLp
                        applyChildrenFadeAlpha(target, 1f)
                        (target.parent as? View)?.invalidate()
                        onStep?.invoke()
                    }
                }
            })
            start()
        }
        target.tag = animator
    }
}

internal class M3SpringInterpolator(
    private val zeta: Float = 0.68f,
    private val omega: Float = 16f
) : TimeInterpolator {

    private val endVal: Float = evaluateRaw(1f)

    private fun evaluateRaw(t: Float): Float {
        val z = zeta.coerceIn(0.05f, 0.999f).toDouble()
        val w = omega.toDouble()
        val sqrtTerm = sqrt(1.0 - z * z)
        val wd = w * sqrtTerm
        val decay = exp(-z * w * t.toDouble())
        val osc = cos(wd * t.toDouble()) + (z / sqrtTerm) * sin(wd * t.toDouble())
        return (1.0 - decay * osc).toFloat()
    }

    override fun getInterpolation(input: Float): Float {
        if (input <= 0f) return 0f
        if (input >= 1f) return 1f
        val raw = evaluateRaw(input)
        return if (abs(endVal) > 1e-4f) raw / endVal else raw
    }
}

internal class M3ExpressiveChevronView(
    context: Context,
    private val palette: AppPalette
) : View(context) {

    private var expanded = false
    private var spatialProgress = 0f
    private var colorProgress = 0f
    private var spatialAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.15f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bgRect = RectF()
    private val arrowPath = Path().apply {
        moveTo(7.2f, 9.7f)
        lineTo(12.0f, 14.5f)
        lineTo(16.8f, 9.7f)
    }

    fun setExpanded(isExpanded: Boolean, animate: Boolean = true) {
        if (expanded == isExpanded && !animate) {
            spatialProgress = if (isExpanded) 1f else 0f
            colorProgress = spatialProgress
            invalidate()
            return
        }
        expanded = isExpanded
        val target = if (isExpanded) 1f else 0f
        spatialAnimator?.cancel()
        colorAnimator?.cancel()
        if (animate) {
            spatialAnimator = ValueAnimator.ofFloat(spatialProgress, target).apply {
                duration = 360L
                interpolator = M3SpringInterpolator(0.62f, 15.5f)
                addUpdateListener {
                    spatialProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            colorAnimator = ValueAnimator.ofFloat(colorProgress, target).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    colorProgress = (it.animatedValue as Float).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        } else {
            spatialProgress = target
            colorProgress = target
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        spatialAnimator?.cancel()
        colorAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultPx = (32f * resources.displayMetrics.density).roundToInt()
        setMeasuredDimension(
            resolveSize(defaultPx, widthMeasureSpec),
            resolveSize(defaultPx, heightMeasureSpec)
        )
    }

    private fun lerpColor(a: Int, b: Int, tRaw: Float): Int = blendColorsWithAlpha(a, b, tRaw)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = min(w, h)
        if (size <= 0f) return

        val left = (w - size) * 0.5f
        val top = (h - size) * 0.5f
        bgRect.set(left, top, left + size, top + size)

        // Shape Morphing: círculo (0.50) -> quadrado arredondado (0.31)
        val radiusFrac = (0.50f + (0.31f - 0.50f) * spatialProgress).coerceIn(0.22f, 0.50f)
        val cornerR = size * radiusFrac

        val collapsedBg = if (palette.isLiquidGlass) palette.glassPillBg else palette.toggleRowBg
        bgPaint.color = lerpColor(collapsedBg, palette.accentSoft, colorProgress)
        canvas.drawRoundRect(bgRect, cornerR, cornerR, bgPaint)
        if (palette.isLiquidGlass) {
            val prevStrokeW = strokePaint.strokeWidth
            strokePaint.color = lerpColor(palette.glassStrokeTop, withAlpha(Color.WHITE, 0.35f), colorProgress)
            strokePaint.strokeWidth = 1.0f * resources.displayMetrics.density
            val inset = strokePaint.strokeWidth * 0.5f
            canvas.drawRoundRect(
                left + inset,
                top + inset,
                left + size - inset,
                top + size - inset,
                (cornerR - inset).coerceAtLeast(0f),
                (cornerR - inset).coerceAtLeast(0f),
                strokePaint
            )
            strokePaint.strokeWidth = prevStrokeW
        }

        val cx = w * 0.5f
        val cy = h * 0.5f
        val iconSize = 20f * resources.displayMetrics.density
        val scale = iconSize / 24f

        strokePaint.color = lerpColor(palette.secondaryText, palette.accentSoftText, colorProgress)

        canvas.save()
        canvas.rotate(180f * spatialProgress, cx, cy)
        canvas.translate(cx - iconSize * 0.5f, cy - iconSize * 0.5f)
        canvas.scale(scale, scale)
        canvas.drawPath(arrowPath, strokePaint)
        canvas.restore()
    }
}

internal class M3SegmentedBar(
    context: Context,
    labels: List<String>,
    private val containerBgColor: Int,
    indicatorColor: Int,
    private val selectedTextColor: Int,
    private val unselectedTextColor: Int,
    rippleColor: Int,
    textSizeSp: Float = 12f,
    itemHorizontalPaddingDp: Int = 6,
    itemVerticalPaddingDp: Int = 9,
    equalWidth: Boolean = true,
    initialIndex: Int = 0,
    private val palette: AppPalette? = null,
    private val backdropSource: View? = null,
    private val sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null,
    private val liveBackdropOverlaySource: View? = null,
    private val floatingPillStyle: Boolean = false,
    private val onItemClicked: (Int) -> Unit
) : FrameLayout(context) {

    private val isLiquidGlassMode: Boolean = (palette?.isLiquidGlass == true)
    private val indicatorView: View
    private val dropletView: LiquidGlassDropletView?
    private val labelsRow: LinearLayout
    private val labelViews = mutableListOf<TextView>()
    private var selectedIndex: Int = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))
    private var slideAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var stretchResetAnimator: ValueAnimator? = null

    private val fallbackContainerDrawable: Drawable
    private var containerLensRenderer: Any? = null
    private var containerDirectRenderer: Any? = null
    private val containerRadii8 = FloatArray(8) { 99f * context.resources.displayMetrics.density }
    private var lightX = LiquidGlassLightController.DEFAULT_X
    private var lightY = LiquidGlassLightController.DEFAULT_Y
    private val lightListener: (Float, Float) -> Unit = { lx, ly ->
        lightX = lx
        lightY = ly
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            invalidate()
        }
    }

    // Arrastar gota com o dedo (somente Liquid Glass)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragStartIndicatorX = 0f
    private var isDraggingDroplet = false
    private var lastHoverIndex = selectedIndex

    init {
        val d = resources.displayMetrics.density
        val padPx = (4f * d).roundToInt()
        setPadding(padPx, padPx, padPx, padPx)
        clipToPadding = false

        fallbackContainerDrawable = if (isLiquidGlassMode && palette != null) {
            createGlassOrTonalBackground(
                context = context,
                palette = palette,
                fillColor = containerBgColor,
                cornerRadiusPx = 99f * d,
                drawInnerSheen = true
            )
        } else {
            GradientDrawable().apply {
                setColor(containerBgColor)
                cornerRadius = 99f * d
                if (floatingPillStyle && palette != null) {
                    setStroke((1f * d).roundToInt().coerceAtLeast(1), palette.cardStroke)
                }
            }
        }

        if (isLiquidGlassMode) {
            setWillNotDraw(false)
            background = null
            if (floatingPillStyle) {
                elevation = 6f * d
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        val r = min(view.width, view.height) * 0.5f
                        outline.setRoundRect(0, 0, view.width, view.height, r)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (floatingPillStyle) {
                    containerLensRenderer = LiquidGlassLensRenderer()
                } else {
                    containerDirectRenderer = DirectShaderGlassRenderer()
                }
            }
        } else {
            background = fallbackContainerDrawable
            if (floatingPillStyle) {
                elevation = 8f * d
                outlineProvider = ViewOutlineProvider.BACKGROUND
            }
        }

        if (isLiquidGlassMode && palette != null) {
            val drop = LiquidGlassDropletView(context, palette, indicatorColor).apply {
                this.sharedAmbientBackdrop = this@M3SegmentedBar.sharedAmbientBackdrop
                this.backdropSource = this@M3SegmentedBar.backdropSource
                this.liveBackdropOverlaySource = if (floatingPillStyle) this@M3SegmentedBar.liveBackdropOverlaySource else null
                layoutParams = LayoutParams(0, 0)
            }
            dropletView = drop
            indicatorView = drop
        } else {
            dropletView = null
            indicatorView = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(indicatorColor)
                    cornerRadius = 99f * d
                }
                layoutParams = LayoutParams(0, 0)
            }
        }
        addView(indicatorView)

        labelsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(
                if (equalWidth) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            )
        }
        dropletView?.labelsBackdropSource = labelsRow

        val hPad = (itemHorizontalPaddingDp * d).roundToInt()
        val vPad = (itemVerticalPaddingDp * d).roundToInt()

        labels.forEachIndexed { idx, label ->
            val isSel = (idx == selectedIndex)
            val maskShape = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 99f * d
            }
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(hPad, vPad, hPad, vPad)
                setTextColor(if (isSel) selectedTextColor else unselectedTextColor)
                typeface = if (isSel) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, maskShape)
                layoutParams = if (equalWidth) {
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                } else {
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                setOnClickListener {
                    onItemClicked(idx)
                }
            }
            labelViews.add(tv)
            labelsRow.addView(tv)
        }
        addView(labelsRow)
    }

    fun invalidateGlassSurface() {
        invalidate()
        dropletView?.invalidate()
    }

    private fun lerpColor(a: Int, b: Int, tRaw: Float): Int = blendColorsWithAlpha(a, b, tRaw)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isLiquidGlassMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lightX = LiquidGlassLightController.lightX
            lightY = LiquidGlassLightController.lightY
            LiquidGlassLightController.registerListener(context, lightListener)
        }
    }

    override fun onDetachedFromWindow() {
        slideAnimator?.cancel()
        colorAnimator?.cancel()
        stretchResetAnimator?.cancel()
        if (isLiquidGlassMode) {
            LiquidGlassLightController.unregisterListener(lightListener)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (containerLensRenderer as? LiquidGlassLensRenderer)?.release()
                (containerDirectRenderer as? DirectShaderGlassRenderer)?.release()
            }
        }
        super.onDetachedFromWindow()
    }

    override fun draw(canvas: Canvas) {
        if (!isLiquidGlassMode || palette == null) {
            super.draw(canvas)
            return
        }
        if (LiquidGlassCaptureGuard.isCapturing) {
            return
        }
        val w = width
        val h = height
        if (w > 0 && h > 0) {
            var renderedGpu = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                canvas.isHardwareAccelerated &&
                !LiquidGlassAccessibility.prefersReducedTransparency(context)
            ) {
                if (floatingPillStyle) {
                    val renderer = containerLensRenderer as? LiquidGlassLensRenderer
                    val hasSource = sharedAmbientBackdrop != null || backdropSource != null || liveBackdropOverlaySource != null
                    if (renderer != null && renderer.isAvailable && hasSource) {
                        renderedGpu = renderer.drawLens(
                            canvas = canvas,
                            hostView = this,
                            backdropSource = backdropSource,
                            radii8 = containerRadii8,
                            tintColor = containerBgColor,
                            blurRadiusPx = 14f * resources.displayMetrics.density,
                            press = if (isDraggingDroplet) 0.5f else 0f,
                            touchX = indicatorView.translationX + indicatorView.width * 0.5f,
                            touchY = h * 0.5f,
                            lightX = lightX,
                            lightY = lightY,
                            isDark = palette.isDark,
                            extraOverlaySource = liveBackdropOverlaySource,
                            sharedAmbientBackdrop = sharedAmbientBackdrop
                        )
                    }
                } else {
                    val direct = containerDirectRenderer as? DirectShaderGlassRenderer
                    val sharedBg = sharedAmbientBackdrop
                    if (direct != null && direct.isAvailable && sharedBg != null) {
                        renderedGpu = direct.drawDirect(
                            canvas = canvas,
                            hostView = this,
                            sharedBackdrop = sharedBg,
                            radii8 = containerRadii8,
                            tintColor = containerBgColor,
                            press = if (isDraggingDroplet) 0.5f else 0f,
                            touchX = indicatorView.translationX + indicatorView.width * 0.5f,
                            touchY = h * 0.5f,
                            lightX = lightX,
                            lightY = lightY,
                            isDark = palette.isDark
                        )
                    }
                }
            }
            if (!renderedGpu) {
                fallbackContainerDrawable.setBounds(0, 0, w, h)
                fallbackContainerDrawable.draw(canvas)
            }
        }
        super.draw(canvas)
    }

    private fun findNearestTabIndex(dropletCenterX: Float): Int {
        var bestIdx = selectedIndex
        var bestDist = Float.MAX_VALUE
        labelViews.forEachIndexed { idx, tv ->
            val center = tv.left + tv.width * 0.5f
            val dist = abs(dropletCenterX - center)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun updateHoverColors(hoverIdx: Int) {
        if (hoverIdx == lastHoverIndex) return
        lastHoverIndex = hoverIdx
        labelViews.forEachIndexed { i, tv ->
            val isSel = (i == hoverIdx)
            tv.setTextColor(if (isSel) selectedTextColor else unselectedTextColor)
            tv.typeface = if (isSel) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
        }
    }

    private fun resetDropletStretch() {
        if (abs(indicatorView.scaleX - 1f) < 0.002f && abs(indicatorView.scaleY - 1f) < 0.002f) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        val startSx = indicatorView.scaleX
        val startSy = indicatorView.scaleY
        stretchResetAnimator?.cancel()
        if (LiquidGlassAccessibility.prefersReducedMotion(context)) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        stretchResetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = M3SpringInterpolator(0.65f, 17f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                indicatorView.scaleX = startSx + (1f - startSx) * p
                indicatorView.scaleY = startSy + (1f - startSy) * p
            }
            start()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isLiquidGlassMode || labelViews.size < 2) {
            return super.onInterceptTouchEvent(ev)
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragDownX = ev.x
                dragDownY = ev.y
                dragStartIndicatorX = indicatorView.translationX
                isDraggingDroplet = false
                lastHoverIndex = selectedIndex
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - dragDownX)
                val dy = abs(ev.y - dragDownY)
                if (dx > touchSlop && dx > dy * 1.15f) {
                    isDraggingDroplet = true
                    slideAnimator?.cancel()
                    stretchResetAnimator?.cancel()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    dropletView?.setPressAmount(1f)
                    if (!LiquidGlassAccessibility.prefersReducedMotion(context)) {
                        indicatorView.scaleX = 1.05f
                        indicatorView.scaleY = 0.96f
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDraggingDroplet = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isLiquidGlassMode || labelViews.size < 2) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragDownX = event.x
                dragDownY = event.y
                dragStartIndicatorX = indicatorView.translationX
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDraggingDroplet) {
                    val dx = abs(event.x - dragDownX)
                    val dy = abs(event.y - dragDownY)
                    if (dx > touchSlop && dx > dy) {
                        isDraggingDroplet = true
                        slideAnimator?.cancel()
                        stretchResetAnimator?.cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        dropletView?.setPressAmount(1f)
                        if (!LiquidGlassAccessibility.prefersReducedMotion(context)) {
                            indicatorView.scaleX = 1.05f
                            indicatorView.scaleY = 0.96f
                        }
                    }
                }
                if (isDraggingDroplet) {
                    val maxX = (labelsRow.width - indicatorView.width).coerceAtLeast(0).toFloat()
                    val nextX = (dragStartIndicatorX + (event.x - dragDownX)).coerceIn(0f, maxX)
                    indicatorView.translationX = nextX
                    val centerX = nextX + indicatorView.width * 0.5f
                    val hoverIdx = findNearestTabIndex(centerX)
                    val hoverW = labelViews[hoverIdx].width
                    if (hoverW > 0 && indicatorView.layoutParams.width != hoverW) {
                        val lp = indicatorView.layoutParams
                        lp.width = hoverW
                        indicatorView.layoutParams = lp
                    }
                    updateHoverColors(hoverIdx)
                    indicatorView.invalidate()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingDroplet) {
                    isDraggingDroplet = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    dropletView?.setPressAmount(0f)
                    resetDropletStretch()
                    val centerX = indicatorView.translationX + indicatorView.width * 0.5f
                    val targetIdx = findNearestTabIndex(centerX)
                    val prevSel = selectedIndex
                    selectIndex(targetIdx, animate = true)
                    if (targetIdx != prevSel) {
                        onItemClicked(targetIdx)
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    fun selectIndex(index: Int, animate: Boolean = true) {
        if (labelViews.isEmpty()) return
        val clamped = index.coerceIn(0, labelViews.lastIndex)
        val prevIndex = selectedIndex
        selectedIndex = clamped
        lastHoverIndex = clamped

        labelViews.forEachIndexed { i, tv ->
            tv.typeface = if (i == selectedIndex) {
                Typeface.create("sans-serif-medium", Typeface.BOLD)
            } else {
                Typeface.DEFAULT
            }
            if (!animate || (i != prevIndex && i != selectedIndex)) {
                tv.setTextColor(if (i == selectedIndex) selectedTextColor else unselectedTextColor)
            }
        }

        if (animate && prevIndex != selectedIndex) {
            colorAnimator?.cancel()
            val oldTv = labelViews.getOrNull(prevIndex)
            val newTv = labelViews[selectedIndex]
            colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = (anim.animatedValue as Float).coerceIn(0f, 1f)
                    oldTv?.setTextColor(lerpColor(selectedTextColor, unselectedTextColor, f))
                    newTv.setTextColor(lerpColor(unselectedTextColor, selectedTextColor, f))
                }
                start()
            }
        } else {
            colorAnimator?.cancel()
            labelViews.forEachIndexed { i, tv ->
                tv.setTextColor(if (i == selectedIndex) selectedTextColor else unselectedTextColor)
            }
        }

        val targetTv = labelViews[selectedIndex]
        if (targetTv.width <= 0 || labelsRow.height <= 0) {
            post { snapIndicatorToSelected() }
            return
        }

        val targetX = targetTv.left.toFloat()
        val targetW = targetTv.width
        val targetH = labelsRow.height
        val shouldAnimateSlide = animate && indicatorView.width > 0 &&
                (prevIndex != selectedIndex || abs(indicatorView.translationX - targetX) > 1f) &&
                !LiquidGlassAccessibility.prefersReducedMotion(context)

        slideAnimator?.cancel()
        if (shouldAnimateSlide) {
            val startX = indicatorView.translationX
            val startW = indicatorView.width
            slideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320L
                interpolator = M3SpringInterpolator(0.70f, 16f)
                addUpdateListener { anim ->
                    val p = anim.animatedValue as Float
                    val curX = startX + (targetX - startX) * p
                    val curW = (startW + (targetW - startW) * p).roundToInt().coerceAtLeast(1)
                    indicatorView.translationX = curX
                    val lp = indicatorView.layoutParams
                    if (lp.width != curW || lp.height != targetH) {
                        lp.width = curW
                        lp.height = targetH
                        indicatorView.layoutParams = lp
                    }
                    if (isLiquidGlassMode) {
                        val frac = anim.animatedFraction.coerceIn(0f, 1f)
                        val stretch = sin(frac * PI).toFloat() * 0.06f
                        indicatorView.scaleX = 1f + stretch
                        indicatorView.scaleY = 1f - stretch * 0.45f
                        indicatorView.invalidate()
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (isLiquidGlassMode) {
                            indicatorView.scaleX = 1f
                            indicatorView.scaleY = 1f
                            indicatorView.invalidate()
                        }
                    }
                })
                start()
            }
        } else {
            snapIndicatorToSelected()
        }
    }

    private fun snapIndicatorToSelected() {
        if (labelViews.isEmpty()) return
        val targetTv = labelViews[selectedIndex]
        val targetW = targetTv.width
        val targetH = labelsRow.height
        if (targetW <= 0 || targetH <= 0) return
        val lp = indicatorView.layoutParams
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW
            lp.height = targetH
            indicatorView.layoutParams = lp
        }
        indicatorView.translationX = targetTv.left.toFloat()
        if (isLiquidGlassMode) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            indicatorView.invalidate()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (slideAnimator?.isRunning != true && !isDraggingDroplet && labelViews.isNotEmpty()) {
            val targetTv = labelViews[selectedIndex]
            val targetW = targetTv.width
            val targetH = labelsRow.height
            if (targetW > 0 && targetH > 0) {
                if (indicatorView.measuredWidth != targetW || indicatorView.measuredHeight != targetH) {
                    val lp = indicatorView.layoutParams
                    lp.width = targetW
                    lp.height = targetH
                    indicatorView.measure(
                        MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
                    )
                }
                indicatorView.layout(paddingLeft, paddingTop, paddingLeft + targetW, paddingTop + targetH)
                indicatorView.translationX = targetTv.left.toFloat()
            }
        }
    }
}

internal class NavPillIconView(
    context: Context,
    pathData: String,
    initialColor: Int
) : View(context) {

    private val iconPath: Path? = try {
        PathParser.createPathFromPathData(pathData)
    } catch (_: Throwable) {
        null
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = initialColor
    }

    var iconColor: Int = initialColor
        set(value) {
            if (field != value) {
                field = value
                strokePaint.color = value
                invalidate()
            }
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val path = iconPath ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val d = resources.displayMetrics.density
        val iconPx = min(22f * d, min(w, h) * 0.62f)
        if (iconPx <= 0f) return
        val scale = iconPx / 24f
        strokePaint.color = iconColor
        strokePaint.strokeWidth = (1.9f * d) / scale

        val offsetX = (w - iconPx) * 0.5f
        val offsetY = (h - iconPx) * 0.5f
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)
        canvas.drawPath(path, strokePaint)
        canvas.restore()
    }
}

internal class FloatingNavPillBar(
    context: Context,
    private val palette: AppPalette,
    labels: List<String>,
    initialIndex: Int = 0,
    private val backdropSource: View? = null,
    private val sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null,
    private val liveBackdropOverlaySource: View? = null,
    private val onTabSelected: (Int) -> Unit
) : FrameLayout(context) {

    private val isLiquidGlassMode: Boolean = palette.isLiquidGlass
    private val activeIconColor: Int = palette.accentOnPrimary
    private val inactiveIconColor: Int = withAlpha(palette.primaryText, 0.78f)

    private val density = resources.displayMetrics.density
    private val compactFiveSlotMode = labels.size >= 5
    private val padPx = ((if (compactFiveSlotMode) 5f else 6f) * density).roundToInt()
    private val slotSizePx = ((if (compactFiveSlotMode) 46f else 48f) * density).roundToInt()
    private val slotGapPx = ((if (compactFiveSlotMode) 6f else 8f) * density).roundToInt()

    private val indicatorView: View
    private val iconsRow: LinearLayout
    private val iconViews = mutableListOf<NavPillIconView>()
    private var selectedIndex: Int = initialIndex.coerceIn(0, (labels.size - 1).coerceAtLeast(0))

    private var slideAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var stretchResetAnimator: ValueAnimator? = null

    private val fallbackContainerDrawable: Drawable
    private var containerLensRenderer: Any? = null
    private val containerRadii8 = FloatArray(8) { 99f * density }
    private var lightX = LiquidGlassLightController.DEFAULT_X
    private var lightY = LiquidGlassLightController.DEFAULT_Y
    private val lightListener: (Float, Float) -> Unit = { lx, ly ->
        lightX = lx
        lightY = ly
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            invalidate()
        }
    }

    private val highContrastFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = palette.cardBg
    }
    private val highContrastStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
        color = palette.cardStroke
    }
    private val highContrastRect = RectF()

    // Arrasto horizontal para deslizar o indicador circular
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragStartIndicatorX = 0f
    private var isDraggingIndicator = false
    private var lastHoverIndex = selectedIndex

    init {
        setPadding(padPx, padPx, padPx, padPx)
        clipToPadding = false
        clipChildren = false

        fallbackContainerDrawable = if (isLiquidGlassMode) {
            createGlassOrTonalBackground(
                context = context,
                palette = palette,
                fillColor = palette.glassSurfaceBg,
                cornerRadiusPx = 99f * density,
                drawInnerSheen = true
            )
        } else {
            GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = 99f * density
                setStroke((1f * density).roundToInt().coerceAtLeast(1), palette.cardStroke)
            }
        }

        if (isLiquidGlassMode) {
            setWillNotDraw(false)
            background = null
            elevation = 6f * density
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val r = min(view.width, view.height) * 0.5f
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                containerLensRenderer = LiquidGlassLensRenderer()
            }
        } else {
            background = fallbackContainerDrawable
            elevation = 8f * density
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }

        indicatorView = View(context).apply {
            background = if (isLiquidGlassMode) {
                LiquidGlassDrawable(
                    initialFillColor = withAlpha(palette.accent, if (palette.isDark) 0.84f else 0.88f),
                    strokeTopColor = withAlpha(Color.WHITE, if (palette.isDark) 0.56f else 0.86f),
                    strokeBottomColor = withAlpha(Color.WHITE, 0.16f),
                    innerHighlightColor = withAlpha(Color.WHITE, if (palette.isDark) 0.28f else 0.42f),
                    strokeWidthPx = 1.1f * density,
                    initialCornerRadiusPx = 99f * density,
                    drawInnerSheen = true
                )
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(palette.accent)
                }
            }
            layoutParams = LayoutParams(slotSizePx, slotSizePx)
        }
        addView(indicatorView)

        iconsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }

        val iconPaths = listOf(
            // 0: Bloqueio (cadeado)
            "M7,11 H17 A2,2 0 0,1 19,13 V19 A2,2 0 0,1 17,21 H7 A2,2 0 0,1 5,19 V13 A2,2 0 0,1 7,11 Z M8,11 V7 A4,4 0 0,1 16,7 V11 M12,15 V17",
            // 1: Início (casa)
            "M3.5,10.5 L12,3.5 L20.5,10.5 M5.5,9.0 V19 A1.5,1.5 0 0,0 7,20.5 H17 A1.5,1.5 0 0,0 18.5,19 V9.0 M9.5,20.5 V14.5 A1,1 0 0,1 10.5,13.5 H13.5 A1,1 0 0,1 14.5,14.5 V20.5",
            // 2: Mídia (nota musical)
            "M9.5,17.5 V6.2 L19.5,4.2 V15.5 M9.5,17.5 A2.5,2.5 0 1,1 4.5,17.5 A2.5,2.5 0 1,1 9.5,17.5 M19.5,15.5 A2.5,2.5 0 1,1 14.5,15.5 A2.5,2.5 0 1,1 19.5,15.5",
            // 3: Sistema (sliders / tune — 3 barras horizontais com marcadores)
            "M4,6 H7 M11,6 H20 M11,6 A2,2 0 1,1 7,6 A2,2 0 1,1 11,6 M4,12 H13 M17,12 H20 M17,12 A2,2 0 1,1 13,12 A2,2 0 1,1 17,12 M4,18 H8 M12,18 H20 M12,18 A2,2 0 1,1 8,18 A2,2 0 1,1 12,18",
            // 4: AOD (lua crescente minimalista + brilho sutil AMOLED)
            "M19.2,14.6 A7.6,7.6 0 1,1 9.4,4.8 A6.1,6.1 0 0,0 19.2,14.6 Z M16.5,5.5 V8.5 M15,7 H18"
        )

        val rippleColor = withAlpha(palette.accent, 0.16f)
        val count = min(labels.size, iconPaths.size)
        for (idx in 0 until count) {
            val label = labels[idx]
            val isSel = (idx == selectedIndex)
            val ovalMask = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            val iconView = NavPillIconView(
                context = context,
                pathData = iconPaths[idx],
                initialColor = if (isSel) activeIconColor else inactiveIconColor
            ).apply {
                contentDescription = label
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tooltipText = label
                }
                isClickable = true
                isFocusable = true
                background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, ovalMask)
                layoutParams = LinearLayout.LayoutParams(slotSizePx, slotSizePx).apply {
                    if (idx < count - 1) marginEnd = slotGapPx
                }
                setOnClickListener {
                    onTabSelected(idx)
                }
            }
            iconViews.add(iconView)
            iconsRow.addView(iconView)
        }
        addView(iconsRow)
    }

    fun invalidateBackdrop() {
        invalidate()
        indicatorView.invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isLiquidGlassMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lightX = LiquidGlassLightController.lightX
            lightY = LiquidGlassLightController.lightY
            LiquidGlassLightController.registerListener(context, lightListener)
        }
    }

    override fun onDetachedFromWindow() {
        slideAnimator?.cancel()
        colorAnimator?.cancel()
        stretchResetAnimator?.cancel()
        if (isLiquidGlassMode) {
            LiquidGlassLightController.unregisterListener(lightListener)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                (containerLensRenderer as? LiquidGlassLensRenderer)?.release()
            }
        }
        super.onDetachedFromWindow()
    }

    override fun draw(canvas: Canvas) {
        if (!isLiquidGlassMode) {
            super.draw(canvas)
            return
        }
        if (LiquidGlassCaptureGuard.isCapturing) {
            return
        }

        val w = width
        val h = height
        if (w > 0 && h > 0) {
            if (LiquidGlassAccessibility.prefersReducedTransparency(context)) {
                val r = min(w, h) * 0.5f
                val inset = highContrastStrokePaint.strokeWidth * 0.5f
                highContrastRect.set(inset, inset, w - inset, h - inset)
                canvas.drawRoundRect(highContrastRect, r, r, highContrastFillPaint)
                canvas.drawRoundRect(highContrastRect, r, r, highContrastStrokePaint)
            } else {
                var renderedGpu = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && canvas.isHardwareAccelerated) {
                    val renderer = containerLensRenderer as? LiquidGlassLensRenderer
                    val hasSource = sharedAmbientBackdrop != null || backdropSource != null || liveBackdropOverlaySource != null
                    if (renderer != null && renderer.isAvailable && hasSource) {
                        renderedGpu = renderer.drawLens(
                            canvas = canvas,
                            hostView = this,
                            backdropSource = backdropSource,
                            radii8 = containerRadii8,
                            tintColor = palette.glassSurfaceBg,
                            blurRadiusPx = 14f * density,
                            press = if (isDraggingIndicator) 0.5f else 0f,
                            touchX = padPx + indicatorView.translationX + slotSizePx * 0.5f,
                            touchY = h * 0.5f,
                            lightX = lightX,
                            lightY = lightY,
                            isDark = palette.isDark,
                            extraOverlaySource = liveBackdropOverlaySource,
                            sharedAmbientBackdrop = sharedAmbientBackdrop
                        )
                    }
                }
                if (!renderedGpu) {
                    fallbackContainerDrawable.setBounds(0, 0, w, h)
                    fallbackContainerDrawable.draw(canvas)
                }
            }
        }
        super.draw(canvas)
    }

    private fun slotLeftX(index: Int): Float {
        val v = iconViews.getOrNull(index)
        return if (v != null && v.width > 0) {
            v.left.toFloat()
        } else {
            (index * (slotSizePx + slotGapPx)).toFloat()
        }
    }

    private fun findNearestSlotIndex(indicatorCenterX: Float): Int {
        var bestIdx = selectedIndex
        var bestDist = Float.MAX_VALUE
        iconViews.forEachIndexed { idx, v ->
            val center = slotLeftX(idx) + (if (v.width > 0) v.width else slotSizePx) * 0.5f
            val dist = abs(indicatorCenterX - center)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun updateHoverIconColors(hoverIdx: Int) {
        if (hoverIdx == lastHoverIndex) return
        lastHoverIndex = hoverIdx
        iconViews.forEachIndexed { i, v ->
            v.iconColor = if (i == hoverIdx) activeIconColor else inactiveIconColor
        }
    }

    private fun resetIndicatorStretch() {
        if (abs(indicatorView.scaleX - 1f) < 0.002f && abs(indicatorView.scaleY - 1f) < 0.002f) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        val startSx = indicatorView.scaleX
        val startSy = indicatorView.scaleY
        stretchResetAnimator?.cancel()
        if (LiquidGlassAccessibility.prefersReducedMotion(context)) {
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            return
        }
        stretchResetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = M3SpringInterpolator(0.68f, 16f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                indicatorView.scaleX = startSx + (1f - startSx) * p
                indicatorView.scaleY = startSy + (1f - startSy) * p
            }
            start()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (iconViews.size < 2) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragDownX = ev.x
                dragDownY = ev.y
                dragStartIndicatorX = indicatorView.translationX
                isDraggingIndicator = false
                lastHoverIndex = selectedIndex
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - dragDownX)
                val dy = abs(ev.y - dragDownY)
                if (dx > touchSlop && dx > dy * 1.15f) {
                    isDraggingIndicator = true
                    slideAnimator?.cancel()
                    stretchResetAnimator?.cancel()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (!LiquidGlassAccessibility.prefersReducedMotion(context)) {
                        indicatorView.scaleX = 1.07f
                        indicatorView.scaleY = 0.94f
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDraggingIndicator = false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (iconViews.size < 2) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragDownX = event.x
                dragDownY = event.y
                dragStartIndicatorX = indicatorView.translationX
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDraggingIndicator) {
                    val dx = abs(event.x - dragDownX)
                    val dy = abs(event.y - dragDownY)
                    if (dx > touchSlop && dx > dy) {
                        isDraggingIndicator = true
                        slideAnimator?.cancel()
                        stretchResetAnimator?.cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        if (!LiquidGlassAccessibility.prefersReducedMotion(context)) {
                            indicatorView.scaleX = 1.07f
                            indicatorView.scaleY = 0.94f
                        }
                    }
                }
                if (isDraggingIndicator) {
                    val maxX = (iconsRow.width - slotSizePx).coerceAtLeast(0).toFloat()
                    val nextX = (dragStartIndicatorX + (event.x - dragDownX)).coerceIn(0f, maxX)
                    indicatorView.translationX = nextX
                    val hoverIdx = findNearestSlotIndex(nextX + slotSizePx * 0.5f)
                    updateHoverIconColors(hoverIdx)
                    if (isLiquidGlassMode) invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingIndicator) {
                    isDraggingIndicator = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    resetIndicatorStretch()
                    val targetIdx = findNearestSlotIndex(indicatorView.translationX + slotSizePx * 0.5f)
                    val prevSel = selectedIndex
                    selectIndex(targetIdx, animate = true)
                    if (targetIdx != prevSel) {
                        onTabSelected(targetIdx)
                    }
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    fun selectIndex(index: Int, animate: Boolean = true) {
        if (iconViews.isEmpty()) return
        val clamped = index.coerceIn(0, iconViews.lastIndex)
        val prevIndex = selectedIndex
        selectedIndex = clamped
        lastHoverIndex = clamped

        if (animate && prevIndex != selectedIndex) {
            colorAnimator?.cancel()
            val oldIcon = iconViews.getOrNull(prevIndex)
            val newIcon = iconViews[selectedIndex]
            iconViews.forEachIndexed { i, v ->
                if (i != prevIndex && i != selectedIndex) {
                    v.iconColor = inactiveIconColor
                }
            }
            colorAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = (anim.animatedValue as Float).coerceIn(0f, 1f)
                    oldIcon?.iconColor = blendColorsWithAlpha(activeIconColor, inactiveIconColor, f)
                    newIcon.iconColor = blendColorsWithAlpha(inactiveIconColor, activeIconColor, f)
                }
                start()
            }
        } else {
            colorAnimator?.cancel()
            iconViews.forEachIndexed { i, v ->
                v.iconColor = if (i == selectedIndex) activeIconColor else inactiveIconColor
            }
        }

        val targetX = slotLeftX(selectedIndex)
        val shouldAnimateSlide = animate &&
                (prevIndex != selectedIndex || abs(indicatorView.translationX - targetX) > 1f) &&
                !LiquidGlassAccessibility.prefersReducedMotion(context)

        slideAnimator?.cancel()
        if (shouldAnimateSlide) {
            val startX = indicatorView.translationX
            slideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320L
                interpolator = M3SpringInterpolator(0.68f, 16f)
                addUpdateListener { anim ->
                    val p = anim.animatedValue as Float
                    indicatorView.translationX = startX + (targetX - startX) * p
                    val frac = anim.animatedFraction.coerceIn(0f, 1f)
                    val stretch = sin(frac * PI).toFloat() * 0.08f
                    indicatorView.scaleX = 1f + stretch
                    indicatorView.scaleY = 1f - stretch * 0.45f
                    if (isLiquidGlassMode) invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        indicatorView.scaleX = 1f
                        indicatorView.scaleY = 1f
                        if (isLiquidGlassMode) invalidate()
                    }
                })
                start()
            }
        } else {
            indicatorView.translationX = targetX
            indicatorView.scaleX = 1f
            indicatorView.scaleY = 1f
            if (isLiquidGlassMode) invalidate()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (slideAnimator?.isRunning != true && !isDraggingIndicator && iconViews.isNotEmpty()) {
            indicatorView.layout(padPx, padPx, padPx + slotSizePx, padPx + slotSizePx)
            indicatorView.translationX = slotLeftX(selectedIndex)
        }
    }
}

internal class M3ExpressiveSliderView(
    context: Context,
    private val activeColor: Int,
    private val inactiveColor: Int
) : View(context) {

    private var suppressSetterNotify = false

    var max: Int = 100
        set(value) {
            field = value.coerceAtLeast(1)
            if (progress > field) {
                progress = field
            } else {
                invalidate()
            }
        }

    var progress: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, max)
            val changed = (field != clamped)
            field = clamped
            invalidate()
            if (changed && !suppressSetterNotify) {
                onProgressChangedListener?.invoke(clamped, false)
            }
        }

    var onProgressChangedListener: ((Int, Boolean) -> Unit)? = null
    var onTouchStartListener: (() -> Unit)? = null
    var onDragStateChangedListener: ((Boolean) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private var gestureRejected = false
    private var dragAnimProgress = 0f
    private var dragAnimator: ValueAnimator? = null

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = activeColor
    }
    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = inactiveColor
    }
    private val stopDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(
            (0.45f * 255f).roundToInt(),
            Color.red(activeColor),
            Color.green(activeColor),
            Color.blue(activeColor)
        )
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = activeColor
    }

    private val activePath = Path()
    private val inactivePath = Path()
    private val tempRect = RectF()
    private val handleRect = RectF()

    private fun setDragging(dragging: Boolean) {
        if (isDragging == dragging) return
        isDragging = dragging
        onDragStateChangedListener?.invoke(dragging)
        dragAnimator?.cancel()
        val target = if (dragging) 1f else 0f
        dragAnimator = ValueAnimator.ofFloat(dragAnimProgress, target).apply {
            duration = if (dragging) 120L else 240L
            interpolator = if (dragging) DecelerateInterpolator() else M3SpringInterpolator(0.65f, 18f)
            addUpdateListener {
                dragAnimProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (40f * resources.displayMetrics.density).roundToInt()
        val desiredW = (180f * resources.displayMetrics.density).roundToInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    private fun getCurrentThumbCenterX(): Float {
        val d = resources.displayMetrics.density
        val sidePad = 6f * d
        val handleW = (4f * d - 1f * d * dragAnimProgress).coerceIn(2.6f * d, 4.4f * d)
        val handleHalfW = handleW * 0.5f
        val trackLeft = paddingLeft + sidePad
        val trackRight = (width - paddingRight - sidePad).coerceAtLeast(trackLeft + 2f * d)
        val frac = (progress.toFloat() / max.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val minHandleX = trackLeft + handleHalfW
        val maxHandleX = (trackRight - handleHalfW).coerceAtLeast(minHandleX)
        return minHandleX + (maxHandleX - minHandleX) * frac
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitSlopPx = 28f * resources.displayMetrics.density
                if (abs(event.x - getCurrentThumbCenterX()) > hitSlopPx) {
                    return false
                }
                downX = event.x
                downY = event.y
                isDragging = false
                gestureRejected = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (gestureRejected) return false
                if (!isDragging) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dy > touchSlop && dy >= dx) {
                        gestureRejected = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    if (dx > touchSlop && dx > dy * 1.15f) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        setDragging(true)
                        onTouchStartListener?.invoke()
                        updateProgressFromTouch(event.x)
                    }
                } else {
                    updateProgressFromTouch(event.x)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    setDragging(false)
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                isDragging = false
                gestureRejected = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateProgressFromTouch(touchX: Float) {
        val density = resources.displayMetrics.density
        val sidePad = 6f * density
        val handleHalf = 2f * density
        val trackLeft = paddingLeft + sidePad + handleHalf
        val trackRight = (width - paddingRight - sidePad - handleHalf).coerceAtLeast(trackLeft + 1f)
        val frac = ((touchX - trackLeft) / (trackRight - trackLeft)).coerceIn(0f, 1f)
        val newProg = (frac * max).roundToInt().coerceIn(0, max)
        if (newProg != progress) {
            suppressSetterNotify = true
            progress = newProg
            suppressSetterNotify = false
            onProgressChangedListener?.invoke(newProg, true)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val d = resources.displayMetrics.density
        val sidePad = 6f * d
        val trackH = 14f * d
        val outerR = 7f * d
        val innerR = 3f * d
        val gapPx = 4f * d
        val handleH = 28f * d
        val handleW = (4f * d - 1f * d * dragAnimProgress).coerceIn(2.6f * d, 4.4f * d)
        val handleHalfW = handleW * 0.5f

        val trackLeft = paddingLeft + sidePad
        val trackRight = (w - paddingRight - sidePad).coerceAtLeast(trackLeft + 2f * d)
        val cy = h * 0.5f
        val trackTop = cy - trackH * 0.5f
        val trackBottom = cy + trackH * 0.5f

        val frac = (progress.toFloat() / max.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val minHandleX = trackLeft + handleHalfW
        val maxHandleX = (trackRight - handleHalfW).coerceAtLeast(minHandleX)
        val handleX = minHandleX + (maxHandleX - minHandleX) * frac

        // Trilha ativa (esquerda)
        val activeRight = handleX - handleHalfW - gapPx
        if (activeRight > trackLeft + 2f * d) {
            tempRect.set(trackLeft, trackTop, activeRight, trackBottom)
            activePath.reset()
            activePath.addRoundRect(
                tempRect,
                floatArrayOf(outerR, outerR, innerR, innerR, innerR, innerR, outerR, outerR),
                Path.Direction.CW
            )
            canvas.drawPath(activePath, activePaint)
        }

        // Trilha inativa (direita)
        val inactiveLeft = handleX + handleHalfW + gapPx
        if (trackRight > inactiveLeft + 2f * d) {
            tempRect.set(inactiveLeft, trackTop, trackRight, trackBottom)
            inactivePath.reset()
            inactivePath.addRoundRect(
                tempRect,
                floatArrayOf(innerR, innerR, outerR, outerR, outerR, outerR, innerR, innerR),
                Path.Direction.CW
            )
            canvas.drawPath(inactivePath, inactivePaint)

            // Stop dot discreto na extremidade direita quando progress < max
            if (progress < max && (trackRight - inactiveLeft) > trackH * 0.72f) {
                val dotCx = trackRight - trackH * 0.5f
                canvas.drawCircle(dotCx, cy, 1.75f * d, stopDotPaint)
            }
        }

        // Alça vertical em pílula
        handleRect.set(
            handleX - handleHalfW,
            cy - handleH * 0.5f,
            handleX + handleHalfW,
            cy + handleH * 0.5f
        )
        canvas.drawRoundRect(handleRect, handleHalfW, handleHalfW, handlePaint)
    }

    override fun onDetachedFromWindow() {
        dragAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}

internal class M3SwitchView(
    context: Context,
    private val trackOnColor: Int,
    private val thumbOnColor: Int,
    private val trackOffColor: Int,
    private val strokeOffColor: Int,
    private val thumbOffColor: Int
) : View(context) {

    private var checked = false
    private var animProgress = 0f
    private var colorProgress = 0f
    private var spatialAnimator: ValueAnimator? = null
    private var colorAnimator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackRect = RectF()
    private val checkPath = Path()

    fun isChecked(): Boolean = checked

    fun setChecked(isChecked: Boolean, animate: Boolean = false) {
        if (checked == isChecked && !animate) {
            animProgress = if (isChecked) 1f else 0f
            colorProgress = animProgress
            invalidate()
            return
        }
        checked = isChecked
        spatialAnimator?.cancel()
        colorAnimator?.cancel()
        val target = if (isChecked) 1f else 0f
        if (animate) {
            spatialAnimator = ValueAnimator.ofFloat(animProgress, target).apply {
                duration = 280L
                interpolator = M3SpringInterpolator(0.68f, 17f)
                addUpdateListener {
                    animProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            colorAnimator = ValueAnimator.ofFloat(colorProgress, target).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    colorProgress = (it.animatedValue as Float).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = target
            colorProgress = target
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        spatialAnimator?.cancel()
        colorAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun lerpColor(a: Int, b: Int, tRaw: Float): Int = blendColorsWithAlpha(a, b, tRaw)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val strokeW = 1.6f * density
        val halfStroke = strokeW * 0.5f
        trackRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        val cornerR = h * 0.5f

        trackPaint.color = lerpColor(trackOffColor, trackOnColor, colorProgress)
        canvas.drawRoundRect(trackRect, cornerR, cornerR, trackPaint)

        if (colorProgress < 0.99f) {
            strokePaint.color = strokeOffColor
            strokePaint.alpha = ((1f - colorProgress) * 255f).toInt().coerceIn(0, 255)
            strokePaint.strokeWidth = strokeW
            canvas.drawRoundRect(trackRect, cornerR, cornerR, strokePaint)
        }

        val thumbOffR = h * 0.27f
        val thumbOnR = h * 0.37f
        val thumbR = (thumbOffR + (thumbOnR - thumbOffR) * animProgress).coerceIn(h * 0.22f, h * 0.42f)
        val leftCx = h * 0.5f
        val rightCx = w - h * 0.5f
        val cx = (leftCx + (rightCx - leftCx) * animProgress).coerceIn(thumbR + 1.5f * density, w - thumbR - 1.5f * density)
        val cy = h * 0.5f

        thumbPaint.color = lerpColor(thumbOffColor, thumbOnColor, colorProgress)
        canvas.drawCircle(cx, cy, thumbR, thumbPaint)

        // Checkmark minimalista dentro do polegar ao ativar (animProgress > 0.45f)
        if (animProgress > 0.45f) {
            val checkAlpha = ((animProgress - 0.45f) / 0.55f).coerceIn(0f, 1f)
            val s = thumbR * 0.92f
            checkPath.reset()
            checkPath.moveTo(cx - s * 0.42f, cy + s * 0.02f)
            checkPath.lineTo(cx - s * 0.10f, cy + s * 0.34f)
            checkPath.lineTo(cx + s * 0.44f, cy - s * 0.30f)

            checkPaint.color = trackOnColor
            checkPaint.alpha = (checkAlpha * 255f).roundToInt().coerceIn(0, 255)
            checkPaint.strokeWidth = 1.9f * density
            canvas.drawPath(checkPath, checkPaint)
        }
    }
}
