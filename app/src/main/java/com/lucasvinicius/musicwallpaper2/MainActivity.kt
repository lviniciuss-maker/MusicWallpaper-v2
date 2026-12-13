package com.lucasvinicius.musicwallpaper2

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.ExifInterface
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private data class AppPalette(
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
        val dividerColor: Int
    )

    private enum class VisualPreset(
        val labelRes: Int,
        val topOffset: Int,
        val homeTopOffset: Int,
        val blurStrength: Int,
        val homeBlurStrength: Int,
        val blurColorTint: Int,
        val progressiveFarBlur: Boolean,
        val forceSquareCover: Boolean,
        val coverExpansion: Int,
        val homeCoverExpansion: Int,
        val coverDim: Int,
        val clockGradient: Boolean,
        val bottomGradient: Boolean,
        val tintedGradients: Boolean,
        val filmGrain: Boolean,
        val gyroParallax: Boolean
    ) {
        DEFAULT(
            labelRes = R.string.preset_default,
            topOffset = 20,
            homeTopOffset = 20,
            blurStrength = 100,
            homeBlurStrength = 100,
            blurColorTint = 0,
            progressiveFarBlur = false,
            forceSquareCover = false,
            coverExpansion = 0,
            homeCoverExpansion = 0,
            coverDim = 0,
            clockGradient = false,
            bottomGradient = false,
            tintedGradients = false,
            filmGrain = false,
            gyroParallax = false
        ),
        APPLE_MATTE(
            labelRes = R.string.preset_apple_matte,
            topOffset = 20,
            homeTopOffset = 20,
            blurStrength = 100,
            homeBlurStrength = 100,
            blurColorTint = 75,
            progressiveFarBlur = true,
            forceSquareCover = false,
            coverExpansion = 0,
            homeCoverExpansion = 0,
            coverDim = 0,
            clockGradient = true,
            bottomGradient = true,
            tintedGradients = true,
            filmGrain = true,
            gyroParallax = false
        ),
        IMMERSIVE(
            labelRes = R.string.preset_immersive,
            topOffset = 20,
            homeTopOffset = 20,
            blurStrength = 100,
            homeBlurStrength = 100,
            blurColorTint = 35,
            progressiveFarBlur = true,
            forceSquareCover = false,
            coverExpansion = 100,
            homeCoverExpansion = 100,
            coverDim = 0,
            clockGradient = true,
            bottomGradient = false,
            tintedGradients = false,
            filmGrain = false,
            gyroParallax = true
        ),
        DARK_MINIMAL(
            labelRes = R.string.preset_dark_minimal,
            topOffset = 22,
            homeTopOffset = 22,
            blurStrength = 85,
            homeBlurStrength = 90,
            blurColorTint = 25,
            progressiveFarBlur = false,
            forceSquareCover = false,
            coverExpansion = 0,
            homeCoverExpansion = 0,
            coverDim = 22,
            clockGradient = true,
            bottomGradient = true,
            tintedGradients = false,
            filmGrain = true,
            gyroParallax = false
        )
    }

    private data class SwitchRow(
        val container: LinearLayout,
        val switchView: M3SwitchView
    )

    private data class SliderCard(
        val container: LinearLayout,
        val seekBar: SeekBar,
        val valueTv: TextView
    )

    private lateinit var palette: AppPalette

    private var activeTabIndex = 0
    private var isPreviewHomeMode = false

    @Volatile
    private var isUpdateCheckInProgress = false
    private var activeUpdateDialog: AlertDialog? = null
    private var suppressNextAutoUpdateCheck = false

    private var serviceStatusDot: View? = null
    private var serviceStatusText: TextView? = null
    private var serviceStatusPill: LinearLayout? = null

    private var permStatusBadge: TextView? = null
    private var btnRestrictedHelp: Button? = null
    private var restrictedHelpSpacer: View? = null
    private var updateNotifySwitch: M3SwitchView? = null
    private var btnExcludedApps: Button? = null
    private var btnClearCache: Button? = null
    private var diagBodyTv: TextView? = null
    private var isDiagExpanded: Boolean = false

    private var statusText: TextView? = null
    private var previewImageView: ImageView? = null
    private var livePreviewStage: LivePreviewStageView? = null

    private var pauseDelayContainer: LinearLayout? = null
    private var staticZoomSpeedContainer: LinearLayout? = null
    private var gyroParallaxIntensityContainer: LinearLayout? = null
    private var homePosSliderContainer: LinearLayout? = null
    private var homeBlurSliderContainer: LinearLayout? = null
    private var homeExpandSliderContainer: LinearLayout? = null
    private var tintedGradientsContainer: LinearLayout? = null

    private var homePhotoContainer: LinearLayout? = null
    private var homeStatusText: TextView? = null
    private var homePreviewImageView: ImageView? = null

    private var homeBlurPhotoContainer: LinearLayout? = null
    private var homeBlurFluidSpeedContainer: LinearLayout? = null
    private var homeBlurStatusText: TextView? = null
    private var homeBlurPreviewImageView: ImageView? = null

    private val pickLockscreenImageRequest = 1001
    private val pickHomeImageRequest = 1002
    private val pickHomeBlurImageRequest = 1003
    private val exportSettingsRequest = 1004
    private val importSettingsRequest = 1005
    private val pickLockscreenVideoRequest = 1006
    private val pickHomeVideoRequest = 1007
    private val pickHomeBlurVideoRequest = 1008
    private val requestPostNotificationsCode = 2001
    private val maxStandbyVideoBytes = 50L * 1024L * 1024L

    private val githubOwner = "lviniciuss-maker"
    private val githubRepo = "MusicWallpaper-v2"

    private val paypalDonateUrl = "https://www.paypal.com/donate/?business=6J6ACS6XFSFYE&no_recurring=0&currency_code=BRL"
    private val pixDonateKey = "f73342e6-86cb-412c-aa5f-1ea2f1faf763"

    private val materialSettingsOuterPathData =
        "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94z"

    private val debugUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "com.lucasvinicius.musicwallpaper2.ACTION_DEBUG_METADATA_UPDATED") {
                updateDiagnosticUI()
                updateCacheSizeUI()
                loadLatestCachedCoverForPreview()
            }
        }
    }

    data class AppItem(
        val name: String,
        val packageName: String,
        val icon: Drawable
    )

    private fun blendColors(baseColor: Int, tintColor: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val red = (Color.red(baseColor) * inv + Color.red(tintColor) * r).toInt().coerceIn(0, 255)
        val green = (Color.green(baseColor) * inv + Color.green(tintColor) * r).toInt().coerceIn(0, 255)
        val blue = (Color.blue(baseColor) * inv + Color.blue(tintColor) * r).toInt().coerceIn(0, 255)
        return Color.rgb(red, green, blue)
    }

    private fun extractSeedColorFromLatestCover(): Int? {
        return try {
            val coversDir = File(cacheDir, "artwork_cache/covers")
            val latestFile = coversDir.listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true)) }
                ?.maxByOrNull { it.lastModified() } ?: return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(latestFile.absolutePath, bounds)
            var sample = 1
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 48) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(latestFile.absolutePath, opts) ?: return null
            val tiny = Bitmap.createScaledBitmap(bmp, 16, 16, true)

            val hsv = FloatArray(3)
            var bestColor: Int? = null
            var bestScore = 0f

            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val c = tiny.getPixel(x, y)
                    Color.colorToHSV(c, hsv)
                    val s = hsv[1]
                    val v = hsv[2]
                    if (s < 0.18f || v < 0.16f || (v > 0.96f && s < 0.20f)) continue
                    val score = s * (1f - abs(v - 0.62f))
                    if (score > bestScore) {
                        bestScore = score
                        bestColor = c
                    }
                }
            }
            if (bestScore >= 0.14f) bestColor else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildPalette(isDark: Boolean, seedColor: Int?): AppPalette {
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
                switchOffTrack = blendColors(Color.parseColor("#2E2D35"), surfaceTint, 0.22f),
                switchOffStroke = blendColors(Color.parseColor("#55535E"), surfaceTint, 0.25f),
                switchOffThumb = blendColors(Color.parseColor("#9C9AA5"), accentSoft, 0.20f),
                sliderTrackBg = blendColors(Color.parseColor("#35333C"), surfaceTint, 0.25f),
                dividerColor = blendColors(Color.parseColor("#2A2931"), surfaceTint, 0.24f)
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
            val bg = if (hasSeed) blendColors(Color.parseColor("#F6F6F8"), accent, 0.05f) else Color.parseColor("#F4F6FA")
            val cardBg = Color.WHITE
            val cardStroke = if (hasSeed) blendColors(Color.parseColor("#E0E0E5"), accent, 0.14f) else Color.parseColor("#DCE1EC")
            val subCardBg = if (hasSeed) blendColors(Color.parseColor("#F2F2F5"), accent, 0.07f) else Color.parseColor("#F0F3F8")
            val toggleRowBg = if (hasSeed) blendColors(Color.parseColor("#F0F0F4"), accent, 0.08f) else Color.parseColor("#EDF1F7")
            val secondaryBtnBg = if (hasSeed) blendColors(Color.parseColor("#E9E9EF"), accent, 0.11f) else Color.parseColor("#E5EAF3")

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
                switchOffTrack = Color.parseColor("#E1E0E6"),
                switchOffStroke = Color.parseColor("#B4B1BD"),
                switchOffThumb = Color.parseColor("#6E6B76"),
                sliderTrackBg = Color.parseColor("#D9D8E0"),
                dividerColor = cardStroke
            )
        }
    }

    private fun resolveIsDarkTheme(themeMode: Int): Boolean {
        return when (themeMode) {
            1 -> false
            2 -> true
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("active_tab_index", activeTabIndex)
        outState.putBoolean("is_preview_home_mode", isPreviewHomeMode)
        outState.putBoolean("suppress_next_auto_update_check", suppressNextAutoUpdateCheck)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (savedInstanceState != null) {
            activeTabIndex = savedInstanceState.getInt("active_tab_index", 0).coerceIn(0, 2)
            isPreviewHomeMode = savedInstanceState.getBoolean("is_preview_home_mode", false)
            suppressNextAutoUpdateCheck = savedInstanceState.getBoolean("suppress_next_auto_update_check", false)
        }

        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val currentThemeMode = prefs.getInt("app_theme_mode", 0).coerceIn(0, 2)
        val isDark = resolveIsDarkTheme(currentThemeMode)
        val coverSeedColor = extractSeedColorFromLatestCover()
        palette = buildPalette(isDark, coverSeedColor)

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDark
        insetsController.isAppearanceLightNavigationBars = !isDark

        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val hasGyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

        var currentOffsetPercent = prefs.getInt("top_offset_percent", 20).coerceIn(0, 60)
        var currentHomeOffsetPercent = if (prefs.contains("home_top_offset_percent")) {
            prefs.getInt("home_top_offset_percent", currentOffsetPercent).coerceIn(0, 60)
        } else {
            currentOffsetPercent
        }
        var currentLandscapeHorizontalPercent = prefs.getInt("landscape_horizontal_percent", 50).coerceIn(0, 100)
        var currentBlurPercent = prefs.getInt("blur_strength_percent", 100).coerceIn(20, 100)
        var currentHomeBlurPercent = if (prefs.contains("home_blur_strength_percent")) {
            prefs.getInt("home_blur_strength_percent", currentBlurPercent).coerceIn(20, 100)
        } else {
            currentBlurPercent
        }
        var currentBlurColorTintPercent = prefs.getInt("blur_color_tint_percent", 0).coerceIn(0, 100)
        var currentProgressiveFarBlur = prefs.getBoolean("progressive_far_blur_enabled", false)
        var currentForceSquareCover = prefs.getBoolean("force_square_cover", false)
        var currentExpansionPercent = prefs.getInt("cover_expansion_percent", 0).coerceIn(0, 100)
        var currentHomeExpansionPercent = if (prefs.contains("home_cover_expansion_percent")) {
            prefs.getInt("home_cover_expansion_percent", currentExpansionPercent).coerceIn(0, 100)
        } else {
            currentExpansionPercent
        }
        var currentDimPercent = prefs.getInt("cover_dim_percent", 0).coerceIn(0, 40)
        var currentClockGradient = prefs.getBoolean("clock_top_gradient", false)
        var currentBottomGradient = prefs.getBoolean("bottom_footer_gradient", false)
        var currentTintedGradients = prefs.getBoolean("tinted_edge_gradients", false)
        var currentFilmGrainEnabled = prefs.getBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, false)
        var currentGyroParallaxEnabled = hasGyroscope &&
                prefs.getBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, false)
        var currentGyroParallaxIntensity = prefs.getInt(
            BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY,
            0
        ).coerceIn(0, 2)
        val savedStaticZoomEnabled = prefs.getBoolean("static_cover_zoom_enabled", false)
        var currentStaticZoomCycleSec = prefs.getInt("static_cover_zoom_cycle_sec", 12).let {
            if (it in listOf(8, 12, 18)) it else 12
        }
        var currentStaticZoomIntensityPercent = prefs.getInt("static_cover_zoom_intensity_percent", 6).let {
            if (it in listOf(6, 8, 10)) it else 6
        }
        var currentHomeBlurBrightness = prefs.getInt("home_blur_brightness_percent", 82).coerceIn(40, 100)
        var currentHomeBlurFluidEnabled = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED,
            false
        )
        var currentHomeBlurFluidSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED,
            1
        ).coerceIn(0, 2)
        var currentHomeBlurFluidFrosted = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED,
            false
        )
        var currentLockStaticFluidBg = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG,
            false
        )
        var currentLockStaticFluidFrosted = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED,
            false
        )
        var currentTrackTransitionStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE,
            0
        ).coerceIn(0, 7)
        var currentTrackTransitionRandom = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM,
            false
        )
        var lastPreviewRandomStyle = -1
        var currentTrackTransitionSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED,
            1
        ).coerceIn(0, 2)
        var currentNightDimmerMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE,
            0
        ).coerceIn(0, 2)
        var currentNightDimmerExtra = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA,
            20
        ).coerceIn(10, 45)
        var currentNightDimmerStartMin = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN,
            1320
        ).coerceIn(0, 1439)
        var currentNightDimmerEndMin = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN,
            360
        ).coerceIn(0, 1439)
        var currentAnimationFpsCap = prefs.getInt(
            BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP,
            1
        ).coerceIn(0, 2)
        var currentShowTrackMetadata = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA,
            false
        )
        var currentMetadataVerticalPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT,
            78
        ).coerceIn(0, 100)
        var currentMetadataAlignment = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT,
            1
        ).coerceIn(0, 2)
        var currentMetadataTextSize = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE,
            1
        ).coerceIn(0, 2)
        var currentMetadataFontStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE,
            0
        ).coerceIn(0, 6)
        var currentMetadataAnimation = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_ANIMATION,
            0
        ).coerceIn(0, 2)
        var currentCacheLimitMb = prefs.getInt(
            BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB,
            200
        ).let { if (it in listOf(200, 1024, 5120)) it else 200 }
        val savedUpdateNotif = prefs.getBoolean("update_notifications_enabled", false) && hasPostNotificationsPermission()

        var currentSearchMode = if (prefs.contains("search_mode")) {
            prefs.getInt("search_mode", 0).coerceIn(0, 2)
        } else if (prefs.getBoolean("offline_only_mode", false)) {
            2
        } else {
            0
        }

        val savedWifiOnlyAnimated = prefs.getBoolean("wifi_only_animated", false)
        val savedPauseOnBatterySaver = prefs.getBoolean("pause_on_battery_saver", true)
        val savedKeepLastCover = prefs.getBoolean("keep_last_cover_on_pause", false)
        val savedPauseCoverOnMusicPause = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE,
            false
        )
        var currentPauseDelaySec = prefs.getInt("pause_delay_seconds", 5).let {
            if (it in listOf(1, 5, 30, 60)) it else 5
        }
        var currentHomeUseAlbumBlur = prefs.getBoolean("home_use_album_blur", false)
        var currentLockscreenOnly = prefs.getBoolean("lockscreen_only_mode", false)
        if (currentHomeUseAlbumBlur && currentLockscreenOnly) {
            currentLockscreenOnly = false
            prefs.edit().putBoolean("lockscreen_only_mode", false).apply()
        }
        val savedPixelColors = prefs.getBoolean("pixel_dynamic_colors", false)
        val currentAppVersion = getInstalledVersionName()

        var previewPillLockTv: TextView? = null
        var previewPillHomeTv: TextView? = null
        val presetButtons = mutableListOf<Pair<VisualPreset, TextView>>()

        fun updatePresetButtonsHighlight() {
            for ((preset, tv) in presetButtons) {
                val expectedGyro = preset.gyroParallax && hasGyroscope
                val isMatch = currentOffsetPercent == preset.topOffset &&
                        currentHomeOffsetPercent == preset.homeTopOffset &&
                        currentBlurPercent == preset.blurStrength &&
                        currentHomeBlurPercent == preset.homeBlurStrength &&
                        currentBlurColorTintPercent == preset.blurColorTint &&
                        currentProgressiveFarBlur == preset.progressiveFarBlur &&
                        currentForceSquareCover == preset.forceSquareCover &&
                        currentExpansionPercent == preset.coverExpansion &&
                        currentHomeExpansionPercent == preset.homeCoverExpansion &&
                        currentDimPercent == preset.coverDim &&
                        currentClockGradient == preset.clockGradient &&
                        currentBottomGradient == preset.bottomGradient &&
                        currentTintedGradients == preset.tintedGradients &&
                        currentFilmGrainEnabled == preset.filmGrain &&
                        currentGyroParallaxEnabled == expectedGyro

                tv.setTextColor(if (isMatch) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isMatch) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isMatch) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isMatch) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        fun updatePreviewModePills() {
            val lockSelected = !isPreviewHomeMode
            previewPillLockTv?.apply {
                setTextColor(if (lockSelected) palette.accentSoftText else palette.secondaryText)
                typeface = if (lockSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                background = GradientDrawable().apply {
                    setColor(if (lockSelected) palette.accentSoft else Color.TRANSPARENT)
                    cornerRadius = dp(99).toFloat()
                }
            }
            previewPillHomeTv?.apply {
                setTextColor(if (!lockSelected) palette.accentSoftText else palette.secondaryText)
                typeface = if (!lockSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                background = GradientDrawable().apply {
                    setColor(if (!lockSelected) palette.accentSoft else Color.TRANSPARENT)
                    cornerRadius = dp(99).toFloat()
                }
            }
        }

        fun refreshLivePreview() {
            updatePreviewModePills()
            livePreviewStage?.updateParams(
                lockTopOffsetPercent = currentOffsetPercent,
                homeTopOffsetPercent = currentHomeOffsetPercent,
                lockBlurPercent = currentBlurPercent,
                homeBlurPercent = currentHomeBlurPercent,
                blurColorTintPercent = currentBlurColorTintPercent,
                progressiveFarBlur = currentProgressiveFarBlur,
                forceSquareCover = currentForceSquareCover,
                lockExpansionPercent = currentExpansionPercent,
                homeExpansionPercent = currentHomeExpansionPercent,
                dimPercent = currentDimPercent,
                clockGradient = currentClockGradient,
                bottomGradient = currentBottomGradient,
                tintedGradients = currentTintedGradients,
                filmGrainEnabled = currentFilmGrainEnabled,
                isHomeMode = isPreviewHomeMode,
                homeUseAlbumBlur = currentHomeUseAlbumBlur,
                homeBlurFluidEnabled = currentHomeBlurFluidEnabled,
                homeBlurFluidFrosted = currentHomeBlurFluidFrosted,
                lockStaticFluidBg = currentLockStaticFluidBg,
                lockStaticFluidFrosted = currentLockStaticFluidFrosted,
                showTrackMetadata = currentShowTrackMetadata,
                metadataVerticalPercent = currentMetadataVerticalPercent,
                metadataAlignment = currentMetadataAlignment,
                metadataTextSize = currentMetadataTextSize,
                metadataFontStyle = currentMetadataFontStyle,
                metadataAnimation = currentMetadataAnimation,
                homeBlurBrightnessPercent = currentHomeBlurBrightness,
                lockscreenOnlyMode = currentLockscreenOnly
            )
        }

        fun updateHomeControlsVisibility() {
            val showHomeCoverControls = !currentHomeUseAlbumBlur && !currentLockscreenOnly
            val coverVis = if (showHomeCoverControls) View.VISIBLE else View.GONE
            homePosSliderContainer?.visibility = coverVis
            homeExpandSliderContainer?.visibility = coverVis
            homeBlurSliderContainer?.visibility = if (!currentLockscreenOnly) View.VISIBLE else View.GONE
        }

        fun updateTintedGradientsVisibility() {
            val showTinted = currentClockGradient || currentBottomGradient
            tintedGradientsContainer?.visibility = if (showTinted) View.VISIBLE else View.GONE
        }

        // =========================================================================
        // CONTAINER RAIZ (TOPO FIXO + CONTEÚDO ROLÁVEL POR ABAS)
        // =========================================================================
        val mainRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }

        val fixedTopContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(10))
        }

        val contentScrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }

        val scrollInnerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(28))
        }

        ViewCompat.setOnApplyWindowInsetsListener(mainRoot) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            fixedTopContainer.setPadding(
                dp(18),
                sysBars.top + dp(10),
                dp(18),
                dp(8)
            )
            scrollInnerLayout.setPadding(
                dp(18),
                dp(4),
                dp(18),
                sysBars.bottom + dp(24)
            )
            insets
        }

        // =========================================================================
        // 1. CABEÇALHO COMPACTO (MusicWallpaper + ÍCONE MATERIAL EXPRESSIVE)
        // =========================================================================
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(10))
        }

        val titleGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val appTitleTv = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val versionTv = TextView(this).apply {
            text = " v$currentAppVersion"
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(2), 0, 0, dp(2))
        }

        titleGroup.addView(appTitleTv)
        titleGroup.addView(versionTv)

        val gearBtn = GearIconView(this, palette.secondaryText).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
            setOnClickListener {
                showSettingsMenuDialog(currentThemeMode, currentAppVersion)
            }
        }

        headerRow.addView(titleGroup)
        headerRow.addView(gearBtn)
        fixedTopContainer.addView(headerRow)

        // =========================================================================
        // 2. CARD DE PRÉVIA AO VIVO FIXA NO TOPO
        // =========================================================================
        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
        }

        val previewLabelTv = TextView(this).apply {
            text = getString(R.string.preview_section_label)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(dp(2), 0, 0, dp(8))
        }

        val previewStage = LivePreviewStageView(
            this,
            palette.previewFrameBorder,
            palette.accentSoft
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(156)
            )
            setOnClickListener {
                if (!currentHomeUseAlbumBlur && isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
                val demoStyle = if (currentTrackTransitionRandom) {
                    val chosen = (0..7).filter { it != lastPreviewRandomStyle }.random()
                    lastPreviewRandomStyle = chosen
                    chosen
                } else {
                    currentTrackTransitionStyle
                }
                playTransitionDemo(demoStyle, currentTrackTransitionSpeed)
            }
        }
        livePreviewStage = previewStage

        val previewToggleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
            }
        }

        val pillLock = TextView(this).apply {
            text = getString(R.string.preview_tab_lockscreen)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        }
        val pillHome = TextView(this).apply {
            text = getString(R.string.preview_tab_home)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        }
        previewPillLockTv = pillLock
        previewPillHomeTv = pillHome

        previewToggleBar.addView(pillLock)
        previewToggleBar.addView(pillHome)

        previewCard.addView(previewLabelTv)
        previewCard.addView(previewStage)
        previewCard.addView(previewToggleBar)
        fixedTopContainer.addView(previewCard)
        fixedTopContainer.addView(createSpacer(10))

        // =========================================================================
        // 3. PAINEL DE STATUS EM TEMPO REAL + BOTÃO CTA PRINCIPAL
        // =========================================================================
        val statusBarCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
        }

        serviceStatusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            setOnClickListener {
                if (!isNotificationListenerEnabled()) {
                    try {
                        suppressNextAutoUpdateCheck = true
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                        suppressNextAutoUpdateCheck = false
                        Toast.makeText(this@MainActivity, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    openLiveWallpaperPicker()
                }
            }
        }

        serviceStatusDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.badgeOk)
            }
        }

        serviceStatusText = TextView(this).apply {
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
        }

        serviceStatusPill?.addView(serviceStatusDot)
        serviceStatusPill?.addView(serviceStatusText)

        val btnConfigureWallpaper = Button(this).apply {
            text = getString(R.string.btn_configure_wallpaper)
            isAllCaps = false
            setTextColor(palette.accentSoftText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(palette.accentSoft)
                cornerRadius = dp(99).toFloat()
            }
            setPadding(dp(14), dp(9), dp(14), dp(9))
            minHeight = 0
            minimumHeight = 0
            minWidth = 0
            minimumWidth = 0
            compoundDrawablePadding = dp(6)
            setCompoundDrawablesWithIntrinsicBounds(
                createGearDrawable(dp(16), palette.accentSoftText),
                null, null, null
            )
            setOnClickListener { openLiveWallpaperPicker() }
        }

        statusBarCard.addView(serviceStatusPill)
        statusBarCard.addView(btnConfigureWallpaper)
        fixedTopContainer.addView(statusBarCard)
        fixedTopContainer.addView(createSpacer(10))

        // =========================================================================
        // 4. SELETOR DE ABAS (APARÊNCIA | COMPORTAMENTO | SISTEMA)
        // =========================================================================
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tabAppearanceContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabBehaviorContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabSystemContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val tabContainers = listOf(tabAppearanceContainer, tabBehaviorContainer, tabSystemContainer)
        val tabLabels = listOf(
            getString(R.string.tab_appearance),
            getString(R.string.tab_behavior),
            getString(R.string.tab_system)
        )
        val tabButtons = mutableListOf<TextView>()

        fun applyActiveTab(index: Int) {
            activeTabIndex = index.coerceIn(0, 2)
            tabButtons.forEachIndexed { i, tv ->
                val selected = (i == activeTabIndex)
                tv.setTextColor(if (selected) palette.accentOnPrimary else palette.secondaryText)
                tv.typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (selected) palette.accent else palette.cardBg)
                    cornerRadius = dp(99).toFloat()
                    if (!selected) {
                        setStroke(dp(1), palette.cardStroke)
                    }
                }
            }
            tabContainers.forEachIndexed { i, container ->
                container.visibility = if (i == activeTabIndex) View.VISIBLE else View.GONE
            }
            contentScrollView.scrollTo(0, 0)
        }

        tabLabels.forEachIndexed { idx, label ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(10), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabLabels.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (activeTabIndex != idx) {
                        applyActiveTab(idx)
                    }
                }
            }
            tabButtons.add(pill)
            tabsRow.addView(pill)
        }

        fixedTopContainer.addView(tabsRow)

        // =========================================================================
        // ABA 1: APARÊNCIA (PRESETS + SLIDERS + SOMBRAS + COR NO BLUR + TEXTURA/PARALAXE + DIFUSÃO/ZOOM + MODO 1:1 + EXPANSÃO + RESET)
        // =========================================================================
        val presetsCard = createCardLayout().apply {
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        presetsCard.addView(createSectionLabel(getString(R.string.section_presets_title)))

        val presetsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2), 0, dp(2))
        }
        val presetsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetsScroll.addView(presetsRow)
        presetsCard.addView(presetsScroll)

        val lockOffsetCard = createSliderCard(
            title = getString(R.string.slider_lock_offset_title),
            subtitle = getString(R.string.slider_lock_offset_sub),
            min = 0,
            max = 60,
            initialValue = currentOffsetPercent,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentOffsetPercent = value
            if (fromUser) {
                prefs.edit().putInt("top_offset_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
            refreshLivePreview()
        }

        val homeOffsetCard = createSliderCard(
            title = getString(R.string.slider_home_offset_title),
            subtitle = getString(R.string.slider_home_offset_sub),
            min = 0,
            max = 60,
            initialValue = currentHomeOffsetPercent,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentHomeOffsetPercent = value
            if (fromUser) {
                prefs.edit().putInt("home_top_offset_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
            refreshLivePreview()
        }

        homePosSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (!currentHomeUseAlbumBlur && !currentLockscreenOnly) View.VISIBLE else View.GONE
            addView(homeOffsetCard.container)
            addView(createSpacer(10))
        }

        val blurStrengthCard = createSliderCard(
            title = getString(R.string.slider_blur_title),
            subtitle = getString(R.string.slider_blur_sub),
            min = 20,
            max = 100,
            initialValue = currentBlurPercent,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentBlurPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("blur_strength_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        val homeBlurStrengthCard = createSliderCard(
            title = getString(R.string.slider_home_blur_title),
            subtitle = getString(R.string.slider_home_blur_sub),
            min = 20,
            max = 100,
            initialValue = currentHomeBlurPercent,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentHomeBlurPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("home_blur_strength_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        homeBlurSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (!currentLockscreenOnly) View.VISIBLE else View.GONE
            addView(homeBlurStrengthCard.container)
            addView(createSpacer(10))
        }

        val blurColorTintCard = createSliderCard(
            title = getString(R.string.slider_blur_sat_title),
            subtitle = getString(R.string.slider_blur_sat_sub),
            min = 0,
            max = 100,
            initialValue = currentBlurColorTintPercent
        ) { value, fromUser ->
            currentBlurColorTintPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("blur_color_tint_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        // Card: Sombras & Gradientes (agrupamento inteligente)
        val shadowsCard = createCardLayout()
        shadowsCard.addView(createSectionLabel(getString(R.string.section_shadows_title)))

        val clockGradientRow = createSwitchRow(
            title = getString(R.string.chk_clock_gradient_title),
            desc = getString(R.string.chk_clock_gradient_desc),
            initialChecked = currentClockGradient
        ) { newState ->
            currentClockGradient = newState
            updateTintedGradientsVisibility()
            refreshLivePreview()
            prefs.edit().putBoolean("clock_top_gradient", newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }

        val bottomGradientRow = createSwitchRow(
            title = getString(R.string.chk_bottom_gradient_title),
            desc = getString(R.string.chk_bottom_gradient_desc),
            initialChecked = currentBottomGradient
        ) { newState ->
            currentBottomGradient = newState
            updateTintedGradientsVisibility()
            refreshLivePreview()
            prefs.edit().putBoolean("bottom_footer_gradient", newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }

        val tintedGradientsRow = createSwitchRow(
            title = getString(R.string.chk_tinted_gradients_title),
            desc = getString(R.string.chk_tinted_gradients_desc),
            initialChecked = currentTintedGradients
        ) { newState ->
            currentTintedGradients = newState
            refreshLivePreview()
            prefs.edit().putBoolean("tinted_edge_gradients", newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }

        tintedGradientsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentClockGradient || currentBottomGradient) View.VISIBLE else View.GONE
            addView(createThinDivider())
            addView(tintedGradientsRow.container)
        }

        shadowsCard.addView(clockGradientRow.container)
        shadowsCard.addView(createThinDivider())
        shadowsCard.addView(bottomGradientRow.container)
        shadowsCard.addView(tintedGradientsContainer)

        // Card: Textura & Profundidade (v3.2: Film Grain + Paralaxe por Giroscópio)
        val textureMotionCard = createCardLayout()
        textureMotionCard.addView(createSectionLabel(getString(R.string.section_texture_motion_title)))

        val filmGrainRow = createSwitchRow(
            title = getString(R.string.chk_film_grain_title),
            desc = getString(R.string.chk_film_grain_desc),
            initialChecked = currentFilmGrainEnabled
        ) { newState ->
            currentFilmGrainEnabled = newState
            refreshLivePreview()
            prefs.edit().putBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }

        gyroParallaxIntensityContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (currentGyroParallaxEnabled && hasGyroscope) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val gyroParallaxIntensityTitleTv = TextView(this).apply {
            text = getString(R.string.gyro_parallax_intensity_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }

        val gyroParallaxIntensityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val gyroIntensityOptions = listOf(
            Pair(0, getString(R.string.gyro_parallax_intensity_subtle)),
            Pair(1, getString(R.string.gyro_parallax_intensity_medium)),
            Pair(2, getString(R.string.gyro_parallax_intensity_strong))
        )
        val gyroIntensityButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleGyroParallaxIntensityButtons(selectedLevel: Int) {
            for ((level, tv) in gyroIntensityButtons) {
                val isSelected = (level == selectedLevel)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        gyroIntensityOptions.forEachIndexed { idx, (level, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < gyroIntensityOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    currentGyroParallaxIntensity = level
                    prefs.edit().putInt(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY, level).apply()
                    styleGyroParallaxIntensityButtons(level)
                    notifySettingsChanged()
                }
            }
            gyroIntensityButtons.add(Pair(level, pill))
            gyroParallaxIntensityRow.addView(pill)
        }
        styleGyroParallaxIntensityButtons(currentGyroParallaxIntensity)

        gyroParallaxIntensityContainer?.addView(gyroParallaxIntensityTitleTv)
        gyroParallaxIntensityContainer?.addView(gyroParallaxIntensityRow)

        val gyroParallaxRow = createSwitchRow(
            title = getString(R.string.chk_gyro_parallax_title),
            desc = if (hasGyroscope) {
                getString(R.string.chk_gyro_parallax_desc)
            } else {
                getString(R.string.chk_gyro_parallax_unavailable)
            },
            initialChecked = currentGyroParallaxEnabled
        ) { newState ->
            if (!hasGyroscope) return@createSwitchRow
            currentGyroParallaxEnabled = newState
            gyroParallaxIntensityContainer?.visibility = if (newState) View.VISIBLE else View.GONE
            prefs.edit().putBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }
        if (!hasGyroscope) {
            gyroParallaxRow.container.isEnabled = false
            gyroParallaxRow.container.isClickable = false
            gyroParallaxRow.container.alpha = 0.55f
        }

        textureMotionCard.addView(filmGrainRow.container)
        textureMotionCard.addView(createThinDivider())
        textureMotionCard.addView(gyroParallaxRow.container)
        textureMotionCard.addView(gyroParallaxIntensityContainer)

        // Card: Difusão & Animação
        val diffusionAnimCard = createCardLayout()
        diffusionAnimCard.addView(createSectionLabel(getString(R.string.section_diffusion_anim_title)))

        val progressiveBlurRow = createSwitchRow(
            title = getString(R.string.chk_progressive_blur_title),
            desc = getString(R.string.chk_progressive_blur_desc),
            initialChecked = currentProgressiveFarBlur
        ) { newState ->
            currentProgressiveFarBlur = newState
            refreshLivePreview()
            prefs.edit().putBoolean("progressive_far_blur_enabled", newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }

        staticZoomSpeedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (savedStaticZoomEnabled) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val staticZoomSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.static_zoom_speed_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }

        val staticZoomSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val zoomSpeedOptions = listOf(
            Pair(8, getString(R.string.static_zoom_speed_fast)),
            Pair(12, getString(R.string.static_zoom_speed_medium)),
            Pair(18, getString(R.string.static_zoom_speed_slow))
        )
        val zoomSpeedButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleZoomSpeedButtons(selectedSec: Int) {
            for ((sec, tv) in zoomSpeedButtons) {
                val isSelected = (sec == selectedSec)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        zoomSpeedOptions.forEachIndexed { idx, (seconds, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < zoomSpeedOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    currentStaticZoomCycleSec = seconds
                    prefs.edit().putInt("static_cover_zoom_cycle_sec", seconds).apply()
                    styleZoomSpeedButtons(seconds)
                    notifySettingsChanged()
                }
            }
            zoomSpeedButtons.add(Pair(seconds, pill))
            staticZoomSpeedRow.addView(pill)
        }
        styleZoomSpeedButtons(currentStaticZoomCycleSec)

        val staticZoomIntensityTitleTv = TextView(this).apply {
            text = getString(R.string.static_zoom_intensity_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(8))
        }

        val staticZoomIntensityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val zoomIntensityOptions = listOf(Pair(6, "6%"), Pair(8, "8%"), Pair(10, "10%"))
        val zoomIntensityButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleZoomIntensityButtons(selectedPct: Int) {
            for ((pct, tv) in zoomIntensityButtons) {
                val isSelected = (pct == selectedPct)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        zoomIntensityOptions.forEachIndexed { idx, (pct, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < zoomIntensityOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    currentStaticZoomIntensityPercent = pct
                    prefs.edit().putInt("static_cover_zoom_intensity_percent", pct).apply()
                    styleZoomIntensityButtons(pct)
                    notifySettingsChanged()
                }
            }
            zoomIntensityButtons.add(Pair(pct, pill))
            staticZoomIntensityRow.addView(pill)
        }
        styleZoomIntensityButtons(currentStaticZoomIntensityPercent)

        staticZoomSpeedContainer?.addView(staticZoomSpeedTitleTv)
        staticZoomSpeedContainer?.addView(staticZoomSpeedRow)
        staticZoomSpeedContainer?.addView(staticZoomIntensityTitleTv)
        staticZoomSpeedContainer?.addView(staticZoomIntensityRow)

        val staticZoomRow = createSwitchRow(
            title = getString(R.string.chk_static_zoom_title),
            desc = getString(R.string.chk_static_zoom_desc),
            initialChecked = savedStaticZoomEnabled
        ) { newState ->
            prefs.edit().putBoolean("static_cover_zoom_enabled", newState).apply()
            staticZoomSpeedContainer?.visibility = if (newState) View.VISIBLE else View.GONE
            notifySettingsChanged()
        }

        val lockStaticFluidFrostedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (currentLockStaticFluidBg) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val lockStaticFluidFrostedRow = createSwitchRow(
            title = getString(R.string.chk_lock_static_fluid_frosted_title),
            desc = getString(R.string.chk_lock_static_fluid_frosted_desc),
            initialChecked = currentLockStaticFluidFrosted
        ) { newState ->
            currentLockStaticFluidFrosted = newState
            if (isPreviewHomeMode) {
                isPreviewHomeMode = false
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }
        lockStaticFluidFrostedContainer.addView(lockStaticFluidFrostedRow.container)

        val lockStaticFluidRow = createSwitchRow(
            title = getString(R.string.chk_lock_static_fluid_title),
            desc = getString(R.string.chk_lock_static_fluid_desc),
            initialChecked = currentLockStaticFluidBg
        ) { newState ->
            currentLockStaticFluidBg = newState
            lockStaticFluidFrostedContainer.visibility = if (newState) View.VISIBLE else View.GONE
            if (isPreviewHomeMode) {
                isPreviewHomeMode = false
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        diffusionAnimCard.addView(progressiveBlurRow.container)
        diffusionAnimCard.addView(createThinDivider())
        diffusionAnimCard.addView(staticZoomRow.container)
        diffusionAnimCard.addView(staticZoomSpeedContainer)
        diffusionAnimCard.addView(createThinDivider())
        diffusionAnimCard.addView(lockStaticFluidRow.container)
        diffusionAnimCard.addView(lockStaticFluidFrostedContainer)

        // Card: Transição entre Músicas (8 estilos em barra horizontal + 3 durações + demonstração ao vivo)
        val trackTransitionCard = createCardLayout()
        trackTransitionCard.addView(createSectionLabel(getString(R.string.section_track_transition_title)))

        val trackTransitionDescTv = createCardDescription(getString(R.string.track_transition_style_desc)).apply {
            setPadding(dp(2), dp(2), dp(2), dp(10))
        }

        val transitionStyleOptions = listOf(
            Pair(-1, getString(R.string.transition_style_random)),
            Pair(0, getString(R.string.transition_style_fade)),
            Pair(1, getString(R.string.transition_style_blur)),
            Pair(2, getString(R.string.transition_style_slide)),
            Pair(3, getString(R.string.transition_style_organic)),
            Pair(4, getString(R.string.transition_style_iris)),
            Pair(5, getString(R.string.transition_style_prism)),
            Pair(6, getString(R.string.transition_style_rack_focus)),
            Pair(7, getString(R.string.transition_style_ripple))
        )
        val transitionStyleButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleTransitionStyleButtons() {
            val activePillId = if (currentTrackTransitionRandom) -1 else currentTrackTransitionStyle
            for ((styleId, tv) in transitionStyleButtons) {
                val isSelected = (styleId == activePillId)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        fun triggerTransitionPreviewDemo() {
            if (!currentHomeUseAlbumBlur && isPreviewHomeMode) {
                isPreviewHomeMode = false
                refreshLivePreview()
            }
            val demoStyle = if (currentTrackTransitionRandom) {
                val chosen = (0..7).filter { it != lastPreviewRandomStyle }.random()
                lastPreviewRandomStyle = chosen
                chosen
            } else {
                currentTrackTransitionStyle
            }
            livePreviewStage?.playTransitionDemo(demoStyle, currentTrackTransitionSpeed)
        }

        val transitionStyleScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2), 0, dp(2))
        }
        val transitionStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        transitionStyleScroll.addView(transitionStyleRow)

        transitionStyleOptions.forEachIndexed { idx, (styleId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < transitionStyleOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (styleId == -1) {
                        if (!currentTrackTransitionRandom) {
                            currentTrackTransitionRandom = true
                            prefs.edit()
                                .putBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, true)
                                .apply()
                            styleTransitionStyleButtons()
                            notifySettingsChanged()
                        }
                    } else {
                        if (currentTrackTransitionRandom || currentTrackTransitionStyle != styleId) {
                            currentTrackTransitionRandom = false
                            currentTrackTransitionStyle = styleId
                            prefs.edit()
                                .putBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false)
                                .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, styleId)
                                .apply()
                            styleTransitionStyleButtons()
                            notifySettingsChanged()
                        }
                    }
                    triggerTransitionPreviewDemo()
                }
            }
            transitionStyleButtons.add(Pair(styleId, pill))
            transitionStyleRow.addView(pill)
        }
        styleTransitionStyleButtons()

        val transitionSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.track_transition_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val transitionSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val transitionSpeedOptions = listOf(
            Pair(0, getString(R.string.track_transition_speed_fast)),
            Pair(1, getString(R.string.track_transition_speed_normal)),
            Pair(2, getString(R.string.track_transition_speed_slow))
        )
        val transitionSpeedButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleTransitionSpeedButtons(selectedSpeed: Int) {
            for ((spd, tv) in transitionSpeedButtons) {
                val isSelected = (spd == selectedSpeed)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        transitionSpeedOptions.forEachIndexed { idx, (spd, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < transitionSpeedOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentTrackTransitionSpeed != spd) {
                        currentTrackTransitionSpeed = spd
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, spd)
                            .apply()
                        styleTransitionSpeedButtons(spd)
                        notifySettingsChanged()
                    }
                    triggerTransitionPreviewDemo()
                }
            }
            transitionSpeedButtons.add(Pair(spd, pill))
            transitionSpeedRow.addView(pill)
        }
        styleTransitionSpeedButtons(currentTrackTransitionSpeed)

        trackTransitionCard.addView(trackTransitionDescTv)
        trackTransitionCard.addView(transitionStyleScroll)
        trackTransitionCard.addView(transitionSpeedTitleTv)
        trackTransitionCard.addView(transitionSpeedRow)

        // Card: Metadados na Tela de Bloqueio (Título, Artista e Álbum)
        val metadataCard = createCardLayout()
        metadataCard.addView(createSectionLabel(getString(R.string.section_metadata_title)))

        val metadataOptionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (currentShowTrackMetadata) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val metadataVerticalSlider = createSliderCard(
            title = getString(R.string.slider_metadata_vertical_title),
            subtitle = getString(R.string.slider_metadata_vertical_sub),
            min = 0,
            max = 100,
            initialValue = currentMetadataVerticalPercent,
            useCardBackground = false,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentMetadataVerticalPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val metadataAlignmentTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_alignment_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(10), 0, dp(6))
        }

        val metadataAlignmentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val metadataAlignmentOptions = listOf(
            Pair(0, getString(R.string.metadata_align_left)),
            Pair(1, getString(R.string.metadata_align_center)),
            Pair(2, getString(R.string.metadata_align_right))
        )
        val metadataAlignmentButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleMetadataAlignmentButtons(selectedAlign: Int) {
            for ((alignId, tv) in metadataAlignmentButtons) {
                val isSelected = (alignId == selectedAlign)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        metadataAlignmentOptions.forEachIndexed { idx, (alignId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < metadataAlignmentOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    }
                    if (currentMetadataAlignment != alignId) {
                        currentMetadataAlignment = alignId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, alignId)
                            .apply()
                        styleMetadataAlignmentButtons(alignId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataAlignmentButtons.add(Pair(alignId, pill))
            metadataAlignmentRow.addView(pill)
        }
        styleMetadataAlignmentButtons(currentMetadataAlignment)

        val metadataSizeTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_size_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val metadataSizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val metadataSizeOptions = listOf(
            Pair(0, getString(R.string.metadata_size_small)),
            Pair(1, getString(R.string.metadata_size_medium)),
            Pair(2, getString(R.string.metadata_size_large))
        )
        val metadataSizeButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleMetadataSizeButtons(selectedSize: Int) {
            for ((sizeId, tv) in metadataSizeButtons) {
                val isSelected = (sizeId == selectedSize)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        metadataSizeOptions.forEachIndexed { idx, (sizeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < metadataSizeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    }
                    if (currentMetadataTextSize != sizeId) {
                        currentMetadataTextSize = sizeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, sizeId)
                            .apply()
                        styleMetadataSizeButtons(sizeId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataSizeButtons.add(Pair(sizeId, pill))
            metadataSizeRow.addView(pill)
        }
        styleMetadataSizeButtons(currentMetadataTextSize)

        val metadataFontTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_font_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val metadataFontScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val metadataFontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metadataFontScroll.addView(metadataFontRow)

        val metadataFontOptions = listOf(
            Pair(0, getString(R.string.metadata_font_sans)),
            Pair(1, getString(R.string.metadata_font_light)),
            Pair(2, getString(R.string.metadata_font_serif)),
            Pair(3, getString(R.string.metadata_font_serif_italic)),
            Pair(4, getString(R.string.metadata_font_condensed)),
            Pair(5, getString(R.string.metadata_font_mono)),
            Pair(6, getString(R.string.metadata_font_vinyl))
        )
        val metadataFontButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleMetadataFontButtons(selectedFont: Int) {
            for ((fontId, tv) in metadataFontButtons) {
                val isSelected = (fontId == selectedFont)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = when (fontId) {
                    1 -> Typeface.create("sans-serif-light", Typeface.NORMAL)
                    2 -> Typeface.create(Typeface.SERIF, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                    3 -> Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                    4 -> Typeface.create("sans-serif-condensed", if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                    5 -> Typeface.create(Typeface.MONOSPACE, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                    6 -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                    else -> Typeface.create(Typeface.SANS_SERIF, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                }
                tv.letterSpacing = when (fontId) {
                    1 -> 0.03f
                    6 -> 0.12f
                    else -> 0f
                }
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        metadataFontOptions.forEachIndexed { idx, (fontId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < metadataFontOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    }
                    if (currentMetadataFontStyle != fontId) {
                        currentMetadataFontStyle = fontId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, fontId)
                            .apply()
                        styleMetadataFontButtons(fontId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataFontButtons.add(Pair(fontId, pill))
            metadataFontRow.addView(pill)
        }
        styleMetadataFontButtons(currentMetadataFontStyle)

        val metadataAnimTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_anim_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val metadataAnimScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val metadataAnimRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metadataAnimScroll.addView(metadataAnimRow)

        val metadataAnimOptions = listOf(
            Pair(0, getString(R.string.metadata_anim_with_cover)),
            Pair(1, getString(R.string.metadata_anim_slide_up)),
            Pair(2, getString(R.string.metadata_anim_soft_fade))
        )
        val metadataAnimButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleMetadataAnimButtons(selectedAnim: Int) {
            for ((animId, tv) in metadataAnimButtons) {
                val isSelected = (animId == selectedAnim)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        metadataAnimOptions.forEachIndexed { idx, (animId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < metadataAnimOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    }
                    if (currentMetadataAnimation != animId) {
                        currentMetadataAnimation = animId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, animId)
                            .apply()
                        styleMetadataAnimButtons(animId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                    triggerTransitionPreviewDemo()
                }
            }
            metadataAnimButtons.add(Pair(animId, pill))
            metadataAnimRow.addView(pill)
        }
        styleMetadataAnimButtons(currentMetadataAnimation)

        metadataOptionsContainer.addView(metadataVerticalSlider.container)
        metadataOptionsContainer.addView(metadataAlignmentTitleTv)
        metadataOptionsContainer.addView(metadataAlignmentRow)
        metadataOptionsContainer.addView(metadataSizeTitleTv)
        metadataOptionsContainer.addView(metadataSizeRow)
        metadataOptionsContainer.addView(metadataFontTitleTv)
        metadataOptionsContainer.addView(metadataFontScroll)
        metadataOptionsContainer.addView(metadataAnimTitleTv)
        metadataOptionsContainer.addView(metadataAnimScroll)

        val showMetadataRow = createSwitchRow(
            title = getString(R.string.chk_show_metadata_title),
            desc = getString(R.string.chk_show_metadata_desc),
            initialChecked = currentShowTrackMetadata
        ) { newState ->
            currentShowTrackMetadata = newState
            metadataOptionsContainer.visibility = if (newState) View.VISIBLE else View.GONE
            if (isPreviewHomeMode) {
                isPreviewHomeMode = false
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        metadataCard.addView(showMetadataRow.container)
        metadataCard.addView(metadataOptionsContainer)

        // Card: Modo 1:1 (Capas Quadradas)
        val forceSquareCard = createCardLayout()
        val forceSquareRow = createSwitchRow(
            title = getString(R.string.chk_force_square_title),
            desc = getString(R.string.chk_force_square_desc),
            initialChecked = currentForceSquareCover
        ) { newState ->
            currentForceSquareCover = newState
            refreshLivePreview()
            prefs.edit().putBoolean("force_square_cover", newState).apply()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
        }
        forceSquareCard.addView(forceSquareRow.container)

        val expandCard = createSliderCard(
            title = getString(R.string.slider_expand_title),
            subtitle = getString(R.string.slider_expand_sub),
            min = 0,
            max = 100,
            initialValue = currentExpansionPercent,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentExpansionPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("cover_expansion_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        val homeExpandCard = createSliderCard(
            title = getString(R.string.slider_home_expand_title),
            subtitle = getString(R.string.slider_home_expand_sub),
            min = 0,
            max = 100,
            initialValue = currentHomeExpansionPercent,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentHomeExpansionPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("home_cover_expansion_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        homeExpandSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (!currentHomeUseAlbumBlur && !currentLockscreenOnly) View.VISIBLE else View.GONE
            addView(homeExpandCard.container)
            addView(createSpacer(10))
        }

        val dimCard = createSliderCard(
            title = getString(R.string.slider_dim_title),
            subtitle = getString(R.string.slider_dim_sub),
            min = 0,
            max = 40,
            initialValue = currentDimPercent
        ) { value, fromUser ->
            currentDimPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("cover_dim_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
            }
        }

        // Card: Dimmer Noturno Automático (Desativado | Modo Escuro | 22h–06h + slider extra 10%–45%)
        val nightDimmerCard = createCardLayout()
        nightDimmerCard.addView(createSectionLabel(getString(R.string.section_night_dimmer_title)))

        val nightDimmerDescTv = createCardDescription(getString(R.string.night_dimmer_desc)).apply {
            setPadding(dp(2), dp(2), dp(2), dp(10))
        }

        val nightDimmerExtraContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentNightDimmerMode != 0) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, 0)
        }

        val nightDimmerExtraSlider = createSliderCard(
            title = getString(R.string.slider_night_dimmer_extra_title),
            subtitle = getString(R.string.slider_night_dimmer_extra_sub),
            min = 10,
            max = 45,
            initialValue = currentNightDimmerExtra,
            useCardBackground = false
        ) { value, fromUser ->
            currentNightDimmerExtra = value
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, value)
                    .apply()
                notifySettingsChanged()
            }
        }
        fun formatScheduleMin(totalMin: Int): String {
            val safe = totalMin.coerceIn(0, 1439)
            return String.format(Locale.US, "%02d:%02d", safe / 60, safe % 60)
        }

        val nightDimmerScheduleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (currentNightDimmerMode == 2) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }

        val btnNightStartPill = TextView(this).apply {
            text = getString(R.string.night_dimmer_start_label, formatScheduleMin(currentNightDimmerStartMin))
            gravity = Gravity.CENTER
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                val initH = (currentNightDimmerStartMin / 60).coerceIn(0, 23)
                val initM = (currentNightDimmerStartMin % 60).coerceIn(0, 59)
                val picker = TimePickerDialog(
                    this@MainActivity,
                    { _, hourOfDay, minute ->
                        currentNightDimmerStartMin = (hourOfDay * 60 + minute).coerceIn(0, 1439)
                        text = getString(R.string.night_dimmer_start_label, formatScheduleMin(currentNightDimmerStartMin))
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, currentNightDimmerStartMin)
                            .apply()
                        notifySettingsChanged()
                    },
                    initH,
                    initM,
                    true
                )
                picker.show()
            }
        }

        val btnNightEndPill = TextView(this).apply {
            text = getString(R.string.night_dimmer_end_label, formatScheduleMin(currentNightDimmerEndMin))
            gravity = Gravity.CENTER
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                val initH = (currentNightDimmerEndMin / 60).coerceIn(0, 23)
                val initM = (currentNightDimmerEndMin % 60).coerceIn(0, 59)
                val picker = TimePickerDialog(
                    this@MainActivity,
                    { _, hourOfDay, minute ->
                        currentNightDimmerEndMin = (hourOfDay * 60 + minute).coerceIn(0, 1439)
                        text = getString(R.string.night_dimmer_end_label, formatScheduleMin(currentNightDimmerEndMin))
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, currentNightDimmerEndMin)
                            .apply()
                        notifySettingsChanged()
                    },
                    initH,
                    initM,
                    true
                )
                picker.show()
            }
        }

        nightDimmerScheduleContainer.addView(btnNightStartPill)
        nightDimmerScheduleContainer.addView(btnNightEndPill)
        nightDimmerExtraContainer.addView(nightDimmerExtraSlider.container)

        val nightDimmerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val nightDimmerOptions = listOf(
            Pair(0, getString(R.string.night_dimmer_off)),
            Pair(1, getString(R.string.night_dimmer_system_dark)),
            Pair(2, getString(R.string.night_dimmer_schedule))
        )
        val nightDimmerButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleNightDimmerButtons(selectedMode: Int) {
            for ((modeId, tv) in nightDimmerButtons) {
                val isSelected = (modeId == selectedMode)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        nightDimmerOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < nightDimmerOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentNightDimmerMode != modeId) {
                        currentNightDimmerMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, modeId)
                            .apply()
                        styleNightDimmerButtons(modeId)
                        nightDimmerScheduleContainer.visibility = if (modeId == 2) View.VISIBLE else View.GONE
                        nightDimmerExtraContainer.visibility = if (modeId != 0) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                    }
                }
            }
            nightDimmerButtons.add(Pair(modeId, pill))
            nightDimmerRow.addView(pill)
        }
        styleNightDimmerButtons(currentNightDimmerMode)

        nightDimmerCard.addView(nightDimmerDescTv)
        nightDimmerCard.addView(nightDimmerRow)
        nightDimmerCard.addView(nightDimmerScheduleContainer)
        nightDimmerCard.addView(nightDimmerExtraContainer)

        val landscapePosCard = createSliderCard(
            title = getString(R.string.slider_landscape_offset_title),
            subtitle = getString(R.string.slider_landscape_offset_sub),
            min = 0,
            max = 100,
            initialValue = currentLandscapeHorizontalPercent
        ) { value, fromUser ->
            currentLandscapeHorizontalPercent = value
            if (fromUser) {
                prefs.edit().putInt("landscape_horizontal_percent", value).apply()
                notifySettingsChanged()
            }
        }

        fun applyVisualPreset(preset: VisualPreset) {
            val resolvedGyro = preset.gyroParallax && hasGyroscope
            currentOffsetPercent = preset.topOffset
            currentHomeOffsetPercent = preset.homeTopOffset
            currentBlurPercent = preset.blurStrength
            currentHomeBlurPercent = preset.homeBlurStrength
            currentBlurColorTintPercent = preset.blurColorTint
            currentProgressiveFarBlur = preset.progressiveFarBlur
            currentForceSquareCover = preset.forceSquareCover
            currentExpansionPercent = preset.coverExpansion
            currentHomeExpansionPercent = preset.homeCoverExpansion
            currentDimPercent = preset.coverDim
            currentClockGradient = preset.clockGradient
            currentBottomGradient = preset.bottomGradient
            currentTintedGradients = preset.tintedGradients
            currentFilmGrainEnabled = preset.filmGrain
            currentGyroParallaxEnabled = resolvedGyro

            lockOffsetCard.seekBar.progress = preset.topOffset
            lockOffsetCard.valueTv.text = "${preset.topOffset}%"
            homeOffsetCard.seekBar.progress = preset.homeTopOffset
            homeOffsetCard.valueTv.text = "${preset.homeTopOffset}%"
            blurStrengthCard.seekBar.progress = preset.blurStrength - 20
            blurStrengthCard.valueTv.text = "${preset.blurStrength}%"
            homeBlurStrengthCard.seekBar.progress = preset.homeBlurStrength - 20
            homeBlurStrengthCard.valueTv.text = "${preset.homeBlurStrength}%"
            blurColorTintCard.seekBar.progress = preset.blurColorTint
            blurColorTintCard.valueTv.text = "${preset.blurColorTint}%"
            expandCard.seekBar.progress = preset.coverExpansion
            expandCard.valueTv.text = "${preset.coverExpansion}%"
            homeExpandCard.seekBar.progress = preset.homeCoverExpansion
            homeExpandCard.valueTv.text = "${preset.homeCoverExpansion}%"
            dimCard.seekBar.progress = preset.coverDim
            dimCard.valueTv.text = "${preset.coverDim}%"

            progressiveBlurRow.switchView.setChecked(preset.progressiveFarBlur, animate = true)
            forceSquareRow.switchView.setChecked(preset.forceSquareCover, animate = true)
            clockGradientRow.switchView.setChecked(preset.clockGradient, animate = true)
            bottomGradientRow.switchView.setChecked(preset.bottomGradient, animate = true)
            tintedGradientsRow.switchView.setChecked(preset.tintedGradients, animate = true)
            filmGrainRow.switchView.setChecked(preset.filmGrain, animate = true)
            gyroParallaxRow.switchView.setChecked(resolvedGyro, animate = true)
            gyroParallaxIntensityContainer?.visibility = if (resolvedGyro) View.VISIBLE else View.GONE

            updateTintedGradientsVisibility()
            updatePresetButtonsHighlight()
            refreshLivePreview()

            prefs.edit()
                .putInt("top_offset_percent", preset.topOffset)
                .putInt("home_top_offset_percent", preset.homeTopOffset)
                .putInt("blur_strength_percent", preset.blurStrength)
                .putInt("home_blur_strength_percent", preset.homeBlurStrength)
                .putInt("blur_color_tint_percent", preset.blurColorTint)
                .putBoolean("progressive_far_blur_enabled", preset.progressiveFarBlur)
                .putBoolean("force_square_cover", preset.forceSquareCover)
                .putInt("cover_expansion_percent", preset.coverExpansion)
                .putInt("home_cover_expansion_percent", preset.homeCoverExpansion)
                .putInt("cover_dim_percent", preset.coverDim)
                .putBoolean("clock_top_gradient", preset.clockGradient)
                .putBoolean("bottom_footer_gradient", preset.bottomGradient)
                .putBoolean("tinted_edge_gradients", preset.tintedGradients)
                .putBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, preset.filmGrain)
                .putBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, resolvedGyro)
                .apply()
            notifySettingsChanged()

            Toast.makeText(
                this,
                getString(R.string.preset_applied_toast, getString(preset.labelRes)),
                Toast.LENGTH_SHORT
            ).show()
        }

        VisualPreset.values().forEachIndexed { idx, preset ->
            val pill = TextView(this).apply {
                text = getString(preset.labelRes)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < VisualPreset.values().lastIndex) marginEnd = dp(8)
                }
                setOnClickListener { applyVisualPreset(preset) }
            }
            presetButtons.add(Pair(preset, pill))
            presetsRow.addView(pill)
        }
        updatePresetButtonsHighlight()

        // Referência ao slider de brilho da difusão (criado na Aba 2, resetado aqui)
        var homeBlurBrightnessSliderRef: SliderCard? = null

        val btnResetOffset = createSecondaryButton(getString(R.string.btn_reset_pos)).apply {
            setOnClickListener {
                currentOffsetPercent = 20
                currentHomeOffsetPercent = 20
                currentLandscapeHorizontalPercent = 50
                currentBlurPercent = 100
                currentHomeBlurPercent = 100
                currentBlurColorTintPercent = 0
                currentProgressiveFarBlur = false
                currentForceSquareCover = false
                currentExpansionPercent = 0
                currentHomeExpansionPercent = 0
                currentDimPercent = 0
                currentClockGradient = false
                currentBottomGradient = false
                currentTintedGradients = false
                currentFilmGrainEnabled = false
                currentGyroParallaxEnabled = false
                currentGyroParallaxIntensity = 0
                currentHomeBlurBrightness = 82
                currentStaticZoomCycleSec = 12
                currentStaticZoomIntensityPercent = 6
                currentLockStaticFluidBg = false
                currentLockStaticFluidFrosted = false
                currentTrackTransitionStyle = 0
                currentTrackTransitionRandom = false
                currentTrackTransitionSpeed = 1
                currentNightDimmerMode = 0
                currentNightDimmerExtra = 20
                currentNightDimmerStartMin = 1320
                currentNightDimmerEndMin = 360
                currentShowTrackMetadata = false
                currentMetadataVerticalPercent = 78
                currentMetadataAlignment = 1
                currentMetadataTextSize = 1
                currentMetadataFontStyle = 0
                currentMetadataAnimation = 0

                lockOffsetCard.seekBar.progress = 20
                lockOffsetCard.valueTv.text = "20%"
                homeOffsetCard.seekBar.progress = 20
                homeOffsetCard.valueTv.text = "20%"
                landscapePosCard.seekBar.progress = 50
                landscapePosCard.valueTv.text = "50%"
                blurStrengthCard.seekBar.progress = 80
                blurStrengthCard.valueTv.text = "100%"
                homeBlurStrengthCard.seekBar.progress = 80
                homeBlurStrengthCard.valueTv.text = "100%"
                blurColorTintCard.seekBar.progress = 0
                blurColorTintCard.valueTv.text = "0%"
                expandCard.seekBar.progress = 0
                expandCard.valueTv.text = "0%"
                homeExpandCard.seekBar.progress = 0
                homeExpandCard.valueTv.text = "0%"
                dimCard.seekBar.progress = 0
                dimCard.valueTv.text = "0%"
                homeBlurBrightnessSliderRef?.seekBar?.progress = 42
                homeBlurBrightnessSliderRef?.valueTv?.text = "82%"

                progressiveBlurRow.switchView.setChecked(false, animate = true)
                forceSquareRow.switchView.setChecked(false, animate = true)
                clockGradientRow.switchView.setChecked(false, animate = true)
                bottomGradientRow.switchView.setChecked(false, animate = true)
                tintedGradientsRow.switchView.setChecked(false, animate = true)
                filmGrainRow.switchView.setChecked(false, animate = true)
                gyroParallaxRow.switchView.setChecked(false, animate = true)
                staticZoomRow.switchView.setChecked(false, animate = true)
                lockStaticFluidRow.switchView.setChecked(false, animate = true)
                lockStaticFluidFrostedRow.switchView.setChecked(false, animate = true)
                lockStaticFluidFrostedContainer.visibility = View.GONE

                updateTintedGradientsVisibility()
                gyroParallaxIntensityContainer?.visibility = View.GONE
                styleGyroParallaxIntensityButtons(0)
                staticZoomSpeedContainer?.visibility = View.GONE
                styleZoomSpeedButtons(12)
                styleZoomIntensityButtons(6)
                styleTransitionStyleButtons()
                styleTransitionSpeedButtons(1)
                styleNightDimmerButtons(0)
                nightDimmerScheduleContainer.visibility = View.GONE
                btnNightStartPill.text = getString(R.string.night_dimmer_start_label, formatScheduleMin(1320))
                btnNightEndPill.text = getString(R.string.night_dimmer_end_label, formatScheduleMin(360))
                nightDimmerExtraContainer.visibility = View.GONE
                nightDimmerExtraSlider.seekBar.progress = 10
                nightDimmerExtraSlider.valueTv.text = "20%"
                showMetadataRow.switchView.setChecked(false, animate = true)
                metadataOptionsContainer.visibility = View.GONE
                metadataVerticalSlider.seekBar.progress = 78
                metadataVerticalSlider.valueTv.text = "78%"
                styleMetadataAlignmentButtons(1)
                styleMetadataSizeButtons(1)
                styleMetadataFontButtons(0)
                styleMetadataAnimButtons(0)
                updatePresetButtonsHighlight()
                refreshLivePreview()

                prefs.edit()
                    .putInt("top_offset_percent", 20)
                    .putInt("home_top_offset_percent", 20)
                    .putInt("landscape_horizontal_percent", 50)
                    .putInt("blur_strength_percent", 100)
                    .putInt("home_blur_strength_percent", 100)
                    .putInt("blur_color_tint_percent", 0)
                    .putBoolean("progressive_far_blur_enabled", false)
                    .putBoolean("force_square_cover", false)
                    .putInt("cover_expansion_percent", 0)
                    .putInt("home_cover_expansion_percent", 0)
                    .putInt("cover_dim_percent", 0)
                    .putInt("home_blur_brightness_percent", 82)
                    .putBoolean("clock_top_gradient", false)
                    .putBoolean("bottom_footer_gradient", false)
                    .putBoolean("tinted_edge_gradients", false)
                    .putBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, false)
                    .putBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, false)
                    .putInt(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY, 0)
                    .putBoolean("static_cover_zoom_enabled", false)
                    .putInt("static_cover_zoom_cycle_sec", 12)
                    .putInt("static_cover_zoom_intensity_percent", 6)
                    .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false)
                    .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false)
                    .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, 0)
                    .putBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false)
                    .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, 1)
                    .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, 0)
                    .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, 20)
                    .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, 1320)
                    .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, 360)
                    .putBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, false)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, 1)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 1)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, 0)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, 0)
                    .apply()
                notifySettingsChanged()
            }
        }

        tabAppearanceContainer.addView(presetsCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(lockOffsetCard.container)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(homePosSliderContainer)
        tabAppearanceContainer.addView(blurStrengthCard.container)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(homeBlurSliderContainer)
        tabAppearanceContainer.addView(shadowsCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(blurColorTintCard.container)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(textureMotionCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(diffusionAnimCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(trackTransitionCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(metadataCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(forceSquareCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(expandCard.container)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(homeExpandSliderContainer)
        tabAppearanceContainer.addView(dimCard.container)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(nightDimmerCard)
        tabAppearanceContainer.addView(createSpacer(10))
        tabAppearanceContainer.addView(landscapePosCard.container)
        tabAppearanceContainer.addView(createSpacer(14))
        tabAppearanceContainer.addView(btnResetOffset)

        // =========================================================================
        // ABA 2: COMPORTAMENTO (PAPÉIS DE PAREDE + TELA INICIAL + REDE & PLAYERS)
        // =========================================================================
        val wallpapersCard = createCardLayout()
        wallpapersCard.addView(createSectionLabel(getString(R.string.section_wallpapers_title)))

        val photoDesc = createCardDescription(getString(R.string.card_photo_desc))

        val photoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(12))
        }

        previewImageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(76)).apply {
                marginEnd = dp(14)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(palette.previewPlaceholder)
                cornerRadius = dp(10).toFloat()
            }
            clipToOutline = true
        }

        statusText = TextView(this).apply {
            setTextColor(palette.bodyText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        photoRow.addView(previewImageView)
        photoRow.addView(statusText)

        val standbyButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnPickImage = createSecondaryButton(getString(R.string.btn_pick_standby_photo)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { pickImage(pickLockscreenImageRequest) }
        }

        val btnPickVideo = createSecondaryButton(getString(R.string.btn_pick_standby_video)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { pickVideo(pickLockscreenVideoRequest) }
        }

        standbyButtonsRow.addView(btnPickImage)
        standbyButtonsRow.addView(btnPickVideo)

        pauseDelayContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (savedKeepLastCover) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val pauseDelayTitleTv = TextView(this).apply {
            text = getString(R.string.pause_delay_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }

        val pauseDelayOptionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val delayOptions = listOf(Pair(1, "1s"), Pair(5, "5s"), Pair(30, "30s"), Pair(60, "1 min"))
        val delayButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleDelayButtons(selectedSec: Int) {
            for ((sec, tv) in delayButtons) {
                val isSelected = (sec == selectedSec)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        delayOptions.forEachIndexed { idx, (seconds, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < delayOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    currentPauseDelaySec = seconds
                    prefs.edit().putInt("pause_delay_seconds", seconds).apply()
                    styleDelayButtons(seconds)
                    notifySettingsChanged()
                }
            }
            delayButtons.add(Pair(seconds, pill))
            pauseDelayOptionsRow.addView(pill)
        }
        styleDelayButtons(currentPauseDelaySec)

        pauseDelayContainer?.addView(pauseDelayTitleTv)
        pauseDelayContainer?.addView(pauseDelayOptionsRow)

        val keepLastCoverRow = createSwitchRow(
            title = getString(R.string.chk_keep_cover_title),
            desc = getString(R.string.chk_keep_cover_desc),
            initialChecked = savedKeepLastCover
        ) { newState ->
            prefs.edit().putBoolean("keep_last_cover_on_pause", newState).apply()
            pauseDelayContainer?.visibility = if (newState) View.GONE else View.VISIBLE
            notifySettingsChanged()
        }

        val pauseCoverOnMusicPauseRow = createSwitchRow(
            title = getString(R.string.chk_pause_cover_on_pause_title),
            desc = getString(R.string.chk_pause_cover_on_pause_desc),
            initialChecked = savedPauseCoverOnMusicPause
        ) { newState ->
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE, newState)
                .apply()
            notifySettingsChanged()
        }

        var lockscreenOnlyRowRef: SwitchRow? = null
        var homeUseBlurRowRef: SwitchRow? = null

        val homeUseBlurRow = createSwitchRow(
            title = getString(R.string.chk_home_blur_title),
            desc = getString(R.string.chk_home_blur_desc),
            initialChecked = currentHomeUseAlbumBlur
        ) { newState ->
            currentHomeUseAlbumBlur = newState
            val editor = prefs.edit().putBoolean("home_use_album_blur", newState)
            if (newState) {
                currentLockscreenOnly = false
                editor.putBoolean("lockscreen_only_mode", false)
                lockscreenOnlyRowRef?.switchView?.setChecked(false, animate = true)
                homePhotoContainer?.visibility = View.GONE
            }
            editor.apply()
            homeBlurPhotoContainer?.visibility = if (newState) View.VISIBLE else View.GONE
            updateHomeControlsVisibility()
            refreshLivePreview()
            notifySettingsChanged()
        }
        homeUseBlurRowRef = homeUseBlurRow

        val lockscreenOnlyRow = createSwitchRow(
            title = getString(R.string.chk_lockscreen_only_title),
            desc = getString(R.string.chk_lockscreen_only_desc),
            initialChecked = currentLockscreenOnly
        ) { newState ->
            currentLockscreenOnly = newState
            val editor = prefs.edit().putBoolean("lockscreen_only_mode", newState)
            if (newState) {
                currentHomeUseAlbumBlur = false
                editor.putBoolean("home_use_album_blur", false)
                homeUseBlurRowRef?.switchView?.setChecked(false, animate = true)
                homeBlurPhotoContainer?.visibility = View.GONE
            }
            editor.apply()
            homePhotoContainer?.visibility = if (newState) View.VISIBLE else View.GONE
            updateHomeControlsVisibility()
            refreshLivePreview()
            notifySettingsChanged()
        }
        lockscreenOnlyRowRef = lockscreenOnlyRow

        homeBlurPhotoContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (currentHomeUseAlbumBlur) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val homeBlurStyleTitleTv = TextView(this).apply {
            text = getString(R.string.home_blur_style_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(8))
        }

        val homeBlurStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val homeBlurStyleOptions = listOf(
            Pair(false, getString(R.string.home_blur_style_classic)),
            Pair(true, getString(R.string.home_blur_style_fluid))
        )
        val homeBlurStyleButtons = mutableListOf<Pair<Boolean, TextView>>()

        fun styleHomeBlurStyleButtons(fluidSelected: Boolean) {
            for ((isFluidOpt, tv) in homeBlurStyleButtons) {
                val isSelected = (isFluidOpt == fluidSelected)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        homeBlurStyleOptions.forEachIndexed { idx, (isFluidOpt, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < homeBlurStyleOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    if (currentHomeBlurFluidEnabled != isFluidOpt) {
                        currentHomeBlurFluidEnabled = isFluidOpt
                        prefs.edit()
                            .putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, isFluidOpt)
                            .apply()
                        styleHomeBlurStyleButtons(isFluidOpt)
                        homeBlurFluidSpeedContainer?.visibility = if (isFluidOpt) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            homeBlurStyleButtons.add(Pair(isFluidOpt, pill))
            homeBlurStyleRow.addView(pill)
        }
        styleHomeBlurStyleButtons(currentHomeBlurFluidEnabled)

        homeBlurFluidSpeedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentHomeBlurFluidEnabled) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, dp(4))
        }

        val homeBlurFluidSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.home_blur_fluid_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(6))
        }

        val homeBlurFluidSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val fluidSpeedOptions = listOf(
            Pair(0, getString(R.string.home_blur_fluid_speed_slow)),
            Pair(1, getString(R.string.home_blur_fluid_speed_medium)),
            Pair(2, getString(R.string.home_blur_fluid_speed_dynamic))
        )
        val fluidSpeedButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleHomeBlurFluidSpeedButtons(selectedSpeed: Int) {
            for ((spd, tv) in fluidSpeedButtons) {
                val isSelected = (spd == selectedSpeed)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        fluidSpeedOptions.forEachIndexed { idx, (spd, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < fluidSpeedOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentHomeBlurFluidSpeed != spd) {
                        currentHomeBlurFluidSpeed = spd
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, spd)
                            .apply()
                        styleHomeBlurFluidSpeedButtons(spd)
                        notifySettingsChanged()
                    }
                }
            }
            fluidSpeedButtons.add(Pair(spd, pill))
            homeBlurFluidSpeedRow.addView(pill)
        }
        styleHomeBlurFluidSpeedButtons(currentHomeBlurFluidSpeed)

        val homeBlurFluidFrostedRow = createSwitchRow(
            title = getString(R.string.chk_home_blur_fluid_frosted_title),
            desc = getString(R.string.chk_home_blur_fluid_frosted_desc),
            initialChecked = currentHomeBlurFluidFrosted
        ) { newState ->
            currentHomeBlurFluidFrosted = newState
            if (!isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        homeBlurFluidSpeedContainer?.addView(homeBlurFluidSpeedTitleTv)
        homeBlurFluidSpeedContainer?.addView(homeBlurFluidSpeedRow)

        val homeBlurBrightSlider = createSliderCard(
            title = getString(R.string.slider_home_brightness_title),
            subtitle = getString(R.string.slider_home_brightness_sub),
            min = 40,
            max = 100,
            initialValue = currentHomeBlurBrightness,
            useCardBackground = false,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentHomeBlurBrightness = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("home_blur_brightness_percent", value).apply()
                notifySettingsChanged()
            }
        }
        homeBlurBrightnessSliderRef = homeBlurBrightSlider

        val homeBlurSectionTitle = TextView(this).apply {
            text = getString(R.string.home_blur_photo_section_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(8), 0, 0)
        }

        val homeBlurPhotoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }

        homeBlurPreviewImageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(76)).apply {
                marginEnd = dp(14)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(palette.previewPlaceholder)
                cornerRadius = dp(10).toFloat()
            }
            clipToOutline = true
        }

        homeBlurStatusText = TextView(this).apply {
            setTextColor(palette.bodyText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        homeBlurPhotoRow.addView(homeBlurPreviewImageView)
        homeBlurPhotoRow.addView(homeBlurStatusText)

        val homeBlurButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnPickHomeBlurImage = createSecondaryButton(getString(R.string.btn_pick_standby_photo)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { pickImage(pickHomeBlurImageRequest) }
        }

        val btnPickHomeBlurVideo = createSecondaryButton(getString(R.string.btn_pick_standby_video)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { pickVideo(pickHomeBlurVideoRequest) }
        }

        homeBlurButtonsRow.addView(btnPickHomeBlurImage)
        homeBlurButtonsRow.addView(btnPickHomeBlurVideo)

        homeBlurPhotoContainer?.addView(homeBlurStyleTitleTv)
        homeBlurPhotoContainer?.addView(homeBlurStyleRow)
        homeBlurPhotoContainer?.addView(homeBlurFluidSpeedContainer)
        homeBlurPhotoContainer?.addView(createSpacer(6))
        homeBlurPhotoContainer?.addView(homeBlurFluidFrostedRow.container)
        homeBlurPhotoContainer?.addView(createSpacer(6))
        homeBlurPhotoContainer?.addView(homeBlurBrightSlider.container)
        homeBlurPhotoContainer?.addView(homeBlurSectionTitle)
        homeBlurPhotoContainer?.addView(homeBlurPhotoRow)
        homeBlurPhotoContainer?.addView(homeBlurButtonsRow)

        homePhotoContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), palette.subCardStroke)
            }
            visibility = if (currentLockscreenOnly) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val homeSectionTitle = TextView(this).apply {
            text = getString(R.string.home_photo_section_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val homePhotoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }

        homePreviewImageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(76)).apply {
                marginEnd = dp(14)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(palette.previewPlaceholder)
                cornerRadius = dp(10).toFloat()
            }
            clipToOutline = true
        }

        homeStatusText = TextView(this).apply {
            setTextColor(palette.bodyText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        homePhotoRow.addView(homePreviewImageView)
        homePhotoRow.addView(homeStatusText)

        val homeButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnPickHomeImage = createSecondaryButton(getString(R.string.btn_pick_standby_photo)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { pickImage(pickHomeImageRequest) }
        }

        val btnPickHomeVideo = createSecondaryButton(getString(R.string.btn_pick_standby_video)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { pickVideo(pickHomeVideoRequest) }
        }

        homeButtonsRow.addView(btnPickHomeImage)
        homeButtonsRow.addView(btnPickHomeVideo)

        homePhotoContainer?.addView(homeSectionTitle)
        homePhotoContainer?.addView(homePhotoRow)
        homePhotoContainer?.addView(homeButtonsRow)

        wallpapersCard.addView(photoDesc)
        wallpapersCard.addView(photoRow)
        wallpapersCard.addView(standbyButtonsRow)
        wallpapersCard.addView(createSpacer(10))
        wallpapersCard.addView(createThinDivider())
        wallpapersCard.addView(keepLastCoverRow.container)
        wallpapersCard.addView(pauseDelayContainer)
        wallpapersCard.addView(createThinDivider())
        wallpapersCard.addView(pauseCoverOnMusicPauseRow.container)
        wallpapersCard.addView(createThinDivider())
        wallpapersCard.addView(homeUseBlurRow.container)
        wallpapersCard.addView(homeBlurPhotoContainer)
        wallpapersCard.addView(createThinDivider())
        wallpapersCard.addView(lockscreenOnlyRow.container)
        wallpapersCard.addView(homePhotoContainer)

        // Card: Reprodução & Rede
        val playbackCard = createCardLayout()
        playbackCard.addView(createSectionLabel(getString(R.string.section_playback_title)))

        val wifiOnlyDivider = createThinDivider()
        val wifiOnlyRow = createSwitchRow(
            title = getString(R.string.chk_wifi_only_title),
            desc = getString(R.string.chk_wifi_only_desc),
            initialChecked = savedWifiOnlyAnimated
        ) { newState ->
            prefs.edit().putBoolean("wifi_only_animated", newState).apply()
            notifySettingsChanged()
        }

        val searchModeTitleTv = TextView(this).apply {
            text = getString(R.string.search_mode_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(8))
        }

        val searchModePillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val searchModeDescTv = TextView(this).apply {
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8), 0, dp(6))
        }

        val searchModeOptions = listOf(
            Pair(0, getString(R.string.search_mode_online)),
            Pair(1, getString(R.string.search_mode_auto)),
            Pair(2, getString(R.string.search_mode_offline))
        )
        val searchModeButtons = mutableListOf<Pair<Int, TextView>>()

        fun applySearchModeUI(selectedMode: Int) {
            for ((mode, tv) in searchModeButtons) {
                val isSelected = (mode == selectedMode)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
            searchModeDescTv.text = when (selectedMode) {
                1 -> getString(R.string.search_mode_desc_auto)
                2 -> getString(R.string.search_mode_desc_offline)
                else -> getString(R.string.search_mode_desc_online)
            }
            val wifiVis = if (selectedMode == 2) View.GONE else View.VISIBLE
            wifiOnlyDivider.visibility = wifiVis
            wifiOnlyRow.container.visibility = wifiVis
        }

        searchModeOptions.forEachIndexed { idx, (mode, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < searchModeOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (currentSearchMode != mode) {
                        currentSearchMode = mode
                        prefs.edit()
                            .putInt("search_mode", mode)
                            .putBoolean("offline_only_mode", mode == 2)
                            .apply()
                        applySearchModeUI(mode)
                        notifySettingsChanged()
                    }
                }
            }
            searchModeButtons.add(Pair(mode, pill))
            searchModePillsRow.addView(pill)
        }
        applySearchModeUI(currentSearchMode)

        val batterySaverRow = createSwitchRow(
            title = getString(R.string.chk_battery_saver_title),
            desc = getString(R.string.chk_battery_saver_desc),
            initialChecked = savedPauseOnBatterySaver
        ) { newState ->
            prefs.edit().putBoolean("pause_on_battery_saver", newState).apply()
            notifySettingsChanged()
        }

        btnExcludedApps = createSecondaryButton("").apply {
            setOnClickListener { showExcludedAppsDialog() }
        }
        updateExcludedButtonCount()

        playbackCard.addView(searchModeTitleTv)
        playbackCard.addView(searchModePillsRow)
        playbackCard.addView(searchModeDescTv)
        playbackCard.addView(wifiOnlyDivider)
        playbackCard.addView(wifiOnlyRow.container)
        playbackCard.addView(createThinDivider())
        playbackCard.addView(batterySaverRow.container)
        playbackCard.addView(createSpacer(10))
        playbackCard.addView(btnExcludedApps)

        tabBehaviorContainer.addView(wallpapersCard)
        tabBehaviorContainer.addView(createSpacer(10))
        tabBehaviorContainer.addView(playbackCard)

        // =========================================================================
        // ABA 3: SISTEMA (PERMISSÃO + PIXEL + NOTIFICAÇÕES + CACHE + BACKUP + DIAGNÓSTICO)
        // =========================================================================
        val systemCard = createCardLayout()
        systemCard.addView(createSectionLabel(getString(R.string.card_perm_title)))

        val permDesc = createCardDescription(getString(R.string.card_perm_desc))

        permStatusBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, dp(10))
        }

        val btnPermission = createSecondaryButton(getString(R.string.btn_grant_perm)).apply {
            setOnClickListener {
                try {
                    suppressNextAutoUpdateCheck = true
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this@MainActivity, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
            }
        }

        restrictedHelpSpacer = createSpacer(8)
        btnRestrictedHelp = Button(this).apply {
            text = getString(R.string.btn_restricted_help)
            isAllCaps = false
            setTextColor(palette.warnText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = GradientDrawable().apply {
                setColor(palette.warnBg)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), palette.warnStroke)
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { showRestrictedSettingsHelpDialog() }
        }

        val updateNotifyRow = createSwitchRow(
            title = getString(R.string.chk_update_notif_title),
            desc = getString(R.string.chk_update_notif_desc),
            initialChecked = savedUpdateNotif
        ) { newState ->
            if (newState) {
                if (hasPostNotificationsPermission()) {
                    prefs.edit().putBoolean("update_notifications_enabled", true).apply()
                    notifySettingsChanged()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    suppressNextAutoUpdateCheck = true
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        requestPostNotificationsCode
                    )
                }
            } else {
                prefs.edit().putBoolean("update_notifications_enabled", false).apply()
                notifySettingsChanged()
            }
        }
        updateNotifySwitch = updateNotifyRow.switchView

        btnClearCache = createSecondaryButton(getString(R.string.btn_clear_cache, "0.0 MB")).apply {
            setOnClickListener {
                thread {
                    try {
                        File(cacheDir, "artwork_cache").deleteRecursively()
                    } catch (_: Throwable) {}
                    runOnUiThread {
                        sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_CLEAR_CACHE").apply {
                            setPackage(packageName)
                        })
                        updateCacheSizeUI()
                        loadLatestCachedCoverForPreview()
                        Toast.makeText(this@MainActivity, getString(R.string.toast_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        systemCard.addView(permDesc)
        systemCard.addView(permStatusBadge)
        systemCard.addView(btnPermission)
        systemCard.addView(restrictedHelpSpacer)
        systemCard.addView(btnRestrictedHelp)
        systemCard.addView(createSpacer(10))
        systemCard.addView(createThinDivider())
        systemCard.addView(updateNotifyRow.container)

        if (isGooglePixel7OrNewer()) {
            val pixelColorsRow = createSwitchRow(
                title = getString(R.string.chk_pixel_colors_title),
                desc = getString(R.string.chk_pixel_colors_desc),
                initialChecked = savedPixelColors
            ) { newState ->
                prefs.edit().putBoolean("pixel_dynamic_colors", newState).apply()
                notifySettingsChanged()
            }
            systemCard.addView(createThinDivider())
            systemCard.addView(pixelColorsRow.container)
        }

        val cacheLimitTitleTv = TextView(this).apply {
            text = getString(R.string.cache_limit_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(2), dp(10), dp(2), dp(2))
        }

        val cacheLimitDescTv = TextView(this).apply {
            text = getString(R.string.cache_limit_desc)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), 0, dp(2), dp(8))
        }

        val cacheLimitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val cacheLimitOptions = listOf(
            Pair(200, getString(R.string.cache_limit_200mb)),
            Pair(1024, getString(R.string.cache_limit_1gb)),
            Pair(5120, getString(R.string.cache_limit_5gb))
        )
        val cacheLimitButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleCacheLimitButtons(selectedMb: Int) {
            for ((mb, tv) in cacheLimitButtons) {
                val isSelected = (mb == selectedMb)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        cacheLimitOptions.forEachIndexed { idx, (mbValue, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < cacheLimitOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (currentCacheLimitMb != mbValue) {
                        currentCacheLimitMb = mbValue
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB, mbValue)
                            .apply()
                        styleCacheLimitButtons(mbValue)
                        notifySettingsChanged()
                        btnClearCache?.postDelayed({
                            if (!isFinishing && !isDestroyed) {
                                updateCacheSizeUI()
                            }
                        }, 900L)
                    }
                }
            }
            cacheLimitButtons.add(Pair(mbValue, pill))
            cacheLimitRow.addView(pill)
        }
        styleCacheLimitButtons(currentCacheLimitMb)

        val fpsCapTitleTv = TextView(this).apply {
            text = getString(R.string.fps_cap_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(2), dp(10), dp(2), dp(2))
        }

        val fpsCapDescTv = TextView(this).apply {
            text = getString(R.string.fps_cap_desc)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), 0, dp(2), dp(8))
        }

        val fpsCapRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val fpsCapOptions = listOf(
            Pair(0, getString(R.string.fps_cap_20)),
            Pair(1, getString(R.string.fps_cap_30)),
            Pair(2, getString(R.string.fps_cap_60))
        )
        val fpsCapButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleFpsCapButtons(selectedCap: Int) {
            for ((capId, tv) in fpsCapButtons) {
                val isSelected = (capId == selectedCap)
                tv.setTextColor(if (isSelected) palette.accentOnPrimary else palette.bodyText)
                tv.typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else palette.pillUnselectedBg)
                    cornerRadius = dp(99).toFloat()
                    if (!isSelected) setStroke(dp(1), palette.pillUnselectedStroke)
                }
            }
        }

        fpsCapOptions.forEachIndexed { idx, (capId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < fpsCapOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (currentAnimationFpsCap != capId) {
                        currentAnimationFpsCap = capId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, capId)
                            .apply()
                        styleFpsCapButtons(capId)
                        notifySettingsChanged()
                    }
                }
            }
            fpsCapButtons.add(Pair(capId, pill))
            fpsCapRow.addView(pill)
        }
        styleFpsCapButtons(currentAnimationFpsCap)

        systemCard.addView(createThinDivider())
        systemCard.addView(fpsCapTitleTv)
        systemCard.addView(fpsCapDescTv)
        systemCard.addView(fpsCapRow)
        systemCard.addView(createSpacer(8))
        systemCard.addView(createThinDivider())
        systemCard.addView(cacheLimitTitleTv)
        systemCard.addView(cacheLimitDescTv)
        systemCard.addView(cacheLimitRow)
        systemCard.addView(createSpacer(10))
        systemCard.addView(btnClearCache)

        // Card: Backup (.json)
        val backupCard = createCardLayout()
        backupCard.addView(createSectionLabel(getString(R.string.section_backup_title)))

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }

        val btnExport = createSecondaryButton(getString(R.string.btn_export_settings)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                try {
                    suppressNextAutoUpdateCheck = true
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/json"
                        putExtra(Intent.EXTRA_TITLE, "MusicWallpaper_Backup.json")
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, exportSettingsRequest)
                } catch (_: Exception) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this@MainActivity, getString(R.string.toast_export_error), Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnImport = createSecondaryButton(getString(R.string.btn_import_settings)).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                try {
                    suppressNextAutoUpdateCheck = true
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, importSettingsRequest)
                } catch (_: Exception) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this@MainActivity, getString(R.string.toast_import_error), Toast.LENGTH_SHORT).show()
                }
            }
        }

        backupRow.addView(btnExport)
        backupRow.addView(btnImport)
        backupCard.addView(backupRow)

        // Caixa: Diagnóstico de Mídia
        val diagBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
        }

        val diagHeaderTv = TextView(this).apply {
            text = getString(R.string.diag_header_collapsed)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val diagContentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }

        val diagHintTv = TextView(this).apply {
            text = getString(R.string.diag_copy_hint)
            setTextColor(palette.mutedText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, 0, dp(6))
        }

        diagBodyTv = TextView(this).apply {
            setTextColor(palette.diagText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(2).toFloat(), 1.05f)
            setOnClickListener {
                val textToCopy = text?.toString() ?: ""
                if (textToCopy.isNotEmpty()) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("MusicWallpaper Metadata", textToCopy))
                    Toast.makeText(this@MainActivity, getString(R.string.toast_diag_copied), Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnReloadCurrentTrack = createSecondaryButton(getString(R.string.btn_reload_current_track)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
            setOnClickListener {
                sendBroadcast(Intent(BlurVideoWallpaperService.ACTION_RELOAD_CURRENT_TRACK).apply {
                    setPackage(packageName)
                })
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.toast_reload_current_track_started),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        diagContentContainer.addView(diagHintTv)
        diagContentContainer.addView(diagBodyTv)
        diagContentContainer.addView(btnReloadCurrentTrack)

        diagHeaderTv.setOnClickListener {
            isDiagExpanded = !isDiagExpanded
            diagContentContainer.visibility = if (isDiagExpanded) View.VISIBLE else View.GONE
            diagHeaderTv.text = if (isDiagExpanded) {
                getString(R.string.diag_header_expanded)
            } else {
                getString(R.string.diag_header_collapsed)
            }
        }

        diagBox.addView(diagHeaderTv)
        diagBox.addView(diagContentContainer)

        tabSystemContainer.addView(systemCard)
        tabSystemContainer.addView(createSpacer(10))
        tabSystemContainer.addView(backupCard)
        tabSystemContainer.addView(createSpacer(10))
        tabSystemContainer.addView(diagBox)

        // =========================================================================
        // MONTAGEM FINAL DA HIERARQUIA
        // =========================================================================
        scrollInnerLayout.addView(tabAppearanceContainer)
        scrollInnerLayout.addView(tabBehaviorContainer)
        scrollInnerLayout.addView(tabSystemContainer)
        contentScrollView.addView(scrollInnerLayout)

        mainRoot.addView(fixedTopContainer)
        mainRoot.addView(contentScrollView)
        setContentView(mainRoot)

        applyActiveTab(activeTabIndex)
        refreshLivePreview()
        updatePhotoStatusUI()
        updatePermissionStatusUI()
        updateServiceStatusUI()
        syncUpdateNotificationToggle()
        updateDiagnosticUI()
        updateCacheSizeUI()
        loadLatestCachedCoverForPreview()
    }

    private fun openLiveWallpaperPicker() {
        try {
            suppressNextAutoUpdateCheck = true
            val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                putExtra(
                    WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    ComponentName(this@MainActivity, BlurVideoWallpaperService::class.java)
                )
            }
            startActivity(intent)
        } catch (_: Exception) {
            suppressNextAutoUpdateCheck = false
            Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickImage(requestCode: Int) {
        try {
            suppressNextAutoUpdateCheck = true
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(intent, getString(R.string.chooser_title)), requestCode)
        } catch (_: Exception) {
            suppressNextAutoUpdateCheck = false
            Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickVideo(requestCode: Int) {
        try {
            suppressNextAutoUpdateCheck = true
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "video/*"
            }
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(intent, getString(R.string.chooser_video_title)), requestCode)
        } catch (_: Exception) {
            suppressNextAutoUpdateCheck = false
            Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }

    private fun isLiveWallpaperActive(): Boolean {
        return try {
            val info = WallpaperManager.getInstance(this).wallpaperInfo ?: return false
            info.packageName == packageName &&
                    info.serviceName.endsWith("BlurVideoWallpaperService")
        } catch (_: Throwable) {
            false
        }
    }

    private fun updateServiceStatusUI() {
        val permGranted = isNotificationListenerEnabled()
        val wallpaperActive = isLiveWallpaperActive()

        val (dotColor, labelText) = when {
            !permGranted -> Pair(palette.badgeMissing, getString(R.string.service_status_perm_needed))
            wallpaperActive -> Pair(palette.badgeOk, getString(R.string.service_status_active))
            else -> Pair(palette.badgeWarn, getString(R.string.service_status_inactive))
        }

        (serviceStatusDot?.background as? GradientDrawable)?.setColor(dotColor)
        serviceStatusText?.text = labelText
    }

    private fun showSettingsMenuDialog(currentThemeMode: Int, currentAppVersion: String) {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(10))
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.menu_settings_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(14))
        }

        val themeLabel = TextView(this).apply {
            text = getString(R.string.theme_selector_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }

        val themeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = GradientDrawable().apply {
                setColor(palette.subCardBg)
                cornerRadius = dp(99).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
        }

        val dialogRef = arrayOfNulls<AlertDialog>(1)

        val themeOptions = listOf(
            Pair(0, getString(R.string.theme_system)),
            Pair(1, getString(R.string.theme_light)),
            Pair(2, getString(R.string.theme_dark))
        )

        themeOptions.forEachIndexed { idx, (mode, label) ->
            val isSelected = (mode == currentThemeMode)
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(if (isSelected) palette.accentOnPrimary else palette.secondaryText)
                typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else Color.TRANSPARENT)
                    cornerRadius = dp(99).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < themeOptions.lastIndex) marginEnd = dp(4)
                }
                setOnClickListener {
                    if (mode != currentThemeMode) {
                        prefs.edit().putInt("app_theme_mode", mode).apply()
                        suppressNextAutoUpdateCheck = true
                        dialogRef[0]?.dismiss()
                        recreate()
                    }
                }
            }
            themeBar.addView(pill)
        }

        val btnCheckUpdate = createSecondaryButton(getString(R.string.btn_check_updates, currentAppVersion)).apply {
            setOnClickListener {
                dialogRef[0]?.dismiss()
                checkForGitHubUpdates(isManualCheck = true)
            }
        }

        val btnFaq = createSecondaryButton(getString(R.string.btn_faq)).apply {
            setOnClickListener {
                dialogRef[0]?.dismiss()
                showFaqDialog()
            }
        }

        val btnDonate = createSecondaryButton(getString(R.string.btn_donate)).apply {
            setOnClickListener {
                dialogRef[0]?.dismiss()
                showDonateDialog()
            }
        }

        container.addView(titleTv)
        container.addView(themeLabel)
        container.addView(themeBar)
        container.addView(createSpacer(14))
        container.addView(btnCheckUpdate)
        container.addView(createSpacer(8))
        container.addView(btnFaq)
        container.addView(createSpacer(8))
        container.addView(btnDonate)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setPositiveButton(getString(R.string.btn_done)) { d, _ -> d.dismiss() }
            .create()
        dialogRef[0] = dialog
        dialog.show()
        styleThemeDialog(dialog)
    }

    private data class DecodedPreviewCover(
        val sharp: Bitmap,
        val softBlur: Bitmap,
        val heavyBlur: Bitmap,
        val trueTopEdge: Int,
        val trueBottomEdge: Int,
        val farTopEdge: Int,
        val farBottomEdge: Int,
        val dominant: Int,
        val topMatteTint: Int,
        val bottomMatteTint: Int
    )

    private fun decodeCachedCoverForPreview(file: File?): DecodedPreviewCover? {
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
                topMatteTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(softBlur, 0.09f, 0.17f)),
                bottomMatteTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(softBlur, 0.91f, 0.83f))
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadLatestCachedCoverForPreview() {
        thread {
            var coverA: DecodedPreviewCover? = null
            var coverB: DecodedPreviewCover? = null
            var homePhotoBmp: Bitmap? = null

            try {
                val coversDir = File(cacheDir, "artwork_cache/covers")
                val sortedFiles = coversDir.listFiles()
                    ?.filter { it.isFile && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true)) }
                    ?.sortedByDescending { it.lastModified() }
                    ?: emptyList()

                coverA = decodeCachedCoverForPreview(sortedFiles.getOrNull(0))
                coverB = decodeCachedCoverForPreview(sortedFiles.getOrNull(1))
            } catch (_: Throwable) {}

            try {
                val prefsPreview = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                val isHomeVideo = prefsPreview.getBoolean(BlurVideoWallpaperService.KEY_HOME_WALLPAPER_IS_VIDEO, false)
                val isStandbyVideo = prefsPreview.getBoolean(BlurVideoWallpaperService.KEY_DEFAULT_WALLPAPER_IS_VIDEO, false)
                val homeVideoThumbFile = File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_THUMB_NAME)
                val videoThumbFile = File(filesDir, BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_THUMB_NAME)
                val homeFile = (if (isHomeVideo) homeVideoThumbFile.takeIf { it.exists() } else null)
                    ?: File(filesDir, "home_wallpaper.png").takeIf { it.exists() }
                    ?: (if (isStandbyVideo) videoThumbFile.takeIf { it.exists() } else null)
                    ?: File(filesDir, "default_wallpaper.png").takeIf { it.exists() }
                    ?: File(filesDir, "default_wallpaper.jpg").takeIf { it.exists() }
                    ?: videoThumbFile.takeIf { it.exists() }

                if (homeFile != null) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(homeFile.absolutePath, bounds)
                    var sample = 1
                    val maxDim = max(bounds.outWidth, bounds.outHeight)
                    while (maxDim / sample > 360) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    homePhotoBmp = BitmapFactory.decodeFile(homeFile.absolutePath, opts)
                }
            } catch (_: Throwable) {}

            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    livePreviewStage?.setArtwork(
                        sharp = coverA?.sharp,
                        softBlurred = coverA?.softBlur,
                        heavyBlurred = coverA?.heavyBlur,
                        trueTopAvg = coverA?.trueTopEdge,
                        trueBottomAvg = coverA?.trueBottomEdge,
                        farTopAvg = coverA?.farTopEdge,
                        farBottomAvg = coverA?.farBottomEdge,
                        dominantColor = coverA?.dominant,
                        topMatteTint = coverA?.topMatteTint,
                        bottomMatteTint = coverA?.bottomMatteTint,
                        homePhoto = homePhotoBmp,
                        altSharp = coverB?.sharp,
                        altSoftBlurred = coverB?.softBlur,
                        altHeavyBlurred = coverB?.heavyBlur,
                        altTrueTopAvg = coverB?.trueTopEdge,
                        altTrueBottomAvg = coverB?.trueBottomEdge,
                        altFarTopAvg = coverB?.farTopEdge,
                        altFarBottomAvg = coverB?.farBottomEdge,
                        altDominantColor = coverB?.dominant,
                        altTopMatteTint = coverB?.topMatteTint,
                        altBottomMatteTint = coverB?.bottomMatteTint
                    )
                }
            }
        }
    }

    private fun sampleTrueHorizontalEdgeAvg(src: Bitmap, edgeV: Float): Int {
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

    private fun sampleFarHorizontalEdgeAvg(src: Bitmap, edgeY: Float): Int {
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

    private fun sampleDominantAlbumColor(src: Bitmap): Int {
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

    private fun sampleHorizontalEdgeTone(src: Bitmap, yNear: Float, yInner: Float): Int {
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

    private fun toAppleMusicMatteTone(color: Int): Int {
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

    private fun createSoftPreviewBlur(src: Bitmap): Bitmap {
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

    private fun createFastPreviewBlur(src: Bitmap): Bitmap {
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

    private fun createGearDrawable(sizePx: Int, color: Int): Drawable {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawMaterialSettingsIcon(canvas, 0f, 0f, sizePx.toFloat(), color)
        return BitmapDrawable(resources, bmp)
    }

    private fun drawMaterialSettingsIcon(canvas: Canvas, left: Float, top: Float, size: Float, color: Int) {
        if (size <= 0f) return
        val path = PathParser.createPathFromPathData(materialSettingsOuterPathData) ?: return
        val scale = size / 24f

        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.75f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawPath(path, paint)
        canvas.drawCircle(12f, 12f, 3.15f, paint)
        canvas.restore()
    }

    private inner class GearIconView(context: Context, private val iconColor: Int) : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val availW = (width - paddingLeft - paddingRight).toFloat()
            val availH = (height - paddingTop - paddingBottom).toFloat()
            val size = min(availW, availH)
            if (size <= 0f) return
            val offsetX = paddingLeft + (availW - size) * 0.5f
            val offsetY = paddingTop + (availH - size) * 0.5f
            drawMaterialSettingsIcon(canvas, offsetX, offsetY, size, iconColor)
        }
    }

    private class M3SwitchView(
        context: Context,
        private val trackOnColor: Int,
        private val thumbOnColor: Int,
        private val trackOffColor: Int,
        private val strokeOffColor: Int,
        private val thumbOffColor: Int
    ) : View(context) {

        private var checked = false
        private var animProgress = 0f
        private var animator: ValueAnimator? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trackRect = RectF()

        fun isChecked(): Boolean = checked

        fun setChecked(isChecked: Boolean, animate: Boolean = false) {
            if (checked == isChecked && !animate) {
                animProgress = if (isChecked) 1f else 0f
                invalidate()
                return
            }
            checked = isChecked
            animator?.cancel()
            val target = if (isChecked) 1f else 0f
            if (animate) {
                animator = ValueAnimator.ofFloat(animProgress, target).apply {
                    duration = 180L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        animProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                animProgress = target
                invalidate()
            }
        }

        private fun lerpColor(a: Int, b: Int, t: Float): Int {
            val inv = 1f - t
            return Color.rgb(
                (Color.red(a) * inv + Color.red(b) * t).toInt().coerceIn(0, 255),
                (Color.green(a) * inv + Color.green(b) * t).toInt().coerceIn(0, 255),
                (Color.blue(a) * inv + Color.blue(b) * t).toInt().coerceIn(0, 255)
            )
        }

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

            trackPaint.color = lerpColor(trackOffColor, trackOnColor, animProgress)
            canvas.drawRoundRect(trackRect, cornerR, cornerR, trackPaint)

            if (animProgress < 0.99f) {
                strokePaint.color = strokeOffColor
                strokePaint.alpha = ((1f - animProgress) * 255f).toInt().coerceIn(0, 255)
                strokePaint.strokeWidth = strokeW
                canvas.drawRoundRect(trackRect, cornerR, cornerR, strokePaint)
            }

            val thumbOffR = h * 0.27f
            val thumbOnR = h * 0.37f
            val thumbR = thumbOffR + (thumbOnR - thumbOffR) * animProgress
            val leftCx = h * 0.5f
            val rightCx = w - h * 0.5f
            val cx = leftCx + (rightCx - leftCx) * animProgress
            val cy = h * 0.5f

            thumbPaint.color = lerpColor(thumbOffColor, thumbOnColor, animProgress)
            canvas.drawCircle(cx, cy, thumbR, thumbPaint)
        }
    }

    private class LivePreviewStageView(
        context: Context,
        frameBorderColor: Int,
        private val fallbackAccentColor: Int
    ) : View(context) {

        private var lockTopOffsetFrac = 0.20f
        private var homeTopOffsetFrac = 0.20f
        private var lockBlurFrac = 1.00f
        private var homeBlurFrac = 1.00f
        private var blurColorTintFrac = 0.00f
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
        private var homeUseAlbumBlur = false
        private var homeBlurFluidEnabled = false
        private var homeBlurFluidFrosted = false
        private var lockStaticFluidBg = false
        private var lockStaticFluidFrosted = false
        private var showTrackMetadata = false
        private var metadataVerticalFrac = 0.78f
        private var metadataAlignment = 1
        private var metadataTextSize = 1
        private var metadataFontStyle = 0
        private var metadataAnimation = 0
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
        private var topMatteTintColor: Int? = null
        private var bottomMatteTintColor: Int? = null
        private var customHomeBitmap: Bitmap? = null

        private var altSharpCoverBitmap: Bitmap? = null
        private var altSoftBlurredCoverBitmap: Bitmap? = null
        private var altBlurredCoverBitmap: Bitmap? = null
        private var altTrueTopEdgeAvgColor: Int? = null
        private var altTrueBottomEdgeAvgColor: Int? = null
        private var altFarTopEdgeAvgColor: Int? = null
        private var altFarBottomEdgeAvgColor: Int? = null
        private var altDominantAlbumColor: Int? = null
        private var altTopMatteTintColor: Int? = null
        private var altBottomMatteTintColor: Int? = null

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
        private val metaTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val metaArtistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(217, 255, 255, 255)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val metaAlbumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

        override fun onDetachedFromWindow() {
            demoAnimator?.cancel()
            demoAnimator = null
            isDemoTransitionRunning = false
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
            topMatteTint: Int?,
            bottomMatteTint: Int?,
            homePhoto: Bitmap?,
            altSharp: Bitmap? = null,
            altSoftBlurred: Bitmap? = null,
            altHeavyBlurred: Bitmap? = null,
            altTrueTopAvg: Int? = null,
            altTrueBottomAvg: Int? = null,
            altFarTopAvg: Int? = null,
            altFarBottomAvg: Int? = null,
            altDominantColor: Int? = null,
            altTopMatteTint: Int? = null,
            altBottomMatteTint: Int? = null
        ) {
            sharpCoverBitmap = sharp
            softBlurredCoverBitmap = softBlurred
            blurredCoverBitmap = heavyBlurred
            trueTopEdgeAvgColor = trueTopAvg
            trueBottomEdgeAvgColor = trueBottomAvg
            farTopEdgeAvgColor = farTopAvg
            farBottomEdgeAvgColor = farBottomAvg
            dominantAlbumColor = dominantColor
            topMatteTintColor = topMatteTint
            bottomMatteTintColor = bottomMatteTint
            customHomeBitmap = homePhoto
            altSharpCoverBitmap = altSharp
            altSoftBlurredCoverBitmap = altSoftBlurred
            altBlurredCoverBitmap = altHeavyBlurred
            altTrueTopEdgeAvgColor = altTrueTopAvg
            altTrueBottomEdgeAvgColor = altTrueBottomAvg
            altFarTopEdgeAvgColor = altFarTopAvg
            altFarBottomEdgeAvgColor = altFarBottomAvg
            altDominantAlbumColor = altDominantColor
            altTopMatteTintColor = altTopMatteTint
            altBottomMatteTintColor = altBottomMatteTint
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
            blurColorTintPercent: Int,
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
            homeBlurFluidEnabled: Boolean,
            homeBlurFluidFrosted: Boolean,
            lockStaticFluidBg: Boolean,
            lockStaticFluidFrosted: Boolean,
            showTrackMetadata: Boolean,
            metadataVerticalPercent: Int,
            metadataAlignment: Int,
            metadataTextSize: Int,
            metadataFontStyle: Int,
            metadataAnimation: Int,
            homeBlurBrightnessPercent: Int,
            lockscreenOnlyMode: Boolean
        ) {
            lockTopOffsetFrac = lockTopOffsetPercent.coerceIn(0, 60) / 100f
            homeTopOffsetFrac = homeTopOffsetPercent.coerceIn(0, 60) / 100f
            lockBlurFrac = lockBlurPercent.coerceIn(20, 100) / 100f
            homeBlurFrac = homeBlurPercent.coerceIn(20, 100) / 100f
            blurColorTintFrac = blurColorTintPercent.coerceIn(0, 100) / 100f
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
            this.homeBlurFluidEnabled = homeBlurFluidEnabled
            this.homeBlurFluidFrosted = homeBlurFluidFrosted
            this.lockStaticFluidBg = lockStaticFluidBg
            this.lockStaticFluidFrosted = lockStaticFluidFrosted
            this.showTrackMetadata = showTrackMetadata
            this.metadataVerticalFrac = metadataVerticalPercent.coerceIn(0, 100) / 100f
            this.metadataAlignment = metadataAlignment.coerceIn(0, 2)
            this.metadataTextSize = metadataTextSize.coerceIn(0, 2)
            this.metadataFontStyle = metadataFontStyle.coerceIn(0, 6)
            this.metadataAnimation = metadataAnimation.coerceIn(0, 2)
            homeBlurBrightnessFrac = homeBlurBrightnessPercent.coerceIn(40, 100) / 100f
            this.lockscreenOnlyMode = lockscreenOnlyMode
            if (isDemoTransitionRunning) {
                demoAnimator?.cancel()
                isDemoTransitionRunning = false
                demoProgress = 1f
            }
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

        private fun drawBlurColorTintOverlay(canvas: Canvas, target: RectF, tintColor: Int) {
            if (blurColorTintFrac <= 0.001f) return
            val tintAlpha = (blurColorTintFrac * 0.80f * 255f).toInt().coerceIn(0, 255)
            fillPaint.shader = null
            fillPaint.color = Color.argb(
                tintAlpha,
                Color.red(tintColor),
                Color.green(tintColor),
                Color.blue(tintColor)
            )
            canvas.drawRect(target, fillPaint)
        }

        private fun drawBlurGradientTintOverlay(canvas: Canvas, target: RectF, topColor: Int, bottomColor: Int) {
            if (blurColorTintFrac <= 0.001f) return
            val tintAlpha = (blurColorTintFrac * 0.80f * 255f).toInt().coerceIn(0, 255)
            val topArgb = Color.argb(tintAlpha, Color.red(topColor), Color.green(topColor), Color.blue(topColor))
            val botArgb = Color.argb(tintAlpha, Color.red(bottomColor), Color.green(bottomColor), Color.blue(bottomColor))
            fillPaint.shader = LinearGradient(
                target.left, target.top + target.height() * 0.15f,
                target.left, target.top + target.height() * 0.85f,
                topArgb, botArgb, Shader.TileMode.CLAMP
            )
            canvas.drawRect(target, fillPaint)
            fillPaint.shader = null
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
            if (stageBlur != null && !stageBlur.isRecycled) {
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
            if (isDemoTransitionRunning &&
                demoProgress < 0.999f &&
                prevBmp != null && !prevBmp.isRecycled &&
                nextBmp != null && !nextBmp.isRecycled
            ) {
                drawTransitionDemo(canvas, phoneRect, prevBmp, nextBmp, demoTransitionStyle, demoProgress)
                if (!isHomePreview && showTrackMetadata && metadataAnimation != 0) {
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
            val activeTopMatteTint = (if (useAlt) altTopMatteTintColor else topMatteTintColor)
                ?: if (useAlt) Color.rgb(122, 62, 82) else Color.rgb(66, 86, 118)
            val activeBotMatteTint = (if (useAlt) altBottomMatteTintColor else bottomMatteTintColor)
                ?: if (useAlt) Color.rgb(42, 84, 92) else Color.rgb(54, 62, 86)

            // Caso 1: Prévia da Tela Inicial com Difusão (Clássico ou Fluido) ativa
            if (isHomePreview && homeUseAlbumBlur) {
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
                if (homeBlurFluidEnabled) {
                    // Manchas orgânicas sobrepostas com saturação elevada para representar o modo Fluido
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

                    drawFluidBlob(0.22f, 0.24f, 0.62f, blob1Rgb, 210)
                    drawFluidBlob(0.84f, 0.52f, 0.58f, blob2Rgb, 200)
                    drawFluidBlob(0.30f, 0.82f, 0.56f, blob3Rgb, 195)
                    drawFluidBlob(0.76f, 0.16f, 0.42f, blob3Rgb, 130)
                }
                drawBlurGradientTintOverlay(canvas, rect, activeTopMatteTint, activeBotMatteTint)
                val darkOverlay = ((1f - homeBlurBrightnessFrac) * 255f).toInt().coerceIn(0, 210)
                if (darkOverlay > 0) {
                    fillPaint.color = Color.argb(darkOverlay, 0, 0, 0)
                    canvas.drawRect(rect, fillPaint)
                }
                if (homeBlurFluidFrosted) {
                    // Textura pura de vidro fosco acetinado (sem película branca) para Clássico e Fluido
                    canvas.drawRect(rect, frostedGlassPaint)
                } else if (filmGrainEnabled) {
                    canvas.drawRect(rect, grainPaint)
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

            val fadeBand = lerp(0.15f, 0.045f, activeExpansionFrac) * coverHeight
            val bottomFadeBand = lerp(0.18f, 0.06f, activeExpansionFrac) * coverHeight

            val showLockFluidPreview = !isHomePreview && lockStaticFluidBg
            val showLockFluidFrosted = showLockFluidPreview && lockStaticFluidFrosted
            if (realSharp != null && !realSharp.isRecycled && realBlur != null && !realBlur.isRecycled) {
                drawReactiveBlurBackground(canvas, rect, activeBlurFrac, realSoftBlur, realBlur)

                if (showLockFluidPreview) {
                    // Fundo Fluido na Tela de Bloqueio (somente capas estáticas, com Vidro Fosco opcional apenas fora da capa)
                    val blob1Rgb = applyLinearSatBoost(activeDominantColor ?: activeFarTopEdge, 0.42f)
                    val blob2Rgb = applyLinearSatBoost(activeFarBotEdge, 0.36f)
                    val blob3Rgb = applyLinearSatBoost(mixRgb(activeTrueTopEdge, activeFarBotEdge, 0.45f), 0.38f)

                    fun drawLockFluidBlob(cxFrac: Float, cyFrac: Float, radiusFrac: Float, rgb: Int, peakAlpha: Int) {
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

                    drawLockFluidBlob(0.22f, 0.14f, 0.58f, blob1Rgb, 210)
                    drawLockFluidBlob(0.84f, 0.48f, 0.56f, blob2Rgb, 195)
                    drawLockFluidBlob(0.28f, 0.86f, 0.58f, blob3Rgb, 200)
                    drawLockFluidBlob(0.76f, 0.12f, 0.44f, blob3Rgb, 135)
                    drawBlurGradientTintOverlay(canvas, rect, activeTopMatteTint, activeBotMatteTint)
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

                    // Camada de tingimento fosco por borda estilo Apple Music (topo e base independentes)
                    val splitY = coverTop + coverHeight * 0.5f
                    drawBlurColorTintOverlay(canvas, RectF(px, py, px + pw, splitY), activeTopMatteTint)
                    drawBlurColorTintOverlay(canvas, RectF(px, splitY, px + pw, py + ph), activeBotMatteTint)
                }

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

                val topFadeEndFrac = if (topOffset > 0.005f) (fadeBand / coverHeight).coerceIn(0.01f, 0.45f) else 0f
                val bottomFadeStartFrac = if ((topOffset + targetHeightRatio) < 0.995f) {
                    (1f - (bottomFadeBand / coverHeight)).coerceIn(0.55f, 0.99f)
                } else {
                    1f
                }

                val colors = when {
                    topFadeEndFrac > 0f && bottomFadeStartFrac < 1f ->
                        intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT)
                    topFadeEndFrac > 0f ->
                        intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK)
                    bottomFadeStartFrac < 1f ->
                        intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT)
                    else ->
                        intArrayOf(Color.BLACK, Color.BLACK)
                }
                val positions = when {
                    topFadeEndFrac > 0f && bottomFadeStartFrac < 1f ->
                        floatArrayOf(0f, topFadeEndFrac, bottomFadeStartFrac, 1f)
                    topFadeEndFrac > 0f ->
                        floatArrayOf(0f, topFadeEndFrac, 1f)
                    bottomFadeStartFrac < 1f ->
                        floatArrayOf(0f, bottomFadeStartFrac, 1f)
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
                val midTint = mixRgb(activeTopMatteTint, activeBotMatteTint, 0.5f)
                val topBg = mixRgb(fallbackTopColor, activeTopMatteTint, blurColorTintFrac * 0.80f)
                val midBg = mixRgb(bgMidColor, midTint, blurColorTintFrac * 0.80f)
                val botBg = mixRgb(fallbackBotColor, activeBotMatteTint, blurColorTintFrac * 0.80f)

                fillPaint.shader = LinearGradient(
                    px, py, px + pw, py + ph,
                    intArrayOf(topBg, midBg, botBg),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(rect, fillPaint)
                fillPaint.shader = null

                if (showLockFluidPreview) {
                    fun drawFallbackFluidBlob(cxFrac: Float, cyFrac: Float, radiusFrac: Float, rgb: Int, peakAlpha: Int) {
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
                    if (useAlt) {
                        drawFallbackFluidBlob(0.24f, 0.14f, 0.55f, Color.parseColor("#FF7A59"), 185)
                        drawFallbackFluidBlob(0.80f, 0.86f, 0.55f, Color.parseColor("#2EC4B6"), 185)
                        drawFallbackFluidBlob(0.78f, 0.16f, 0.42f, Color.parseColor("#E83E8C"), 145)
                    } else {
                        drawFallbackFluidBlob(0.24f, 0.14f, 0.55f, Color.parseColor("#5C7AEA"), 185)
                        drawFallbackFluidBlob(0.80f, 0.86f, 0.55f, Color.parseColor("#F2789F"), 185)
                        drawFallbackFluidBlob(0.78f, 0.16f, 0.42f, Color.parseColor("#A66CFF"), 145)
                    }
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

                if (topOffset > 0.005f) {
                    fillPaint.shader = LinearGradient(
                        px, coverTop - 1f, px, coverTop + fadeBand,
                        topBg, Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(px, coverTop - 1f, px + pw, coverTop + fadeBand, fillPaint)
                }
                if ((topOffset + targetHeightRatio) < 0.995f) {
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

            if (includeMetadata && !isHomePreview && showTrackMetadata) {
                drawPreviewTrackMetadata(canvas, rect, density, useAlt)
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

            val (titleSp, artistSp, albumSp) = when (metadataTextSize) {
                0 -> Triple(15f, 12f, 10.5f)
                2 -> Triple(20f, 15.5f, 13.5f)
                else -> Triple(17.5f, 13.5f, 12f)
            }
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
            val titleSize = baseMediumTitle * (titleSp / 17.5f)
            val artistSize = baseMediumTitle * (artistSp / 17.5f)
            val albumSize = baseMediumTitle * (albumSp / 17.5f)
            val lineGap1 = titleSize * 0.28f
            val lineGap2 = titleSize * 0.22f
            val totalBlockH = titleSize + lineGap1 + artistSize + lineGap2 + albumSize

            val minTop = ph * 0.06f
            val maxTop = (ph * 0.94f - totalBlockH).coerceAtLeast(minTop)
            val blockTopY = py + minTop + (maxTop - minTop) * metadataVerticalFrac + ph * offsetYFrac

            val sideMargin = pw * 0.095f
            val align: Paint.Align
            val anchorX: Float
            when (metadataAlignment) {
                0 -> {
                    align = Paint.Align.LEFT
                    anchorX = px + sideMargin
                }
                2 -> {
                    align = Paint.Align.RIGHT
                    anchorX = px + pw - sideMargin
                }
                else -> {
                    align = Paint.Align.CENTER
                    anchorX = px + pw * 0.5f
                }
            }

            val shadowR = 1.6f * density
            val shadowDy = 0.6f * density
            val shadowCol = Color.argb((195f * safeAlpha).toInt().coerceIn(0, 255), 0, 0, 0)

            metaTitlePaint.typeface = resolvedTitleTf
            metaTitlePaint.letterSpacing = resolvedSpacing
            metaTitlePaint.textSize = titleSize
            metaTitlePaint.textAlign = align
            metaTitlePaint.color = Color.argb((255f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
            metaTitlePaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

            metaArtistPaint.typeface = resolvedBodyTf
            metaArtistPaint.letterSpacing = resolvedSpacing
            metaArtistPaint.textSize = artistSize
            metaArtistPaint.textAlign = align
            metaArtistPaint.color = Color.argb((217f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
            metaArtistPaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

            metaAlbumPaint.typeface = resolvedBodyTf
            metaAlbumPaint.letterSpacing = resolvedSpacing
            metaAlbumPaint.textSize = albumSize
            metaAlbumPaint.textAlign = align
            metaAlbumPaint.color = Color.argb((166f * safeAlpha).toInt().coerceIn(0, 255), 255, 255, 255)
            metaAlbumPaint.setShadowLayer(shadowR, 0f, shadowDy, shadowCol)

            val y1 = blockTopY + titleSize * 0.88f
            val y2 = y1 + lineGap1 + artistSize * 0.88f
            val y3 = y2 + lineGap2 + albumSize * 0.88f

            canvas.drawText(titleText, anchorX, y1, metaTitlePaint)
            canvas.drawText(artistText, anchorX, y2, metaArtistPaint)
            canvas.drawText(albumText, anchorX, y3, metaAlbumPaint)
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
    }

    private fun createSliderCard(
        title: String,
        subtitle: String? = null,
        min: Int,
        max: Int,
        initialValue: Int,
        useCardBackground: Boolean = true,
        onTouchStart: (() -> Unit)? = null,
        onValueChanged: (Int, Boolean) -> Unit
    ): SliderCard {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (useCardBackground) {
                setPadding(dp(16), dp(13), dp(16), dp(10))
                background = GradientDrawable().apply {
                    setColor(palette.cardBg)
                    cornerRadius = dp(20).toFloat()
                    setStroke(dp(1), palette.cardStroke)
                }
            } else {
                setPadding(dp(2), dp(2), dp(2), dp(4))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        val titleTv = TextView(this).apply {
            text = title
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        titleCol.addView(titleTv)

        if (!subtitle.isNullOrBlank()) {
            val subtitleTv = TextView(this).apply {
                text = subtitle
                setTextColor(palette.secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(0, dp(1), 0, 0)
            }
            titleCol.addView(subtitleTv)
        }

        val clampedInit = initialValue.coerceIn(min, max)
        val valueTv = TextView(this).apply {
            text = "${clampedInit}%"
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        headerRow.addView(titleCol)
        headerRow.addView(valueTv)

        val seekBar = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            this.progress = (clampedInit - min).coerceIn(0, this.max)
            splitTrack = false
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(16), dp(16))
                setColor(palette.accent)
            }
            thumbOffset = dp(8)
            progressDrawable = createCustomSeekBarTrack()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prog: Int, fromUser: Boolean) {
                    val actual = min + prog
                    valueTv.text = "${actual}%"
                    onValueChanged(actual, fromUser)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    onTouchStart?.invoke()
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        container.addView(headerRow)
        container.addView(seekBar)

        return SliderCard(container, seekBar, valueTv)
    }

    private fun createCustomSeekBarTrack(): Drawable {
        val trackH = dp(3)
        val radius = dp(99).toFloat()

        val bgDrawable = GradientDrawable().apply {
            setColor(palette.sliderTrackBg)
            cornerRadius = radius
        }
        val progressShape = GradientDrawable().apply {
            setColor(palette.accent)
            cornerRadius = radius
        }
        val progressClip = ClipDrawable(progressShape, Gravity.START, ClipDrawable.HORIZONTAL)

        val layer = LayerDrawable(arrayOf(bgDrawable, progressClip))
        layer.setId(0, android.R.id.background)
        layer.setId(1, android.R.id.progress)
        layer.setLayerHeight(0, trackH)
        layer.setLayerGravity(0, Gravity.CENTER_VERTICAL)
        layer.setLayerHeight(1, trackH)
        layer.setLayerGravity(1, Gravity.CENTER_VERTICAL)
        return layer
    }

    private fun createSwitchRow(
        title: String,
        desc: String,
        initialChecked: Boolean,
        onToggle: (Boolean) -> Unit
    ): SwitchRow {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(10))
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }

        val titleTv = TextView(this).apply {
            text = title
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val descTv = TextView(this).apply {
            text = desc
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(2), 0, 0)
        }

        textCol.addView(titleTv)
        textCol.addView(descTv)

        val sw = M3SwitchView(
            context = this,
            trackOnColor = palette.accent,
            thumbOnColor = palette.accentOnPrimary,
            trackOffColor = palette.switchOffTrack,
            strokeOffColor = palette.switchOffStroke,
            thumbOffColor = palette.switchOffThumb
        ).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(28))
            setChecked(initialChecked, animate = false)
        }

        row.addView(textCol)
        row.addView(sw)

        row.setOnClickListener {
            val newState = !sw.isChecked()
            sw.setChecked(newState, animate = true)
            onToggle(newState)
        }

        return SwitchRow(row, sw)
    }

    private fun createSectionLabel(label: String): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(6))
        }
    }

    private fun createThinDivider(): View {
        return View(this).apply {
            setBackgroundColor(palette.dividerColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
        }
    }

    private fun exportSettingsToUri(uri: Uri) {
        thread {
            try {
                val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                val excluded = prefs.getStringSet("excluded_packages", emptySet()) ?: emptySet()
                val excludedArray = JSONArray().apply {
                    excluded.sorted().forEach { put(it) }
                }

                val savedMode = if (prefs.contains("search_mode")) {
                    prefs.getInt("search_mode", 0).coerceIn(0, 2)
                } else if (prefs.getBoolean("offline_only_mode", false)) {
                    2
                } else {
                    0
                }

                val savedTopOffset = prefs.getInt("top_offset_percent", 20)
                val savedHomeTopOffset = if (prefs.contains("home_top_offset_percent")) {
                    prefs.getInt("home_top_offset_percent", savedTopOffset)
                } else {
                    savedTopOffset
                }

                val savedBlurStrength = prefs.getInt("blur_strength_percent", 100)
                val savedHomeBlurStrength = if (prefs.contains("home_blur_strength_percent")) {
                    prefs.getInt("home_blur_strength_percent", savedBlurStrength)
                } else {
                    savedBlurStrength
                }

                val savedCoverExpansion = prefs.getInt("cover_expansion_percent", 0)
                val savedHomeCoverExpansion = if (prefs.contains("home_cover_expansion_percent")) {
                    prefs.getInt("home_cover_expansion_percent", savedCoverExpansion)
                } else {
                    savedCoverExpansion
                }

                val root = JSONObject().apply {
                    put("app", "MusicWallpaper")
                    put("schema_version", 13)
                    put("app_theme_mode", prefs.getInt("app_theme_mode", 0))
                    put("top_offset_percent", savedTopOffset)
                    put("home_top_offset_percent", savedHomeTopOffset)
                    put("landscape_horizontal_percent", prefs.getInt("landscape_horizontal_percent", 50))
                    put("blur_strength_percent", savedBlurStrength)
                    put("home_blur_strength_percent", savedHomeBlurStrength)
                    put("blur_color_tint_percent", prefs.getInt("blur_color_tint_percent", 0))
                    put("progressive_far_blur_enabled", prefs.getBoolean("progressive_far_blur_enabled", false))
                    put("force_square_cover", prefs.getBoolean("force_square_cover", false))
                    put("cover_expansion_percent", savedCoverExpansion)
                    put("home_cover_expansion_percent", savedHomeCoverExpansion)
                    put("cover_dim_percent", prefs.getInt("cover_dim_percent", 0))
                    put("clock_top_gradient", prefs.getBoolean("clock_top_gradient", false))
                    put("bottom_footer_gradient", prefs.getBoolean("bottom_footer_gradient", false))
                    put("tinted_edge_gradients", prefs.getBoolean("tinted_edge_gradients", false))
                    put(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, prefs.getBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, false))
                    put(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, prefs.getBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, false))
                    put(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY, prefs.getInt(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY, 0).coerceIn(0, 2))
                    put("static_cover_zoom_enabled", prefs.getBoolean("static_cover_zoom_enabled", false))
                    put("static_cover_zoom_cycle_sec", prefs.getInt("static_cover_zoom_cycle_sec", 12))
                    put("static_cover_zoom_intensity_percent", prefs.getInt("static_cover_zoom_intensity_percent", 6))
                    put("home_blur_brightness_percent", prefs.getInt("home_blur_brightness_percent", 82))
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, false))
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, false))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, prefs.getBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, prefs.getBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, 0).coerceIn(0, 7))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, prefs.getBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, 20).coerceIn(10, 45))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, 1320).coerceIn(0, 1439))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, 360).coerceIn(0, 1439))
                    put(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, prefs.getInt(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, prefs.getBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, false))
                    put(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100))
                    put(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, 0).coerceIn(0, 6))
                    put(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, 0).coerceIn(0, 2))
                    put(
                        BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB,
                        prefs.getInt(BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB, 200).let {
                            if (it in listOf(200, 1024, 5120)) it else 200
                        }
                    )
                    put("pause_delay_seconds", prefs.getInt("pause_delay_seconds", 5))
                    put("keep_last_cover_on_pause", prefs.getBoolean("keep_last_cover_on_pause", false))
                    put(
                        BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE,
                        prefs.getBoolean(BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE, false)
                    )
                    put("lockscreen_only_mode", prefs.getBoolean("lockscreen_only_mode", false))
                    put("home_use_album_blur", prefs.getBoolean("home_use_album_blur", false))
                    put("search_mode", savedMode)
                    put("offline_only_mode", savedMode == 2)
                    put("wifi_only_animated", prefs.getBoolean("wifi_only_animated", false))
                    put("pause_on_battery_saver", prefs.getBoolean("pause_on_battery_saver", true))
                    put("pixel_dynamic_colors", prefs.getBoolean("pixel_dynamic_colors", false))
                    put("update_notifications_enabled", prefs.getBoolean("update_notifications_enabled", false))
                    put("excluded_packages", excludedArray)
                }

                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("OutputStream null")

                runOnUiThread {
                    Toast.makeText(this, getString(R.string.toast_export_success), Toast.LENGTH_SHORT).show()
                }
            } catch (_: Throwable) {
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.toast_export_error), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun importSettingsFromUri(uri: Uri) {
        thread {
            try {
                val rawText = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("InputStream null")

                val json = JSONObject(rawText)
                val looksValid = json.optString("app", "") == "MusicWallpaper" ||
                        json.has("top_offset_percent") ||
                        json.has("blur_strength_percent")
                if (!looksValid) {
                    throw IllegalArgumentException("Unrecognized JSON")
                }

                val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                val editor = prefs.edit()

                if (json.has("app_theme_mode")) {
                    editor.putInt("app_theme_mode", json.optInt("app_theme_mode", 0).coerceIn(0, 2))
                }
                if (json.has("top_offset_percent")) {
                    editor.putInt("top_offset_percent", json.optInt("top_offset_percent", 20).coerceIn(0, 60))
                }
                if (json.has("home_top_offset_percent")) {
                    editor.putInt("home_top_offset_percent", json.optInt("home_top_offset_percent", 20).coerceIn(0, 60))
                } else if (json.has("top_offset_percent")) {
                    editor.putInt("home_top_offset_percent", json.optInt("top_offset_percent", 20).coerceIn(0, 60))
                }
                if (json.has("landscape_horizontal_percent")) {
                    editor.putInt("landscape_horizontal_percent", json.optInt("landscape_horizontal_percent", 50).coerceIn(0, 100))
                }
                if (json.has("blur_strength_percent")) {
                    editor.putInt("blur_strength_percent", json.optInt("blur_strength_percent", 100).coerceIn(20, 100))
                }
                if (json.has("home_blur_strength_percent")) {
                    editor.putInt("home_blur_strength_percent", json.optInt("home_blur_strength_percent", 100).coerceIn(20, 100))
                } else if (json.has("blur_strength_percent")) {
                    editor.putInt("home_blur_strength_percent", json.optInt("blur_strength_percent", 100).coerceIn(20, 100))
                }
                if (json.has("blur_color_tint_percent")) {
                    editor.putInt("blur_color_tint_percent", json.optInt("blur_color_tint_percent", 0).coerceIn(0, 100))
                }
                if (json.has("progressive_far_blur_enabled")) {
                    editor.putBoolean("progressive_far_blur_enabled", json.optBoolean("progressive_far_blur_enabled", false))
                }
                if (json.has("force_square_cover")) {
                    editor.putBoolean("force_square_cover", json.optBoolean("force_square_cover", false))
                }
                if (json.has("cover_expansion_percent")) {
                    editor.putInt("cover_expansion_percent", json.optInt("cover_expansion_percent", 0).coerceIn(0, 100))
                }
                if (json.has("home_cover_expansion_percent")) {
                    editor.putInt("home_cover_expansion_percent", json.optInt("home_cover_expansion_percent", 0).coerceIn(0, 100))
                } else if (json.has("cover_expansion_percent")) {
                    editor.putInt("home_cover_expansion_percent", json.optInt("cover_expansion_percent", 0).coerceIn(0, 100))
                }
                if (json.has("cover_dim_percent")) {
                    editor.putInt("cover_dim_percent", json.optInt("cover_dim_percent", 0).coerceIn(0, 40))
                }
                if (json.has("clock_top_gradient")) {
                    editor.putBoolean("clock_top_gradient", json.optBoolean("clock_top_gradient", false))
                }
                if (json.has("bottom_footer_gradient")) {
                    editor.putBoolean("bottom_footer_gradient", json.optBoolean("bottom_footer_gradient", false))
                }
                if (json.has("tinted_edge_gradients")) {
                    editor.putBoolean("tinted_edge_gradients", json.optBoolean("tinted_edge_gradients", false))
                }
                if (json.has(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED)) {
                    editor.putBoolean(
                        BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED,
                        json.optBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, false)
                    )
                }
                if (json.has(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED)) {
                    editor.putBoolean(
                        BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED,
                        json.optBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, false)
                    )
                }
                if (json.has(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY)) {
                    editor.putInt(
                        BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY,
                        json.optInt(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY, 0).coerceIn(0, 2)
                    )
                }
                if (json.has("static_cover_zoom_enabled")) {
                    editor.putBoolean("static_cover_zoom_enabled", json.optBoolean("static_cover_zoom_enabled", false))
                }
                if (json.has("static_cover_zoom_cycle_sec")) {
                    val cycle = json.optInt("static_cover_zoom_cycle_sec", 12).let { if (it in listOf(8, 12, 18)) it else 12 }
                    editor.putInt("static_cover_zoom_cycle_sec", cycle)
                }
                if (json.has("static_cover_zoom_intensity_percent")) {
                    val intensity = json.optInt("static_cover_zoom_intensity_percent", 6).let { if (it in listOf(6, 8, 10)) it else 6 }
                    editor.putInt("static_cover_zoom_intensity_percent", intensity)
                }
                if (json.has("home_blur_brightness_percent")) {
                    editor.putInt("home_blur_brightness_percent", json.optInt("home_blur_brightness_percent", 82).coerceIn(40, 100))
                }
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED)) {
                        json.optInt(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, false)
                    } else {
                        false
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG,
                    if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false)
                    } else {
                        false
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED,
                    if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE,
                    if (json.has(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, 0).coerceIn(0, 7)
                    } else {
                        0
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM,
                    if (json.has(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED,
                    if (json.has(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED)) {
                        json.optInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA,
                    if (json.has(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA)) {
                        json.optInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, 20).coerceIn(10, 45)
                    } else {
                        20
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN,
                    if (json.has(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN)) {
                        json.optInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, 1320).coerceIn(0, 1439)
                    } else {
                        1320
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN,
                    if (json.has(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN)) {
                        json.optInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, 360).coerceIn(0, 1439)
                    } else {
                        360
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP,
                    if (json.has(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP)) {
                        json.optInt(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA,
                    if (json.has(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100)
                    } else {
                        78
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, 0).coerceIn(0, 6)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_ANIMATION,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_ANIMATION)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                val importedCacheLimitMb = if (json.has(BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB)) {
                    json.optInt(BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB, 200).let {
                        if (it in listOf(200, 1024, 5120)) it else 200
                    }
                } else {
                    200
                }
                editor.putInt(BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB, importedCacheLimitMb)
                if (json.has("pause_delay_seconds")) {
                    val delay = json.optInt("pause_delay_seconds", 5).let { if (it in listOf(1, 5, 30, 60)) it else 5 }
                    editor.putInt("pause_delay_seconds", delay)
                }
                if (json.has("keep_last_cover_on_pause")) {
                    editor.putBoolean("keep_last_cover_on_pause", json.optBoolean("keep_last_cover_on_pause", false))
                }
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE,
                    if (json.has(BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE, false)
                    } else {
                        false
                    }
                )

                val importedHomeBlur = if (json.has("home_use_album_blur")) {
                    json.optBoolean("home_use_album_blur", false)
                } else {
                    prefs.getBoolean("home_use_album_blur", false)
                }
                var importedLockOnly = if (json.has("lockscreen_only_mode")) {
                    json.optBoolean("lockscreen_only_mode", false)
                } else {
                    prefs.getBoolean("lockscreen_only_mode", false)
                }
                if (importedHomeBlur && importedLockOnly) {
                    importedLockOnly = false
                }
                editor.putBoolean("home_use_album_blur", importedHomeBlur)
                editor.putBoolean("lockscreen_only_mode", importedLockOnly)

                if (json.has("search_mode")) {
                    val importedMode = json.optInt("search_mode", 0).coerceIn(0, 2)
                    editor.putInt("search_mode", importedMode)
                    editor.putBoolean("offline_only_mode", importedMode == 2)
                } else if (json.has("offline_only_mode")) {
                    val isOff = json.optBoolean("offline_only_mode", false)
                    editor.putInt("search_mode", if (isOff) 2 else 0)
                    editor.putBoolean("offline_only_mode", isOff)
                }

                if (json.has("wifi_only_animated")) {
                    editor.putBoolean("wifi_only_animated", json.optBoolean("wifi_only_animated", false))
                }
                if (json.has("pause_on_battery_saver")) {
                    editor.putBoolean("pause_on_battery_saver", json.optBoolean("pause_on_battery_saver", true))
                }
                if (json.has("pixel_dynamic_colors")) {
                    editor.putBoolean("pixel_dynamic_colors", json.optBoolean("pixel_dynamic_colors", false))
                }
                if (json.has("update_notifications_enabled")) {
                    val wantNotif = json.optBoolean("update_notifications_enabled", false) && hasPostNotificationsPermission()
                    editor.putBoolean("update_notifications_enabled", wantNotif)
                }

                val excludedJson = json.optJSONArray("excluded_packages")
                if (excludedJson != null) {
                    val importedSet = HashSet<String>()
                    for (i in 0 until excludedJson.length()) {
                        val pkg = excludedJson.optString(i, "").trim()
                        if (pkg.isNotEmpty()) importedSet.add(pkg)
                    }
                    editor.putStringSet("excluded_packages", importedSet)
                }

                editor.apply()

                runOnUiThread {
                    notifySettingsChanged()
                    Toast.makeText(this, getString(R.string.toast_import_success), Toast.LENGTH_SHORT).show()
                    suppressNextAutoUpdateCheck = true
                    recreate()
                }
            } catch (_: Throwable) {
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.toast_import_error), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun hasPostNotificationsPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun syncUpdateNotificationToggle() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val enabledInPrefs = prefs.getBoolean("update_notifications_enabled", false)
        if (enabledInPrefs && !hasPostNotificationsPermission()) {
            prefs.edit().putBoolean("update_notifications_enabled", false).apply()
            updateNotifySwitch?.setChecked(false, animate = false)
            notifySettingsChanged()
        } else {
            updateNotifySwitch?.setChecked(enabledInPrefs, animate = false)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == requestPostNotificationsCode) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
            if (granted) {
                prefs.edit().putBoolean("update_notifications_enabled", true).apply()
                updateNotifySwitch?.setChecked(true, animate = true)
                notifySettingsChanged()
            } else {
                prefs.edit().putBoolean("update_notifications_enabled", false).apply()
                updateNotifySwitch?.setChecked(false, animate = true)
                Toast.makeText(this, getString(R.string.toast_notif_perm_denied), Toast.LENGTH_SHORT).show()
                notifySettingsChanged()
            }
        }
    }

    private fun showDonateDialog() {
        val isPortuguese = Locale.getDefault().language.equals("pt", ignoreCase = true)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(8))
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.donate_dialog_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(10))
        }

        val msgTv = TextView(this).apply {
            text = getString(R.string.donate_dialog_msg)
            setTextColor(palette.bodyText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(dp(2).toFloat(), 1.15f)
            setPadding(0, 0, 0, dp(16))
        }

        val btnPaypal = Button(this).apply {
            text = getString(R.string.btn_donate_paypal)
            isAllCaps = false
            setTextColor(palette.accentOnPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(palette.accent)
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener {
                try {
                    suppressNextAutoUpdateCheck = true
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(paypalDonateUrl)))
                } catch (_: Exception) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this@MainActivity, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
            }
        }

        container.addView(titleTv)
        container.addView(msgTv)
        container.addView(btnPaypal)

        if (isPortuguese) {
            val pixCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(palette.diagBg)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), palette.diagStroke)
                }
            }

            val pixTitleTv = TextView(this).apply {
                text = getString(R.string.donate_pix_title)
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            }

            val pixKeyTv = TextView(this).apply {
                text = pixDonateKey
                setTextColor(palette.diagText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, 0, 0, dp(10))
            }

            val btnCopyPix = Button(this).apply {
                text = getString(R.string.btn_copy_pix)
                isAllCaps = false
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = GradientDrawable().apply {
                    setColor(palette.adbBtnBg)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), palette.adbBtnStroke)
                }
                setPadding(dp(12), dp(9), dp(12), dp(9))
                setOnClickListener {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("MusicWallpaper Pix", pixDonateKey))
                    Toast.makeText(this@MainActivity, getString(R.string.toast_pix_copied), Toast.LENGTH_SHORT).show()
                }
            }

            pixCard.addView(pixTitleTv)
            pixCard.addView(pixKeyTv)
            pixCard.addView(btnCopyPix)

            container.addView(createSpacer(14))
            container.addView(pixCard)
        }

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setPositiveButton(getString(R.string.btn_done)) { d, _ -> d.dismiss() }
            .create()

        dialog.show()
        styleThemeDialog(dialog)
    }

    private fun updateCacheSizeUI() {
        thread {
            val totalBytes = calculateDirectorySize(File(cacheDir, "artwork_cache"))
            val mb = totalBytes / (1024.0 * 1024.0)
            val formatted = String.format(Locale.US, "%.1f MB", mb)
            runOnUiThread {
                btnClearCache?.text = getString(R.string.btn_clear_cache, formatted)
            }
        }
    }

    private fun calculateDirectorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        val files = dir.listFiles() ?: return 0L
        for (f in files) {
            total += if (f.isDirectory) calculateDirectorySize(f) else f.length()
        }
        return total
    }

    private fun showFaqDialog() {
        val faqItems = listOf(
            Pair(getString(R.string.faq_q1), getString(R.string.faq_a1)),
            Pair(getString(R.string.faq_q2), getString(R.string.faq_a2)),
            Pair(getString(R.string.faq_q3), getString(R.string.faq_a3)),
            Pair(getString(R.string.faq_q4), getString(R.string.faq_a4)),
            Pair(getString(R.string.faq_q5), getString(R.string.faq_a5)),
            Pair(getString(R.string.faq_q6), getString(R.string.faq_a6)),
            Pair(getString(R.string.faq_q7), getString(R.string.faq_a7)),
            Pair(getString(R.string.faq_q8), getString(R.string.faq_a8))
        )

        val outerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(8))
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.faq_dialog_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, dp(2), dp(12))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(440)
            )
        }

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        faqItems.forEachIndexed { index, (question, answer) ->
            val itemCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(palette.diagBg)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), palette.diagStroke)
                }
            }

            val qTv = TextView(this).apply {
                text = question
                setTextColor(palette.accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            }

            val aTv = TextView(this).apply {
                text = answer
                setTextColor(palette.bodyText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setLineSpacing(dp(2).toFloat(), 1.12f)
                setTextIsSelectable(true)
            }

            itemCard.addView(qTv)
            itemCard.addView(aTv)

            if (index == 3) {
                val btnCopyAdb = Button(this).apply {
                    text = getString(R.string.btn_copy_adb)
                    isAllCaps = false
                    setTextColor(palette.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    background = GradientDrawable().apply {
                        setColor(palette.adbBtnBg)
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), palette.adbBtnStroke)
                    }
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(10)
                    }
                    setOnClickListener {
                        val adbCommands = "adb shell appops set com.lucasvinicius.musicwallpaper2 ACCESS_RESTRICTED_SETTINGS allow\n" +
                                "adb shell cmd notification allow_listener com.lucasvinicius.musicwallpaper2/com.lucasvinicius.musicwallpaper2.MusicNotificationListener"
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("MusicWallpaper ADB", adbCommands))
                        Toast.makeText(this@MainActivity, getString(R.string.toast_adb_copied), Toast.LENGTH_SHORT).show()
                    }
                }
                itemCard.addView(btnCopyAdb)
            }

            listContainer.addView(itemCard)
            if (index < faqItems.lastIndex) {
                listContainer.addView(createSpacer(10))
            }
        }

        scroll.addView(listContainer)
        outerContainer.addView(titleTv)
        outerContainer.addView(scroll)

        val dialog = AlertDialog.Builder(this)
            .setView(outerContainer)
            .setPositiveButton(getString(R.string.btn_done)) { d, _ -> d.dismiss() }
            .create()

        dialog.show()
        styleThemeDialog(dialog)
    }

    private fun isGooglePixel7OrNewer(): Boolean {
        val isGoogle = Build.BRAND.equals("google", ignoreCase = true) ||
                Build.MANUFACTURER.equals("google", ignoreCase = true)
        if (!isGoogle) return false
        val model = Build.MODEL?.lowercase() ?: ""
        if (!model.contains("pixel")) return false
        val numMatch = Regex("""pixel\s*(\d+)""").find(model)?.groupValues?.get(1)?.toIntOrNull()
        if (numMatch != null) return numMatch >= 7
        return model.contains("fold") || model.contains("tablet")
    }

    override fun onStart() {
        super.onStart()
        try {
            val filter = IntentFilter("com.lucasvinicius.musicwallpaper2.ACTION_DEBUG_METADATA_UPDATED")
            ContextCompat.registerReceiver(this, debugUpdateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Throwable) {}

        if (suppressNextAutoUpdateCheck) {
            suppressNextAutoUpdateCheck = false
        } else {
            checkForGitHubUpdates(isManualCheck = false)
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(debugUpdateReceiver)
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        activeUpdateDialog?.dismiss()
        activeUpdateDialog = null
        super.onDestroy()
    }

    private fun updateDiagnosticUI() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        var pkg = prefs.getString("debug_last_pkg", "") ?: ""
        var rawTitle = prefs.getString("debug_raw_title", "") ?: ""
        var rawArtist = prefs.getString("debug_raw_artist", "") ?: ""
        var rawAlbum = prefs.getString("debug_raw_album", "") ?: ""
        var parsedArtist = prefs.getString("debug_parsed_artist", "") ?: ""
        var parsedAlbum = prefs.getString("debug_parsed_album", "") ?: ""
        var parsedTitle = prefs.getString("debug_parsed_title", "") ?: ""
        var resultStatus = prefs.getString("debug_result_status", "") ?: ""

        if (isNotificationListenerEnabled()) {
            try {
                val excluded = prefs.getStringSet("excluded_packages", emptySet()) ?: emptySet()
                val cn = ComponentName(this, MusicNotificationListener::class.java)
                val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val active = msm.getActiveSessions(cn).firstOrNull {
                    it.packageName !in excluded && it.playbackState?.state == PlaybackState.STATE_PLAYING
                }
                if (active != null && active.metadata != null) {
                    val m = active.metadata!!
                    val liveTitle = (m.getString(MediaMetadata.METADATA_KEY_TITLE)
                        ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: "").trim()
                    val liveArtist = (m.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                        ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "").trim()
                    val liveAlbum = (m.getString(MediaMetadata.METADATA_KEY_ALBUM)
                        ?: m.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION) ?: "").trim()

                    if (pkg.isEmpty() || (liveTitle.isNotEmpty() && liveTitle != rawTitle)) {
                        pkg = active.packageName
                        rawTitle = liveTitle
                        rawArtist = liveArtist
                        rawAlbum = liveAlbum
                        if (parsedTitle.isEmpty()) parsedTitle = liveTitle
                        if (parsedArtist.isEmpty()) parsedArtist = liveArtist
                        if (parsedAlbum.isEmpty()) parsedAlbum = liveAlbum
                        if (resultStatus.isEmpty()) resultStatus = "Active in MediaSession"
                    }
                }
            } catch (_: Throwable) {}
        }

        if (pkg.isEmpty() && rawTitle.isEmpty() && rawArtist.isEmpty()) {
            diagBodyTv?.text = getString(R.string.diag_box_empty)
            return
        }

        val info = buildString {
            appendLine("App: $pkg")
            appendLine("Raw Title : \"$rawTitle\"")
            appendLine("Raw Artist: \"$rawArtist\"")
            appendLine("Raw Album : \"$rawAlbum\"")
            appendLine("Parsed    : Art=\"$parsedArtist\" | Alb=\"$parsedAlbum\" | Trk=\"$parsedTitle\"")
            if (resultStatus.isNotEmpty()) {
                append("Status    : $resultStatus")
            }
        }.trimEnd()

        diagBodyTv?.text = info
    }

    private fun showRestrictedSettingsHelpDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(8))
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.restricted_help_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }

        val msgTv = TextView(this).apply {
            text = getString(R.string.restricted_help_msg)
            setTextColor(palette.bodyText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp(2).toFloat(), 1.15f)
        }

        container.addView(titleTv)
        container.addView(msgTv)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setNegativeButton(getString(R.string.btn_done), null)
            .setPositiveButton(getString(R.string.btn_open_app_info)) { _, _ ->
                try {
                    suppressNextAutoUpdateCheck = true
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", packageName, null)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
            }
            .create()

        dialog.show()
        styleThemeDialog(dialog)
    }

    private fun styleThemeDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(palette.cardBg)
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), palette.dialogStroke)
        })
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.apply {
            setTextColor(palette.accent)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.apply {
            setTextColor(palette.secondaryText)
        }
    }

    private fun getInstalledVersionName(): String {
        return try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            pInfo.versionName ?: "1.0"
        } catch (_: Throwable) {
            "1.0"
        }
    }

    private fun checkForGitHubUpdates(isManualCheck: Boolean) {
        if (activeUpdateDialog?.isShowing == true) return
        if (isUpdateCheckInProgress && !isManualCheck) return
        isUpdateCheckInProgress = true

        val currentVersion = getInstalledVersionName()
        thread {
            try {
                val url = URL("https://api.github.com/repos/$githubOwner/$githubRepo/releases/latest")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "MusicWallpaper-Android")
                }

                if (conn.responseCode in 200..299) {
                    val json = JSONObject(conn.inputStream.bufferedReader().readText())
                    val latestTag = json.optString("tag_name", "").removePrefix("v").removePrefix("V").trim()
                    val releaseUrl = json.optString("html_url", "https://github.com/$githubOwner/$githubRepo/releases")
                    val releaseNotes = json.optString("body", "").trim()

                    var downloadUrl = releaseUrl
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val assetObj = assets.getJSONObject(i)
                            val browserUrl = assetObj.optString("browser_download_url", "")
                            if (browserUrl.endsWith(".apk", ignoreCase = true)) {
                                downloadUrl = browserUrl
                                break
                            }
                        }
                    }

                    if (latestTag.isNotEmpty() && isNewerVersion(currentVersion, latestTag)) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed || activeUpdateDialog?.isShowing == true) return@runOnUiThread
                            val fullNotes = releaseNotes.ifEmpty { "Melhorias de desempenho e estabilidade." }

                            val dialogContainer = LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                setPadding(dp(22), dp(22), dp(22), dp(8))
                            }

                            val titleTv = TextView(this).apply {
                                text = getString(R.string.update_dialog_title, latestTag)
                                setTextColor(palette.primaryText)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                                setPadding(0, 0, 0, dp(12))
                            }

                            val maxScrollHeight = (resources.displayMetrics.heightPixels * 0.48f).toInt()
                                .coerceIn(dp(220), dp(460))

                            val msgScroll = object : ScrollView(this) {
                                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                    val constrainedSpec = MeasureSpec.makeMeasureSpec(maxScrollHeight, MeasureSpec.AT_MOST)
                                    super.onMeasure(widthMeasureSpec, constrainedSpec)
                                }
                            }.apply {
                                isVerticalScrollBarEnabled = true
                                isScrollbarFadingEnabled = false
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                )
                            }

                            val msgTv = TextView(this).apply {
                                text = getString(R.string.update_dialog_msg, fullNotes)
                                setTextColor(palette.bodyText)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                                setLineSpacing(dp(2).toFloat(), 1.15f)
                                setPadding(0, 0, dp(8), dp(4))
                            }

                            msgScroll.addView(msgTv)
                            dialogContainer.addView(titleTv)
                            dialogContainer.addView(msgScroll)

                            val dialog = AlertDialog.Builder(this)
                                .setView(dialogContainer)
                                .setNegativeButton(getString(R.string.btn_later)) { d, _ ->
                                    d.dismiss()
                                }
                                .setPositiveButton(getString(R.string.btn_download_update)) { _, _ ->
                                    try {
                                        suppressNextAutoUpdateCheck = true
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
                                    } catch (_: Exception) {
                                        suppressNextAutoUpdateCheck = false
                                        Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .create()

                            dialog.setOnDismissListener {
                                if (activeUpdateDialog === dialog) {
                                    activeUpdateDialog = null
                                }
                            }
                            activeUpdateDialog = dialog
                            dialog.show()
                            styleThemeDialog(dialog)
                        }
                    } else if (isManualCheck) {
                        runOnUiThread {
                            Toast.makeText(this, getString(R.string.toast_up_to_date, currentVersion), Toast.LENGTH_SHORT).show()
                        }
                    }
                } else if (isManualCheck) {
                    runOnUiThread {
                        Toast.makeText(this, getString(R.string.toast_update_check_error), Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Throwable) {
                if (isManualCheck) {
                    runOnUiThread {
                        Toast.makeText(this, getString(R.string.toast_update_check_error), Toast.LENGTH_SHORT).show()
                    }
                }
            } finally {
                isUpdateCheckInProgress = false
            }
        }
    }

    private fun isNewerVersion(current: String, latest: String): Boolean {
        val cleanCurr = current.replace(Regex("[^0-9.]"), "")
        val cleanLate = latest.replace(Regex("[^0-9.]"), "")
        if (cleanCurr.isEmpty() || cleanLate.isEmpty()) return false

        val currParts = cleanCurr.split(".").map { it.toIntOrNull() ?: 0 }
        val lateParts = cleanLate.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = max(currParts.size, lateParts.size)

        for (i in 0 until maxLen) {
            val c = currParts.getOrElse(i) { 0 }
            val l = lateParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (l < c) return false
        }
        return false
    }

    private fun showCropDialogForUri(uri: Uri, targetFileName: String) {
        thread {
            val previewBitmap = loadHighResBitmapCorrectOrientation(uri, maxAllowedDim = 4096)
            if (previewBitmap == null) {
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
                return@thread
            }

            runOnUiThread {
                val realMetrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(realMetrics)
                val screenW = realMetrics.widthPixels.coerceAtLeast(1080)
                val screenH = realMetrics.heightPixels.coerceAtLeast(2400)
                val screenAspect = screenW.toFloat() / screenH.toFloat()

                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setBackgroundColor(palette.cardBg)
                    setPadding(dp(16), dp(20), dp(16), dp(8))
                }

                val dialogTitleTv = TextView(this).apply {
                    text = getString(R.string.crop_dialog_title)
                    setTextColor(palette.primaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(6))
                }

                val hintTv = TextView(this).apply {
                    text = getString(R.string.crop_dialog_hint)
                    setTextColor(palette.secondaryText)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(12))
                }

                val maxCropHeightPx = (screenH * 0.56f).toInt()
                val maxCropWidthPx = (screenW * 0.78f).toInt()
                var cropViewW = (maxCropHeightPx * screenAspect).toInt()
                var cropViewH = maxCropHeightPx
                if (cropViewW > maxCropWidthPx) {
                    cropViewW = maxCropWidthPx
                    cropViewH = (cropViewW / screenAspect).toInt()
                }

                val cropView = InteractiveCropView(this, previewBitmap, palette.accent).apply {
                    layoutParams = LinearLayout.LayoutParams(cropViewW, cropViewH)
                }

                container.addView(dialogTitleTv)
                container.addView(hintTv)
                container.addView(cropView)

                val dialog = AlertDialog.Builder(this)
                    .setView(container)
                    .setNegativeButton(getString(R.string.btn_cancel)) { d, _ ->
                        d.dismiss()
                    }
                    .setPositiveButton(getString(R.string.btn_save_crop)) { d, _ ->
                        val normRect = cropView.getNormalizedCropRect()
                        saveLosslessCroppedWallpaper(uri, previewBitmap, normRect, targetFileName)
                        d.dismiss()
                    }
                    .create()

                dialog.show()
                styleThemeDialog(dialog)
            }
        }
    }

    private class InteractiveCropView(
        context: Context,
        private val bitmap: Bitmap,
        borderColor: Int
    ) : View(context) {

        private val matrix = Matrix()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = borderColor
            strokeWidth = 4f
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#44FFFFFF")
            strokeWidth = 2f
        }

        private var minScale = 1f
        private var maxScale = 8f
        private var currentScale = 1f
        private var transX = 0f
        private var transY = 0f

        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var activePointerId = MotionEvent.INVALID_POINTER_ID

        private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prevScale = currentScale
                currentScale = (currentScale * detector.scaleFactor).coerceIn(minScale, maxScale)
                val factor = currentScale / prevScale

                transX = detector.focusX - (detector.focusX - transX) * factor
                transY = detector.focusY - (detector.focusY - transY) * factor

                constrainTranslation()
                invalidate()
                return true
            }
        })

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                val scaleX = w.toFloat() / bitmap.width
                val scaleY = h.toFloat() / bitmap.height
                minScale = max(scaleX, scaleY)
                maxScale = minScale * 8f
                currentScale = minScale

                transX = (w - bitmap.width * currentScale) * 0.5f
                transY = (h - bitmap.height * currentScale) * 0.5f
                constrainTranslation()
            }
        }

        private fun constrainTranslation() {
            val scaledW = bitmap.width * currentScale
            val scaledH = bitmap.height * currentScale

            val minX = width - scaledW
            val minY = height - scaledH

            transX = if (scaledW <= width) (width - scaledW) * 0.5f else transX.coerceIn(minX, 0f)
            transY = if (scaledH <= height) (height - scaledH) * 0.5f else transY.coerceIn(minY, 0f)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            parent?.requestDisallowInterceptTouchEvent(true)
            scaleDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    activePointerId = event.getPointerId(0)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scaleDetector.isInProgress) {
                        val idx = event.findPointerIndex(activePointerId)
                        if (idx != -1) {
                            val dx = event.getX(idx) - lastTouchX
                            val dy = event.getY(idx) - lastTouchY
                            transX += dx
                            transY += dy
                            constrainTranslation()
                            invalidate()
                            lastTouchX = event.getX(idx)
                            lastTouchY = event.getY(idx)
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val pointerIndex = event.actionIndex
                    val pointerId = event.getPointerId(pointerIndex)
                    if (pointerId == activePointerId) {
                        val newPointerIndex = if (pointerIndex == 0) 1 else 0
                        lastTouchX = event.getX(newPointerIndex)
                        lastTouchY = event.getY(newPointerIndex)
                        activePointerId = event.getPointerId(newPointerIndex)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.BLACK)

            matrix.reset()
            matrix.postScale(currentScale, currentScale)
            matrix.postTranslate(transX, transY)
            canvas.drawBitmap(bitmap, matrix, paint)

            val thirdW = width / 3f
            val thirdH = height / 3f
            canvas.drawLine(thirdW, 0f, thirdW, height.toFloat(), gridPaint)
            canvas.drawLine(thirdW * 2f, 0f, thirdW * 2f, height.toFloat(), gridPaint)
            canvas.drawLine(0f, thirdH, width.toFloat(), thirdH, gridPaint)
            canvas.drawLine(0f, thirdH * 2f, width.toFloat(), thirdH * 2f, gridPaint)

            canvas.drawRect(2f, 2f, width - 2f, height - 2f, borderPaint)
        }

        fun getNormalizedCropRect(): RectF {
            val scaledW = bitmap.width * currentScale
            val scaledH = bitmap.height * currentScale
            val left = (-transX / scaledW).coerceIn(0f, 1f)
            val top = (-transY / scaledH).coerceIn(0f, 1f)
            val right = ((width - transX) / scaledW).coerceIn(0f, 1f)
            val bottom = ((height - transY) / scaledH).coerceIn(0f, 1f)
            return RectF(left, top, right, bottom)
        }
    }

    private fun loadHighResBitmapCorrectOrientation(uri: Uri, maxAllowedDim: Int = 8192): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }

            var sampleSize = 1
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > maxAllowedDim) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }

            val rawBitmap = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val rotation = contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f

            if (rotation != 0f) {
                val rotMatrix = Matrix().apply { postRotate(rotation) }
                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, rotMatrix, true)
            } else {
                rawBitmap
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveLosslessCroppedWallpaper(
        uri: Uri,
        fallbackPreview: Bitmap,
        normRect: RectF,
        targetFileName: String
    ) {
        thread {
            try {
                val masterBitmap = loadHighResBitmapCorrectOrientation(uri, maxAllowedDim = 8192) ?: fallbackPreview

                val srcLeft = (normRect.left * masterBitmap.width).toInt().coerceIn(0, masterBitmap.width - 1)
                val srcTop = (normRect.top * masterBitmap.height).toInt().coerceIn(0, masterBitmap.height - 1)
                val srcWidth = ((normRect.right - normRect.left) * masterBitmap.width).toInt().coerceIn(1, masterBitmap.width - srcLeft)
                val srcHeight = ((normRect.bottom - normRect.top) * masterBitmap.height).toInt().coerceIn(1, masterBitmap.height - srcTop)

                val exactSubBitmap = Bitmap.createBitmap(masterBitmap, srcLeft, srcTop, srcWidth, srcHeight)
                val maxGlDim = max(exactSubBitmap.width, exactSubBitmap.height)
                val finalBitmapToSave = if (maxGlDim > 4096) {
                    val scale = 4096f / maxGlDim
                    Bitmap.createScaledBitmap(
                        exactSubBitmap,
                        (exactSubBitmap.width * scale).toInt().coerceAtLeast(1),
                        (exactSubBitmap.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    exactSubBitmap
                }

                val destFile = File(filesDir, targetFileName)
                val tmpFile = File(filesDir, "$targetFileName.tmp")
                FileOutputStream(tmpFile).use { out ->
                    finalBitmapToSave.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush()
                }
                if (destFile.exists() && !tmpFile.renameTo(destFile)) {
                    destFile.delete()
                    tmpFile.renameTo(destFile)
                } else if (!destFile.exists()) {
                    tmpFile.renameTo(destFile)
                }

                when (targetFileName) {
                    "default_wallpaper.png" -> {
                        File(filesDir, "default_wallpaper.jpg").delete()
                        File(filesDir, BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_NAME).delete()
                        File(filesDir, BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_THUMB_NAME).delete()
                        getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                            .edit()
                            .putBoolean(BlurVideoWallpaperService.KEY_DEFAULT_WALLPAPER_IS_VIDEO, false)
                            .apply()
                    }
                    "home_wallpaper.png" -> {
                        File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_NAME).delete()
                        File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_THUMB_NAME).delete()
                        getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                            .edit()
                            .putBoolean(BlurVideoWallpaperService.KEY_HOME_WALLPAPER_IS_VIDEO, false)
                            .apply()
                    }
                    "home_blur_wallpaper.png" -> {
                        File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_NAME).delete()
                        File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME).delete()
                        getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                            .edit()
                            .putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_WALLPAPER_IS_VIDEO, false)
                            .apply()
                    }
                }

                runOnUiThread {
                    updatePhotoStatusUI()
                    loadLatestCachedCoverForPreview()
                    Toast.makeText(this, getString(R.string.toast_photo_saved), Toast.LENGTH_SHORT).show()
                    sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED").apply {
                        setPackage(packageName)
                    })
                }
            } catch (e: Throwable) {
                try {
                    File(filesDir, "$targetFileName.tmp").delete()
                } catch (_: Throwable) {}
                runOnUiThread {
                    Toast.makeText(this, "${getString(R.string.toast_error_generic)}: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun queryUriFileSize(uri: Uri): Long {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        if (size > 0L) return size
                    }
                }
            }
        } catch (_: Throwable) {}
        try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) return afd.length
            }
        } catch (_: Throwable) {}
        return -1L
    }

    private fun saveVideoWallpaperFromUri(
        uri: Uri,
        targetVideoName: String,
        targetThumbName: String,
        isVideoPrefKey: String,
        legacyPhotoNames: List<String>
    ) {
        Toast.makeText(this, getString(R.string.toast_video_processing), Toast.LENGTH_SHORT).show()
        thread {
            val destVideoFile = File(filesDir, targetVideoName)
            val tmpVideoFile = File(filesDir, "$targetVideoName.tmp")
            val destThumbFile = File(filesDir, targetThumbName)
            val tmpThumbFile = File(filesDir, "$targetThumbName.tmp")

            try {
                // 1. Checagem rápida de tamanho antes de copiar (limite de 50 MB)
                val declaredSize = queryUriFileSize(uri)
                if (declaredSize > maxStandbyVideoBytes) {
                    runOnUiThread {
                        Toast.makeText(this, getString(R.string.toast_video_too_large), Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }

                // 2. Cópia atômica com trava rígida de 50 MB durante o streaming
                var totalCopied = 0L
                val inputStream = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("InputStream null")

                inputStream.use { input ->
                    FileOutputStream(tmpVideoFile).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalCopied += read
                            if (totalCopied > maxStandbyVideoBytes) {
                                out.close()
                                tmpVideoFile.delete()
                                runOnUiThread {
                                    Toast.makeText(this, getString(R.string.toast_video_too_large), Toast.LENGTH_LONG).show()
                                }
                                return@thread
                            }
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                }

                if (totalCopied <= 0L || !tmpVideoFile.exists()) {
                    tmpVideoFile.delete()
                    runOnUiThread {
                        Toast.makeText(this, getString(R.string.toast_video_invalid), Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }

                // 3. Valida o vídeo e extrai o 1º frame como miniatura e fallback de Economia de Bateria
                val extractedFrame: Bitmap? = run {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(tmpVideoFile.absolutePath)
                        retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: retriever.getFrameAtTime(-1L)
                    } catch (_: Throwable) {
                        null
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Throwable) {}
                    }
                }

                if (extractedFrame == null || extractedFrame.width <= 0 || extractedFrame.height <= 0) {
                    tmpVideoFile.delete()
                    runOnUiThread {
                        Toast.makeText(this, getString(R.string.toast_video_invalid), Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }

                val maxThumbDim = 1920
                val longestSide = max(extractedFrame.width, extractedFrame.height)
                val thumbToSave = if (longestSide > maxThumbDim) {
                    val scale = maxThumbDim.toFloat() / longestSide
                    Bitmap.createScaledBitmap(
                        extractedFrame,
                        (extractedFrame.width * scale).toInt().coerceAtLeast(1),
                        (extractedFrame.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    extractedFrame
                }

                FileOutputStream(tmpThumbFile).use { out ->
                    thumbToSave.compress(Bitmap.CompressFormat.JPEG, 92, out)
                    out.flush()
                }
                if (destThumbFile.exists() && !tmpThumbFile.renameTo(destThumbFile)) {
                    destThumbFile.delete()
                    tmpThumbFile.renameTo(destThumbFile)
                } else if (!destThumbFile.exists()) {
                    tmpThumbFile.renameTo(destThumbFile)
                }

                // 4. Promove o vídeo validado de forma atômica e ativa o modo vídeo
                if (destVideoFile.exists() && !tmpVideoFile.renameTo(destVideoFile)) {
                    destVideoFile.delete()
                    tmpVideoFile.renameTo(destVideoFile)
                } else if (!destVideoFile.exists()) {
                    tmpVideoFile.renameTo(destVideoFile)
                }

                // Limpa a foto correspondente antiga para liberar espaço e manter o último escolhido ativo
                for (oldPhoto in legacyPhotoNames) {
                    File(filesDir, oldPhoto).delete()
                }

                getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                    .edit()
                    .putBoolean(isVideoPrefKey, true)
                    .apply()

                runOnUiThread {
                    updatePhotoStatusUI()
                    loadLatestCachedCoverForPreview()
                    Toast.makeText(this, getString(R.string.toast_video_saved), Toast.LENGTH_SHORT).show()
                    sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED").apply {
                        setPackage(packageName)
                    })
                }
            } catch (e: Throwable) {
                try { tmpVideoFile.delete() } catch (_: Throwable) {}
                try { tmpThumbFile.delete() } catch (_: Throwable) {}
                runOnUiThread {
                    Toast.makeText(this, getString(R.string.toast_video_invalid), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showExcludedAppsDialog() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val excludedSet = (prefs.getStringSet("excluded_packages", emptySet()) ?: emptySet()).toMutableSet()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.cardBg)
            setPadding(dp(16), dp(20), dp(16), dp(8))
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.dialog_excluded_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(12))
        }

        val searchBox = EditText(this).apply {
            hint = getString(R.string.search_apps_hint)
            setHintTextColor(palette.mutedText)
            setTextColor(palette.primaryText)
            setSingleLine(true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(palette.inputBg)
                cornerRadius = dp(12).toFloat()
            }
        }

        val listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(380)).apply {
                topMargin = dp(12)
            }
            dividerHeight = 0
        }

        container.addView(titleTv)
        container.addView(searchBox)
        container.addView(listView)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setPositiveButton(getString(R.string.btn_done)) { d, _ ->
                d.dismiss()
            }
            .create()

        dialog.show()
        styleThemeDialog(dialog)

        thread {
            val pm = packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
            val allApps = resolveInfos
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .filter { it.packageName != packageName }
                .map { appInfo ->
                    AppItem(
                        name = pm.getApplicationLabel(appInfo).toString(),
                        packageName = appInfo.packageName,
                        icon = pm.getApplicationIcon(appInfo)
                    )
                }
                .sortedWith(compareByDescending<AppItem> { excludedSet.contains(it.packageName) }.thenBy { it.name.lowercase() })

            val filteredApps = allApps.toMutableList()

            runOnUiThread {
                val adapter = object : ArrayAdapter<AppItem>(this, 0, filteredApps) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val item = filteredApps[position]
                        val row = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(8), dp(10), dp(8), dp(10))
                        }

                        val iconView = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                                marginEnd = dp(12)
                            }
                            setImageDrawable(item.icon)
                        }

                        val textCol = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        }

                        val nameTv = TextView(context).apply {
                            text = item.name
                            setTextColor(palette.primaryText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        }

                        val pkgTv = TextView(context).apply {
                            text = item.packageName
                            setTextColor(palette.mutedText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        }

                        textCol.addView(nameTv)
                        textCol.addView(pkgTv)

                        val checkBox = CheckBox(context).apply {
                            isChecked = excludedSet.contains(item.packageName)
                            buttonTintList = ColorStateList.valueOf(palette.accent)
                            isClickable = false
                            isFocusable = false
                        }

                        row.addView(iconView)
                        row.addView(textCol)
                        row.addView(checkBox)

                        row.setOnClickListener {
                            val nowChecked = !checkBox.isChecked
                            checkBox.isChecked = nowChecked
                            if (nowChecked) {
                                excludedSet.add(item.packageName)
                            } else {
                                excludedSet.remove(item.packageName)
                            }
                            prefs.edit().putStringSet("excluded_packages", HashSet(excludedSet)).apply()
                            updateExcludedButtonCount()
                            notifySettingsChanged()
                        }

                        return row
                    }
                }

                listView.adapter = adapter

                searchBox.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        val query = s?.toString()?.trim()?.lowercase() ?: ""
                        filteredApps.clear()
                        if (query.isEmpty()) {
                            filteredApps.addAll(allApps)
                        } else {
                            filteredApps.addAll(allApps.filter {
                                it.name.lowercase().contains(query) || it.packageName.lowercase().contains(query)
                            })
                        }
                        adapter.notifyDataSetChanged()
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
        }
    }

    private fun updateExcludedButtonCount() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val count = prefs.getStringSet("excluded_packages", emptySet())?.size ?: 0
        btnExcludedApps?.text = getString(R.string.btn_excluded_apps, count)
    }

    private fun notifySettingsChanged() {
        sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_SETTINGS_UPDATED").apply {
            setPackage(packageName)
        })
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatusUI()
        updateServiceStatusUI()
        syncUpdateNotificationToggle()
        updatePhotoStatusUI()
        updateExcludedButtonCount()
        updateDiagnosticUI()
        updateCacheSizeUI()
        loadLatestCachedCoverForPreview()
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val cn = ComponentName(this, MusicNotificationListener::class.java).flattenToString()
        return flat.contains(cn)
    }

    private fun updatePermissionStatusUI() {
        val granted = isNotificationListenerEnabled()
        permStatusBadge?.apply {
            if (granted) {
                text = getString(R.string.perm_status_ok)
                setTextColor(palette.badgeOk)
            } else {
                text = getString(R.string.perm_status_missing)
                setTextColor(palette.badgeMissing)
            }
        }
        val helpVisibility = if (granted) View.GONE else View.VISIBLE
        btnRestrictedHelp?.visibility = helpVisibility
        restrictedHelpSpacer?.visibility = helpVisibility
    }

    private fun createCardLayout(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), palette.cardStroke)
            }
        }
    }

    private fun createCardDescription(desc: String): TextView {
        return TextView(this).apply {
            text = desc
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(2), dp(2), dp(2), 0)
        }
    }

    private fun createSecondaryButton(label: String): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(palette.secondaryBtnText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply {
                setColor(palette.secondaryBtnBg)
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            minHeight = 0
            minimumHeight = 0
        }
    }

    private fun createSpacer(heightDp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            when (requestCode) {
                pickLockscreenImageRequest -> showCropDialogForUri(uri, "default_wallpaper.png")
                pickLockscreenVideoRequest -> saveVideoWallpaperFromUri(
                    uri = uri,
                    targetVideoName = BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_NAME,
                    targetThumbName = BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_THUMB_NAME,
                    isVideoPrefKey = BlurVideoWallpaperService.KEY_DEFAULT_WALLPAPER_IS_VIDEO,
                    legacyPhotoNames = listOf("default_wallpaper.png", "default_wallpaper.jpg")
                )
                pickHomeImageRequest -> showCropDialogForUri(uri, "home_wallpaper.png")
                pickHomeVideoRequest -> saveVideoWallpaperFromUri(
                    uri = uri,
                    targetVideoName = BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_NAME,
                    targetThumbName = BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_THUMB_NAME,
                    isVideoPrefKey = BlurVideoWallpaperService.KEY_HOME_WALLPAPER_IS_VIDEO,
                    legacyPhotoNames = listOf("home_wallpaper.png")
                )
                pickHomeBlurImageRequest -> showCropDialogForUri(uri, "home_blur_wallpaper.png")
                pickHomeBlurVideoRequest -> saveVideoWallpaperFromUri(
                    uri = uri,
                    targetVideoName = BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_NAME,
                    targetThumbName = BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME,
                    isVideoPrefKey = BlurVideoWallpaperService.KEY_HOME_BLUR_WALLPAPER_IS_VIDEO,
                    legacyPhotoNames = listOf("home_blur_wallpaper.png")
                )
                exportSettingsRequest -> exportSettingsToUri(uri)
                importSettingsRequest -> importSettingsFromUri(uri)
            }
        }
    }

    private fun decodeSmallThumbnail(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            val maxDim = max(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 360) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }

    private fun updatePhotoStatusUI() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val videoFile = File(filesDir, BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_NAME)
        val videoThumbFile = File(filesDir, BlurVideoWallpaperService.DEFAULT_WALLPAPER_VIDEO_THUMB_NAME)
        val isVideoActive = prefs.getBoolean(BlurVideoWallpaperService.KEY_DEFAULT_WALLPAPER_IS_VIDEO, false) &&
                videoFile.exists() && videoFile.length() > 0L

        val pngFile = File(filesDir, "default_wallpaper.png")
        val jpgFile = File(filesDir, "default_wallpaper.jpg")
        val activeLockThumbFile = when {
            isVideoActive && videoThumbFile.exists() -> videoThumbFile
            pngFile.exists() -> pngFile
            jpgFile.exists() -> jpgFile
            videoThumbFile.exists() -> videoThumbFile
            else -> null
        }

        if (isVideoActive) {
            val sizeMb = String.format(Locale.US, "%.1f MB", videoFile.length() / (1024.0 * 1024.0))
            statusText?.text = getString(R.string.status_video_ok, sizeMb)
            if (videoThumbFile.exists()) {
                previewImageView?.setImageBitmap(decodeSmallThumbnail(videoThumbFile))
            } else {
                previewImageView?.setImageDrawable(null)
            }
        } else if (activeLockThumbFile != null) {
            statusText?.text = getString(R.string.status_photo_ok)
            previewImageView?.setImageBitmap(decodeSmallThumbnail(activeLockThumbFile))
        } else {
            statusText?.text = getString(R.string.status_photo_none)
            previewImageView?.setImageDrawable(null)
        }

        val homeBlurVideoFile = File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_NAME)
        val homeBlurVideoThumbFile = File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME)
        val isHomeBlurVideoActive = prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_WALLPAPER_IS_VIDEO, false) &&
                homeBlurVideoFile.exists() && homeBlurVideoFile.length() > 0L

        val homeBlurPngFile = File(filesDir, "home_blur_wallpaper.png")
        if (isHomeBlurVideoActive) {
            val sizeMb = String.format(Locale.US, "%.1f MB", homeBlurVideoFile.length() / (1024.0 * 1024.0))
            homeBlurStatusText?.text = getString(R.string.status_home_blur_video_ok, sizeMb)
            if (homeBlurVideoThumbFile.exists()) {
                homeBlurPreviewImageView?.setImageBitmap(decodeSmallThumbnail(homeBlurVideoThumbFile))
            } else {
                homeBlurPreviewImageView?.setImageDrawable(null)
            }
        } else if (homeBlurPngFile.exists()) {
            homeBlurStatusText?.text = getString(R.string.status_home_blur_photo_ok)
            homeBlurPreviewImageView?.setImageBitmap(decodeSmallThumbnail(homeBlurPngFile))
        } else {
            homeBlurStatusText?.text = getString(R.string.status_home_photo_none)
            if (activeLockThumbFile != null) {
                homeBlurPreviewImageView?.setImageBitmap(decodeSmallThumbnail(activeLockThumbFile))
            } else {
                homeBlurPreviewImageView?.setImageDrawable(null)
            }
        }

        val homeVideoFile = File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_NAME)
        val homeVideoThumbFile = File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_THUMB_NAME)
        val isHomeVideoActive = prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_WALLPAPER_IS_VIDEO, false) &&
                homeVideoFile.exists() && homeVideoFile.length() > 0L

        val homePngFile = File(filesDir, "home_wallpaper.png")
        if (isHomeVideoActive) {
            val sizeMb = String.format(Locale.US, "%.1f MB", homeVideoFile.length() / (1024.0 * 1024.0))
            homeStatusText?.text = getString(R.string.status_home_video_ok, sizeMb)
            if (homeVideoThumbFile.exists()) {
                homePreviewImageView?.setImageBitmap(decodeSmallThumbnail(homeVideoThumbFile))
            } else {
                homePreviewImageView?.setImageDrawable(null)
            }
        } else if (homePngFile.exists()) {
            homeStatusText?.text = getString(R.string.status_home_photo_ok)
            homePreviewImageView?.setImageBitmap(decodeSmallThumbnail(homePngFile))
        } else {
            homeStatusText?.text = getString(R.string.status_home_photo_none)
            if (activeLockThumbFile != null) {
                homePreviewImageView?.setImageBitmap(decodeSmallThumbnail(activeLockThumbFile))
            } else {
                homePreviewImageView?.setImageDrawable(null)
            }
        }
    }
}