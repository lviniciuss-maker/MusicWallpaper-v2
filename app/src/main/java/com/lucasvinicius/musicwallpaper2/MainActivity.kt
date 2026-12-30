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
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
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
import android.text.TextUtils
import android.text.TextWatcher
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {


    private enum class VisualPreset(
        val labelRes: Int,
        val topOffset: Int,
        val homeTopOffset: Int,
        val blurStrength: Int,
        val homeBlurStrength: Int,
        val bgToneBalancePercent: Int,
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
            bgToneBalancePercent = 50,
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
            bgToneBalancePercent = 88,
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
            bgToneBalancePercent = 68,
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
            bgToneBalancePercent = 25,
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


    private lateinit var palette: AppPalette

    private var activeTabIndex = 0
    private var isPreviewHomeMode = false
    private var isPreviewAodMode = false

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
    private var rootWrapperRef: FrameLayout? = null
    private var ambientLayer: FrameLayout? = null
    private var ambientBackdropView: ImageView? = null
    private var ambientScrimView: View? = null
    private var sharedAmbientBackdrop: SharedAmbientGlassBackdrop? = null
    private var scrollEdgeBlurView: ScrollEdgeBlurView? = null
    private var bottomScrollEdgeBlurView: ScrollEdgeBlurView? = null
    private var floatingNavBarRef: FloatingNavPillBar? = null
    private var previewToggleBarRef: M3SegmentedBar? = null
    private val liquidGlassContainers = mutableListOf<LiquidGlassLinearLayout>()
    private val scrollGlassContainers = mutableListOf<LiquidGlassLinearLayout>()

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
    private var btnClearHomeWallpaper: Button? = null

    private var homeBlurPhotoContainer: LinearLayout? = null
    private var homeBlurFluidSpeedContainer: LinearLayout? = null
    private var homeBlurStatusText: TextView? = null
    private var homeBlurPreviewImageView: ImageView? = null
    private var btnClearHomeBlurWallpaper: Button? = null

    private val pickLockscreenImageRequest = 1001
    private val pickHomeImageRequest = 1002
    private val pickHomeBlurImageRequest = 1003
    private val exportSettingsRequest = 1004
    private val importSettingsRequest = 1005
    private val pickLockscreenVideoRequest = 1006
    private val pickHomeVideoRequest = 1007
    private val pickHomeBlurVideoRequest = 1008
    private val spotifyLoginRequest = 1009
    private val requestPostNotificationsCode = 2001
    private var refreshSpotifyCardUi: (() -> Unit)? = null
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
                updateAmbientBackdrop()
            }
        }
    }

    data class AppItem(
        val name: String,
        val packageName: String,
        val icon: Drawable
    )

    private data class RootLayoutBundle(
        val rootWrapper: FrameLayout,
        val mainRoot: LinearLayout,
        val fixedTopContainer: LinearLayout,
        val contentScrollView: ScrollView,
        val scrollInnerLayout: LinearLayout
    )

    // Estado de preferências da UI (promovido de onCreate para eliminar MethodTooLargeException)
    private var currentThemeMode: Int = 0
    private var currentUiStyle: Int = 0
    private var isLiquidGlassUi: Boolean = false
    private var hasGyroscope: Boolean = false
    private var currentAppVersion: String = "5.0"

    private var currentOffsetPercent: Int = 20
    private var currentHomeOffsetPercent: Int = 20
    private var currentLandscapeHorizontalPercent: Int = 50
    private var currentBlurPercent: Int = 100
    private var currentHomeBlurPercent: Int = 100
    private var currentLockEdgeSoftnessPercent: Int = 35
    private var currentHomeEdgeSoftnessPercent: Int = 35
    private var currentBgToneBalancePercent: Int = 50
    private var currentProgressiveFarBlur: Boolean = false
    private var currentForceSquareCover: Boolean = false
    private var currentExpansionPercent: Int = 0
    private var currentHomeExpansionPercent: Int = 0
    private var currentDimPercent: Int = 0
    private var currentClockGradient: Boolean = false
    private var currentBottomGradient: Boolean = false
    private var currentTintedGradients: Boolean = false
    private var currentFilmGrainEnabled: Boolean = false
    private var currentGyroParallaxEnabled: Boolean = false
    private var currentGyroParallaxIntensity: Int = 0
    private var currentStaticZoomEnabled: Boolean = false
    private var currentCoverZoomOnAnimated: Boolean = false
    private var currentStaticZoomCycleSec: Int = 12
    private var currentStaticZoomIntensityPercent: Int = 6
    private var currentHomeBlurBrightness: Int = 82
    private var currentHomeBlurStyle: Int = 0
    private var currentHomeBlurFluidSpeed: Int = 1
    private var currentHomeBlurFluidFrosted: Boolean = false
    private var currentLockStaticFluidBg: Boolean = false
    private var currentLockStaticBgStyle: Int = 0
    private var currentLockStaticFluidSpeed: Int = 1
    private var currentLockStaticFluidFrosted: Boolean = false
    private var currentLockFluidOnAnimated: Boolean = false
    private var currentHomeCoverFluidBg: Boolean = false
    private var currentHomeCoverBgStyle: Int = 0
    private var currentHomeCoverFluidSpeed: Int = 1
    private var currentHomeCoverFluidFrosted: Boolean = false
    private var currentHomeCoverFluidOnAnimated: Boolean = false
    private var currentTrackTransitionStyle: Int = 0
    private var currentTrackTransitionRandom: Boolean = false
    private var lastPreviewRandomStyle: Int = -1
    private var currentTrackTransitionSpeed: Int = 1
    private var currentNightDimmerMode: Int = 0
    private var currentNightDimmerExtra: Int = 20
    private var currentNightDimmerStartMin: Int = 1320
    private var currentNightDimmerEndMin: Int = 360
    private var currentAnimationFpsCap: Int = 1
    private var currentShowTrackMetadata: Boolean = false
    private var currentMetadataScreenTarget: Int = 0
    private var currentMetadataLockVerticalPercent: Int = 78
    private var currentMetadataHomeVerticalPercent: Int = 22
    private var currentMetadataAlignment: Int = 1
    private var currentMetadataTextSizePercent: Int = 100
    private var currentMetadataWidthPercent: Int = 100
    private var currentMetadataFontStyle: Int = 0
    private var currentMetadataAnimation: Int = 0
    private var currentMetadataColorMode: Int = 0
    private var currentMetadataCustomColor: Int = Color.WHITE
    private var currentMetadataTextColorMode: Int = 0
    private var currentMetadataTextColorSpeed: Int = 1
    private val currentMetadataCustomColors: IntArray = intArrayOf(
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
    )
    private var activeMetadataCustomSlot: Int = 0
    private var currentMetadataGlowMode: Int = 0
    private var currentShowSyncedLyrics: Boolean = false
    private var currentLyricsScreenTarget: Int = 0
    private var currentLyricsLayoutLines: Int = 2
    private var currentLyricsSyncMode: Int = 0
    private var currentLyricsSyllableAnim: Int = 0
    private var currentLyricsOffsetMs: Int = 0
    private var currentLyricsLockVerticalPercent: Int = 76
    private var currentLyricsHomeVerticalPercent: Int = 22
    private var currentLyricsHideMetadata: Boolean = true
    private var currentLyricsRomanize: Boolean = false
    private var currentLyricsAlignment: Int = 1
    private var currentLyricsTextSizePercent: Int = 100
    private var currentLyricsWidthPercent: Int = 100
    private var currentLyricsFontStyle: Int = 0
    private var currentLyricsColorMode: Int = 0
    private var currentLyricsCustomColor: Int = Color.WHITE
    private var currentLyricsTextColorMode: Int = 0
    private var currentLyricsTextColorSpeed: Int = 1
    private val currentLyricsCustomColors: IntArray = intArrayOf(
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
    )
    private var activeLyricsCustomSlot: Int = 0
    private var currentLyricsGlowMode: Int = 0
    private var currentCacheLimitMb: Int = 200
    private var savedUpdateNotif: Boolean = false
    private var currentSearchMode: Int = 0
    private var currentAnimatedCoversMode: Int = 0
    private var savedPauseOnBatterySaver: Boolean = true
    private var savedKeepLastCover: Boolean = false
    private var savedPauseCoverOnMusicPause: Boolean = false
    private var currentPauseDelaySec: Int = 5
    private var currentHomeUseAlbumBlur: Boolean = false
    private var currentLockscreenOnly: Boolean = false
    private var savedPixelColors: Boolean = false
    private var currentAodBrightnessPercent: Int = AodPreferences.DEFAULT_BRIGHTNESS_PERCENT

    // Referências compartilhadas entre abas/acordeões/presets/reset
    private var previewSegmentedBar: M3SegmentedBar? = null
    private val presetButtons = mutableListOf<Pair<VisualPreset, TextView>>()
    private var tabContainers: List<LinearLayout> = emptyList()
    private var contentScrollViewRef: ScrollView? = null

    private var accCoverFramingRef: AccordionCard? = null
    private var accBgBlurRef: AccordionCard? = null
    private var accLightShadowsRef: AccordionCard? = null
    private var accAnimMotionRef: AccordionCard? = null
    private var accMetadataRef: AccordionCard? = null
    private var accLyricsRef: AccordionCard? = null

    private val presetApplyUiCallbacks = mutableListOf<(VisualPreset, Boolean) -> Unit>()
    private val resetUiCallbacks = mutableListOf<() -> Unit>()
    private var onUpdateMetadataSubControls: (() -> Unit)? = null
    private var onUpdateLyricsSubControls: (() -> Unit)? = null

    // Referências do sistema Novidades da Versão + Dot Badges (3 níveis)
    private var activeWhatsNewDialog: AlertDialog? = null
    private var navBarBadgesOverlay: WhatsNewUi.NavBarBadgesOverlayView? = null
    private val whatsNewBadgeViews = mutableMapOf<String, View>()
    private val whatsNewAccordionBadgeViews = mutableMapOf<String, View>()
    private val whatsNewAccordionExpanders = mutableMapOf<String, () -> Unit>()
    private val whatsNewTargetViews = mutableMapOf<String, View>()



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
        outState.putBoolean("is_preview_aod_mode", isPreviewAodMode)
        outState.putBoolean("suppress_next_auto_update_check", suppressNextAutoUpdateCheck)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (savedInstanceState != null) {
            activeTabIndex = savedInstanceState.getInt("active_tab_index", 0).coerceIn(0, 4)
            isPreviewHomeMode = savedInstanceState.getBoolean("is_preview_home_mode", false)
            isPreviewAodMode = savedInstanceState.getBoolean("is_preview_aod_mode", false)
            suppressNextAutoUpdateCheck = savedInstanceState.getBoolean("suppress_next_auto_update_check", false)
        }

        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        val shouldAutoOpenWhatsNew = WhatsNewStore.initialize(this, prefs)
        loadInitialUiState(prefs)
        val isLiquidGlass = isLiquidGlassUi
        val isDark = resolveIsDarkTheme(currentThemeMode)
        val coverSeedColor = extractSeedColorFromLatestCover()
        palette = buildPalette(isDark, coverSeedColor, isLiquidGlass)

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDark
        insetsController.isAppearanceLightNavigationBars = !isDark

        presetButtons.clear()
        presetApplyUiCallbacks.clear()
        resetUiCallbacks.clear()
        onUpdateMetadataSubControls = null
        onUpdateLyricsSubControls = null
        whatsNewBadgeViews.clear()
        whatsNewAccordionBadgeViews.clear()
        whatsNewAccordionExpanders.clear()
        whatsNewTargetViews.clear()

        val rootBundle = initRootAndAmbientLayer(isLiquidGlass)
        val rootWrapper = rootBundle.rootWrapper
        val mainRoot = rootBundle.mainRoot
        val fixedTopContainer = rootBundle.fixedTopContainer
        val contentScrollView = rootBundle.contentScrollView
        val scrollInnerLayout = rootBundle.scrollInnerLayout
        contentScrollViewRef = contentScrollView

        buildTopHeaderAndPreview(fixedTopContainer, isLiquidGlass)
        buildStatusBarCard(fixedTopContainer, isLiquidGlass)

        val tabLockContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabHomeContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabMediaContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabSystemContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabAodContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        tabContainers = listOf(
            tabLockContainer,
            tabHomeContainer,
            tabMediaContainer,
            tabSystemContainer,
            tabAodContainer
        )

        val floatingNavBar = buildFloatingNavBar(contentScrollView, isLiquidGlass)

        buildLockTab(tabLockContainer, prefs, isLiquidGlass)
        buildHomeTab(tabHomeContainer, prefs, isLiquidGlass)
        buildMediaTab(tabMediaContainer, prefs, isLiquidGlass)
        buildSystemTab(tabSystemContainer, prefs)
        buildAodTab(tabAodContainer, prefs)

        updatePresetButtonsHighlight()
        refreshAccordionSummaries()

        // =========================================================================
        // MONTAGEM FINAL DA HIERARQUIA
        // =========================================================================
        scrollInnerLayout.addView(tabLockContainer)
        scrollInnerLayout.addView(tabHomeContainer)
        scrollInnerLayout.addView(tabMediaContainer)
        scrollInnerLayout.addView(tabSystemContainer)
        scrollInnerLayout.addView(tabAodContainer)
        contentScrollView.addView(scrollInnerLayout)

        mainRoot.addView(fixedTopContainer)
        if (isLiquidGlass) {
            contentScrollView.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            val scrollWrapper = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            val topEdgeBlur = ScrollEdgeBlurView(this, palette.isDark, palette.bg, ScrollBlurEdge.TOP).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    dp(28),
                    Gravity.TOP
                )
            }
            scrollEdgeBlurView = topEdgeBlur
            scrollWrapper.addView(contentScrollView)
            scrollWrapper.addView(topEdgeBlur)
            topEdgeBlur.bindScrollView(contentScrollView) {
                invalidateVisibleScrollGlassContainers()
                floatingNavBarRef?.invalidateBackdrop()
            }
            mainRoot.addView(scrollWrapper)
        } else {
            scrollEdgeBlurView = null
            bottomScrollEdgeBlurView = null
            mainRoot.addView(contentScrollView)
        }
        rootWrapper.addView(mainRoot)
        if (isLiquidGlass) {
            val bottomEdgeBlur = ScrollEdgeBlurView(this, palette.isDark, palette.bg, ScrollBlurEdge.BOTTOM).apply {
                isClickable = false
                isFocusable = false
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    dp(76),
                    Gravity.BOTTOM
                )
            }
            bottomScrollEdgeBlurView = bottomEdgeBlur
            bottomEdgeBlur.bindScrollView(contentScrollView)
            rootWrapper.addView(bottomEdgeBlur)
        }
        rootWrapper.addView(floatingNavBar)
        setContentView(rootWrapper)

        applyActiveTab(activeTabIndex, syncPreview = (savedInstanceState == null), animateBar = false)
        updatePreviewModePills(animate = false)
        refreshLivePreview()
        updatePhotoStatusUI()
        updatePermissionStatusUI()
        updateServiceStatusUI()
        syncUpdateNotificationToggle()
        updateDiagnosticUI()
        updateCacheSizeUI()
        loadLatestCachedCoverForPreview()
        updateAmbientBackdrop()
        refreshWhatsNewBadges()
        if (shouldAutoOpenWhatsNew && savedInstanceState == null) {
            rootWrapper.post {
                if (!isFinishing && !isDestroyed) {
                    showWhatsNewDialog(isManualReopen = false)
                }
            }
        }
    }


    private fun loadInitialUiState(prefs: SharedPreferences) {
        currentThemeMode = prefs.getInt("app_theme_mode", 0).coerceIn(0, 2)
        currentUiStyle = prefs.getInt("app_ui_style", 0).coerceIn(0, 1)
        isLiquidGlassUi = (currentUiStyle == 1)

        val sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        hasGyroscope = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null

        currentOffsetPercent = prefs.getInt("top_offset_percent", 20).coerceIn(0, 60)
        currentHomeOffsetPercent = if (prefs.contains("home_top_offset_percent")) {
            prefs.getInt("home_top_offset_percent", currentOffsetPercent).coerceIn(0, 60)
        } else {
            currentOffsetPercent
        }
        currentLandscapeHorizontalPercent = prefs.getInt("landscape_horizontal_percent", 50).coerceIn(0, 100)
        currentBlurPercent = prefs.getInt("blur_strength_percent", 100).coerceIn(20, 100)
        currentHomeBlurPercent = if (prefs.contains("home_blur_strength_percent")) {
            prefs.getInt("home_blur_strength_percent", currentBlurPercent).coerceIn(20, 100)
        } else {
            currentBlurPercent
        }
        currentLockEdgeSoftnessPercent = prefs.getInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35).coerceIn(0, 100)
        currentHomeEdgeSoftnessPercent = BlurVideoWallpaperService.resolveHomeEdgeSoftnessPercent(prefs)
        currentBgToneBalancePercent = (BlurVideoWallpaperService.resolveBgToneBalance(prefs) * 100f).roundToInt().coerceIn(0, 100)
        currentProgressiveFarBlur = prefs.getBoolean("progressive_far_blur_enabled", false)
        currentForceSquareCover = prefs.getBoolean("force_square_cover", false)
        currentExpansionPercent = prefs.getInt("cover_expansion_percent", 0).coerceIn(0, 100)
        currentHomeExpansionPercent = if (prefs.contains("home_cover_expansion_percent")) {
            prefs.getInt("home_cover_expansion_percent", currentExpansionPercent).coerceIn(0, 100)
        } else {
            currentExpansionPercent
        }
        currentDimPercent = prefs.getInt("cover_dim_percent", 0).coerceIn(0, 40)
        currentClockGradient = prefs.getBoolean("clock_top_gradient", false)
        currentBottomGradient = prefs.getBoolean("bottom_footer_gradient", false)
        currentTintedGradients = prefs.getBoolean("tinted_edge_gradients", false)
        currentFilmGrainEnabled = prefs.getBoolean(BlurVideoWallpaperService.KEY_FILM_GRAIN_ENABLED, false)
        currentGyroParallaxEnabled = hasGyroscope &&
                prefs.getBoolean(BlurVideoWallpaperService.KEY_GYRO_PARALLAX_ENABLED, false)
        currentGyroParallaxIntensity = prefs.getInt(
            BlurVideoWallpaperService.KEY_GYRO_PARALLAX_INTENSITY,
            0
        ).coerceIn(0, 2)
        currentStaticZoomEnabled = prefs.getBoolean("static_cover_zoom_enabled", false)
        currentCoverZoomOnAnimated = prefs.getBoolean(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, false)
        currentStaticZoomCycleSec = prefs.getInt("static_cover_zoom_cycle_sec", 12).let {
            if (it in listOf(8, 12, 18)) it else 12
        }
        currentStaticZoomIntensityPercent = prefs.getInt("static_cover_zoom_intensity_percent", 6).let {
            if (it in listOf(6, 8, 10)) it else 6
        }
        currentHomeBlurBrightness = prefs.getInt("home_blur_brightness_percent", 82).coerceIn(40, 100)
        currentHomeBlurStyle = if (prefs.contains(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE)) {
            prefs.getInt(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, 0).coerceIn(0, 4)
        } else {
            if (prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, false)) 1 else 0
        }
        currentHomeBlurFluidSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED,
            1
        ).coerceIn(0, 2)
        currentHomeBlurFluidFrosted = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED,
            false
        )
        currentLockStaticFluidBg = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG,
            false
        )
        currentLockStaticBgStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE,
            0
        ).coerceIn(0, 3)
        currentLockStaticFluidSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED,
            1
        ).coerceIn(0, 2)
        currentLockStaticFluidFrosted = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED,
            false
        )
        currentLockFluidOnAnimated = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED,
            false
        )
        currentHomeCoverFluidBg = BlurVideoWallpaperService.resolveHomeCoverFluidBg(prefs)
        currentHomeCoverBgStyle = BlurVideoWallpaperService.resolveHomeCoverBgStyle(prefs)
        currentHomeCoverFluidSpeed = BlurVideoWallpaperService.resolveHomeCoverFluidSpeed(prefs)
        currentHomeCoverFluidFrosted = BlurVideoWallpaperService.resolveHomeCoverFluidFrosted(prefs)
        currentHomeCoverFluidOnAnimated = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED,
            false
        )
        currentTrackTransitionStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE,
            0
        ).coerceIn(0, 7)
        currentTrackTransitionRandom = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM,
            false
        )
        lastPreviewRandomStyle = -1
        currentTrackTransitionSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED,
            1
        ).coerceIn(0, 2)
        currentNightDimmerMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE,
            0
        ).coerceIn(0, 2)
        currentNightDimmerExtra = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA,
            20
        ).coerceIn(10, 45)
        currentNightDimmerStartMin = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN,
            1320
        ).coerceIn(0, 1439)
        currentNightDimmerEndMin = prefs.getInt(
            BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN,
            360
        ).coerceIn(0, 1439)
        currentAnimationFpsCap = prefs.getInt(
            BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP,
            1
        ).coerceIn(0, 2)
        currentShowTrackMetadata = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA,
            false
        )
        currentMetadataScreenTarget = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET,
            0
        ).coerceIn(0, 2)
        val legacyMetadataVerticalPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT,
            78
        ).coerceIn(0, 100)
        currentMetadataLockVerticalPercent = if (prefs.contains(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT)) {
            prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, legacyMetadataVerticalPercent).coerceIn(0, 100)
        } else {
            legacyMetadataVerticalPercent
        }
        currentMetadataHomeVerticalPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT,
            22
        ).coerceIn(0, 100)
        currentMetadataAlignment = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT,
            1
        ).coerceIn(0, 2)
        currentMetadataTextSizePercent = BlurVideoWallpaperService.normalizeTextSizePercent(
            prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 100)
        )
        currentMetadataWidthPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT,
            100
        ).coerceIn(40, 100)
        currentMetadataFontStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE,
            0
        ).coerceIn(0, 6)
        currentMetadataAnimation = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_ANIMATION,
            0
        ).coerceIn(0, 2)
        BlurVideoWallpaperService.migrateGlowScaleIfNeeded(prefs)
        currentMetadataColorMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE,
            0
        ).coerceIn(0, 2)
        currentMetadataCustomColor = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR,
            Color.WHITE
        )
        currentMetadataTextColorMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE,
            0
        ).coerceIn(0, 3)
        currentMetadataTextColorSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED,
            1
        ).coerceIn(0, 3)
        currentMetadataCustomColors[0] = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
        ) or (0xFF shl 24)
        currentMetadataCustomColors[1] = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
        ) or (0xFF shl 24)
        currentMetadataCustomColors[2] = prefs.getInt(
            BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
        ) or (0xFF shl 24)
        activeMetadataCustomSlot = 0
        currentMetadataGlowMode = BlurVideoWallpaperService.resolveMetadataGlowMode(prefs)
        currentShowSyncedLyrics = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS,
            false
        )
        currentLyricsScreenTarget = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET,
            0
        ).coerceIn(0, 2)
        currentLyricsLayoutLines = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES,
            2
        ).let { if (it in 1..3) it else 2 }
        currentLyricsSyncMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE,
            0
        ).coerceIn(0, 1)
        currentLyricsSyllableAnim = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM,
            0
        ).coerceIn(0, 1)
        currentLyricsOffsetMs = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS,
            0
        ).coerceIn(-1500, 1500)
        currentLyricsLockVerticalPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT,
            76
        ).coerceIn(0, 100)
        currentLyricsHomeVerticalPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT,
            22
        ).coerceIn(0, 100)
        currentLyricsHideMetadata = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA,
            true
        )
        currentLyricsRomanize = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE,
            false
        )
        currentLyricsAlignment = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT,
            1
        ).coerceIn(0, 2)
        currentLyricsTextSizePercent = BlurVideoWallpaperService.normalizeTextSizePercent(
            prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, 100)
        )
        currentLyricsWidthPercent = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT,
            100
        ).coerceIn(40, 100)
        currentLyricsFontStyle = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE,
            0
        ).coerceIn(0, 6)
        currentLyricsColorMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE,
            0
        ).coerceIn(0, 2)
        currentLyricsCustomColor = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR,
            Color.WHITE
        ) or (0xFF shl 24)
        currentLyricsTextColorMode = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE,
            0
        ).coerceIn(0, 3)
        currentLyricsTextColorSpeed = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED,
            1
        ).coerceIn(0, 3)
        currentLyricsCustomColors[0] = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
        ) or (0xFF shl 24)
        currentLyricsCustomColors[1] = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
        ) or (0xFF shl 24)
        currentLyricsCustomColors[2] = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
        ) or (0xFF shl 24)
        activeLyricsCustomSlot = 0
        currentLyricsGlowMode = BlurVideoWallpaperService.resolveLyricsGlowMode(prefs)
        currentCacheLimitMb = prefs.getInt(
            BlurVideoWallpaperService.KEY_ARTWORK_CACHE_LIMIT_MB,
            200
        ).let { if (it in listOf(200, 1024, 5120)) it else 200 }
        savedUpdateNotif = prefs.getBoolean("update_notifications_enabled", false) && hasPostNotificationsPermission()

        currentSearchMode = if (prefs.contains("search_mode")) {
            prefs.getInt("search_mode", 0).coerceIn(0, 2)
        } else if (prefs.getBoolean("offline_only_mode", false)) {
            2
        } else {
            0
        }

        currentAnimatedCoversMode = BlurVideoWallpaperService.resolveAnimatedCoversMode(prefs)
        savedPauseOnBatterySaver = prefs.getBoolean("pause_on_battery_saver", true)
        savedKeepLastCover = prefs.getBoolean("keep_last_cover_on_pause", false)
        savedPauseCoverOnMusicPause = prefs.getBoolean(
            BlurVideoWallpaperService.KEY_PAUSE_COVER_ON_MUSIC_PAUSE,
            false
        )
        currentPauseDelaySec = prefs.getInt("pause_delay_seconds", 5).let {
            if (it in listOf(1, 5, 30, 60)) it else 5
        }
        currentHomeUseAlbumBlur = prefs.getBoolean("home_use_album_blur", false)
        currentLockscreenOnly = prefs.getBoolean("lockscreen_only_mode", false)
        if (currentHomeUseAlbumBlur && currentLockscreenOnly) {
            currentLockscreenOnly = false
            prefs.edit().putBoolean("lockscreen_only_mode", false).apply()
        }
        savedPixelColors = prefs.getBoolean("pixel_dynamic_colors", false)
        currentAodBrightnessPercent = AodPreferences.sanitizeBrightnessPercent(
            prefs.getInt(AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT, AodPreferences.DEFAULT_BRIGHTNESS_PERCENT)
        )
        currentAppVersion = getInstalledVersionName()
    }


    private fun getLockStaticBgStyleOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.lock_static_bg_style_fluid)),
        Pair(1, getString(R.string.lock_static_bg_style_spin)),
        Pair(2, getString(R.string.lock_static_bg_style_aurora)),
        Pair(3, getString(R.string.lock_static_bg_style_orbs))
    )

    private fun getFluidScopeOptions(): List<Pair<Boolean, String>> = listOf(
        Pair(false, getString(R.string.fluid_scope_static_only)),
        Pair(true, getString(R.string.fluid_scope_static_and_animated))
    )

    private fun getLockFluidSpeedOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.home_blur_fluid_speed_slow)),
        Pair(1, getString(R.string.home_blur_fluid_speed_medium)),
        Pair(2, getString(R.string.home_blur_fluid_speed_dynamic))
    )

    private fun getMetadataAlignmentOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.metadata_align_left)),
        Pair(1, getString(R.string.metadata_align_center)),
        Pair(2, getString(R.string.metadata_align_right))
    )

    private fun getMetadataFontOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.metadata_font_sans)),
        Pair(1, getString(R.string.metadata_font_light)),
        Pair(2, getString(R.string.metadata_font_serif)),
        Pair(3, getString(R.string.metadata_font_serif_italic)),
        Pair(4, getString(R.string.metadata_font_condensed)),
        Pair(5, getString(R.string.metadata_font_mono)),
        Pair(6, getString(R.string.metadata_font_vinyl))
    )

    private fun getTextColorModeOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.text_color_mode_white)),
        Pair(1, getString(R.string.text_color_mode_rgb)),
        Pair(2, getString(R.string.text_color_mode_custom)),
        Pair(3, getString(R.string.text_color_mode_cover3))
    )

    private fun getTextColorSpeedOptions(): List<Pair<Int, String>> = listOf(
        Pair(BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC, getString(R.string.text_color_speed_static)),
        Pair(0, getString(R.string.text_color_speed_slow)),
        Pair(1, getString(R.string.text_color_speed_medium)),
        Pair(2, getString(R.string.text_color_speed_fast))
    )

    private fun getQuickMetaColors(): List<Int> = listOf(
        Color.parseColor("#FF6B9D"),
        Color.parseColor("#A66CFF"),
        Color.parseColor("#5CE1E6"),
        Color.parseColor("#FFD166"),
        Color.parseColor("#80ED99"),
        Color.parseColor("#FF8C6B"),
        Color.parseColor("#8ECAE6"),
        Color.parseColor("#FFFFFF")
    )

    private fun getGlowModeOptions(): List<Pair<Int, String>> = listOf(
        Pair(0, getString(R.string.glow_mode_off)),
        Pair(1, getString(R.string.glow_mode_subtle)),
        Pair(2, getString(R.string.glow_mode_medium)),
        Pair(3, getString(R.string.glow_mode_intense))
    )

    private fun updatePresetButtonsHighlight() {
        for ((preset, tv) in presetButtons) {
            val expectedGyro = preset.gyroParallax && hasGyroscope
            val isMatch = currentOffsetPercent == preset.topOffset &&
                    currentHomeOffsetPercent == preset.homeTopOffset &&
                    currentBlurPercent == preset.blurStrength &&
                    currentHomeBlurPercent == preset.homeBlurStrength &&
                    currentBgToneBalancePercent == preset.bgToneBalancePercent &&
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

            styleM3ChipPill(tv, isMatch)
        }
    }

    private fun updatePreviewModePills(animate: Boolean = true) {
        val idx = when {
            isPreviewAodMode -> 2
            isPreviewHomeMode -> 1
            else -> 0
        }
        previewSegmentedBar?.selectIndex(idx, animate = animate)
    }

    private fun refreshLivePreview() {
        updatePreviewModePills()
        livePreviewStage?.updateParams(
            lockTopOffsetPercent = currentOffsetPercent,
            homeTopOffsetPercent = currentHomeOffsetPercent,
            lockBlurPercent = currentBlurPercent,
            homeBlurPercent = currentHomeBlurPercent,
            lockEdgeSoftnessPercent = currentLockEdgeSoftnessPercent,
            homeEdgeSoftnessPercent = currentHomeEdgeSoftnessPercent,
            bgToneBalancePercent = currentBgToneBalancePercent,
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
            homeBlurStyle = currentHomeBlurStyle,
            homeBlurFluidFrosted = currentHomeBlurFluidFrosted,
            lockStaticFluidBg = currentLockStaticFluidBg,
            lockStaticBgStyle = currentLockStaticBgStyle,
            lockStaticFluidFrosted = currentLockStaticFluidFrosted,
            homeCoverFluidBg = currentHomeCoverFluidBg,
            homeCoverBgStyle = currentHomeCoverBgStyle,
            homeCoverFluidFrosted = currentHomeCoverFluidFrosted,
            showTrackMetadata = currentShowTrackMetadata,
            metadataScreenTarget = currentMetadataScreenTarget,
            metadataLockVerticalPercent = currentMetadataLockVerticalPercent,
            metadataHomeVerticalPercent = currentMetadataHomeVerticalPercent,
            metadataAlignment = currentMetadataAlignment,
            metadataTextSizePercent = currentMetadataTextSizePercent,
            metadataWidthPercent = currentMetadataWidthPercent,
            metadataFontStyle = currentMetadataFontStyle,
            metadataAnimation = currentMetadataAnimation,
            metadataColorMode = currentMetadataColorMode,
            metadataCustomColor = currentMetadataCustomColor,
            metadataTextColorMode = currentMetadataTextColorMode,
            metadataTextColorSpeed = currentMetadataTextColorSpeed,
            metadataCustomColor1 = currentMetadataCustomColors[0],
            metadataCustomColor2 = currentMetadataCustomColors[1],
            metadataCustomColor3 = currentMetadataCustomColors[2],
            metadataGlowMode = currentMetadataGlowMode,
            showSyncedLyrics = currentShowSyncedLyrics,
            lyricsScreenTarget = currentLyricsScreenTarget,
            lyricsLayoutLines = currentLyricsLayoutLines,
            lyricsSyncMode = currentLyricsSyncMode,
            lyricsSyllableAnim = currentLyricsSyllableAnim,
            lyricsLockVerticalPercent = currentLyricsLockVerticalPercent,
            lyricsHomeVerticalPercent = currentLyricsHomeVerticalPercent,
            lyricsHideMetadata = currentLyricsHideMetadata,
            lyricsAlignment = currentLyricsAlignment,
            lyricsTextSizePercent = currentLyricsTextSizePercent,
            lyricsWidthPercent = currentLyricsWidthPercent,
            lyricsFontStyle = currentLyricsFontStyle,
            lyricsColorMode = currentLyricsColorMode,
            lyricsCustomColor = currentLyricsCustomColor,
            lyricsTextColorMode = currentLyricsTextColorMode,
            lyricsTextColorSpeed = currentLyricsTextColorSpeed,
            lyricsCustomColor1 = currentLyricsCustomColors[0],
            lyricsCustomColor2 = currentLyricsCustomColors[1],
            lyricsCustomColor3 = currentLyricsCustomColors[2],
            lyricsGlowMode = currentLyricsGlowMode,
            homeBlurBrightnessPercent = currentHomeBlurBrightness,
            lockscreenOnlyMode = currentLockscreenOnly,
            isAodMode = isPreviewAodMode,
            aodBrightnessPercent = currentAodBrightnessPercent
        )
    }

    private fun updateTintedGradientsVisibility() {
        val showTinted = currentClockGradient || currentBottomGradient
        tintedGradientsContainer?.visibility = if (showTinted) View.VISIBLE else View.GONE
    }

    private fun triggerTransitionPreviewDemo() {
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


    private fun initRootAndAmbientLayer(isLiquidGlass: Boolean): RootLayoutBundle {
        // =========================================================================
        // CONTAINER RAIZ (TOPO FIXO + CONTEÚDO ROLÁVEL POR ABAS)
        // =========================================================================
        val rootWrapper = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(palette.bg)
        }
        rootWrapperRef = rootWrapper

        liquidGlassContainers.clear()
        scrollGlassContainers.clear()
        sharedAmbientBackdrop?.release()
        if (isLiquidGlass) {
            val sharedBg = SharedAmbientGlassBackdrop(palette).apply {
                rootView = rootWrapper
            }
            sharedAmbientBackdrop = sharedBg
            rootWrapper.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val w = right - left
                val h = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if (w > 1 && h > 1 && (w != oldW || h != oldH || sharedBg.getShader() == null)) {
                    if (sharedBg.updateSizeIfNeeded(w, h, createAmbientFallbackGradient())) {
                        invalidateAllLiquidGlassViews()
                    }
                }
            }
            val ambLayer = FrameLayout(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(palette.bg)
            }
            val backdrop = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = createAmbientFallbackGradient()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        setRenderEffect(RenderEffect.createBlurEffect(55f, 55f, Shader.TileMode.CLAMP))
                    } catch (_: Throwable) {}
                }
            }
            ambientBackdropView = backdrop

            val scrim = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                background = GradientDrawable(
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
            }
            ambientScrimView = scrim

            ambLayer.addView(backdrop)
            ambLayer.addView(scrim)
            ambientLayer = ambLayer
            rootWrapper.addView(ambLayer)
        } else {
            sharedAmbientBackdrop = null
            ambientLayer = null
            ambientBackdropView = null
            ambientScrimView = null
        }

        val mainRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(if (isLiquidGlass) Color.TRANSPARENT else palette.bg)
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
            setPadding(dp(18), dp(4), dp(18), dp(96))
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootWrapper) { _, insets ->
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
                sysBars.bottom + dp(96)
            )
            floatingNavBarRef?.let { bar ->
                (bar.layoutParams as? FrameLayout.LayoutParams)?.let { blp ->
                    blp.bottomMargin = sysBars.bottom + dp(14)
                    bar.layoutParams = blp
                }
            }
            bottomScrollEdgeBlurView?.let { bottomBlur ->
                (bottomBlur.layoutParams as? FrameLayout.LayoutParams)?.let { elp ->
                    elp.height = dp(76) + sysBars.bottom
                    bottomBlur.layoutParams = elp
                }
            }
            insets
        }

        return RootLayoutBundle(
            rootWrapper = rootWrapper,
            mainRoot = mainRoot,
            fixedTopContainer = fixedTopContainer,
            contentScrollView = contentScrollView,
            scrollInnerLayout = scrollInnerLayout
        )
    }


    private fun buildTopHeaderAndPreview(fixedTopContainer: LinearLayout, isLiquidGlass: Boolean) {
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
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val appTitleTv = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val versionTv = TextView(this).apply {
            text = "v$currentAppVersion"
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassPillBg else palette.toggleRowBg,
                dp(99).toFloat(),
                drawInnerSheen = false
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(8)
            }
        }

        titleGroup.addView(appTitleTv)
        titleGroup.addView(versionTv)

        val gearBtn = GearIconView(this, palette.secondaryText).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            val gearBg = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassPillBg else palette.toggleRowBg,
                dp(99).toFloat(),
                drawInnerSheen = true
            )
            background = createTonalRipple(gearBg)
            setOnClickListener {
                showSettingsMenuDialog(currentThemeMode, currentUiStyle, currentAppVersion)
            }
        }

        headerRow.addView(titleGroup)
        headerRow.addView(gearBtn)
        fixedTopContainer.addView(headerRow)

        // =========================================================================
        // 2. CARD DE PRÉVIA AO VIVO FIXA NO TOPO
        // =========================================================================
        val previewCard = LiquidGlassLinearLayout(
            context = this,
            palette = palette,
            initialCornerRadiusPx = dp(24).toFloat(),
            initialTintColor = if (isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
        ).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            sharedAmbientBackdrop = this@MainActivity.sharedAmbientBackdrop
            if (isLiquidGlass) {
                liquidGlassContainers.add(this)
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
                if (isPreviewAodMode) return@setOnClickListener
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

        val previewToggleBar = M3SegmentedBar(
            context = this,
            labels = listOf(
                getString(R.string.tab_lockscreen),
                getString(R.string.tab_home),
                getString(R.string.tab_aod)
            ),
            containerBgColor = if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
            indicatorColor = palette.accentSoft,
            selectedTextColor = palette.accentSoftText,
            unselectedTextColor = palette.secondaryText,
            rippleColor = withAlpha(palette.accent, 0.14f),
            textSizeSp = 12f,
            itemHorizontalPaddingDp = 12,
            itemVerticalPaddingDp = 6,
            equalWidth = false,
            initialIndex = when {
                isPreviewAodMode -> 2
                isPreviewHomeMode -> 1
                else -> 0
            },
            palette = palette,
            sharedAmbientBackdrop = sharedAmbientBackdrop,
            floatingPillStyle = false
        ) { idx ->
            val wantAod = (idx == 2)
            val wantHome = (idx == 1)
            if (isPreviewAodMode != wantAod || isPreviewHomeMode != wantHome) {
                isPreviewAodMode = wantAod
                isPreviewHomeMode = wantHome
                refreshLivePreview()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
            }
        }
        previewSegmentedBar = previewToggleBar
        previewToggleBarRef = previewToggleBar

        previewCard.addView(previewLabelTv)
        previewCard.addView(previewStage)
        previewCard.addView(previewToggleBar)
        fixedTopContainer.addView(previewCard)
        fixedTopContainer.addView(createSpacer(10))

    }


    private fun buildStatusBarCard(fixedTopContainer: LinearLayout, isLiquidGlass: Boolean) {
        // =========================================================================
        // 3. PAINEL DE STATUS EM TEMPO REAL + BOTÃO CTA PRINCIPAL
        // =========================================================================
        val statusBarCard = LiquidGlassLinearLayout(
            context = this,
            palette = palette,
            initialCornerRadiusPx = dp(22).toFloat(),
            initialTintColor = if (isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(8))
            sharedAmbientBackdrop = this@MainActivity.sharedAmbientBackdrop
            if (isLiquidGlass) {
                liquidGlassContainers.add(this)
            }
        }

        serviceStatusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = createTonalRipple(
                content = null,
                mask = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(16).toFloat()
                }
            )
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

        val btnConfigureBg = GradientDrawable().apply {
            setColor(palette.accentSoft)
            cornerRadius = dp(99).toFloat()
        }
        val btnConfigureWallpaper = Button(this).apply {
            text = getString(R.string.btn_configure_wallpaper)
            isAllCaps = false
            setTextColor(palette.accentSoftText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            background = createTonalRipple(btnConfigureBg)
            stateListAnimator = null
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
            attachPressMorph(this, btnConfigureBg, dp(99).toFloat(), dp(14).toFloat())
            setOnClickListener { openLiveWallpaperPicker() }
        }

        statusBarCard.addView(serviceStatusPill)
        statusBarCard.addView(btnConfigureWallpaper)
        fixedTopContainer.addView(statusBarCard)
    }


    private fun applyActiveTab(index: Int, syncPreview: Boolean = true, animateBar: Boolean = true) {
        activeTabIndex = index.coerceIn(0, 4)
        floatingNavBarRef?.selectIndex(activeTabIndex, animate = animateBar)
        tabContainers.forEachIndexed { i, container ->
            container.visibility = if (i == activeTabIndex) View.VISIBLE else View.GONE
        }
        if (syncPreview) {
            when (activeTabIndex) {
                0 -> {
                    isPreviewAodMode = false
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
                1 -> {
                    isPreviewAodMode = false
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
                4 -> {
                    isPreviewAodMode = true
                    refreshLivePreview()
                }
            }
        }
        val scrollView = contentScrollViewRef
        scrollView?.scrollTo(0, 0)
        if (isLiquidGlassUi) {
            scrollView?.post {
                invalidateVisibleScrollGlassContainers()
                scrollEdgeBlurView?.refreshEdgeState()
                bottomScrollEdgeBlurView?.refreshEdgeState()
                floatingNavBarRef?.invalidateBackdrop()
            }
        }
    }


    private fun buildFloatingNavBar(contentScrollView: ScrollView, isLiquidGlass: Boolean): FloatingNavPillBar {
        val tabLabels = listOf(
            getString(R.string.tab_lockscreen),
            getString(R.string.tab_home),
            getString(R.string.tab_media),
            getString(R.string.tab_system),
            getString(R.string.tab_aod)
        )
        val floatingNavBar = FloatingNavPillBar(
            context = this,
            palette = palette,
            labels = tabLabels,
            initialIndex = activeTabIndex,
            backdropSource = ambientLayer,
            sharedAmbientBackdrop = sharedAmbientBackdrop,
            liveBackdropOverlaySource = if (isLiquidGlass) contentScrollView else null
        ) { idx ->
            if (activeTabIndex != idx) {
                applyActiveTab(idx, syncPreview = true, animateBar = true)
            } else if (idx == 0 && (isPreviewHomeMode || isPreviewAodMode)) {
                isPreviewAodMode = false
                isPreviewHomeMode = false
                refreshLivePreview()
            } else if (idx == 1 && (!isPreviewHomeMode || isPreviewAodMode)) {
                isPreviewAodMode = false
                isPreviewHomeMode = true
                refreshLivePreview()
            } else if (idx == 4 && !isPreviewAodMode) {
                isPreviewAodMode = true
                refreshLivePreview()
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(14)
            }
        }
        val badgesOverlay = WhatsNewUi.NavBarBadgesOverlayView(
            context = this,
            palette = palette,
            tabIds = WhatsNewCatalog.TAB_ORDER
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        }
        floatingNavBar.addView(badgesOverlay)
        navBarBadgesOverlay = badgesOverlay
        floatingNavBarRef = floatingNavBar
        return floatingNavBar
    }

    private fun refreshAccordionSummaries() {
        // 1 — Capa e Enquadramento
        val ratioLabel = if (currentForceSquareCover) "1:1" else "3:4"
        accCoverFramingRef?.summaryTv?.text = getString(
            R.string.summary_cover_framing,
            ratioLabel,
            currentOffsetPercent,
            currentExpansionPercent
        )

        // 2 — Fundo e Blur
        val bgBlurBaseSummary = if (currentLockStaticFluidBg) {
            val styleName = when (currentLockStaticBgStyle) {
                1 -> getString(R.string.lock_static_bg_style_spin)
                2 -> getString(R.string.lock_static_bg_style_aurora)
                3 -> getString(R.string.lock_static_bg_style_orbs)
                else -> getString(R.string.lock_static_bg_style_fluid)
            }
            if (currentLockStaticFluidFrosted) {
                getString(
                    R.string.summary_bg_blur_three,
                    currentBlurPercent,
                    styleName,
                    getString(R.string.summary_frosted)
                )
            } else {
                getString(R.string.summary_bg_blur_two, currentBlurPercent, styleName)
            }
        } else {
            val mirroredLabel = getString(R.string.summary_mirrored)
            if (currentProgressiveFarBlur) {
                getString(
                    R.string.summary_bg_blur_three,
                    currentBlurPercent,
                    mirroredLabel,
                    getString(R.string.summary_progressive_short)
                )
            } else {
                getString(R.string.summary_bg_blur_two, currentBlurPercent, mirroredLabel)
            }
        }
        accBgBlurRef?.summaryTv?.text = when {
            currentBgToneBalancePercent < 50 -> "$bgBlurBaseSummary • ${getString(R.string.bg_tone_dark)} ${currentBgToneBalancePercent}%"
            currentBgToneBalancePercent > 50 -> "$bgBlurBaseSummary • ${getString(R.string.bg_tone_cover_color)} ${currentBgToneBalancePercent}%"
            else -> bgBlurBaseSummary
        }

        // 3 — Luz, Sombras e Dimmer
        val shadowsStatus = when {
            !currentClockGradient && !currentBottomGradient -> getString(R.string.summary_off)
            currentTintedGradients -> getString(R.string.summary_shadows_tinted)
            else -> getString(R.string.summary_on)
        }
        val nightStatus = when (currentNightDimmerMode) {
            1 -> getString(R.string.night_dimmer_system_dark)
            2 -> getString(R.string.night_dimmer_schedule)
            else -> getString(R.string.summary_off)
        }
        accLightShadowsRef?.summaryTv?.text = getString(
            R.string.summary_light_shadows,
            currentDimPercent,
            shadowsStatus,
            nightStatus
        )

        // 4 — Animações e Movimento
        val transitionName = if (currentTrackTransitionRandom) {
            getString(R.string.transition_style_random)
        } else {
            when (currentTrackTransitionStyle) {
                1 -> getString(R.string.transition_style_blur)
                2 -> getString(R.string.transition_style_slide)
                3 -> getString(R.string.transition_style_organic)
                4 -> getString(R.string.transition_style_iris)
                5 -> getString(R.string.transition_style_prism)
                6 -> getString(R.string.transition_style_rack_focus)
                7 -> getString(R.string.transition_style_ripple)
                else -> getString(R.string.transition_style_fade)
            }
        }
        val zoomStatus = if (currentStaticZoomEnabled) getString(R.string.summary_on) else getString(R.string.summary_off)
        val parallaxStatus = if (currentGyroParallaxEnabled) getString(R.string.summary_on) else getString(R.string.summary_off)
        accAnimMotionRef?.summaryTv?.text = getString(
            R.string.summary_anim_motion,
            transitionName,
            zoomStatus,
            parallaxStatus
        )

        // 5 — Metadados
        accMetadataRef?.summaryTv?.text = if (!currentShowTrackMetadata) {
            getString(R.string.night_dimmer_off)
        } else {
            val targetLabel = when (currentMetadataScreenTarget) {
                1 -> getString(R.string.lyrics_target_home)
                2 -> getString(R.string.lyrics_target_both)
                else -> getString(R.string.lyrics_target_lock)
            }
            val alignLabel = when (currentMetadataAlignment) {
                0 -> getString(R.string.metadata_align_left)
                2 -> getString(R.string.metadata_align_right)
                else -> getString(R.string.metadata_align_center)
            }
            val fontLabel = when (currentMetadataFontStyle) {
                1 -> getString(R.string.metadata_font_light)
                2 -> getString(R.string.metadata_font_serif)
                3 -> getString(R.string.metadata_font_serif_italic)
                4 -> getString(R.string.metadata_font_condensed)
                5 -> getString(R.string.metadata_font_mono)
                6 -> getString(R.string.metadata_font_vinyl)
                else -> getString(R.string.metadata_font_sans)
            }
            getString(R.string.summary_metadata_active_target, targetLabel, alignLabel, fontLabel)
        }

        // 6 — Letras Sincronizadas
        accLyricsRef?.summaryTv?.text = if (!currentShowSyncedLyrics) {
            getString(R.string.night_dimmer_off)
        } else {
            val targetLabel = when (currentLyricsScreenTarget) {
                1 -> getString(R.string.lyrics_target_home)
                2 -> getString(R.string.lyrics_target_both)
                else -> getString(R.string.lyrics_target_lock)
            }
            val linesLabel = when (currentLyricsLayoutLines) {
                1 -> getString(R.string.lyrics_lines_1)
                3 -> getString(R.string.lyrics_lines_3)
                else -> getString(R.string.lyrics_lines_2)
            }
            val syncLabel = if (currentLyricsSyncMode == 1) {
                getString(R.string.lyrics_sync_syllable_short)
            } else {
                getString(R.string.lyrics_sync_line_short)
            }
            if (currentLyricsOffsetMs != 0) {
                val sign = if (currentLyricsOffsetMs > 0) "+" else ""
                val offsetText = "$sign${currentLyricsOffsetMs} ms"
                getString(R.string.summary_lyrics_active_offset, targetLabel, linesLabel, syncLabel, offsetText)
            } else {
                getString(R.string.summary_lyrics_active, targetLabel, linesLabel, syncLabel)
            }
        }
    }

    private fun buildLockTab(tabLockContainer: LinearLayout, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // =========================================================================
        // ABA 1: BLOQUEIO (PRESETS + 5 ACORDEÕES COM RESUMO DINÂMICO + RESET)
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

        // Os 5 acordeões da aba Bloqueio em Connected Grouped List (iniciam recolhidos)
        val accCoverFraming = createAccordionCard(
            title = getString(R.string.accordion_cover_framing_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.TOP,
            accordionId = "acc_cover_framing"
        )
        val accBgBlur = createAccordionCard(
            title = getString(R.string.accordion_bg_blur_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.MIDDLE,
            accordionId = "acc_bg_blur"
        )
        val accLightShadows = createAccordionCard(
            title = getString(R.string.accordion_light_shadows_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.MIDDLE,
            accordionId = "acc_light_shadows"
        )
        val accAnimMotion = createAccordionCard(
            title = getString(R.string.accordion_anim_motion_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.MIDDLE,
            accordionId = "acc_anim_motion"
        )
        val accMetadata = createAccordionCard(
            title = getString(R.string.accordion_metadata_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.MIDDLE,
            accordionId = "acc_metadata"
        )
        val accLyrics = createAccordionCard(
            title = getString(R.string.accordion_lyrics_title),
            initialSummary = "",
            initiallyExpanded = false,
            groupPosition = AccordionGroupPosition.BOTTOM,
            accordionId = "acc_lyrics"
        )

        accCoverFramingRef = accCoverFraming
        accBgBlurRef = accBgBlur
        accLightShadowsRef = accLightShadows
        accAnimMotionRef = accAnimMotion
        accMetadataRef = accMetadata
        accLyricsRef = accLyrics

        buildLockFramingAccordion(accCoverFraming, prefs)
        buildLockBlurAccordion(accBgBlur, prefs, isLiquidGlass)
        buildLockLightAccordion(accLightShadows, prefs, isLiquidGlass)
        buildLockMotionAccordion(accAnimMotion, prefs, isLiquidGlass)
        buildLockMetadataAccordion(accMetadata, prefs, isLiquidGlass)
        buildLockLyricsAccordion(accLyrics, prefs, isLiquidGlass)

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
                setOnClickListener { applyVisualPreset(preset, prefs) }
            }
            presetButtons.add(Pair(preset, pill))
            presetsRow.addView(pill)
        }

        val btnResetOffset = createSecondaryButton(getString(R.string.btn_reset_pos)).apply {
            setOnClickListener { resetLockAndHomeDefaults(prefs) }
        }

        tabLockContainer.addView(presetsCard)
        tabLockContainer.addView(createSpacer(10))
        tabLockContainer.addView(accCoverFraming.container)
        tabLockContainer.addView(createSpacer(3))
        tabLockContainer.addView(accBgBlur.container)
        tabLockContainer.addView(createSpacer(3))
        tabLockContainer.addView(accLightShadows.container)
        tabLockContainer.addView(createSpacer(3))
        tabLockContainer.addView(accAnimMotion.container)
        tabLockContainer.addView(createSpacer(3))
        tabLockContainer.addView(accMetadata.container)
        tabLockContainer.addView(createSpacer(3))
        tabLockContainer.addView(accLyrics.container)
        tabLockContainer.addView(createSpacer(14))
        tabLockContainer.addView(btnResetOffset)
    }


    private fun buildLockFramingAccordion(accCoverFraming: AccordionCard, prefs: SharedPreferences) {
        // --- Controles do Acordeão 1: Capa e Enquadramento ---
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
            refreshAccordionSummaries()
        }

        val lockOffsetCard = createSliderCard(
            title = getString(R.string.slider_lock_offset_title),
            subtitle = getString(R.string.slider_lock_offset_sub),
            min = 0,
            max = 60,
            initialValue = currentOffsetPercent,
            useCardBackground = false,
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
                refreshAccordionSummaries()
            }
            refreshLivePreview()
        }

        val expandCard = createSliderCard(
            title = getString(R.string.slider_expand_title),
            subtitle = getString(R.string.slider_expand_sub),
            min = 0,
            max = 100,
            initialValue = currentExpansionPercent,
            useCardBackground = false,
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
                refreshAccordionSummaries()
            }
        }

        val landscapePosCard = createSliderCard(
            title = getString(R.string.slider_landscape_offset_title),
            subtitle = getString(R.string.slider_landscape_offset_sub),
            min = 0,
            max = 100,
            initialValue = currentLandscapeHorizontalPercent,
            useCardBackground = false
        ) { value, fromUser ->
            currentLandscapeHorizontalPercent = value
            if (fromUser) {
                prefs.edit().putInt("landscape_horizontal_percent", value).apply()
                notifySettingsChanged()
            }
        }

        accCoverFraming.contentContainer.addView(forceSquareRow.container)
        accCoverFraming.contentContainer.addView(createThinDivider())
        accCoverFraming.contentContainer.addView(lockOffsetCard.container)
        accCoverFraming.contentContainer.addView(createThinDivider())
        accCoverFraming.contentContainer.addView(expandCard.container)
        accCoverFraming.contentContainer.addView(createThinDivider())
        accCoverFraming.contentContainer.addView(landscapePosCard.container)

        presetApplyUiCallbacks.add { preset, _ ->
            lockOffsetCard.seekBar.progress = preset.topOffset
            lockOffsetCard.valueTv.text = "${preset.topOffset}%"
            expandCard.seekBar.progress = preset.coverExpansion
            expandCard.valueTv.text = "${preset.coverExpansion}%"
            forceSquareRow.switchView.setChecked(preset.forceSquareCover, animate = true)
        }
        resetUiCallbacks.add {
            lockOffsetCard.seekBar.progress = 20
            lockOffsetCard.valueTv.text = "20%"
            landscapePosCard.seekBar.progress = 50
            landscapePosCard.valueTv.text = "50%"
            expandCard.seekBar.progress = 0
            expandCard.valueTv.text = "0%"
            forceSquareRow.switchView.setChecked(false, animate = true)
        }
    }


    private fun buildLockBlurAccordion(accBgBlur: AccordionCard, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // --- Controles do Acordeão 2: Fundo e Blur ---
        val blurStrengthCard = createSliderCard(
            title = getString(R.string.slider_blur_title),
            subtitle = getString(R.string.slider_blur_sub),
            min = 20,
            max = 100,
            initialValue = currentBlurPercent,
            useCardBackground = false,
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
                refreshAccordionSummaries()
            }
        }

        val lockEdgeSoftnessCard = createSliderCard(
            title = getString(R.string.slider_lock_edge_softness_title),
            subtitle = getString(R.string.slider_lock_edge_softness_sub),
            min = 0,
            max = 100,
            initialValue = currentLockEdgeSoftnessPercent,
            useCardBackground = false,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentLockEdgeSoftnessPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, value).apply()
                notifySettingsChanged()
            }
        }

        fun formatBgToneBalanceLabel(percent: Int): String {
            val clamped = percent.coerceIn(0, 100)
            val stateLabel = when {
                clamped < 50 -> getString(R.string.bg_tone_dark)
                clamped > 50 -> getString(R.string.bg_tone_cover_color)
                else -> getString(R.string.bg_tone_neutral)
            }
            return getString(R.string.bg_tone_value_format, clamped, stateLabel)
        }

        fun persistBgToneBalance(percent: Int) {
            val clamped = percent.coerceIn(0, 100)
            val balanceFloat = clamped / 100f
            val legacyTint = if (clamped > 50) ((clamped - 50) * 2).coerceIn(0, 100) else 0
            prefs.edit()
                .putFloat(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, balanceFloat)
                .putInt("blur_color_tint_percent", legacyTint)
                .apply()
        }

        val bgToneDarkLegendTv = TextView(this).apply {
            text = getString(R.string.bg_tone_dark)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val bgToneNeutralLegendTv = TextView(this).apply {
            text = getString(R.string.bg_tone_neutral)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val bgToneColorLegendTv = TextView(this).apply {
            text = getString(R.string.bg_tone_cover_color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun styleBgToneLegend(percent: Int) {
            val darkActive = percent < 50
            val neutralActive = percent == 50
            val colorActive = percent > 50
            bgToneDarkLegendTv.setTextColor(if (darkActive) palette.accent else palette.mutedText)
            bgToneDarkLegendTv.typeface = if (darkActive) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            bgToneNeutralLegendTv.setTextColor(if (neutralActive) palette.accent else palette.mutedText)
            bgToneNeutralLegendTv.typeface = if (neutralActive) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
            bgToneColorLegendTv.setTextColor(if (colorActive) palette.accent else palette.mutedText)
            bgToneColorLegendTv.typeface = if (colorActive) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
        }

        val bgToneBalanceCard = createSliderCard(
            title = getString(R.string.slider_bg_tone_title),
            subtitle = getString(R.string.slider_bg_tone_sub),
            min = 0,
            max = 100,
            initialValue = currentBgToneBalancePercent,
            useCardBackground = false,
            valueFormatter = { v -> formatBgToneBalanceLabel(v) }
        ) { value, fromUser ->
            currentBgToneBalancePercent = value
            styleBgToneLegend(value)
            refreshLivePreview()
            if (fromUser) {
                persistBgToneBalance(value)
                notifySettingsChanged()
                updatePresetButtonsHighlight()
                refreshAccordionSummaries()
            }
        }

        fun resetBgToneBalanceToNeutral() {
            if (currentBgToneBalancePercent == 50) return
            currentBgToneBalancePercent = 50
            bgToneBalanceCard.seekBar.progress = 50
            bgToneBalanceCard.valueTv.text = formatBgToneBalanceLabel(50)
            styleBgToneLegend(50)
            persistBgToneBalance(50)
            refreshLivePreview()
            notifySettingsChanged()
            updatePresetButtonsHighlight()
            refreshAccordionSummaries()
        }

        bgToneBalanceCard.valueTv.setOnClickListener { resetBgToneBalanceToNeutral() }
        bgToneNeutralLegendTv.setOnClickListener { resetBgToneBalanceToNeutral() }

        val bgToneLegendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(4))
            addView(bgToneDarkLegendTv)
            addView(bgToneNeutralLegendTv)
            addView(bgToneColorLegendTv)
        }
        styleBgToneLegend(currentBgToneBalancePercent)
        bgToneBalanceCard.container.addView(bgToneLegendRow)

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
            refreshAccordionSummaries()
        }

        val lockStaticFluidFrostedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (currentLockStaticFluidBg) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
        }

        val lockStaticBgStyleTitleTv = TextView(this).apply {
            text = getString(R.string.lock_static_bg_style_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(6))
        }

        val lockStaticBgStyleScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, dp(8))
        }
        val lockStaticBgStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lockStaticBgStyleScroll.addView(lockStaticBgStyleRow)

        val lockStaticBgStyleOptions = listOf(
            Pair(0, getString(R.string.lock_static_bg_style_fluid)),
            Pair(1, getString(R.string.lock_static_bg_style_spin)),
            Pair(2, getString(R.string.lock_static_bg_style_aurora)),
            Pair(3, getString(R.string.lock_static_bg_style_orbs))
        )
        val lockStaticBgStyleButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLockStaticBgStyleButtons(selectedStyle: Int) {
            for ((styleId, tv) in lockStaticBgStyleButtons) {
                val isSelected = (styleId == selectedStyle)
                styleM3ChipPill(tv, isSelected)
            }
        }

        lockStaticBgStyleOptions.forEachIndexed { idx, (styleId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < lockStaticBgStyleOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    }
                    if (currentLockStaticBgStyle != styleId) {
                        currentLockStaticBgStyle = styleId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, styleId)
                            .apply()
                        styleLockStaticBgStyleButtons(styleId)
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            lockStaticBgStyleButtons.add(Pair(styleId, pill))
            lockStaticBgStyleRow.addView(pill)
        }
        styleLockStaticBgStyleButtons(currentLockStaticBgStyle)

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
            refreshAccordionSummaries()
        }

        val lockStaticFluidSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.lock_static_fluid_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(2), 0, dp(6))
        }

        val lockStaticFluidSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }

        val lockFluidSpeedOptions = listOf(
            Pair(0, getString(R.string.home_blur_fluid_speed_slow)),
            Pair(1, getString(R.string.home_blur_fluid_speed_medium)),
            Pair(2, getString(R.string.home_blur_fluid_speed_dynamic))
        )
        val lockFluidSpeedButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLockStaticFluidSpeedButtons(selectedSpeed: Int) {
            for ((spd, tv) in lockFluidSpeedButtons) {
                val isSelected = (spd == selectedSpeed)
                styleM3ChipPill(tv, isSelected)
            }
        }

        lockFluidSpeedOptions.forEachIndexed { idx, (spd, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < lockFluidSpeedOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentLockStaticFluidSpeed != spd) {
                        currentLockStaticFluidSpeed = spd
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, spd)
                            .apply()
                        styleLockStaticFluidSpeedButtons(spd)
                        notifySettingsChanged()
                    }
                }
            }
            lockFluidSpeedButtons.add(Pair(spd, pill))
            lockStaticFluidSpeedRow.addView(pill)
        }
        styleLockStaticFluidSpeedButtons(currentLockStaticFluidSpeed)

        val lockFluidScopeTitleTv = TextView(this).apply {
            text = getString(R.string.fluid_scope_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(2), 0, dp(6))
        }
        val lockFluidScopeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val fluidScopeOptions = listOf(
            Pair(false, getString(R.string.fluid_scope_static_only)),
            Pair(true, getString(R.string.fluid_scope_static_and_animated))
        )
        val lockFluidScopeButtons = mutableListOf<Pair<Boolean, TextView>>()
        fun styleLockFluidScopeButtons(onAnimated: Boolean) {
            for ((flag, tv) in lockFluidScopeButtons) {
                styleM3ChipPill(tv, flag == onAnimated)
            }
        }
        fluidScopeOptions.forEachIndexed { idx, (flag, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < fluidScopeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentLockFluidOnAnimated != flag) {
                        currentLockFluidOnAnimated = flag
                        prefs.edit().putBoolean(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED, flag).apply()
                        styleLockFluidScopeButtons(flag)
                        notifySettingsChanged()
                    }
                }
            }
            lockFluidScopeButtons.add(Pair(flag, pill))
            lockFluidScopeRow.addView(pill)
        }
        styleLockFluidScopeButtons(currentLockFluidOnAnimated)

        lockStaticFluidFrostedContainer.addView(lockStaticBgStyleTitleTv)
        lockStaticFluidFrostedContainer.addView(lockStaticBgStyleScroll)
        lockStaticFluidFrostedContainer.addView(lockFluidScopeTitleTv)
        lockStaticFluidFrostedContainer.addView(lockFluidScopeRow)
        lockStaticFluidFrostedContainer.addView(lockStaticFluidSpeedTitleTv)
        lockStaticFluidFrostedContainer.addView(lockStaticFluidSpeedRow)
        lockStaticFluidFrostedContainer.addView(createThinDivider())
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
            refreshAccordionSummaries()
        }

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

        accBgBlur.contentContainer.addView(blurStrengthCard.container)
        accBgBlur.contentContainer.addView(createThinDivider())
        accBgBlur.contentContainer.addView(lockEdgeSoftnessCard.container)
        accBgBlur.contentContainer.addView(createThinDivider())
        accBgBlur.contentContainer.addView(bgToneBalanceCard.container)
        accBgBlur.contentContainer.addView(createThinDivider())
        accBgBlur.contentContainer.addView(progressiveBlurRow.container)
        accBgBlur.contentContainer.addView(createThinDivider())
        accBgBlur.contentContainer.addView(lockStaticFluidRow.container)
        accBgBlur.contentContainer.addView(lockStaticFluidFrostedContainer)
        accBgBlur.contentContainer.addView(createThinDivider())
        accBgBlur.contentContainer.addView(filmGrainRow.container)

        presetApplyUiCallbacks.add { preset, _ ->
            blurStrengthCard.seekBar.progress = preset.blurStrength - 20
            blurStrengthCard.valueTv.text = "${preset.blurStrength}%"
            bgToneBalanceCard.seekBar.progress = preset.bgToneBalancePercent
            bgToneBalanceCard.valueTv.text = formatBgToneBalanceLabel(preset.bgToneBalancePercent)
            styleBgToneLegend(preset.bgToneBalancePercent)
            progressiveBlurRow.switchView.setChecked(preset.progressiveFarBlur, animate = true)
            filmGrainRow.switchView.setChecked(preset.filmGrain, animate = true)
        }
        resetUiCallbacks.add {
            blurStrengthCard.seekBar.progress = 80
            blurStrengthCard.valueTv.text = "100%"
            lockEdgeSoftnessCard.seekBar.progress = 35
            lockEdgeSoftnessCard.valueTv.text = "35%"
            bgToneBalanceCard.seekBar.progress = 50
            bgToneBalanceCard.valueTv.text = formatBgToneBalanceLabel(50)
            styleBgToneLegend(50)
            progressiveBlurRow.switchView.setChecked(false, animate = true)
            filmGrainRow.switchView.setChecked(false, animate = true)
            lockStaticFluidRow.switchView.setChecked(false, animate = true)
            styleLockStaticBgStyleButtons(0)
            styleLockFluidScopeButtons(false)
            styleLockStaticFluidSpeedButtons(1)
            lockStaticFluidFrostedRow.switchView.setChecked(false, animate = true)
            lockStaticFluidFrostedContainer.visibility = View.GONE
        }
    }


    private fun buildLockLightAccordion(accLightShadows: AccordionCard, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // --- Controles do Acordeão 3: Luz, Sombras e Dimmer ---
        val dimCard = createSliderCard(
            title = getString(R.string.slider_dim_title),
            subtitle = getString(R.string.slider_dim_sub),
            min = 0,
            max = 40,
            initialValue = currentDimPercent,
            useCardBackground = false
        ) { value, fromUser ->
            currentDimPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt("cover_dim_percent", value).apply()
                notifySettingsChanged()
                updatePresetButtonsHighlight()
                refreshAccordionSummaries()
            }
        }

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
            refreshAccordionSummaries()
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
            refreshAccordionSummaries()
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
            refreshAccordionSummaries()
        }

        tintedGradientsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentClockGradient || currentBottomGradient) View.VISIBLE else View.GONE
            addView(createThinDivider())
            addView(tintedGradientsRow.container)
        }

        val nightDimmerHeaderTv = createSectionLabel(getString(R.string.section_night_dimmer_title)).apply {
            setPadding(dp(2), dp(8), 0, dp(2))
        }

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
            background = createTonalRipple(
                createGlassOrTonalBackground(
                    this@MainActivity,
                    palette,
                    if (isLiquidGlass) palette.glassPillBg else palette.toggleRowBg,
                    dp(99).toFloat(),
                    drawInnerSheen = false
                )
            )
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
            background = createTonalRipple(
                createGlassOrTonalBackground(
                    this@MainActivity,
                    palette,
                    if (isLiquidGlass) palette.glassPillBg else palette.toggleRowBg,
                    dp(99).toFloat(),
                    drawInnerSheen = false
                )
            )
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
                styleM3ChipPill(tv, isSelected)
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
                        refreshAccordionSummaries()
                    }
                }
            }
            nightDimmerButtons.add(Pair(modeId, pill))
            nightDimmerRow.addView(pill)
        }
        styleNightDimmerButtons(currentNightDimmerMode)

        accLightShadows.contentContainer.addView(dimCard.container)
        accLightShadows.contentContainer.addView(createThinDivider())
        accLightShadows.contentContainer.addView(clockGradientRow.container)
        accLightShadows.contentContainer.addView(createThinDivider())
        accLightShadows.contentContainer.addView(bottomGradientRow.container)
        accLightShadows.contentContainer.addView(tintedGradientsContainer)
        accLightShadows.contentContainer.addView(createThinDivider())
        accLightShadows.contentContainer.addView(nightDimmerHeaderTv)
        accLightShadows.contentContainer.addView(nightDimmerDescTv)
        accLightShadows.contentContainer.addView(nightDimmerRow)
        accLightShadows.contentContainer.addView(nightDimmerScheduleContainer)
        accLightShadows.contentContainer.addView(nightDimmerExtraContainer)

        presetApplyUiCallbacks.add { preset, _ ->
            dimCard.seekBar.progress = preset.coverDim
            dimCard.valueTv.text = "${preset.coverDim}%"
            clockGradientRow.switchView.setChecked(preset.clockGradient, animate = true)
            bottomGradientRow.switchView.setChecked(preset.bottomGradient, animate = true)
            tintedGradientsRow.switchView.setChecked(preset.tintedGradients, animate = true)
        }
        resetUiCallbacks.add {
            dimCard.seekBar.progress = 0
            dimCard.valueTv.text = "0%"
            clockGradientRow.switchView.setChecked(false, animate = true)
            bottomGradientRow.switchView.setChecked(false, animate = true)
            tintedGradientsRow.switchView.setChecked(false, animate = true)
            styleNightDimmerButtons(0)
            nightDimmerScheduleContainer.visibility = View.GONE
            btnNightStartPill.text = getString(R.string.night_dimmer_start_label, formatScheduleMin(1320))
            btnNightEndPill.text = getString(R.string.night_dimmer_end_label, formatScheduleMin(360))
            nightDimmerExtraContainer.visibility = View.GONE
            nightDimmerExtraSlider.seekBar.progress = 10
            nightDimmerExtraSlider.valueTv.text = "20%"
        }
    }


    private fun buildLockMotionAccordion(accAnimMotion: AccordionCard, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // --- Controles do Acordeão 4: Animações e Movimento ---
        val trackTransitionHeaderTv = createSectionLabel(getString(R.string.section_track_transition_title)).apply {
            setPadding(dp(2), dp(6), 0, dp(2))
        }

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
                styleM3ChipPill(tv, isSelected)
            }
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
                            refreshAccordionSummaries()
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
                            refreshAccordionSummaries()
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
                styleM3ChipPill(tv, isSelected)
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

        staticZoomSpeedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (currentStaticZoomEnabled) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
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
                styleM3ChipPill(tv, isSelected)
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
                styleM3ChipPill(tv, isSelected)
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

        val zoomScopeTitleTv = TextView(this).apply {
            text = getString(R.string.zoom_scope_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(8))
        }
        val zoomScopeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val zoomScopeOptions = listOf(
            Pair(false, getString(R.string.zoom_scope_static_only)),
            Pair(true, getString(R.string.zoom_scope_all_covers))
        )
        val zoomScopeButtons = mutableListOf<Pair<Boolean, TextView>>()
        fun styleZoomScopeButtons(onAnimated: Boolean) {
            for ((flag, tv) in zoomScopeButtons) {
                styleM3ChipPill(tv, flag == onAnimated)
            }
        }
        zoomScopeOptions.forEachIndexed { idx, (flag, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < zoomScopeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentCoverZoomOnAnimated != flag) {
                        currentCoverZoomOnAnimated = flag
                        prefs.edit().putBoolean(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, flag).apply()
                        styleZoomScopeButtons(flag)
                        notifySettingsChanged()
                    }
                }
            }
            zoomScopeButtons.add(Pair(flag, pill))
            zoomScopeRow.addView(pill)
        }
        styleZoomScopeButtons(currentCoverZoomOnAnimated)

        staticZoomSpeedContainer?.addView(staticZoomSpeedTitleTv)
        staticZoomSpeedContainer?.addView(staticZoomSpeedRow)
        staticZoomSpeedContainer?.addView(staticZoomIntensityTitleTv)
        staticZoomSpeedContainer?.addView(staticZoomIntensityRow)
        staticZoomSpeedContainer?.addView(zoomScopeTitleTv)
        staticZoomSpeedContainer?.addView(zoomScopeRow)

        val staticZoomRow = createSwitchRow(
            title = getString(R.string.chk_static_zoom_title),
            desc = getString(R.string.chk_static_zoom_desc),
            initialChecked = currentStaticZoomEnabled
        ) { newState ->
            currentStaticZoomEnabled = newState
            prefs.edit().putBoolean("static_cover_zoom_enabled", newState).apply()
            staticZoomSpeedContainer?.visibility = if (newState) View.VISIBLE else View.GONE
            notifySettingsChanged()
            refreshAccordionSummaries()
        }

        gyroParallaxIntensityContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (currentGyroParallaxEnabled && hasGyroscope) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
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
                styleM3ChipPill(tv, isSelected)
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
            refreshAccordionSummaries()
        }
        if (!hasGyroscope) {
            gyroParallaxRow.container.isEnabled = false
            gyroParallaxRow.container.isClickable = false
            gyroParallaxRow.container.alpha = 0.55f
        }

        accAnimMotion.contentContainer.addView(trackTransitionHeaderTv)
        accAnimMotion.contentContainer.addView(trackTransitionDescTv)
        accAnimMotion.contentContainer.addView(transitionStyleScroll)
        accAnimMotion.contentContainer.addView(transitionSpeedTitleTv)
        accAnimMotion.contentContainer.addView(transitionSpeedRow)
        accAnimMotion.contentContainer.addView(createSpacer(8))
        accAnimMotion.contentContainer.addView(createThinDivider())
        accAnimMotion.contentContainer.addView(staticZoomRow.container)
        accAnimMotion.contentContainer.addView(staticZoomSpeedContainer)
        accAnimMotion.contentContainer.addView(createThinDivider())
        accAnimMotion.contentContainer.addView(gyroParallaxRow.container)
        accAnimMotion.contentContainer.addView(gyroParallaxIntensityContainer)

        presetApplyUiCallbacks.add { _, resolvedGyro ->
            gyroParallaxRow.switchView.setChecked(resolvedGyro, animate = true)
            gyroParallaxIntensityContainer?.visibility = if (resolvedGyro) View.VISIBLE else View.GONE
        }
        resetUiCallbacks.add {
            gyroParallaxRow.switchView.setChecked(false, animate = true)
            staticZoomRow.switchView.setChecked(false, animate = true)
            gyroParallaxIntensityContainer?.visibility = View.GONE
            styleGyroParallaxIntensityButtons(0)
            staticZoomSpeedContainer?.visibility = View.GONE
            styleZoomSpeedButtons(12)
            styleZoomIntensityButtons(6)
            styleZoomScopeButtons(false)
            styleTransitionStyleButtons()
            styleTransitionSpeedButtons(1)
        }
    }


    private fun buildLockMetadataAccordion(accMetadata: AccordionCard, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // --- Controles do Acordeão 5: Metadados ---
        val metadataOptionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (currentShowTrackMetadata) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        fun syncPreviewForMetadataStyle() {
            if (currentMetadataScreenTarget == 0 && isPreviewHomeMode) {
                isPreviewHomeMode = false
            } else if (currentMetadataScreenTarget == 1 && !isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
        }

        val metadataTargetTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_target_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(4), 0, dp(6))
        }

        val metadataTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val metadataTargetOptions = listOf(
            Pair(0, getString(R.string.lyrics_target_lock)),
            Pair(1, getString(R.string.lyrics_target_home)),
            Pair(2, getString(R.string.lyrics_target_both))
        )
        val metadataTargetButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleMetadataTargetButtons(selected: Int) {
            for ((id, tv) in metadataTargetButtons) {
                styleM3ChipPill(tv, id == selected)
            }
        }

        val metadataLockVerticalSlider = createSliderCard(
            title = getString(R.string.metadata_lock_vertical_title),
            subtitle = getString(R.string.metadata_lock_vertical_sub),
            min = 0,
            max = 100,
            initialValue = currentMetadataLockVerticalPercent,
            useCardBackground = false,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentMetadataLockVerticalPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, value)
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val metadataHomeVerticalContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val metadataHomeVerticalSlider = createSliderCard(
            title = getString(R.string.metadata_home_vertical_title),
            subtitle = getString(R.string.metadata_home_vertical_sub),
            min = 0,
            max = 100,
            initialValue = currentMetadataHomeVerticalPercent,
            useCardBackground = false,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentMetadataHomeVerticalPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val metadataHomeFixedNoteTv = TextView(this).apply {
            text = getString(R.string.metadata_home_fixed_photo_note)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        metadataHomeVerticalContainer.addView(metadataHomeVerticalSlider.container)
        metadataHomeVerticalContainer.addView(metadataHomeFixedNoteTv)

        fun updateMetadataSubControlsVisibility() {
            val showLock = (currentMetadataScreenTarget == 0 || currentMetadataScreenTarget == 2)
            val showHome = (currentMetadataScreenTarget == 1 || currentMetadataScreenTarget == 2)
            metadataLockVerticalSlider.container.visibility = if (showLock) View.VISIBLE else View.GONE
            metadataHomeVerticalContainer.visibility = if (showHome) View.VISIBLE else View.GONE
            metadataHomeFixedNoteTv.visibility = if (showHome && currentLockscreenOnly) View.VISIBLE else View.GONE
        }

        metadataTargetOptions.forEachIndexed { idx, (targetId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < metadataTargetOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (targetId == 0 && isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    } else if (targetId == 1 && !isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    if (currentMetadataScreenTarget != targetId) {
                        currentMetadataScreenTarget = targetId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET, targetId)
                            .apply()
                        styleMetadataTargetButtons(targetId)
                        updateMetadataSubControlsVisibility()
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            metadataTargetButtons.add(Pair(targetId, pill))
            metadataTargetRow.addView(pill)
        }
        styleMetadataTargetButtons(currentMetadataScreenTarget)
        updateMetadataSubControlsVisibility()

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
                styleM3ChipPill(tv, isSelected)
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
                    syncPreviewForMetadataStyle()
                    if (currentMetadataAlignment != alignId) {
                        currentMetadataAlignment = alignId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, alignId)
                            .apply()
                        styleMetadataAlignmentButtons(alignId)
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            metadataAlignmentButtons.add(Pair(alignId, pill))
            metadataAlignmentRow.addView(pill)
        }
        styleMetadataAlignmentButtons(currentMetadataAlignment)

        val metadataSizeSlider = createSliderCard(
            title = getString(R.string.metadata_size_title),
            subtitle = getString(R.string.metadata_size_sub),
            min = 60,
            max = 140,
            initialValue = currentMetadataTextSizePercent,
            useCardBackground = false,
            step = 5,
            onTouchStart = {
                syncPreviewForMetadataStyle()
                refreshLivePreview()
            }
        ) { value, fromUser ->
            currentMetadataTextSizePercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val metadataWidthSlider = createSliderCard(
            title = getString(R.string.metadata_width_title),
            subtitle = getString(R.string.metadata_width_sub),
            min = 40,
            max = 100,
            initialValue = currentMetadataWidthPercent,
            useCardBackground = false,
            step = 5,
            onTouchStart = {
                syncPreviewForMetadataStyle()
                refreshLivePreview()
            }
        ) { value, fromUser ->
            currentMetadataWidthPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
        }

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
                styleM3ChipPill(tv, isSelected, preserveTypeface = true)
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
                    syncPreviewForMetadataStyle()
                    if (currentMetadataFontStyle != fontId) {
                        currentMetadataFontStyle = fontId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, fontId)
                            .apply()
                        styleMetadataFontButtons(fontId)
                        notifySettingsChanged()
                        refreshAccordionSummaries()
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
                styleM3ChipPill(tv, isSelected)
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
                    syncPreviewForMetadataStyle()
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

        val metadataColorTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_color_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val textColorModeOptions = listOf(
            Pair(0, getString(R.string.text_color_mode_white)),
            Pair(1, getString(R.string.text_color_mode_rgb)),
            Pair(2, getString(R.string.text_color_mode_custom)),
            Pair(3, getString(R.string.text_color_mode_cover3))
        )
        val textColorSpeedOptions = listOf(
            Pair(BlurVideoWallpaperService.TEXT_COLOR_SPEED_STATIC, getString(R.string.text_color_speed_static)),
            Pair(0, getString(R.string.text_color_speed_slow)),
            Pair(1, getString(R.string.text_color_speed_medium)),
            Pair(2, getString(R.string.text_color_speed_fast))
        )
        val quickMetaColors = listOf(
            Color.parseColor("#FF6B9D"),
            Color.parseColor("#A66CFF"),
            Color.parseColor("#5CE1E6"),
            Color.parseColor("#FFD166"),
            Color.parseColor("#80ED99"),
            Color.parseColor("#FF8C6B"),
            Color.parseColor("#8ECAE6"),
            Color.parseColor("#FFFFFF")
        )

        val metadataColorModeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val metadataColorModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        }
        metadataColorModeScroll.addView(metadataColorModeRow)
        metadataColorModeScroll.post { metadataColorModeScroll.scrollTo(0, 0) }
        val metadataColorModeButtons = mutableListOf<Pair<Int, TextView>>()

        val metadataTextColorExtrasContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentMetadataTextColorMode != 0) View.VISIBLE else View.GONE
        }

        val metadataColorSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.text_color_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(10), 0, dp(6))
        }
        val metadataColorSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metadataColorSpeedButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleMetadataColorSpeedButtons(selectedSpeed: Int) {
            for ((spdId, tv) in metadataColorSpeedButtons) {
                styleM3ChipPill(tv, spdId == selectedSpeed)
            }
        }
        textColorSpeedOptions.forEachIndexed { idx, (spdId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < textColorSpeedOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    syncPreviewForMetadataStyle()
                    if (currentMetadataTextColorSpeed != spdId) {
                        currentMetadataTextColorSpeed = spdId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED, spdId)
                            .apply()
                        styleMetadataColorSpeedButtons(spdId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataColorSpeedButtons.add(Pair(spdId, pill))
            metadataColorSpeedRow.addView(pill)
        }
        styleMetadataColorSpeedButtons(currentMetadataTextColorSpeed)

        val metadataCustomColorsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentMetadataTextColorMode == 2) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }
        val metadataCustomSlotsTitleTv = TextView(this).apply {
            text = getString(R.string.text_color_custom_slots_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(6))
        }
        val metadataCustomSlotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metadataSlotPills = mutableListOf<Triple<Int, LinearLayout, Pair<View, TextView>>>()

        val metadataCustomPaletteScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(8), 0, dp(2))
        }
        val metadataCustomPaletteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metadataCustomPaletteScroll.addView(metadataCustomPaletteRow)

        val quickMetaColorViews = mutableListOf<Pair<Int, View>>()
        var btnMetaHexColor: TextView? = null

        fun styleCustomColorSwatches() {
            for ((slotIdx, slotWrap, dotAndTv) in metadataSlotPills) {
                val (dotV, labelTv) = dotAndTv
                val isSelectedSlot = (slotIdx == activeMetadataCustomSlot)
                val slotColor = currentMetadataCustomColors[slotIdx]
                dotV.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(slotColor)
                    setStroke(dp(1), palette.pillUnselectedStroke)
                }
                labelTv.setTextColor(if (isSelectedSlot) palette.accentOnPrimary else palette.bodyText)
                labelTv.typeface = if (isSelectedSlot) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                slotWrap.background = createTonalRipple(
                    createGlassOrTonalBackground(
                        this@MainActivity,
                        palette,
                        if (isSelectedSlot) palette.accent else if (palette.isLiquidGlass) palette.glassPillBg else palette.pillUnselectedBg,
                        dp(99).toFloat(),
                        drawInnerSheen = !isSelectedSlot
                    )
                )
            }
            val selectedRgb = currentMetadataCustomColors[activeMetadataCustomSlot] and 0x00FFFFFF
            var matchedPreset = false
            for ((swatchColor, dot) in quickMetaColorViews) {
                val isSelected = ((swatchColor and 0x00FFFFFF) == selectedRgb)
                if (isSelected) matchedPreset = true
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(swatchColor)
                    setStroke(
                        if (isSelected) dp(3) else dp(1),
                        if (isSelected) palette.accent else palette.pillUnselectedStroke
                    )
                }
            }
            btnMetaHexColor?.apply {
                val hexLabel = if (!matchedPreset) {
                    String.format(Locale.US, "#%06X", selectedRgb)
                } else {
                    getString(R.string.metadata_color_hex_btn)
                }
                text = hexLabel
                styleM3ChipPill(this, !matchedPreset)
            }
        }

        fun applyCustomMetadataColor(newColor: Int) {
            val opaqueColor = newColor or (0xFF shl 24)
            currentMetadataCustomColors[activeMetadataCustomSlot] = opaqueColor
            currentMetadataTextColorMode = 2
            syncPreviewForMetadataStyle()
            val slotKey = when (activeMetadataCustomSlot) {
                1 -> BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2
                2 -> BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3
                else -> BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1
            }
            prefs.edit()
                .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, 2)
                .putInt(slotKey, opaqueColor)
                .apply()
            styleCustomColorSwatches()
            refreshLivePreview()
            notifySettingsChanged()
        }

        for (slotIdx in 0..2) {
            val slotWrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(7), dp(10), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (slotIdx < 2) marginEnd = dp(6)
                }
            }
            val slotDot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                    marginEnd = dp(6)
                }
            }
            val slotLabel = TextView(this).apply {
                text = getString(R.string.text_color_slot_label, slotIdx + 1)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            slotWrap.addView(slotDot)
            slotWrap.addView(slotLabel)
            slotWrap.setOnClickListener {
                activeMetadataCustomSlot = slotIdx
                styleCustomColorSwatches()
            }
            metadataSlotPills.add(Triple(slotIdx, slotWrap, Pair(slotDot, slotLabel)))
            metadataCustomSlotsRow.addView(slotWrap)
        }

        quickMetaColors.forEach { swatchColor ->
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    applyCustomMetadataColor(swatchColor)
                }
            }
            quickMetaColorViews.add(Pair(swatchColor, dot))
            metadataCustomPaletteRow.addView(dot)
        }

        val hexBtn = TextView(this).apply {
            text = getString(R.string.metadata_color_hex_btn)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                showHexColorPickerDialog(currentMetadataCustomColors[activeMetadataCustomSlot]) { applyCustomMetadataColor(it) }
            }
        }
        btnMetaHexColor = hexBtn
        metadataCustomPaletteRow.addView(hexBtn)
        styleCustomColorSwatches()

        metadataCustomColorsContainer.addView(metadataCustomSlotsTitleTv)
        metadataCustomColorsContainer.addView(metadataCustomSlotsRow)
        metadataCustomColorsContainer.addView(metadataCustomPaletteScroll)

        metadataTextColorExtrasContainer.addView(metadataColorSpeedTitleTv)
        metadataTextColorExtrasContainer.addView(metadataColorSpeedRow)
        metadataTextColorExtrasContainer.addView(metadataCustomColorsContainer)

        fun styleMetadataColorModeButtons(selectedMode: Int) {
            for ((modeId, tv) in metadataColorModeButtons) {
                val isSelected = (modeId == selectedMode)
                styleM3ChipPill(tv, isSelected)
            }
        }

        textColorModeOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < textColorModeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    syncPreviewForMetadataStyle()
                    if (currentMetadataTextColorMode != modeId) {
                        currentMetadataTextColorMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, modeId)
                            .apply()
                        styleMetadataColorModeButtons(modeId)
                        metadataTextColorExtrasContainer.visibility = if (modeId != 0) View.VISIBLE else View.GONE
                        metadataCustomColorsContainer.visibility = if (modeId == 2) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataColorModeButtons.add(Pair(modeId, pill))
            metadataColorModeRow.addView(pill)
        }
        styleMetadataColorModeButtons(currentMetadataTextColorMode)

        metadataOptionsContainer.addView(metadataTargetTitleTv)
        metadataOptionsContainer.addView(metadataTargetRow)
        metadataOptionsContainer.addView(createSpacer(8))
        metadataOptionsContainer.addView(createThinDivider())
        metadataOptionsContainer.addView(metadataLockVerticalSlider.container)
        metadataOptionsContainer.addView(metadataHomeVerticalContainer)
        metadataOptionsContainer.addView(createThinDivider())
        metadataOptionsContainer.addView(metadataAlignmentTitleTv)
        metadataOptionsContainer.addView(metadataAlignmentRow)
        metadataOptionsContainer.addView(createSpacer(8))
        metadataOptionsContainer.addView(metadataSizeSlider.container)
        metadataOptionsContainer.addView(createThinDivider())
        metadataOptionsContainer.addView(metadataWidthSlider.container)
        metadataOptionsContainer.addView(metadataFontTitleTv)
        metadataOptionsContainer.addView(metadataFontScroll)
        val glowModeOptions = listOf(
            Pair(0, getString(R.string.glow_mode_off)),
            Pair(1, getString(R.string.glow_mode_subtle)),
            Pair(2, getString(R.string.glow_mode_medium)),
            Pair(3, getString(R.string.glow_mode_intense))
        )
        val metadataGlowTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_glow_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }
        val metadataGlowRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val metadataGlowButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleMetadataGlowButtons(selectedMode: Int) {
            for ((modeId, tv) in metadataGlowButtons) {
                styleM3ChipPill(tv, modeId == selectedMode)
            }
        }
        glowModeOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < glowModeOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    syncPreviewForMetadataStyle()
                    if (currentMetadataGlowMode != modeId) {
                        currentMetadataGlowMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE, modeId)
                            .putBoolean(BlurVideoWallpaperService.KEY_GLOW_SCALE_V43_MIGRATED, true)
                            .apply()
                        styleMetadataGlowButtons(modeId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            metadataGlowButtons.add(Pair(modeId, pill))
            metadataGlowRow.addView(pill)
        }
        styleMetadataGlowButtons(currentMetadataGlowMode)

        metadataOptionsContainer.addView(metadataColorTitleTv)
        metadataOptionsContainer.addView(metadataColorModeScroll)
        metadataOptionsContainer.addView(metadataTextColorExtrasContainer)
        metadataOptionsContainer.addView(metadataGlowTitleTv)
        metadataOptionsContainer.addView(metadataGlowRow)
        metadataOptionsContainer.addView(metadataAnimTitleTv)
        metadataOptionsContainer.addView(metadataAnimScroll)

        val showMetadataRow = createSwitchRow(
            title = getString(R.string.chk_show_metadata_title),
            desc = getString(R.string.chk_show_metadata_desc),
            initialChecked = currentShowTrackMetadata
        ) { newState ->
            currentShowTrackMetadata = newState
            metadataOptionsContainer.visibility = if (newState) View.VISIBLE else View.GONE
            updateMetadataSubControlsVisibility()
            if (newState) {
                syncPreviewForMetadataStyle()
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
            refreshAccordionSummaries()
        }

        accMetadata.contentContainer.addView(showMetadataRow.container)
        accMetadata.contentContainer.addView(metadataOptionsContainer)

        onUpdateMetadataSubControls = { updateMetadataSubControlsVisibility() }
        resetUiCallbacks.add {
            showMetadataRow.switchView.setChecked(false, animate = true)
            metadataOptionsContainer.visibility = View.GONE
            styleMetadataTargetButtons(0)
            metadataLockVerticalSlider.seekBar.progress = 78
            metadataLockVerticalSlider.valueTv.text = "78%"
            metadataHomeVerticalSlider.seekBar.progress = 22
            metadataHomeVerticalSlider.valueTv.text = "22%"
            updateMetadataSubControlsVisibility()
            styleMetadataAlignmentButtons(1)
            metadataSizeSlider.seekBar.progress = (100 - 60) / 5
            metadataSizeSlider.valueTv.text = "100%"
            metadataWidthSlider.seekBar.progress = (100 - 40) / 5
            metadataWidthSlider.valueTv.text = "100%"
            styleMetadataFontButtons(0)
            styleMetadataColorModeButtons(0)
            styleMetadataColorSpeedButtons(1)
            metadataTextColorExtrasContainer.visibility = View.GONE
            metadataCustomColorsContainer.visibility = View.GONE
            styleCustomColorSwatches()
            styleMetadataGlowButtons(0)
            styleMetadataAnimButtons(0)
        }
    }


    private fun buildLockLyricsAccordion(accLyrics: AccordionCard, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        val metadataAlignmentOptions = getMetadataAlignmentOptions()
        val metadataFontOptions = getMetadataFontOptions()
        val textColorModeOptions = getTextColorModeOptions()
        val textColorSpeedOptions = getTextColorSpeedOptions()
        val quickMetaColors = getQuickMetaColors()
        val glowModeOptions = getGlowModeOptions()
        // --- Controles do Acordeão 6: Letras Sincronizadas ---
        fun formatLyricsOffsetMs(ms: Int): String {
            return when {
                ms > 0 -> "+${ms} ms"
                else -> "${ms} ms"
            }
        }

        val lyricsOptionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentShowSyncedLyrics) View.VISIBLE else View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(12))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }

        // 1. Onde exibir (Bloqueio · Início · Ambos)
        val lyricsTargetTitleTv = TextView(this).apply {
            text = getString(R.string.lyrics_target_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(4), 0, dp(6))
        }

        val lyricsTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lyricsTargetOptions = listOf(
            Pair(0, getString(R.string.lyrics_target_lock)),
            Pair(1, getString(R.string.lyrics_target_home)),
            Pair(2, getString(R.string.lyrics_target_both))
        )
        val lyricsTargetButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsTargetButtons(selected: Int) {
            for ((id, tv) in lyricsTargetButtons) {
                styleM3ChipPill(tv, id == selected)
            }
        }

        // 2. Estilo / Linhas (1 linha · 2 linhas · 3 linhas)
        val lyricsLinesTitleTv = TextView(this).apply {
            text = getString(R.string.lyrics_lines_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val lyricsLinesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lyricsLinesOptions = listOf(
            Pair(1, getString(R.string.lyrics_lines_1)),
            Pair(2, getString(R.string.lyrics_lines_2)),
            Pair(3, getString(R.string.lyrics_lines_3))
        )
        val lyricsLinesButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsLinesButtons(selected: Int) {
            for ((id, tv) in lyricsLinesButtons) {
                styleM3ChipPill(tv, id == selected)
            }
        }

        // 3. Sincronização (Linha a linha · Sílaba a sílaba)
        val lyricsSyncTitleTv = TextView(this).apply {
            text = getString(R.string.lyrics_sync_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val lyricsSyncRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lyricsSyncOptions = listOf(
            Pair(0, getString(R.string.lyrics_sync_line)),
            Pair(1, getString(R.string.lyrics_sync_syllable))
        )
        val lyricsSyncButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsSyncButtons(selected: Int) {
            for ((id, tv) in lyricsSyncButtons) {
                styleM3ChipPill(tv, id == selected)
            }
        }

        val lyricsSyllableAnimContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentLyricsSyncMode == 1) View.VISIBLE else View.GONE
        }

        val lyricsSyllableAnimTitleTv = TextView(this).apply {
            text = getString(R.string.lyrics_syllable_anim_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(10), 0, dp(6))
        }

        val lyricsSyllableAnimRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lyricsSyllableAnimOptions = listOf(
            Pair(0, getString(R.string.lyrics_anim_smooth_sweep)),
            Pair(1, getString(R.string.lyrics_anim_zoom_wave))
        )
        val lyricsSyllableAnimButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsSyllableAnimButtons(selected: Int) {
            for ((id, tv) in lyricsSyllableAnimButtons) {
                styleM3ChipPill(tv, id == selected)
            }
        }

        lyricsSyllableAnimOptions.forEachIndexed { idx, (animId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < lyricsSyllableAnimOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentLyricsSyllableAnim != animId) {
                        currentLyricsSyllableAnim = animId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, animId)
                            .apply()
                        styleLyricsSyllableAnimButtons(animId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsSyllableAnimButtons.add(Pair(animId, pill))
            lyricsSyllableAnimRow.addView(pill)
        }
        styleLyricsSyllableAnimButtons(currentLyricsSyllableAnim)

        lyricsSyllableAnimContainer.addView(lyricsSyllableAnimTitleTv)
        lyricsSyllableAnimContainer.addView(lyricsSyllableAnimRow)

        val lyricsSyncHintTv = TextView(this).apply {
            text = getString(R.string.lyrics_sync_hint)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(6), dp(2), dp(4))
        }

        // 4. Posição Vertical (Tela de Bloqueio)
        val lyricsLockVerticalSlider = createSliderCard(
            title = getString(R.string.lyrics_lock_vertical_title),
            subtitle = getString(R.string.lyrics_lock_vertical_sub),
            min = 0,
            max = 100,
            initialValue = currentLyricsLockVerticalPercent,
            useCardBackground = false,
            onTouchStart = {
                if (isPreviewHomeMode) {
                    isPreviewHomeMode = false
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentLyricsLockVerticalPercent = value
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
            refreshLivePreview()
        }

        // 5. Posição Vertical (Tela Inicial) + Nota discreta para Foto Fixa
        val lyricsHomeVerticalContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val lyricsHomeVerticalSlider = createSliderCard(
            title = getString(R.string.lyrics_home_vertical_title),
            subtitle = getString(R.string.lyrics_home_vertical_sub),
            min = 0,
            max = 100,
            initialValue = currentLyricsHomeVerticalPercent,
            useCardBackground = false,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentLyricsHomeVerticalPercent = value
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
            refreshLivePreview()
        }

        val lyricsHomeFixedNoteTv = TextView(this).apply {
            text = getString(R.string.lyrics_home_fixed_photo_note)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        lyricsHomeVerticalContainer.addView(lyricsHomeVerticalSlider.container)
        lyricsHomeVerticalContainer.addView(lyricsHomeFixedNoteTv)

        // 6. Ajuste de Sincronia (Offset -1500..+1500 ms, passo 50) + Botão zerar
        val lyricsOffsetSlider = createSliderCard(
            title = getString(R.string.lyrics_offset_title),
            subtitle = getString(R.string.lyrics_offset_sub),
            min = -1500,
            max = 1500,
            initialValue = currentLyricsOffsetMs,
            useCardBackground = false,
            step = 50,
            valueFormatter = { v -> formatLyricsOffsetMs(v) }
        ) { value, fromUser ->
            currentLyricsOffsetMs = value
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, value)
                    .apply()
                notifySettingsChanged()
                refreshAccordionSummaries()
            }
        }

        val lyricsOffsetResetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 0, dp(2), dp(4))
        }
        val btnResetLyricsOffset = TextView(this).apply {
            text = getString(R.string.lyrics_offset_reset)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            styleM3ChipPill(this, false)
            setOnClickListener {
                if (currentLyricsOffsetMs != 0) {
                    currentLyricsOffsetMs = 0
                    lyricsOffsetSlider.seekBar.progress = (0 - (-1500)) / 50
                    lyricsOffsetSlider.valueTv.text = formatLyricsOffsetMs(0)
                    prefs.edit()
                        .putInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, 0)
                        .apply()
                    notifySettingsChanged()
                    refreshAccordionSummaries()
                }
            }
        }
        lyricsOffsetResetRow.addView(btnResetLyricsOffset)

        // 7. Switch Ocultar metadados quando houver letra
        val lyricsHideMetadataRow = createSwitchRow(
            title = getString(R.string.chk_lyrics_hide_metadata_title),
            desc = getString(R.string.chk_lyrics_hide_metadata_desc),
            initialChecked = currentLyricsHideMetadata
        ) { newState ->
            currentLyricsHideMetadata = newState
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        val lyricsRomanizeRow = createSwitchRow(
            title = getString(R.string.chk_lyrics_romanize_title),
            desc = getString(R.string.chk_lyrics_romanize_desc),
            initialChecked = currentLyricsRomanize
        ) { newState ->
            currentLyricsRomanize = newState
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, newState)
                .apply()
            notifySettingsChanged()
        }

        // 8. Estilo Independente das Letras (Alinhamento, Tamanho, Fonte e Cor)
        fun syncPreviewForLyricsStyle() {
            if (currentLyricsScreenTarget == 0 && isPreviewHomeMode) {
                isPreviewHomeMode = false
            } else if (currentLyricsScreenTarget == 1 && !isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
        }

        val lyricsAlignmentTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_alignment_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(8), 0, dp(6))
        }

        val lyricsAlignmentRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val lyricsAlignmentButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsAlignmentButtons(selectedAlign: Int) {
            for ((alignId, tv) in lyricsAlignmentButtons) {
                styleM3ChipPill(tv, alignId == selectedAlign)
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
                    syncPreviewForLyricsStyle()
                    if (currentLyricsAlignment != alignId) {
                        currentLyricsAlignment = alignId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, alignId)
                            .apply()
                        styleLyricsAlignmentButtons(alignId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsAlignmentButtons.add(Pair(alignId, pill))
            lyricsAlignmentRow.addView(pill)
        }
        styleLyricsAlignmentButtons(currentLyricsAlignment)

        val lyricsSizeSlider = createSliderCard(
            title = getString(R.string.metadata_size_title),
            subtitle = getString(R.string.lyrics_size_sub),
            min = 60,
            max = 140,
            initialValue = currentLyricsTextSizePercent,
            useCardBackground = false,
            step = 5,
            onTouchStart = {
                syncPreviewForLyricsStyle()
                refreshLivePreview()
            }
        ) { value, fromUser ->
            currentLyricsTextSizePercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val lyricsWidthSlider = createSliderCard(
            title = getString(R.string.lyrics_width_title),
            subtitle = getString(R.string.lyrics_width_sub),
            min = 40,
            max = 100,
            initialValue = currentLyricsWidthPercent,
            useCardBackground = false,
            step = 5,
            onTouchStart = {
                syncPreviewForLyricsStyle()
                refreshLivePreview()
            }
        ) { value, fromUser ->
            currentLyricsWidthPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit()
                    .putInt(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT, value)
                    .apply()
                notifySettingsChanged()
            }
        }

        val lyricsFontTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_font_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val lyricsFontScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val lyricsFontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lyricsFontScroll.addView(lyricsFontRow)

        val lyricsFontButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleLyricsFontButtons(selectedFont: Int) {
            for ((fontId, tv) in lyricsFontButtons) {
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
                styleM3ChipPill(tv, isSelected, preserveTypeface = true)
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
                    syncPreviewForLyricsStyle()
                    if (currentLyricsFontStyle != fontId) {
                        currentLyricsFontStyle = fontId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, fontId)
                            .apply()
                        styleLyricsFontButtons(fontId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsFontButtons.add(Pair(fontId, pill))
            lyricsFontRow.addView(pill)
        }
        styleLyricsFontButtons(currentLyricsFontStyle)

        val lyricsColorTitleTv = TextView(this).apply {
            text = getString(R.string.metadata_color_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }

        val lyricsColorModeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val lyricsColorModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            )
        }
        lyricsColorModeScroll.addView(lyricsColorModeRow)
        lyricsColorModeScroll.post { lyricsColorModeScroll.scrollTo(0, 0) }
        val lyricsColorModeButtons = mutableListOf<Pair<Int, TextView>>()

        val lyricsTextColorExtrasContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentLyricsTextColorMode != 0) View.VISIBLE else View.GONE
        }

        val lyricsColorSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.text_color_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(10), 0, dp(6))
        }
        val lyricsColorSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lyricsColorSpeedButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleLyricsColorSpeedButtons(selectedSpeed: Int) {
            for ((spdId, tv) in lyricsColorSpeedButtons) {
                styleM3ChipPill(tv, spdId == selectedSpeed)
            }
        }
        textColorSpeedOptions.forEachIndexed { idx, (spdId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < textColorSpeedOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    syncPreviewForLyricsStyle()
                    if (currentLyricsTextColorSpeed != spdId) {
                        currentLyricsTextColorSpeed = spdId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, spdId)
                            .apply()
                        styleLyricsColorSpeedButtons(spdId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsColorSpeedButtons.add(Pair(spdId, pill))
            lyricsColorSpeedRow.addView(pill)
        }
        styleLyricsColorSpeedButtons(currentLyricsTextColorSpeed)

        val lyricsCustomColorsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentLyricsTextColorMode == 2) View.VISIBLE else View.GONE
            setPadding(0, dp(10), 0, dp(2))
        }
        val lyricsCustomSlotsTitleTv = TextView(this).apply {
            text = getString(R.string.text_color_custom_slots_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(6))
        }
        val lyricsCustomSlotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lyricsSlotPills = mutableListOf<Triple<Int, LinearLayout, Pair<View, TextView>>>()

        val lyricsCustomPaletteScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(8), 0, dp(2))
        }
        val lyricsCustomPaletteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lyricsCustomPaletteScroll.addView(lyricsCustomPaletteRow)

        val quickLyricsColorViews = mutableListOf<Pair<Int, View>>()
        var btnLyricsHexColor: TextView? = null

        fun styleLyricsCustomColorSwatches() {
            for ((slotIdx, slotWrap, dotAndTv) in lyricsSlotPills) {
                val (dotV, labelTv) = dotAndTv
                val isSelectedSlot = (slotIdx == activeLyricsCustomSlot)
                val slotColor = currentLyricsCustomColors[slotIdx]
                dotV.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(slotColor)
                    setStroke(dp(1), palette.pillUnselectedStroke)
                }
                labelTv.setTextColor(if (isSelectedSlot) palette.accentOnPrimary else palette.bodyText)
                labelTv.typeface = if (isSelectedSlot) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                slotWrap.background = createTonalRipple(
                    createGlassOrTonalBackground(
                        this@MainActivity,
                        palette,
                        if (isSelectedSlot) palette.accent else if (palette.isLiquidGlass) palette.glassPillBg else palette.pillUnselectedBg,
                        dp(99).toFloat(),
                        drawInnerSheen = !isSelectedSlot
                    )
                )
            }
            val selectedRgb = currentLyricsCustomColors[activeLyricsCustomSlot] and 0x00FFFFFF
            var matchedPreset = false
            for ((swatchColor, dot) in quickLyricsColorViews) {
                val isSelected = ((swatchColor and 0x00FFFFFF) == selectedRgb)
                if (isSelected) matchedPreset = true
                dot.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(swatchColor)
                    setStroke(
                        if (isSelected) dp(3) else dp(1),
                        if (isSelected) palette.accent else palette.pillUnselectedStroke
                    )
                }
            }
            btnLyricsHexColor?.apply {
                val hexLabel = if (!matchedPreset) {
                    String.format(Locale.US, "#%06X", selectedRgb)
                } else {
                    getString(R.string.metadata_color_hex_btn)
                }
                text = hexLabel
                styleM3ChipPill(this, !matchedPreset)
            }
        }

        fun applyCustomLyricsColor(newColor: Int) {
            val opaqueColor = newColor or (0xFF shl 24)
            currentLyricsCustomColors[activeLyricsCustomSlot] = opaqueColor
            currentLyricsTextColorMode = 2
            syncPreviewForLyricsStyle()
            val slotKey = when (activeLyricsCustomSlot) {
                1 -> BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2
                2 -> BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3
                else -> BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1
            }
            prefs.edit()
                .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, 2)
                .putInt(slotKey, opaqueColor)
                .apply()
            styleLyricsCustomColorSwatches()
            refreshLivePreview()
            notifySettingsChanged()
        }

        for (slotIdx in 0..2) {
            val slotWrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(7), dp(10), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (slotIdx < 2) marginEnd = dp(6)
                }
            }
            val slotDot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                    marginEnd = dp(6)
                }
            }
            val slotLabel = TextView(this).apply {
                text = getString(R.string.text_color_slot_label, slotIdx + 1)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            slotWrap.addView(slotDot)
            slotWrap.addView(slotLabel)
            slotWrap.setOnClickListener {
                activeLyricsCustomSlot = slotIdx
                styleLyricsCustomColorSwatches()
            }
            lyricsSlotPills.add(Triple(slotIdx, slotWrap, Pair(slotDot, slotLabel)))
            lyricsCustomSlotsRow.addView(slotWrap)
        }

        quickMetaColors.forEach { swatchColor ->
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    applyCustomLyricsColor(swatchColor)
                }
            }
            quickLyricsColorViews.add(Pair(swatchColor, dot))
            lyricsCustomPaletteRow.addView(dot)
        }

        val lyricsHexBtn = TextView(this).apply {
            text = getString(R.string.metadata_color_hex_btn)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                showHexColorPickerDialog(currentLyricsCustomColors[activeLyricsCustomSlot]) { applyCustomLyricsColor(it) }
            }
        }
        btnLyricsHexColor = lyricsHexBtn
        lyricsCustomPaletteRow.addView(lyricsHexBtn)
        styleLyricsCustomColorSwatches()

        lyricsCustomColorsContainer.addView(lyricsCustomSlotsTitleTv)
        lyricsCustomColorsContainer.addView(lyricsCustomSlotsRow)
        lyricsCustomColorsContainer.addView(lyricsCustomPaletteScroll)

        lyricsTextColorExtrasContainer.addView(lyricsColorSpeedTitleTv)
        lyricsTextColorExtrasContainer.addView(lyricsColorSpeedRow)
        lyricsTextColorExtrasContainer.addView(lyricsCustomColorsContainer)

        fun styleLyricsColorModeButtons(selectedMode: Int) {
            for ((modeId, tv) in lyricsColorModeButtons) {
                styleM3ChipPill(tv, modeId == selectedMode)
            }
        }

        textColorModeOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < textColorModeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    syncPreviewForLyricsStyle()
                    if (currentLyricsTextColorMode != modeId) {
                        currentLyricsTextColorMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, modeId)
                            .apply()
                        styleLyricsColorModeButtons(modeId)
                        lyricsTextColorExtrasContainer.visibility = if (modeId != 0) View.VISIBLE else View.GONE
                        lyricsCustomColorsContainer.visibility = if (modeId == 2) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsColorModeButtons.add(Pair(modeId, pill))
            lyricsColorModeRow.addView(pill)
        }
        styleLyricsColorModeButtons(currentLyricsTextColorMode)

        fun updateLyricsSubControlsVisibility() {
            val showLock = (currentLyricsScreenTarget == 0 || currentLyricsScreenTarget == 2)
            val showHome = (currentLyricsScreenTarget == 1 || currentLyricsScreenTarget == 2)
            lyricsLockVerticalSlider.container.visibility = if (showLock) View.VISIBLE else View.GONE
            lyricsHomeVerticalContainer.visibility = if (showHome) View.VISIBLE else View.GONE
            lyricsHomeFixedNoteTv.visibility = if (showHome && currentLockscreenOnly) View.VISIBLE else View.GONE
        }

        lyricsTargetOptions.forEachIndexed { idx, (targetId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < lyricsTargetOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (targetId == 0 && isPreviewHomeMode) {
                        isPreviewHomeMode = false
                    } else if (targetId == 1 && !isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    if (currentLyricsScreenTarget != targetId) {
                        currentLyricsScreenTarget = targetId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET, targetId)
                            .apply()
                        styleLyricsTargetButtons(targetId)
                        updateLyricsSubControlsVisibility()
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            lyricsTargetButtons.add(Pair(targetId, pill))
            lyricsTargetRow.addView(pill)
        }
        styleLyricsTargetButtons(currentLyricsScreenTarget)

        lyricsLinesOptions.forEachIndexed { idx, (lineCount, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < lyricsLinesOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentLyricsLayoutLines != lineCount) {
                        currentLyricsLayoutLines = lineCount
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, lineCount)
                            .apply()
                        styleLyricsLinesButtons(lineCount)
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            lyricsLinesButtons.add(Pair(lineCount, pill))
            lyricsLinesRow.addView(pill)
        }
        styleLyricsLinesButtons(currentLyricsLayoutLines)

        lyricsSyncOptions.forEachIndexed { idx, (syncId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < lyricsSyncOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentLyricsSyncMode != syncId) {
                        currentLyricsSyncMode = syncId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, syncId)
                            .apply()
                        styleLyricsSyncButtons(syncId)
                        lyricsSyllableAnimContainer.visibility = if (syncId == 1) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                        refreshAccordionSummaries()
                    }
                    refreshLivePreview()
                }
            }
            lyricsSyncButtons.add(Pair(syncId, pill))
            lyricsSyncRow.addView(pill)
        }
        styleLyricsSyncButtons(currentLyricsSyncMode)

        updateLyricsSubControlsVisibility()

        lyricsOptionsContainer.addView(lyricsTargetTitleTv)
        lyricsOptionsContainer.addView(lyricsTargetRow)
        lyricsOptionsContainer.addView(lyricsLinesTitleTv)
        lyricsOptionsContainer.addView(lyricsLinesRow)
        lyricsOptionsContainer.addView(lyricsSyncTitleTv)
        lyricsOptionsContainer.addView(lyricsSyncRow)
        lyricsOptionsContainer.addView(lyricsSyllableAnimContainer)
        lyricsOptionsContainer.addView(lyricsSyncHintTv)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsLockVerticalSlider.container)
        lyricsOptionsContainer.addView(lyricsHomeVerticalContainer)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsOffsetSlider.container)
        lyricsOptionsContainer.addView(lyricsOffsetResetRow)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsHideMetadataRow.container)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsRomanizeRow.container)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsAlignmentTitleTv)
        lyricsOptionsContainer.addView(lyricsAlignmentRow)
        lyricsOptionsContainer.addView(createSpacer(8))
        lyricsOptionsContainer.addView(lyricsSizeSlider.container)
        lyricsOptionsContainer.addView(createThinDivider())
        lyricsOptionsContainer.addView(lyricsWidthSlider.container)
        lyricsOptionsContainer.addView(lyricsFontTitleTv)
        lyricsOptionsContainer.addView(lyricsFontScroll)
        val lyricsGlowTitleTv = TextView(this).apply {
            text = getString(R.string.lyrics_glow_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(12), 0, dp(6))
        }
        val lyricsGlowRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val lyricsGlowButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleLyricsGlowButtons(selectedMode: Int) {
            for ((modeId, tv) in lyricsGlowButtons) {
                styleM3ChipPill(tv, modeId == selectedMode)
            }
        }
        glowModeOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < glowModeOptions.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    syncPreviewForLyricsStyle()
                    if (currentLyricsGlowMode != modeId) {
                        currentLyricsGlowMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE, modeId)
                            .putBoolean(BlurVideoWallpaperService.KEY_GLOW_SCALE_V43_MIGRATED, true)
                            .apply()
                        styleLyricsGlowButtons(modeId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            lyricsGlowButtons.add(Pair(modeId, pill))
            lyricsGlowRow.addView(pill)
        }
        styleLyricsGlowButtons(currentLyricsGlowMode)

        lyricsOptionsContainer.addView(lyricsColorTitleTv)
        lyricsOptionsContainer.addView(lyricsColorModeScroll)
        lyricsOptionsContainer.addView(lyricsTextColorExtrasContainer)
        lyricsOptionsContainer.addView(lyricsGlowTitleTv)
        lyricsOptionsContainer.addView(lyricsGlowRow)

        val showLyricsRow = createSwitchRow(
            title = getString(R.string.chk_show_lyrics_title),
            desc = getString(R.string.chk_show_lyrics_desc),
            initialChecked = currentShowSyncedLyrics
        ) { newState ->
            currentShowSyncedLyrics = newState
            lyricsOptionsContainer.visibility = if (newState) View.VISIBLE else View.GONE
            updateLyricsSubControlsVisibility()
            if (newState && currentLyricsScreenTarget == 0 && isPreviewHomeMode) {
                isPreviewHomeMode = false
            } else if (newState && currentLyricsScreenTarget == 1 && !isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
            refreshAccordionSummaries()
        }

        accLyrics.contentContainer.addView(showLyricsRow.container)
        accLyrics.contentContainer.addView(lyricsOptionsContainer)

        onUpdateLyricsSubControls = { updateLyricsSubControlsVisibility() }
        resetUiCallbacks.add {
            showLyricsRow.switchView.setChecked(false, animate = true)
            lyricsOptionsContainer.visibility = View.GONE
            styleLyricsTargetButtons(0)
            styleLyricsLinesButtons(2)
            styleLyricsSyncButtons(0)
            styleLyricsSyllableAnimButtons(0)
            lyricsSyllableAnimContainer.visibility = View.GONE
            lyricsLockVerticalSlider.seekBar.progress = 76
            lyricsLockVerticalSlider.valueTv.text = "76%"
            lyricsHomeVerticalSlider.seekBar.progress = 22
            lyricsHomeVerticalSlider.valueTv.text = "22%"
            lyricsOffsetSlider.seekBar.progress = (0 - (-1500)) / 50
            lyricsOffsetSlider.valueTv.text = formatLyricsOffsetMs(0)
            lyricsHideMetadataRow.switchView.setChecked(true, animate = true)
            lyricsRomanizeRow.switchView.setChecked(false, animate = true)
            styleLyricsAlignmentButtons(1)
            lyricsSizeSlider.seekBar.progress = (100 - 60) / 5
            lyricsSizeSlider.valueTv.text = "100%"
            lyricsWidthSlider.seekBar.progress = (100 - 40) / 5
            lyricsWidthSlider.valueTv.text = "100%"
            styleLyricsFontButtons(0)
            styleLyricsColorModeButtons(0)
            styleLyricsColorSpeedButtons(1)
            lyricsTextColorExtrasContainer.visibility = View.GONE
            lyricsCustomColorsContainer.visibility = View.GONE
            styleLyricsCustomColorSwatches()
            styleLyricsGlowButtons(0)
            updateLyricsSubControlsVisibility()
        }
    }


    private fun applyVisualPreset(preset: VisualPreset, prefs: SharedPreferences) {
        val resolvedGyro = preset.gyroParallax && hasGyroscope
        currentOffsetPercent = preset.topOffset
        currentHomeOffsetPercent = preset.homeTopOffset
        currentBlurPercent = preset.blurStrength
        currentHomeBlurPercent = preset.homeBlurStrength
        currentBgToneBalancePercent = preset.bgToneBalancePercent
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

        presetApplyUiCallbacks.forEach { it(preset, resolvedGyro) }

        updateTintedGradientsVisibility()
        updatePresetButtonsHighlight()
        refreshAccordionSummaries()
        refreshLivePreview()

        prefs.edit()
            .putInt("top_offset_percent", preset.topOffset)
            .putInt("home_top_offset_percent", preset.homeTopOffset)
            .putInt("blur_strength_percent", preset.blurStrength)
            .putInt("home_blur_strength_percent", preset.homeBlurStrength)
            .putFloat(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, preset.bgToneBalancePercent / 100f)
            .putInt("blur_color_tint_percent", if (preset.bgToneBalancePercent > 50) (preset.bgToneBalancePercent - 50) * 2 else 0)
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


    private fun resetLockAndHomeDefaults(prefs: SharedPreferences) {
        currentOffsetPercent = 20
        currentHomeOffsetPercent = 20
        currentLandscapeHorizontalPercent = 50
        currentBlurPercent = 100
        currentHomeBlurPercent = 100
        currentBgToneBalancePercent = 50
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
        currentLockEdgeSoftnessPercent = 35
        currentHomeEdgeSoftnessPercent = 35
        currentStaticZoomEnabled = false
        currentCoverZoomOnAnimated = false
        currentHomeBlurBrightness = 82
        currentStaticZoomCycleSec = 12
        currentStaticZoomIntensityPercent = 6
        currentLockStaticFluidBg = false
        currentLockStaticBgStyle = 0
        currentLockStaticFluidSpeed = 1
        currentLockStaticFluidFrosted = false
        currentLockFluidOnAnimated = false
        currentHomeCoverFluidBg = false
        currentHomeCoverBgStyle = 0
        currentHomeCoverFluidSpeed = 1
        currentHomeCoverFluidFrosted = false
        currentHomeCoverFluidOnAnimated = false
        currentTrackTransitionStyle = 0
        currentTrackTransitionRandom = false
        currentTrackTransitionSpeed = 1
        currentNightDimmerMode = 0
        currentNightDimmerExtra = 20
        currentNightDimmerStartMin = 1320
        currentNightDimmerEndMin = 360
        currentShowTrackMetadata = false
        currentMetadataScreenTarget = 0
        currentMetadataLockVerticalPercent = 78
        currentMetadataHomeVerticalPercent = 22
        currentMetadataAlignment = 1
        currentMetadataTextSizePercent = 100
        currentMetadataWidthPercent = 100
        currentMetadataFontStyle = 0
        currentMetadataAnimation = 0
        currentMetadataColorMode = 0
        currentMetadataCustomColor = Color.WHITE
        currentMetadataTextColorMode = 0
        currentMetadataTextColorSpeed = 1
        currentMetadataCustomColors[0] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
        currentMetadataCustomColors[1] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
        currentMetadataCustomColors[2] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
        activeMetadataCustomSlot = 0
        currentMetadataGlowMode = 0
        currentShowSyncedLyrics = false
        currentLyricsScreenTarget = 0
        currentLyricsLayoutLines = 2
        currentLyricsSyncMode = 0
        currentLyricsSyllableAnim = 0
        currentLyricsOffsetMs = 0
        currentLyricsLockVerticalPercent = 76
        currentLyricsHomeVerticalPercent = 22
        currentLyricsHideMetadata = true
        currentLyricsRomanize = false
        currentLyricsAlignment = 1
        currentLyricsTextSizePercent = 100
        currentLyricsWidthPercent = 100
        currentLyricsFontStyle = 0
        currentLyricsColorMode = 0
        currentLyricsCustomColor = Color.WHITE
        currentLyricsTextColorMode = 0
        currentLyricsTextColorSpeed = 1
        currentLyricsCustomColors[0] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
        currentLyricsCustomColors[1] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
        currentLyricsCustomColors[2] = BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
        activeLyricsCustomSlot = 0
        currentLyricsGlowMode = 0

        resetUiCallbacks.forEach { it() }
        updateTintedGradientsVisibility()
        updatePresetButtonsHighlight()
        refreshAccordionSummaries()
        refreshLivePreview()

        prefs.edit()
            .putInt("top_offset_percent", 20)
            .putInt("home_top_offset_percent", 20)
            .putInt("landscape_horizontal_percent", 50)
            .putInt("blur_strength_percent", 100)
            .putInt("home_blur_strength_percent", 100)
            .putFloat(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, 0.5f)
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
            .putInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35)
            .putInt(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT, 35)
            .putBoolean("static_cover_zoom_enabled", false)
            .putBoolean(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, false)
            .putInt("static_cover_zoom_cycle_sec", 12)
            .putInt("static_cover_zoom_intensity_percent", 6)
            .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false)
            .putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, 0)
            .putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, 1)
            .putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false)
            .putBoolean(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED, false)
            .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG, false)
            .putInt(BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE, 0)
            .putInt(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED, 1)
            .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED, false)
            .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED, false)
            .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, 0)
            .putBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false)
            .putInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, 1)
            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, 20)
            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, 1320)
            .putInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, 360)
            .putBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, false)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET, 0)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, 78)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT, 22)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, 1)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 100)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT, 100)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, 0)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, 0)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR, Color.WHITE)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED, 1)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3)
            .putInt(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE, 0)
            .putBoolean(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS, false)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, 2)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT, 76)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT, 22)
            .putBoolean(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA, true)
            .putBoolean(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, false)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, 1)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, 100)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT, 100)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR, Color.WHITE)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, 0)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, 1)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3)
            .putInt(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE, 0)
            .putBoolean(BlurVideoWallpaperService.KEY_GLOW_SCALE_V43_MIGRATED, true)
            .apply()
        notifySettingsChanged()
    }


    private fun buildHomeTab(tabHomeContainer: LinearLayout, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        val lockStaticBgStyleOptions = getLockStaticBgStyleOptions()
        val fluidScopeOptions = getFluidScopeOptions()
        val lockFluidSpeedOptions = getLockFluidSpeedOptions()
        // =========================================================================
        // ABA 2: INÍCIO (SELETOR ÚNICO DE 3 PÍLULAS: COM CAPA | DIFUSÃO | FOTO FIXA)
        // =========================================================================
        val homeOffsetCard = createSliderCard(
            title = getString(R.string.slider_home_offset_title),
            subtitle = getString(R.string.slider_home_offset_sub),
            min = 0,
            max = 60,
            initialValue = currentHomeOffsetPercent,
            useCardBackground = false,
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

        val homeBlurStrengthCard = createSliderCard(
            title = getString(R.string.slider_home_blur_title),
            subtitle = getString(R.string.slider_home_blur_sub),
            min = 20,
            max = 100,
            initialValue = currentHomeBlurPercent,
            useCardBackground = false,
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

        val homeExpandCard = createSliderCard(
            title = getString(R.string.slider_home_expand_title),
            subtitle = getString(R.string.slider_home_expand_sub),
            min = 0,
            max = 100,
            initialValue = currentHomeExpansionPercent,
            useCardBackground = false,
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

        val homeModeCard = createCardLayout()
        homeModeCard.addView(createSectionLabel(getString(R.string.section_home_mode_title)))

        val homeModePillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }

        val homeModeDescTv = TextView(this).apply {
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2), dp(8), dp(2), 0)
        }

        val homeDetailsCard = createCardLayout()

        // Sub-container 1: Topo do modo "Com Capa" (Posição Vertical)
        homePosSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeOffsetCard.container)
            addView(createThinDivider())
        }

        // Sub-container 2: Topo do modo "Difusão" (Estilo + Velocidade + Vidro Fosco)
        val homeBlurStyleTitleTv = TextView(this).apply {
            text = getString(R.string.home_blur_style_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, dp(8))
        }

        val homeBlurStyleScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val homeBlurStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        homeBlurStyleScroll.addView(homeBlurStyleRow)

        val homeBlurStyleOptions = listOf(
            Pair(0, getString(R.string.home_blur_style_classic)),
            Pair(1, getString(R.string.home_blur_style_fluid)),
            Pair(2, getString(R.string.home_blur_style_spin)),
            Pair(3, getString(R.string.home_blur_style_aurora)),
            Pair(4, getString(R.string.home_blur_style_orbs))
        )
        val homeBlurStyleButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleHomeBlurStyleButtons(selectedStyle: Int) {
            for ((styleId, tv) in homeBlurStyleButtons) {
                val isSelected = (styleId == selectedStyle)
                styleM3ChipPill(tv, isSelected)
            }
        }

        homeBlurStyleOptions.forEachIndexed { idx, (styleId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < homeBlurStyleOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    if (currentHomeBlurStyle != styleId) {
                        currentHomeBlurStyle = styleId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, styleId)
                            .putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, styleId != 0)
                            .apply()
                        styleHomeBlurStyleButtons(styleId)
                        homeBlurFluidSpeedContainer?.visibility = if (styleId != 0) View.VISIBLE else View.GONE
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            homeBlurStyleButtons.add(Pair(styleId, pill))
            homeBlurStyleRow.addView(pill)
        }
        styleHomeBlurStyleButtons(currentHomeBlurStyle)

        homeBlurFluidSpeedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentHomeBlurStyle != 0) View.VISIBLE else View.GONE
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
                styleM3ChipPill(tv, isSelected)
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

        homeBlurFluidSpeedContainer?.addView(homeBlurFluidSpeedTitleTv)
        homeBlurFluidSpeedContainer?.addView(homeBlurFluidSpeedRow)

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

        val homeDiffusionTopContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeBlurStyleTitleTv)
            addView(homeBlurStyleScroll)
            addView(homeBlurFluidSpeedContainer)
            addView(createSpacer(4))
            addView(homeBlurFluidFrostedRow.container)
            addView(createThinDivider())
        }

        // Sub-container 3: Slider único de Intensidade do Blur (Tela Inicial) — visível em "Com Capa" e "Difusão"
        homeBlurSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeBlurStrengthCard.container)
            addView(createThinDivider())
        }

        val homeEdgeSoftnessCard = createSliderCard(
            title = getString(R.string.slider_home_edge_softness_title),
            subtitle = getString(R.string.slider_home_edge_softness_sub),
            min = 0,
            max = 100,
            initialValue = currentHomeEdgeSoftnessPercent,
            useCardBackground = false,
            onTouchStart = {
                if (!isPreviewHomeMode) {
                    isPreviewHomeMode = true
                    refreshLivePreview()
                }
            }
        ) { value, fromUser ->
            currentHomeEdgeSoftnessPercent = value
            refreshLivePreview()
            if (fromUser) {
                prefs.edit().putInt(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT, value).apply()
                notifySettingsChanged()
            }
        }

        val homeCoverFluidSubContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (currentHomeCoverFluidBg) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
        }

        val homeCoverBgStyleTitleTv = TextView(this).apply {
            text = getString(R.string.lock_static_bg_style_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(6), 0, dp(6))
        }
        val homeCoverBgStyleScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, dp(8))
        }
        val homeCoverBgStyleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        homeCoverBgStyleScroll.addView(homeCoverBgStyleRow)

        val homeCoverBgStyleButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleHomeCoverBgStyleButtons(selectedStyle: Int) {
            for ((styleId, tv) in homeCoverBgStyleButtons) {
                styleM3ChipPill(tv, styleId == selectedStyle)
            }
        }
        lockStaticBgStyleOptions.forEachIndexed { idx, (styleId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < lockStaticBgStyleOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    if (currentHomeCoverBgStyle != styleId) {
                        currentHomeCoverBgStyle = styleId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE, styleId)
                            .apply()
                        styleHomeCoverBgStyleButtons(styleId)
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            homeCoverBgStyleButtons.add(Pair(styleId, pill))
            homeCoverBgStyleRow.addView(pill)
        }
        styleHomeCoverBgStyleButtons(currentHomeCoverBgStyle)

        val homeCoverFluidScopeTitleTv = TextView(this).apply {
            text = getString(R.string.fluid_scope_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(2), 0, dp(6))
        }
        val homeCoverFluidScopeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val homeCoverFluidScopeButtons = mutableListOf<Pair<Boolean, TextView>>()
        fun styleHomeCoverFluidScopeButtons(onAnimated: Boolean) {
            for ((flag, tv) in homeCoverFluidScopeButtons) {
                styleM3ChipPill(tv, flag == onAnimated)
            }
        }
        fluidScopeOptions.forEachIndexed { idx, (flag, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < fluidScopeOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentHomeCoverFluidOnAnimated != flag) {
                        currentHomeCoverFluidOnAnimated = flag
                        prefs.edit()
                            .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED, flag)
                            .apply()
                        styleHomeCoverFluidScopeButtons(flag)
                        notifySettingsChanged()
                    }
                }
            }
            homeCoverFluidScopeButtons.add(Pair(flag, pill))
            homeCoverFluidScopeRow.addView(pill)
        }
        styleHomeCoverFluidScopeButtons(currentHomeCoverFluidOnAnimated)

        val homeCoverFluidSpeedTitleTv = TextView(this).apply {
            text = getString(R.string.lock_static_fluid_speed_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(2), 0, dp(6))
        }
        val homeCoverFluidSpeedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val homeCoverFluidSpeedButtons = mutableListOf<Pair<Int, TextView>>()
        fun styleHomeCoverFluidSpeedButtons(selectedSpeed: Int) {
            for ((spd, tv) in homeCoverFluidSpeedButtons) {
                styleM3ChipPill(tv, spd == selectedSpeed)
            }
        }
        lockFluidSpeedOptions.forEachIndexed { idx, (spd, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < lockFluidSpeedOptions.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (currentHomeCoverFluidSpeed != spd) {
                        currentHomeCoverFluidSpeed = spd
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED, spd)
                            .apply()
                        styleHomeCoverFluidSpeedButtons(spd)
                        notifySettingsChanged()
                    }
                }
            }
            homeCoverFluidSpeedButtons.add(Pair(spd, pill))
            homeCoverFluidSpeedRow.addView(pill)
        }
        styleHomeCoverFluidSpeedButtons(currentHomeCoverFluidSpeed)

        val homeCoverFluidFrostedRow = createSwitchRow(
            title = getString(R.string.chk_lock_static_fluid_frosted_title),
            desc = getString(R.string.chk_lock_static_fluid_frosted_desc),
            initialChecked = currentHomeCoverFluidFrosted
        ) { newState ->
            currentHomeCoverFluidFrosted = newState
            if (!isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        homeCoverFluidSubContainer.addView(homeCoverBgStyleTitleTv)
        homeCoverFluidSubContainer.addView(homeCoverBgStyleScroll)
        homeCoverFluidSubContainer.addView(homeCoverFluidScopeTitleTv)
        homeCoverFluidSubContainer.addView(homeCoverFluidScopeRow)
        homeCoverFluidSubContainer.addView(homeCoverFluidSpeedTitleTv)
        homeCoverFluidSubContainer.addView(homeCoverFluidSpeedRow)
        homeCoverFluidSubContainer.addView(createThinDivider())
        homeCoverFluidSubContainer.addView(homeCoverFluidFrostedRow.container)

        val homeCoverFluidRow = createSwitchRow(
            title = getString(R.string.chk_home_cover_fluid_title),
            desc = getString(R.string.chk_home_cover_fluid_desc),
            initialChecked = currentHomeCoverFluidBg
        ) { newState ->
            currentHomeCoverFluidBg = newState
            homeCoverFluidSubContainer.visibility = if (newState) View.VISIBLE else View.GONE
            if (!isPreviewHomeMode) {
                isPreviewHomeMode = true
            }
            prefs.edit()
                .putBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG, newState)
                .apply()
            refreshLivePreview()
            notifySettingsChanged()
        }

        // Sub-container 4: Base do modo "Com Capa" (Suavização das Bordas + Expansão + Fundo Fluido da Tela Inicial)
        homeExpandSliderContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeEdgeSoftnessCard.container)
            addView(createThinDivider())
            addView(homeExpandCard.container)
            addView(createThinDivider())
            addView(homeCoverFluidRow.container)
            addView(homeCoverFluidSubContainer)
        }

        // Sub-container 5: Base do modo "Difusão" (Brilho + Papel de Parede de Espera da Tela Inicial)
        val homeBlurSectionTitle = TextView(this).apply {
            text = getString(R.string.home_blur_photo_section_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(8), 0, 0)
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

        val clearHomeBlurBtn = createSecondaryButton(getString(R.string.btn_clear_home_wallpaper)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            visibility = View.GONE
            setOnClickListener {
                clearHomeBlurStandbyWallpaper()
            }
        }
        btnClearHomeBlurWallpaper = clearHomeBlurBtn

        homeBlurPhotoContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeBlurBrightSlider.container)
            addView(createThinDivider())
            addView(homeBlurSectionTitle)
            addView(homeBlurPhotoRow)
            addView(homeBlurButtonsRow)
            addView(clearHomeBlurBtn)
        }

        // Sub-container 6: Papel de Parede da Tela Inicial (Modo "Com Capa" em espera e Modo "Foto Fixa")
        val homeCoverStandbyDivider = createThinDivider().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }

        val homeSectionTitle = TextView(this).apply {
            text = getString(R.string.home_photo_section_title)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), 0, 0, 0)
        }

        val homeSectionDescTv = TextView(this).apply {
            text = getString(R.string.home_cover_standby_section_desc)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(3), dp(2), 0)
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

        val clearHomeBtn = createSecondaryButton(getString(R.string.btn_clear_home_wallpaper)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            visibility = View.GONE
            setOnClickListener {
                clearHomeStandbyWallpaper()
            }
        }
        btnClearHomeWallpaper = clearHomeBtn

        homePhotoContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(homeCoverStandbyDivider)
            addView(homeSectionTitle)
            addView(homeSectionDescTv)
            addView(homePhotoRow)
            addView(homeButtonsRow)
            addView(clearHomeBtn)
        }

        homeDetailsCard.addView(homePosSliderContainer)
        homeDetailsCard.addView(homeDiffusionTopContainer)
        homeDetailsCard.addView(homeBlurSliderContainer)
        homeDetailsCard.addView(homeExpandSliderContainer)
        homeDetailsCard.addView(homeBlurPhotoContainer)
        homeDetailsCard.addView(homePhotoContainer)

        val homeModeOptions = listOf(
            Pair(0, getString(R.string.home_mode_cover)),
            Pair(1, getString(R.string.home_mode_diffusion)),
            Pair(2, getString(R.string.home_mode_fixed_photo))
        )
        val homeModeButtons = mutableListOf<Pair<Int, TextView>>()

        fun getActiveHomeMode(): Int = when {
            currentHomeUseAlbumBlur -> 1
            currentLockscreenOnly -> 2
            else -> 0
        }

        fun applyHomeModeUI(mode: Int) {
            for ((modeId, tv) in homeModeButtons) {
                val isSelected = (modeId == mode)
                styleM3ChipPill(tv, isSelected)
            }
            homeModeDescTv.text = when (mode) {
                1 -> getString(R.string.chk_home_blur_desc)
                2 -> getString(R.string.chk_lockscreen_only_desc)
                else -> getString(R.string.home_mode_desc_cover)
            }
            homePosSliderContainer?.visibility = if (mode == 0) View.VISIBLE else View.GONE
            homeDiffusionTopContainer.visibility = if (mode == 1) View.VISIBLE else View.GONE
            homeBlurSliderContainer?.visibility = if (mode == 0 || mode == 1) View.VISIBLE else View.GONE
            homeExpandSliderContainer?.visibility = if (mode == 0) View.VISIBLE else View.GONE
            homeBlurPhotoContainer?.visibility = if (mode == 1) View.VISIBLE else View.GONE
            homePhotoContainer?.visibility = if (mode == 0 || mode == 2) View.VISIBLE else View.GONE
            homeCoverStandbyDivider.visibility = if (mode == 0) View.VISIBLE else View.GONE
            homeSectionTitle.text = if (mode == 0) {
                getString(R.string.home_cover_standby_section_title)
            } else {
                getString(R.string.home_photo_section_title)
            }
            homeSectionDescTv.visibility = if (mode == 0) View.VISIBLE else View.GONE
        }

        homeModeOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < homeModeOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!isPreviewHomeMode) {
                        isPreviewHomeMode = true
                    }
                    val targetHomeBlur = (modeId == 1)
                    val targetLockOnly = (modeId == 2)
                    if (currentHomeUseAlbumBlur != targetHomeBlur || currentLockscreenOnly != targetLockOnly) {
                        currentHomeUseAlbumBlur = targetHomeBlur
                        currentLockscreenOnly = targetLockOnly
                        prefs.edit()
                            .putBoolean("home_use_album_blur", targetHomeBlur)
                            .putBoolean("lockscreen_only_mode", targetLockOnly)
                            .apply()
                        applyHomeModeUI(modeId)
                        onUpdateMetadataSubControls?.invoke()
                        onUpdateLyricsSubControls?.invoke()
                        notifySettingsChanged()
                    }
                    refreshLivePreview()
                }
            }
            homeModeButtons.add(Pair(modeId, pill))
            homeModePillsRow.addView(pill)
        }
        applyHomeModeUI(getActiveHomeMode())

        homeModeCard.addView(homeModePillsRow)
        homeModeCard.addView(homeModeDescTv)

        tabHomeContainer.addView(homeModeCard)
        tabHomeContainer.addView(createSpacer(10))
        tabHomeContainer.addView(homeDetailsCard)

        presetApplyUiCallbacks.add { preset, _ ->
            homeOffsetCard.seekBar.progress = preset.homeTopOffset
            homeOffsetCard.valueTv.text = "${preset.homeTopOffset}%"
            homeBlurStrengthCard.seekBar.progress = preset.homeBlurStrength - 20
            homeBlurStrengthCard.valueTv.text = "${preset.homeBlurStrength}%"
            homeExpandCard.seekBar.progress = preset.homeCoverExpansion
            homeExpandCard.valueTv.text = "${preset.homeCoverExpansion}%"
        }
        resetUiCallbacks.add {
            homeOffsetCard.seekBar.progress = 20
            homeOffsetCard.valueTv.text = "20%"
            homeBlurStrengthCard.seekBar.progress = 80
            homeBlurStrengthCard.valueTv.text = "100%"
            homeEdgeSoftnessCard.seekBar.progress = 35
            homeEdgeSoftnessCard.valueTv.text = "35%"
            homeExpandCard.seekBar.progress = 0
            homeExpandCard.valueTv.text = "0%"
            homeBlurBrightSlider.seekBar.progress = 42
            homeBlurBrightSlider.valueTv.text = "82%"
            homeCoverFluidRow.switchView.setChecked(false, animate = true)
            styleHomeCoverBgStyleButtons(0)
            styleHomeCoverFluidScopeButtons(false)
            styleHomeCoverFluidSpeedButtons(1)
            homeCoverFluidFrostedRow.switchView.setChecked(false, animate = true)
            homeCoverFluidSubContainer.visibility = View.GONE
        }
    }


    private fun buildMediaTab(tabMediaContainer: LinearLayout, prefs: SharedPreferences, isLiquidGlass: Boolean) {
        // =========================================================================
        // ABA 3: MÍDIA (ESPERA DO BLOQUEIO + PAUSA + BUSCA DE CAPAS E PLAYERS)
        // =========================================================================
        // Card 1 — Papel de Parede de Espera (Bloqueio)
        val standbyLockCard = createCardLayout()
        standbyLockCard.addView(createSectionLabel(getString(R.string.section_standby_lock_title)))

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

        standbyLockCard.addView(photoDesc)
        standbyLockCard.addView(photoRow)
        standbyLockCard.addView(standbyButtonsRow)

        // Card 2 — Comportamento ao Pausar
        val pauseBehaviorCard = createCardLayout()
        pauseBehaviorCard.addView(createSectionLabel(getString(R.string.section_pause_behavior_title)))

        pauseDelayContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(16).toFloat(),
                drawInnerSheen = false
            )
            visibility = if (savedKeepLastCover) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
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
                styleM3ChipPill(tv, isSelected)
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

        pauseBehaviorCard.addView(keepLastCoverRow.container)
        pauseBehaviorCard.addView(pauseDelayContainer)
        pauseBehaviorCard.addView(createThinDivider())
        pauseBehaviorCard.addView(pauseCoverOnMusicPauseRow.container)

        // Card 3 — Busca de Capas e Players
        val searchPlayersCard = createCardLayout()
        searchPlayersCard.addView(createSectionLabel(getString(R.string.section_search_players_title)))

        val animatedCoversDivider = createThinDivider()
        val animatedCoversContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        val animatedCoversTitleTv = TextView(this).apply {
            text = getString(R.string.animated_covers_mode_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(8))
        }
        val animatedCoversScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val animatedCoversPillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        animatedCoversScroll.addView(animatedCoversPillsRow)
        val animatedCoversDescTv = TextView(this).apply {
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(8), 0, dp(2))
        }
        val animatedCoversOptions = listOf(
            Pair(0, getString(R.string.animated_covers_always)),
            Pair(1, getString(R.string.animated_covers_wifi)),
            Pair(2, getString(R.string.animated_covers_off))
        )
        val animatedCoversButtons = mutableListOf<Pair<Int, TextView>>()
        fun applyAnimatedCoversModeUI(selectedMode: Int) {
            for ((modeId, tv) in animatedCoversButtons) {
                styleM3ChipPill(tv, modeId == selectedMode)
            }
            animatedCoversDescTv.text = when (selectedMode) {
                1 -> getString(R.string.animated_covers_desc_wifi)
                2 -> getString(R.string.animated_covers_desc_off)
                else -> getString(R.string.animated_covers_desc_always)
            }
        }
        animatedCoversOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < animatedCoversOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (currentAnimatedCoversMode != modeId) {
                        currentAnimatedCoversMode = modeId
                        prefs.edit()
                            .putInt(BlurVideoWallpaperService.KEY_ANIMATED_COVERS_MODE, modeId)
                            .putBoolean("wifi_only_animated", modeId == 1)
                            .apply()
                        applyAnimatedCoversModeUI(modeId)
                        notifySettingsChanged()
                    }
                }
            }
            animatedCoversButtons.add(Pair(modeId, pill))
            animatedCoversPillsRow.addView(pill)
        }
        applyAnimatedCoversModeUI(currentAnimatedCoversMode)
        animatedCoversContainer.addView(animatedCoversTitleTv)
        animatedCoversContainer.addView(animatedCoversScroll)
        animatedCoversContainer.addView(animatedCoversDescTv)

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
                styleM3ChipPill(tv, isSelected)
            }
            searchModeDescTv.text = when (selectedMode) {
                1 -> getString(R.string.search_mode_desc_auto)
                2 -> getString(R.string.search_mode_desc_offline)
                else -> getString(R.string.search_mode_desc_online)
            }
            val animVis = if (selectedMode == 2) View.GONE else View.VISIBLE
            animatedCoversDivider.visibility = animVis
            animatedCoversContainer.visibility = animVis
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

        btnExcludedApps = createSecondaryButton("").apply {
            setOnClickListener { showExcludedAppsDialog() }
        }
        updateExcludedButtonCount()

        searchPlayersCard.addView(searchModeTitleTv)
        searchPlayersCard.addView(searchModePillsRow)
        searchPlayersCard.addView(searchModeDescTv)
        searchPlayersCard.addView(animatedCoversDivider)
        searchPlayersCard.addView(animatedCoversContainer)
        searchPlayersCard.addView(createSpacer(10))
        searchPlayersCard.addView(btnExcludedApps)

        val spotifyCanvasCard = buildSpotifyCanvasCard(prefs)

        tabMediaContainer.addView(standbyLockCard)
        tabMediaContainer.addView(createSpacer(10))
        tabMediaContainer.addView(pauseBehaviorCard)
        tabMediaContainer.addView(createSpacer(10))
        tabMediaContainer.addView(searchPlayersCard)
        tabMediaContainer.addView(createSpacer(10))
        tabMediaContainer.addView(spotifyCanvasCard)
    }


    private fun buildSpotifyCanvasCard(prefs: SharedPreferences): LinearLayout {
        // Card 4 — Spotify Canvas (Opcional)
        val spotifyCanvasCard = createCardLayout()
        val spotifyBadgeDot = WhatsNewUi.createDotBadgeView(this, palette)
        whatsNewBadgeViews[WhatsNewCatalog.BADGE_V50_SPOTIFY_CANVAS] = spotifyBadgeDot
        whatsNewTargetViews[WhatsNewCatalog.TARGET_SPOTIFY_CANVAS_CARD] = spotifyCanvasCard
        spotifyCanvasCard.addView(
            WhatsNewUi.createSectionHeaderWithBadge(
                this,
                createSectionLabel(getString(R.string.section_spotify_canvas_title)),
                spotifyBadgeDot
            )
        )

        var currentSpotifyEnabled = SpotifyPreferences.isCanvasEnabled(prefs)
        var currentSpotifyPriority = SpotifyPreferences.getCanvasPriority(prefs)

        val spotifyControlsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentSpotifyEnabled) View.VISIBLE else View.GONE
            setPadding(0, dp(4), 0, 0)
        }

        val spotifyStatusTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(2), dp(6), dp(2), dp(8))
        }

        val spotifyPriorityTitleTv = TextView(this).apply {
            text = getString(R.string.spotify_canvas_priority_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(2), dp(6), dp(2), dp(6))
        }

        val spotifyPriorityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val spotifyPriorityOptions = listOf(
            Pair(SpotifyPreferences.PRIORITY_FALLBACK, getString(R.string.spotify_canvas_priority_fallback)),
            Pair(SpotifyPreferences.PRIORITY_PRIORITIZE_SPOTIFY, getString(R.string.spotify_canvas_priority_spotify))
        )
        val spotifyPriorityButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleSpotifyPriorityButtons(selectedPriority: Int) {
            for ((pId, tv) in spotifyPriorityButtons) {
                styleM3ChipPill(tv, pId == selectedPriority)
            }
        }

        spotifyPriorityOptions.forEachIndexed { idx, (pId, label) ->
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < spotifyPriorityOptions.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    if (currentSpotifyPriority != pId) {
                        currentSpotifyPriority = pId
                        prefs.edit()
                            .putInt(SpotifyPreferences.KEY_SPOTIFY_CANVAS_PRIORITY, pId)
                            .apply()
                        styleSpotifyPriorityButtons(pId)
                        notifySettingsChanged()
                    }
                }
            }
            spotifyPriorityButtons.add(Pair(pId, pill))
            spotifyPriorityRow.addView(pill)
        }
        styleSpotifyPriorityButtons(currentSpotifyPriority)

        val btnSpotifyLogin = createSecondaryButton(getString(R.string.btn_spotify_login)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
            setOnClickListener {
                markWhatsNewBadgeSeen(WhatsNewCatalog.BADGE_V50_SPOTIFY_CANVAS)
                try {
                    suppressNextAutoUpdateCheck = true
                    val loginIntent = Intent(this@MainActivity, SpotifyLoginActivity::class.java)
                    @Suppress("DEPRECATION")
                    startActivityForResult(loginIntent, spotifyLoginRequest)
                } catch (_: Throwable) {
                    suppressNextAutoUpdateCheck = false
                    Toast.makeText(this@MainActivity, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
            }
        }

        val manualSpDcHintTv = TextView(this).apply {
            text = getString(R.string.spotify_sp_dc_manual_hint)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), dp(12), dp(2), dp(6))
        }

        val manualSpDcRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val editSpotifySpDc = EditText(this).apply {
            hint = getString(R.string.spotify_sp_dc_input_hint)
            setHintTextColor(palette.mutedText)
            setTextColor(palette.primaryText)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                setColor(palette.inputBg)
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        val btnSpotifyDisconnect = createSecondaryButton(getString(R.string.btn_spotify_disconnect)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
        }

        fun updateSpotifyAccountStatusUI() {
            val connected = SpotifyPreferences.hasSpDcCookie(this@MainActivity)
            if (connected) {
                spotifyStatusTv.text = getString(R.string.spotify_status_connected)
                spotifyStatusTv.setTextColor(palette.badgeOk)
                btnSpotifyDisconnect.visibility = View.VISIBLE
            } else {
                spotifyStatusTv.text = getString(R.string.spotify_status_disconnected)
                spotifyStatusTv.setTextColor(palette.secondaryText)
                btnSpotifyDisconnect.visibility = View.GONE
            }
        }
        refreshSpotifyCardUi = { updateSpotifyAccountStatusUI() }

        val btnSaveSpDc = createSecondaryButton(getString(R.string.btn_spotify_save_cookie)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val raw = editSpotifySpDc.text?.toString()
                if (SpotifyPreferences.saveSpDcCookie(this@MainActivity, raw)) {
                    markWhatsNewBadgeSeen(WhatsNewCatalog.BADGE_V50_SPOTIFY_CANVAS)
                    editSpotifySpDc.setText("")
                    updateSpotifyAccountStatusUI()
                    notifySettingsChanged()
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.toast_spotify_cookie_saved),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        getString(R.string.toast_spotify_cookie_invalid),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        btnSpotifyDisconnect.setOnClickListener {
            SpotifyPreferences.clearSpotifyWebSession(this@MainActivity)
            editSpotifySpDc.setText("")
            updateSpotifyAccountStatusUI()
            notifySettingsChanged()
            Toast.makeText(
                this@MainActivity,
                getString(R.string.toast_spotify_disconnected),
                Toast.LENGTH_SHORT
            ).show()
        }

        manualSpDcRow.addView(editSpotifySpDc)
        manualSpDcRow.addView(btnSaveSpDc)

        spotifyControlsContainer.addView(createThinDivider())
        spotifyControlsContainer.addView(spotifyStatusTv)
        spotifyControlsContainer.addView(spotifyPriorityTitleTv)
        spotifyControlsContainer.addView(spotifyPriorityRow)
        spotifyControlsContainer.addView(btnSpotifyLogin)
        spotifyControlsContainer.addView(manualSpDcHintTv)
        spotifyControlsContainer.addView(manualSpDcRow)
        spotifyControlsContainer.addView(btnSpotifyDisconnect)

        val spotifyEnableRow = createSwitchRow(
            title = getString(R.string.chk_spotify_canvas_title),
            desc = getString(R.string.chk_spotify_canvas_desc),
            initialChecked = currentSpotifyEnabled
        ) { newState ->
            markWhatsNewBadgeSeen(WhatsNewCatalog.BADGE_V50_SPOTIFY_CANVAS)
            currentSpotifyEnabled = newState
            spotifyControlsContainer.visibility = if (newState) View.VISIBLE else View.GONE
            prefs.edit()
                .putBoolean(SpotifyPreferences.KEY_SPOTIFY_CANVAS_ENABLED, newState)
                .apply()
            notifySettingsChanged()
        }

        updateSpotifyAccountStatusUI()
        spotifyCanvasCard.addView(spotifyEnableRow.container)
        spotifyCanvasCard.addView(spotifyControlsContainer)
        return spotifyCanvasCard
    }


    private fun buildSystemTab(tabSystemContainer: LinearLayout, prefs: SharedPreferences) {
        // =========================================================================
        // ABA 4: SISTEMA (PERMISSÕES + DESEMPENHO + CACHE + BACKUP E DIAGNÓSTICO)
        // =========================================================================
        // Card 1 — Permissões e Atualizações
        val permUpdatesCard = createCardLayout()
        permUpdatesCard.addView(createSectionLabel(getString(R.string.section_perm_updates_title)))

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

        permUpdatesCard.addView(permDesc)
        permUpdatesCard.addView(permStatusBadge)
        permUpdatesCard.addView(btnPermission)
        permUpdatesCard.addView(restrictedHelpSpacer)
        permUpdatesCard.addView(btnRestrictedHelp)
        permUpdatesCard.addView(createSpacer(10))
        val btnWhatsNew = createSecondaryButton(getString(R.string.btn_whats_new_open)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener {
                showWhatsNewDialog(isManualReopen = true)
            }
        }

        permUpdatesCard.addView(createThinDivider())
        permUpdatesCard.addView(updateNotifyRow.container)
        permUpdatesCard.addView(btnWhatsNew)

        // Card 2 — Desempenho e Bateria
        val perfBatteryCard = createCardLayout()
        perfBatteryCard.addView(createSectionLabel(getString(R.string.section_perf_battery_title)))

        val fpsCapTitleTv = TextView(this).apply {
            text = getString(R.string.fps_cap_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(2), dp(4), dp(2), dp(2))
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
                styleM3ChipPill(tv, isSelected)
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

        val batterySaverRow = createSwitchRow(
            title = getString(R.string.chk_battery_saver_title),
            desc = getString(R.string.chk_battery_saver_desc),
            initialChecked = savedPauseOnBatterySaver
        ) { newState ->
            prefs.edit().putBoolean("pause_on_battery_saver", newState).apply()
            notifySettingsChanged()
        }

        perfBatteryCard.addView(fpsCapTitleTv)
        perfBatteryCard.addView(fpsCapDescTv)
        perfBatteryCard.addView(fpsCapRow)
        perfBatteryCard.addView(createSpacer(8))
        perfBatteryCard.addView(createThinDivider())
        perfBatteryCard.addView(batterySaverRow.container)

        if (isGooglePixel7OrNewer()) {
            val pixelColorsRow = createSwitchRow(
                title = getString(R.string.chk_pixel_colors_title),
                desc = getString(R.string.chk_pixel_colors_desc),
                initialChecked = savedPixelColors
            ) { newState ->
                prefs.edit().putBoolean("pixel_dynamic_colors", newState).apply()
                notifySettingsChanged()
            }
            perfBatteryCard.addView(createThinDivider())
            perfBatteryCard.addView(pixelColorsRow.container)
        }

        // Card 3 — Armazenamento e Cache
        val storageCacheCard = createCardLayout()
        storageCacheCard.addView(createSectionLabel(getString(R.string.section_storage_cache_title)))

        val cacheLimitTitleTv = TextView(this).apply {
            text = getString(R.string.cache_limit_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(2), dp(4), dp(2), dp(2))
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
                styleM3ChipPill(tv, isSelected)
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

        btnClearCache = createSecondaryButton(getString(R.string.btn_clear_cache, "0.0 MB")).apply {
            setOnClickListener {
                thread {
                    try {
                        File(cacheDir, "artwork_cache").deleteRecursively()
                        SpotifyCanvasClient.clearCache()
                    } catch (_: Throwable) {}
                    runOnUiThread {
                        sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_CLEAR_CACHE").apply {
                            setPackage(packageName)
                        })
                        updateCacheSizeUI()
                        loadLatestCachedCoverForPreview()
                        updateAmbientBackdrop()
                        Toast.makeText(this@MainActivity, getString(R.string.toast_cache_cleared), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        storageCacheCard.addView(cacheLimitTitleTv)
        storageCacheCard.addView(cacheLimitDescTv)
        storageCacheCard.addView(cacheLimitRow)
        storageCacheCard.addView(createSpacer(10))
        storageCacheCard.addView(btnClearCache)

        // Card 4 — Backup e Diagnóstico
        val backupDiagCard = createCardLayout()
        backupDiagCard.addView(createSectionLabel(getString(R.string.section_backup_diag_title)))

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

        val diagTitleClean = getString(R.string.diag_header_collapsed)
            .replace(" ▾", "")
            .replace(" ▴", "")

        val diagHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(10), dp(10))
            background = createTonalRipple(
                content = null,
                mask = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(16).toFloat()
                }
            )
        }

        val diagHeaderTv = TextView(this).apply {
            text = diagTitleClean
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val diagChevronView = M3ExpressiveChevronView(this, palette).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                marginStart = dp(12)
            }
            setExpanded(isDiagExpanded, animate = false)
        }

        diagHeaderRow.addView(diagHeaderTv)
        diagHeaderRow.addView(diagChevronView)

        val diagContentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isDiagExpanded) View.VISIBLE else View.GONE
            setPadding(dp(2), dp(6), dp(2), 0)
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

        diagHeaderRow.setOnClickListener {
            isDiagExpanded = !isDiagExpanded
            diagChevronView.setExpanded(isDiagExpanded, animate = true)
            diagHeaderTv.text = (if (isDiagExpanded) {
                getString(R.string.diag_header_expanded)
            } else {
                getString(R.string.diag_header_collapsed)
            }).replace(" ▾", "").replace(" ▴", "")
            val measureWidth = (backupDiagCard.width - backupDiagCard.paddingLeft - backupDiagCard.paddingRight)
                .takeIf { it > 0 }
                ?: (resources.displayMetrics.widthPixels - dp(68)).coerceAtLeast(dp(200))
            animateExpandCollapse(diagContentContainer, isDiagExpanded, measureWidth) {
                if (palette.isLiquidGlass) {
                    invalidateVisibleScrollGlassContainers()
                    bottomScrollEdgeBlurView?.refreshEdgeState()
                    floatingNavBarRef?.invalidateBackdrop()
                }
            }
        }

        backupDiagCard.addView(backupRow)
        backupDiagCard.addView(createSpacer(10))
        backupDiagCard.addView(createThinDivider())
        backupDiagCard.addView(createSpacer(4))
        backupDiagCard.addView(diagHeaderRow)
        backupDiagCard.addView(diagContentContainer)

        tabSystemContainer.addView(permUpdatesCard)
        tabSystemContainer.addView(createSpacer(10))
        tabSystemContainer.addView(perfBatteryCard)
        tabSystemContainer.addView(createSpacer(10))
        tabSystemContainer.addView(storageCacheCard)
        tabSystemContainer.addView(createSpacer(10))
        tabSystemContainer.addView(backupDiagCard)
        tabSystemContainer.addView(WhatsNewUi.createCreditsFooterView(this, palette))
    }


    private fun buildAodTab(tabAodContainer: LinearLayout, prefs: SharedPreferences) {
        // =========================================================================
        // ABA 5: AOD (ALWAYS-ON DISPLAY COM LETRAS SINCRONIZADAS)
        // =========================================================================
        val aodMainSwitchTitle = getString(R.string.chk_aod_lockscreen_title)
        val aodTestBtnTitle = getString(R.string.btn_aod_test_now)
        AodTabBuilder.populate(
            context = this,
            container = tabAodContainer,
            palette = palette,
            prefs = prefs,
            hooks = AodTabUiHooks(
                createCardLayout = { createCardLayout() },
                createSectionLabel = { createSectionLabel(it) },
                createCardDescription = { createCardDescription(it) },
                createSecondaryButton = { label ->
                    val btn = createSecondaryButton(label)
                    if (label == aodTestBtnTitle) {
                        btn.setOnTouchListener { _, ev ->
                            if (ev.action == MotionEvent.ACTION_UP) {
                                markWhatsNewBadgeSeen(WhatsNewCatalog.BADGE_V50_AOD)
                            }
                            false
                        }
                    }
                    btn
                },
                createThinDivider = { createThinDivider() },
                createSpacer = { createSpacer(it) },
                createSwitchRow = { title, desc, checked, onToggle ->
                    createSwitchRow(title, desc, checked) { newState ->
                        if (title == aodMainSwitchTitle) {
                            markWhatsNewBadgeSeen(WhatsNewCatalog.BADGE_V50_AOD)
                        }
                        onToggle(newState)
                    }
                },
                createSliderCard = { title, sub, minV, maxV, initV, useBg, onTouch, stepV, fmt, onChanged ->
                    createSliderCard(
                        title = title,
                        subtitle = sub,
                        min = minV,
                        max = maxV,
                        initialValue = initV,
                        useCardBackground = useBg,
                        onTouchStart = onTouch,
                        step = stepV,
                        valueFormatter = fmt,
                        onValueChanged = onChanged
                    )
                },
                styleChipPill = { tv, selected -> styleM3ChipPill(tv, selected) },
                dp = { dp(it) },
                onBrightnessPreviewChanged = { brightnessPct ->
                    currentAodBrightnessPercent = brightnessPct
                    isPreviewAodMode = true
                    refreshLivePreview()
                },
                onFocusAodPreview = {
                    if (!isPreviewAodMode) {
                        isPreviewAodMode = true
                        refreshLivePreview()
                    }
                },
                onSettingsChanged = { notifySettingsChanged() },
                onSuppressNextAutoUpdateCheck = { suppressNextAutoUpdateCheck = true }
            )
        )

        val aodMainCard = tabAodContainer.getChildAt(0) as? LinearLayout
        if (aodMainCard != null) {
            whatsNewTargetViews[WhatsNewCatalog.TARGET_AOD_MAIN_CARD] = aodMainCard
            val firstLabel = aodMainCard.getChildAt(0) as? TextView
            if (firstLabel != null) {
                val aodBadgeDot = WhatsNewUi.createDotBadgeView(this, palette)
                whatsNewBadgeViews[WhatsNewCatalog.BADGE_V50_AOD] = aodBadgeDot
                aodMainCard.removeViewAt(0)
                aodMainCard.addView(
                    WhatsNewUi.createSectionHeaderWithBadge(this, firstLabel, aodBadgeDot),
                    0
                )
            }
        }
    }

    private fun refreshWhatsNewBadges() {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        for ((badgeId, dotView) in whatsNewBadgeViews) {
            dotView.visibility = if (WhatsNewStore.isBadgeVisible(prefs, badgeId)) View.VISIBLE else View.GONE
        }
        for ((accordionId, dotView) in whatsNewAccordionBadgeViews) {
            dotView.visibility = if (WhatsNewStore.hasUnseenInAccordion(prefs, accordionId)) View.VISIBLE else View.GONE
        }
        navBarBadgesOverlay?.updateFromPrefs(prefs)
    }

    private fun markWhatsNewBadgeSeen(badgeId: String) {
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        if (WhatsNewStore.markBadgeSeen(prefs, badgeId)) {
            refreshWhatsNewBadges()
        }
    }

    private fun showWhatsNewDialog(isManualReopen: Boolean) {
        if (isFinishing || isDestroyed) return
        if (activeWhatsNewDialog?.isShowing == true) return
        val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        activeWhatsNewDialog = WhatsNewUi.showWhatsNewDialog(
            context = this,
            palette = palette,
            prefs = prefs,
            versionName = currentAppVersion,
            isManualReopen = isManualReopen,
            styleDialog = { styleThemeDialog(it) },
            onHighlightSelected = { highlight -> navigateToWhatsNewHighlight(highlight) },
            onMarkAllSeen = { refreshWhatsNewBadges() },
            onDialogClosed = {
                activeWhatsNewDialog = null
                refreshWhatsNewBadges()
            }
        )
    }

    private fun navigateToWhatsNewHighlight(highlight: WhatsNewHighlight) {
        val targetTabIndex = WhatsNewCatalog.tabIndexForId(highlight.targetTabId)
        applyActiveTab(targetTabIndex, syncPreview = true, animateBar = true)

        val badge = WhatsNewCatalog.badgeById(highlight.badgeId)
        val accordionId = badge?.accordionId
        if (!accordionId.isNullOrEmpty()) {
            whatsNewAccordionExpanders[accordionId]?.invoke()
        }

        val targetKey = highlight.targetSectionTag ?: accordionId
        val targetView = if (!targetKey.isNullOrEmpty()) whatsNewTargetViews[targetKey] else null
        val scrollView = contentScrollViewRef
        if (targetView != null && scrollView != null) {
            val delayMs = if (!accordionId.isNullOrEmpty()) 260L else 120L
            scrollView.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                try {
                    val rect = Rect(0, 0, targetView.width, targetView.height)
                    scrollView.offsetDescendantRectToMyCoords(targetView, rect)
                    val targetY = (rect.top - dp(10)).coerceAtLeast(0)
                    scrollView.smoothScrollTo(0, targetY)
                } catch (_: Throwable) {}
            }, delayMs)
        }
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

    private fun showHexColorPickerDialog(initialColor: Int, onColorSelected: (Int) -> Unit) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(8))
        }
        val titleTv = TextView(this).apply {
            text = getString(R.string.metadata_color_hex_dialog_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, 0, 0, dp(12))
        }
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val swatchPreview = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(initialColor)
                setStroke(dp(1), palette.pillUnselectedStroke)
            }
        }
        val hexInput = EditText(this).apply {
            hint = getString(R.string.metadata_color_hex_hint)
            setHintTextColor(palette.mutedText)
            setTextColor(palette.primaryText)
            setSingleLine(true)
            typeface = Typeface.MONOSPACE
            setText(String.format(Locale.US, "#%06X", initialColor and 0x00FFFFFF))
            setSelection(text.length)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(palette.inputBg)
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val raw = s?.toString()?.trim()?.removePrefix("#") ?: ""
                if (raw.length == 6 && raw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                    try {
                        val parsed = Color.parseColor("#$raw")
                        (swatchPreview.background as? GradientDrawable)?.setColor(parsed)
                    } catch (_: Throwable) {}
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        previewRow.addView(swatchPreview)
        previewRow.addView(hexInput)
        container.addView(titleTv)
        container.addView(previewRow)

        val dialog = AlertDialog.Builder(this)
            .setView(container)
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .setPositiveButton(getString(R.string.btn_apply)) { _, _ ->
                val raw = hexInput.text?.toString()?.trim()?.removePrefix("#") ?: ""
                if (raw.length == 6 && raw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                    try {
                        val parsed = Color.parseColor("#$raw")
                        onColorSelected(parsed)
                    } catch (_: Throwable) {
                        Toast.makeText(this, getString(R.string.metadata_color_hex_invalid), Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, getString(R.string.metadata_color_hex_invalid), Toast.LENGTH_SHORT).show()
                }
            }
            .create()
        dialog.show()
        styleThemeDialog(dialog)
    }

    private fun showSettingsMenuDialog(currentThemeMode: Int, currentUiStyle: Int, currentAppVersion: String) {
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
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (palette.isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(99).toFloat(),
                drawInnerSheen = false
            )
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

        val uiStyleLabel = TextView(this).apply {
            text = getString(R.string.ui_style_selector_title)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(8))
        }

        val uiStyleBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = createGlassOrTonalBackground(
                this@MainActivity,
                palette,
                if (palette.isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                dp(99).toFloat(),
                drawInnerSheen = false
            )
        }

        val uiStyleOptions = listOf(
            Pair(0, getString(R.string.ui_style_m3e)),
            Pair(1, getString(R.string.ui_style_liquid_glass))
        )

        uiStyleOptions.forEachIndexed { idx, (styleId, label) ->
            val isSelected = (styleId == currentUiStyle)
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (isSelected) palette.accentOnPrimary else palette.secondaryText)
                typeface = if (isSelected) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (isSelected) palette.accent else Color.TRANSPARENT)
                    cornerRadius = dp(99).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < uiStyleOptions.lastIndex) marginEnd = dp(4)
                }
                setOnClickListener {
                    if (styleId != currentUiStyle) {
                        prefs.edit().putInt("app_ui_style", styleId).apply()
                        suppressNextAutoUpdateCheck = true
                        dialogRef[0]?.dismiss()
                        recreate()
                    }
                }
            }
            uiStyleBar.addView(pill)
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
        container.addView(uiStyleLabel)
        container.addView(uiStyleBar)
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


    private fun createAmbientFallbackGradient(): GradientDrawable {
        val topColor = if (palette.isDark) {
            blendColors(palette.bg, palette.accent, 0.34f)
        } else {
            blendColors(palette.bg, palette.accent, 0.24f)
        }
        val midColor = if (palette.isDark) {
            blendColors(palette.bg, palette.accentSoft, 0.16f)
        } else {
            blendColors(Color.WHITE, palette.accentSoft, 0.45f)
        }
        val botColor = if (palette.isDark) {
            blendColors(Color.parseColor("#08090D"), palette.accent, 0.20f)
        } else {
            blendColors(palette.bg, palette.accent, 0.16f)
        }
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(topColor, midColor, botColor)
        )
    }

    private fun updateAmbientBackdrop() {
        if (!palette.isLiquidGlass) return
        if (ambientBackdropView == null) return
        val rw = (rootWrapperRef?.width ?: 0).takeIf { it > 1 } ?: resources.displayMetrics.widthPixels.coerceAtLeast(1)
        val rh = (rootWrapperRef?.height ?: 0).takeIf { it > 1 } ?: resources.displayMetrics.heightPixels.coerceAtLeast(1)
        val fallbackGrad = createAmbientFallbackGradient()
        val sharedBg = sharedAmbientBackdrop
        thread {
            var decodedCover: Bitmap? = null
            var resolvedBmp: Bitmap? = null
            try {
                val coversDir = File(cacheDir, "artwork_cache/covers")
                val latestFile = coversDir.listFiles()
                    ?.filter { it.isFile && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true)) }
                    ?.maxByOrNull { it.lastModified() }
                if (latestFile != null && latestFile.exists()) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(latestFile.absolutePath, bounds)
                    var sample = 1
                    val maxDim = max(bounds.outWidth, bounds.outHeight)
                    while (maxDim / sample > 320) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val decoded = BitmapFactory.decodeFile(latestFile.absolutePath, opts)
                    if (decoded != null) {
                        decodedCover = decoded
                        resolvedBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            decoded
                        } else {
                            createFastPreviewBlur(decoded)
                        }
                    }
                }
            } catch (_: Throwable) {}

            val preparedSharedBmp = sharedBg?.buildPreparedBitmap(rw, rh, decodedCover, fallbackGrad)

            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    if (preparedSharedBmp != null && !preparedSharedBmp.isRecycled) {
                        preparedSharedBmp.recycle()
                    }
                    return@runOnUiThread
                }
                val currentBackdrop = ambientBackdropView ?: return@runOnUiThread
                if (resolvedBmp != null && !resolvedBmp.isRecycled) {
                    currentBackdrop.background = null
                    currentBackdrop.setImageBitmap(resolvedBmp)
                } else {
                    currentBackdrop.setImageDrawable(null)
                    currentBackdrop.background = createAmbientFallbackGradient()
                }
                val finalW = (rootWrapperRef?.width ?: 0).takeIf { it > 1 } ?: rw
                val finalH = (rootWrapperRef?.height ?: 0).takeIf { it > 1 } ?: rh
                sharedAmbientBackdrop?.applyPreparedBitmap(preparedSharedBmp, finalW, finalH)
                invalidateAllLiquidGlassViews()
            }
        }
    }

    private fun invalidateVisibleScrollGlassContainers() {
        if (!::palette.isInitialized || !palette.isLiquidGlass) return
        for (glass in scrollGlassContainers) {
            if (glass.isShown) {
                glass.invalidate()
            }
        }
    }

    private fun invalidateAllLiquidGlassViews() {
        if (!::palette.isInitialized || !palette.isLiquidGlass) return
        for (glass in liquidGlassContainers) {
            if (glass.isAttachedToWindow) {
                glass.invalidate()
            }
        }
        floatingNavBarRef?.invalidateBackdrop()
        previewToggleBarRef?.invalidateGlassSurface()
        scrollEdgeBlurView?.refreshEdgeState()
        bottomScrollEdgeBlurView?.refreshEdgeState()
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
                        averageColor = coverA?.averageColor,
                        topMatteTint = coverA?.topMatteTint,
                        bottomMatteTint = coverA?.bottomMatteTint,
                        orbColors = coverA?.orbColors,
                        vibrantHaloColor = coverA?.vibrantHaloColor,
                        text3Colors = coverA?.text3Colors,
                        homePhoto = homePhotoBmp,
                        altSharp = coverB?.sharp,
                        altSoftBlurred = coverB?.softBlur,
                        altHeavyBlurred = coverB?.heavyBlur,
                        altTrueTopAvg = coverB?.trueTopEdge,
                        altTrueBottomAvg = coverB?.trueBottomEdge,
                        altFarTopAvg = coverB?.farTopEdge,
                        altFarBottomAvg = coverB?.farBottomEdge,
                        altDominantColor = coverB?.dominant,
                        altAverageColor = coverB?.averageColor,
                        altTopMatteTint = coverB?.topMatteTint,
                        altBottomMatteTint = coverB?.bottomMatteTint,
                        altOrbColors = coverB?.orbColors,
                        altVibrantHaloColor = coverB?.vibrantHaloColor,
                        altText3Colors = coverB?.text3Colors
                    )
                }
            }
        }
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


    private fun createSliderCard(
        title: String,
        subtitle: String? = null,
        min: Int,
        max: Int,
        initialValue: Int,
        useCardBackground: Boolean = true,
        onTouchStart: (() -> Unit)? = null,
        step: Int = 1,
        valueFormatter: (Int) -> String = { "${it}%" },
        onValueChanged: (Int, Boolean) -> Unit
    ): SliderCard {
        val container: LinearLayout = if (useCardBackground) {
            LiquidGlassLinearLayout(
                context = this,
                palette = palette,
                initialCornerRadiusPx = dp(24).toFloat(),
                initialTintColor = if (palette.isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
            ).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(13), dp(16), dp(10))
                sharedAmbientBackdrop = this@MainActivity.sharedAmbientBackdrop
                if (palette.isLiquidGlass) {
                    liquidGlassContainers.add(this)
                    scrollGlassContainers.add(this)
                }
            }
        } else {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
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

        val safeStep = step.coerceAtLeast(1)
        val clampedInit = initialValue.coerceIn(min, max)
        val snappedInit = (min + ((clampedInit - min) / safeStep) * safeStep).coerceIn(min, max)
        val badgeRestColor = if (palette.isLiquidGlass) palette.glassPillBg else palette.toggleRowBg
        val badgeBg = createGlassOrTonalBackground(
            this,
            palette,
            badgeRestColor,
            dp(99).toFloat(),
            drawInnerSheen = false
        )
        val valueTv = TextView(this).apply {
            text = valueFormatter(snappedInit)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = badgeBg
        }

        headerRow.addView(titleCol)
        headerRow.addView(valueTv)

        var badgeAnimProgress = 0f
        var badgeAnimator: ValueAnimator? = null

        val seekBar = M3ExpressiveSliderView(
            context = this,
            activeColor = palette.accent,
            inactiveColor = palette.sliderTrackBg
        ).apply {
            this.max = ((max - min) / safeStep).coerceAtLeast(1)
            this.progress = ((snappedInit - min) / safeStep).coerceIn(0, this.max)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
            onTouchStartListener = {
                onTouchStart?.invoke()
            }
            onDragStateChangedListener = { dragging ->
                badgeAnimator?.cancel()
                val target = if (dragging) 1f else 0f
                badgeAnimator = ValueAnimator.ofFloat(badgeAnimProgress, target).apply {
                    duration = 180L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        badgeAnimProgress = (anim.animatedValue as Float).coerceIn(0f, 1f)
                        updateDrawableFillColor(badgeBg, blendColorsWithAlpha(badgeRestColor, palette.accentSoft, badgeAnimProgress))
                        valueTv.setTextColor(blendColors(palette.secondaryText, palette.accentSoftText, badgeAnimProgress))
                    }
                    start()
                }
            }
            onProgressChangedListener = { prog, fromUser ->
                val actual = (min + prog * safeStep).coerceIn(min, max)
                valueTv.text = valueFormatter(actual)
                onValueChanged(actual, fromUser)
            }
        }

        container.addView(headerRow)
        container.addView(seekBar)

        return SliderCard(container, seekBar, valueTv)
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
                    put("schema_version", 25)
                    put("app_theme_mode", prefs.getInt("app_theme_mode", 0))
                    put("app_ui_style", prefs.getInt("app_ui_style", 0).coerceIn(0, 1))
                    put("top_offset_percent", savedTopOffset)
                    put("home_top_offset_percent", savedHomeTopOffset)
                    put("landscape_horizontal_percent", prefs.getInt("landscape_horizontal_percent", 50))
                    put("blur_strength_percent", savedBlurStrength)
                    put("home_blur_strength_percent", savedHomeBlurStrength)
                    put(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, prefs.getInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35).coerceIn(0, 100))
                    put(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT, BlurVideoWallpaperService.resolveHomeEdgeSoftnessPercent(prefs))
                    val exportedBgTone = BlurVideoWallpaperService.resolveBgToneBalance(prefs)
                    put(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, exportedBgTone.toDouble())
                    put("blur_color_tint_percent", if (exportedBgTone > 0.5f) ((exportedBgTone - 0.5f) * 200f).roundToInt().coerceIn(0, 100) else 0)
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
                    put(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, prefs.getBoolean(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, false))
                    put("static_cover_zoom_cycle_sec", prefs.getInt("static_cover_zoom_cycle_sec", 12))
                    put("static_cover_zoom_intensity_percent", prefs.getInt("static_cover_zoom_intensity_percent", 6))
                    put("home_blur_brightness_percent", prefs.getInt("home_blur_brightness_percent", 82))
                    val savedHomeBlurStyle = if (prefs.contains(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE)) {
                        prefs.getInt(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, 0).coerceIn(0, 4)
                    } else {
                        if (prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, false)) 1 else 0
                    }
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, savedHomeBlurStyle)
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, savedHomeBlurStyle != 0)
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_SPEED, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_FROSTED, false))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, prefs.getBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, 0).coerceIn(0, 3))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, prefs.getBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false))
                    put(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED, prefs.getBoolean(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED, false))
                    put(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG, BlurVideoWallpaperService.resolveHomeCoverFluidBg(prefs))
                    put(BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE, BlurVideoWallpaperService.resolveHomeCoverBgStyle(prefs))
                    put(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED, BlurVideoWallpaperService.resolveHomeCoverFluidSpeed(prefs))
                    put(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED, BlurVideoWallpaperService.resolveHomeCoverFluidFrosted(prefs))
                    put(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED, prefs.getBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED, false))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_STYLE, 0).coerceIn(0, 7))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, prefs.getBoolean(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_RANDOM, false))
                    put(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_TRACK_TRANSITION_SPEED, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_MODE, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_EXTRA, 20).coerceIn(10, 45))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_START_MIN, 1320).coerceIn(0, 1439))
                    put(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, prefs.getInt(BlurVideoWallpaperService.KEY_NIGHT_DIMMER_END_MIN, 360).coerceIn(0, 1439))
                    put(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, prefs.getInt(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, 1).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, prefs.getBoolean(BlurVideoWallpaperService.KEY_SHOW_TRACK_METADATA, false))
                    put(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET, 0).coerceIn(0, 2))
                    val savedMetaLegacyV = prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100)
                    val savedMetaLockV = if (prefs.contains(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT)) {
                        prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, savedMetaLegacyV).coerceIn(0, 100)
                    } else {
                        savedMetaLegacyV
                    }
                    put(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, savedMetaLockV)
                    put(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, savedMetaLockV)
                    put(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100))
                    put(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_ALIGNMENT, 1).coerceIn(0, 2))
                    put(
                        BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE,
                        BlurVideoWallpaperService.normalizeTextSizePercent(prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 100))
                    )
                    put(
                        BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT,
                        prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT, 100).coerceIn(40, 100)
                    )
                    put(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_FONT_STYLE, 0).coerceIn(0, 6))
                    put(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_ANIMATION, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR, Color.WHITE))
                    put(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, 0).coerceIn(0, 3))
                    put(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED, 1).coerceIn(0, 3))
                    put(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1))
                    put(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2))
                    put(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3, prefs.getInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3))
                    put(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE, BlurVideoWallpaperService.resolveMetadataGlowMode(prefs))
                    put(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS, prefs.getBoolean(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS, false))
                    put(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, 2).let { if (it in 1..3) it else 2 })
                    put(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, 0).coerceIn(0, 1))
                    put(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, 0).coerceIn(0, 1))
                    put(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, 0).coerceIn(-1500, 1500))
                    put(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT, 76).coerceIn(0, 100))
                    put(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100))
                    put(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA, prefs.getBoolean(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA, true))
                    put(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, prefs.getBoolean(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, false))
                    put(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, 1).coerceIn(0, 2))
                    put(
                        BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE,
                        BlurVideoWallpaperService.normalizeTextSizePercent(prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, 100))
                    )
                    put(
                        BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT,
                        prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT, 100).coerceIn(40, 100)
                    )
                    put(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, 0).coerceIn(0, 6))
                    put(BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE, 0).coerceIn(0, 2))
                    put(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR, Color.WHITE))
                    put(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, 0).coerceIn(0, 3))
                    put(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, 1).coerceIn(0, 3))
                    put(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1))
                    put(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2))
                    put(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3, prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3))
                    put(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE, BlurVideoWallpaperService.resolveLyricsGlowMode(prefs))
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
                    val exportedAnimMode = BlurVideoWallpaperService.resolveAnimatedCoversMode(prefs)
                    put(BlurVideoWallpaperService.KEY_ANIMATED_COVERS_MODE, exportedAnimMode)
                    put("wifi_only_animated", exportedAnimMode == 1)
                    put("pause_on_battery_saver", prefs.getBoolean("pause_on_battery_saver", true))
                    put("pixel_dynamic_colors", prefs.getBoolean("pixel_dynamic_colors", false))
                    put("update_notifications_enabled", prefs.getBoolean("update_notifications_enabled", false))
                    val exportedAodCfg = AodPreferences.loadConfig(prefs)
                    put(AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED, exportedAodCfg.lockscreenEnabled)
                    put(AodPreferences.KEY_AOD_TRIGGER_MODE, exportedAodCfg.triggerMode)
                    put(AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT, exportedAodCfg.brightnessPercent)
                    put(AodPreferences.KEY_AOD_PAUSE_TIMEOUT_SEC, exportedAodCfg.pauseTimeoutSec)
                    put(AodPreferences.KEY_AOD_POCKET_MODE, exportedAodCfg.pocketMode)
                    put(AodPreferences.KEY_AOD_PIXEL_SHIFT_ENABLED, exportedAodCfg.pixelShiftEnabled)
                    put(AodPreferences.KEY_AOD_DISABLE_LOW_BATTERY, exportedAodCfg.disableLowBattery)
                    put(SpotifyPreferences.KEY_SPOTIFY_CANVAS_ENABLED, SpotifyPreferences.isCanvasEnabled(prefs))
                    put(SpotifyPreferences.KEY_SPOTIFY_CANVAS_PRIORITY, SpotifyPreferences.getCanvasPriority(prefs))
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
                editor.putInt(
                    "app_ui_style",
                    if (json.has("app_ui_style")) {
                        json.optInt("app_ui_style", 0).coerceIn(0, 1)
                    } else {
                        0
                    }
                )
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
                val importedLockEdge = if (json.has(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT)) {
                    json.optInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35).coerceIn(0, 100)
                } else {
                    35
                }
                val importedHomeEdge = if (json.has(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT)) {
                    json.optInt(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT, importedLockEdge).coerceIn(0, 100)
                } else {
                    importedLockEdge
                }
                editor.putInt(BlurVideoWallpaperService.KEY_LOCK_EDGE_SOFTNESS_PERCENT, importedLockEdge)
                editor.putInt(BlurVideoWallpaperService.KEY_HOME_EDGE_SOFTNESS_PERCENT, importedHomeEdge)
                val importedBgTone = when {
                    json.has(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE) ->
                        json.optDouble(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, 0.5).toFloat().coerceIn(0f, 1f)
                    json.has("blur_color_tint_percent") ->
                        BlurVideoWallpaperService.migrateLegacyTintToBalance(json.optInt("blur_color_tint_percent", 0))
                    else -> 0.5f
                }
                editor.putFloat(BlurVideoWallpaperService.KEY_BG_TONE_BALANCE, importedBgTone)
                editor.putInt(
                    "blur_color_tint_percent",
                    if (importedBgTone > 0.5f) ((importedBgTone - 0.5f) * 200f).roundToInt().coerceIn(0, 100) else 0
                )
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
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED,
                    if (json.has(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_COVER_ZOOM_ON_ANIMATED, false)
                    } else {
                        false
                    }
                )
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
                val importedHomeBlurStyle = if (json.has(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE)) {
                    json.optInt(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, 0).coerceIn(0, 4)
                } else if (json.has(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED)) {
                    if (json.optBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, false)) 1 else 0
                } else {
                    0
                }
                editor.putInt(BlurVideoWallpaperService.KEY_HOME_BLUR_STYLE, importedHomeBlurStyle)
                editor.putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_FLUID_ENABLED, importedHomeBlurStyle != 0)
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
                val importedLockFluidBg = if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG)) {
                    json.optBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, false)
                } else {
                    false
                }
                val importedLockBgStyle = if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE)) {
                    json.optInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, 0).coerceIn(0, 3)
                } else {
                    0
                }
                val importedLockFluidSpeed = if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED)) {
                    json.optInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, 1).coerceIn(0, 2)
                } else {
                    1
                }
                val importedLockFluidFrosted = if (json.has(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED)) {
                    json.optBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, false)
                } else {
                    false
                }
                editor.putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_BG, importedLockFluidBg)
                editor.putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_BG_STYLE, importedLockBgStyle)
                editor.putInt(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_SPEED, importedLockFluidSpeed)
                editor.putBoolean(BlurVideoWallpaperService.KEY_LOCK_STATIC_FLUID_FROSTED, importedLockFluidFrosted)
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED,
                    if (json.has(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_LOCK_FLUID_ON_ANIMATED, false)
                    } else {
                        false
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_BG, importedLockFluidBg)
                    } else {
                        importedLockFluidBg
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_HOME_COVER_BG_STYLE, importedLockBgStyle).coerceIn(0, 3)
                    } else {
                        importedLockBgStyle
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED)) {
                        json.optInt(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_SPEED, importedLockFluidSpeed).coerceIn(0, 2)
                    } else {
                        importedLockFluidSpeed
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_FROSTED, importedLockFluidFrosted)
                    } else {
                        importedLockFluidFrosted
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED,
                    if (json.has(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_HOME_COVER_FLUID_ON_ANIMATED, false)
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
                    BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_SCREEN_TARGET, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                val importedMetaLegacyV = if (json.has(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT)) {
                    json.optInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100)
                } else {
                    78
                }
                val importedMetaLockV = if (json.has(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT)) {
                    json.optInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, importedMetaLegacyV).coerceIn(0, 100)
                } else {
                    importedMetaLegacyV
                }
                editor.putInt(BlurVideoWallpaperService.KEY_METADATA_VERTICAL_PERCENT, importedMetaLockV)
                editor.putInt(BlurVideoWallpaperService.KEY_METADATA_LOCK_VERTICAL_PERCENT, importedMetaLockV)
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100)
                    } else {
                        22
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
                        BlurVideoWallpaperService.normalizeTextSizePercent(
                            json.optInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_SIZE, 100)
                        )
                    } else {
                        100
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_WIDTH_PERCENT, 100).coerceIn(40, 100)
                    } else {
                        100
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
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_COLOR_MODE, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                val importedLegacyMetaColor = if (json.has(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR)) {
                    json.optInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR, Color.WHITE) or (0xFF shl 24)
                } else {
                    Color.WHITE
                }
                editor.putInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR, importedLegacyMetaColor)
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_MODE, 0).coerceIn(0, 3)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_TEXT_COLOR_SPEED, 1).coerceIn(0, 3)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1) or (0xFF shl 24)
                    } else if ((importedLegacyMetaColor and 0x00FFFFFF) != 0x00FFFFFF) {
                        importedLegacyMetaColor
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2) or (0xFF shl 24)
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3,
                    if (json.has(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3)) {
                        json.optInt(BlurVideoWallpaperService.KEY_METADATA_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3) or (0xFF shl 24)
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
                    }
                )
                val importedSchemaVer = json.optInt("schema_version", 0)
                val importedMetaGlow = if (json.has(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE)) {
                    val rawG = json.optInt(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE, 0)
                    if (importedSchemaVer < 23) rawG.coerceIn(0, 2) else rawG.coerceIn(0, 3)
                } else {
                    0
                }
                editor.putInt(BlurVideoWallpaperService.KEY_METADATA_GLOW_MODE, importedMetaGlow)
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS,
                    if (json.has(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_SHOW_SYNCED_LYRICS, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_SCREEN_TARGET, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, 2).let { if (it in 1..3) it else 2 }
                    } else {
                        2
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, 0).coerceIn(0, 1)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, 0).coerceIn(0, 1)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS)) {
                        val rawOff = json.optInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, 0).coerceIn(-1500, 1500)
                        ((rawOff / 50) * 50).coerceIn(-1500, 1500)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_LOCK_VERTICAL_PERCENT, 76).coerceIn(0, 100)
                    } else {
                        76
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100)
                    } else {
                        22
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_LYRICS_HIDE_METADATA, true)
                    } else {
                        true
                    }
                )
                editor.putBoolean(
                    BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE)) {
                        json.optBoolean(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, 1).coerceIn(0, 2)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE)) {
                        BlurVideoWallpaperService.normalizeTextSizePercent(
                            json.optInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, 100)
                        )
                    } else {
                        100
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT, 100).coerceIn(40, 100)
                    } else {
                        100
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, 0).coerceIn(0, 6)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_COLOR_MODE, 0).coerceIn(0, 2)
                    } else {
                        0
                    }
                )
                val importedLegacyLyricsColor = if (json.has(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR)) {
                    json.optInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR, Color.WHITE) or (0xFF shl 24)
                } else {
                    Color.WHITE
                }
                editor.putInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR, importedLegacyLyricsColor)
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, 0).coerceIn(0, 3)
                    } else {
                        0
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, 1).coerceIn(0, 3)
                    } else {
                        1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1) or (0xFF shl 24)
                    } else if ((importedLegacyLyricsColor and 0x00FFFFFF) != 0x00FFFFFF) {
                        importedLegacyLyricsColor
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2) or (0xFF shl 24)
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
                    }
                )
                editor.putInt(
                    BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3,
                    if (json.has(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3)) {
                        json.optInt(BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3, BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3) or (0xFF shl 24)
                    } else {
                        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
                    }
                )
                val importedLyricsGlow = if (json.has(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE)) {
                    val rawLG = json.optInt(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE, 0)
                    if (importedSchemaVer < 23) rawLG.coerceIn(0, 2) else rawLG.coerceIn(0, 3)
                } else {
                    0
                }
                editor.putInt(BlurVideoWallpaperService.KEY_LYRICS_GLOW_MODE, importedLyricsGlow)
                editor.putBoolean(BlurVideoWallpaperService.KEY_GLOW_SCALE_V43_MIGRATED, true)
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

                val importedAnimCoversMode = when {
                    json.has(BlurVideoWallpaperService.KEY_ANIMATED_COVERS_MODE) ->
                        json.optInt(BlurVideoWallpaperService.KEY_ANIMATED_COVERS_MODE, 0).coerceIn(0, 2)
                    json.has("wifi_only_animated") ->
                        if (json.optBoolean("wifi_only_animated", false)) 1 else 0
                    else -> 0
                }
                editor.putInt(BlurVideoWallpaperService.KEY_ANIMATED_COVERS_MODE, importedAnimCoversMode)
                editor.putBoolean("wifi_only_animated", importedAnimCoversMode == 1)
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

                // Preferências do AOD (100% retrocompatível com backups v4.3 e anteriores)
                editor.putBoolean(
                    AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED,
                    if (json.has(AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED)) {
                        json.optBoolean(AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    AodPreferences.KEY_AOD_TRIGGER_MODE,
                    if (json.has(AodPreferences.KEY_AOD_TRIGGER_MODE)) {
                        AodPreferences.sanitizeTriggerMode(
                            json.optInt(AodPreferences.KEY_AOD_TRIGGER_MODE, AodPreferences.TRIGGER_CHARGING_ONLY)
                        )
                    } else {
                        AodPreferences.TRIGGER_CHARGING_ONLY
                    }
                )
                editor.putInt(
                    AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT,
                    if (json.has(AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT)) {
                        AodPreferences.sanitizeBrightnessPercent(
                            json.optInt(AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT, AodPreferences.DEFAULT_BRIGHTNESS_PERCENT)
                        )
                    } else {
                        AodPreferences.DEFAULT_BRIGHTNESS_PERCENT
                    }
                )
                editor.putInt(
                    AodPreferences.KEY_AOD_PAUSE_TIMEOUT_SEC,
                    if (json.has(AodPreferences.KEY_AOD_PAUSE_TIMEOUT_SEC)) {
                        AodPreferences.sanitizePauseTimeoutSec(
                            json.optInt(AodPreferences.KEY_AOD_PAUSE_TIMEOUT_SEC, AodPreferences.DEFAULT_PAUSE_TIMEOUT_SEC)
                        )
                    } else {
                        AodPreferences.DEFAULT_PAUSE_TIMEOUT_SEC
                    }
                )
                editor.putBoolean(
                    AodPreferences.KEY_AOD_POCKET_MODE,
                    if (json.has(AodPreferences.KEY_AOD_POCKET_MODE)) {
                        json.optBoolean(AodPreferences.KEY_AOD_POCKET_MODE, true)
                    } else {
                        true
                    }
                )
                editor.putBoolean(
                    AodPreferences.KEY_AOD_PIXEL_SHIFT_ENABLED,
                    if (json.has(AodPreferences.KEY_AOD_PIXEL_SHIFT_ENABLED)) {
                        json.optBoolean(AodPreferences.KEY_AOD_PIXEL_SHIFT_ENABLED, true)
                    } else {
                        true
                    }
                )
                editor.putBoolean(
                    AodPreferences.KEY_AOD_DISABLE_LOW_BATTERY,
                    if (json.has(AodPreferences.KEY_AOD_DISABLE_LOW_BATTERY)) {
                        json.optBoolean(AodPreferences.KEY_AOD_DISABLE_LOW_BATTERY, true)
                    } else {
                        true
                    }
                )

                // Preferências não sensíveis do Spotify Canvas (cookie sp_dc nunca é exportado/importado)
                editor.putBoolean(
                    SpotifyPreferences.KEY_SPOTIFY_CANVAS_ENABLED,
                    if (json.has(SpotifyPreferences.KEY_SPOTIFY_CANVAS_ENABLED)) {
                        json.optBoolean(SpotifyPreferences.KEY_SPOTIFY_CANVAS_ENABLED, false)
                    } else {
                        false
                    }
                )
                editor.putInt(
                    SpotifyPreferences.KEY_SPOTIFY_CANVAS_PRIORITY,
                    if (json.has(SpotifyPreferences.KEY_SPOTIFY_CANVAS_PRIORITY)) {
                        SpotifyPreferences.sanitizePriority(
                            json.optInt(SpotifyPreferences.KEY_SPOTIFY_CANVAS_PRIORITY, SpotifyPreferences.PRIORITY_FALLBACK)
                        )
                    } else {
                        SpotifyPreferences.PRIORITY_FALLBACK
                    }
                )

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
                    cornerRadius = dp(18).toFloat()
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
                    cornerRadius = dp(18).toFloat()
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
        activeWhatsNewDialog?.dismiss()
        activeWhatsNewDialog = null
        sharedAmbientBackdrop?.release()
        sharedAmbientBackdrop = null
        liquidGlassContainers.clear()
        scrollGlassContainers.clear()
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
        val lyricsStatus = prefs.getString("debug_lyrics_status", "") ?: ""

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
                appendLine("Status    : $resultStatus")
            }
            if (lyricsStatus.isNotEmpty()) {
                append("Lyrics    : $lyricsStatus")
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
        val dialogBg: Drawable = if (palette.isLiquidGlass) {
            val highContrastGlassFill = if (palette.isDark) {
                Color.argb(
                    0xDC,
                    Color.red(palette.cardBg),
                    Color.green(palette.cardBg),
                    Color.blue(palette.cardBg)
                )
            } else {
                Color.argb(
                    0xE8,
                    Color.red(palette.cardBg),
                    Color.green(palette.cardBg),
                    Color.blue(palette.cardBg)
                )
            }
            LiquidGlassDrawable(
                initialFillColor = highContrastGlassFill,
                strokeTopColor = palette.glassStrokeTop,
                strokeBottomColor = palette.glassStrokeBottom,
                innerHighlightColor = palette.glassInnerHighlight,
                strokeWidthPx = 1.1f * resources.displayMetrics.density,
                initialCornerRadiusPx = dp(22).toFloat(),
                drawInnerSheen = true
            )
        } else {
            GradientDrawable().apply {
                setColor(palette.cardBg)
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), palette.dialogStroke)
            }
        }
        dialog.window?.setBackgroundDrawable(dialogBg)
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
                    setBackgroundColor(if (palette.isLiquidGlass) Color.TRANSPARENT else palette.cardBg)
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
            setBackgroundColor(if (palette.isLiquidGlass) Color.TRANSPARENT else palette.cardBg)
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
        if (::palette.isInitialized && palette.isLiquidGlass) {
            LiquidGlassLightController.setWindowFocused(this, hasWindowFocus())
        }
        updatePermissionStatusUI()
        updateServiceStatusUI()
        syncUpdateNotificationToggle()
        updatePhotoStatusUI()
        updateExcludedButtonCount()
        refreshSpotifyCardUi?.invoke()
        updateDiagnosticUI()
        updateCacheSizeUI()
        loadLatestCachedCoverForPreview()
        updateAmbientBackdrop()
    }

    override fun onPause() {
        if (::palette.isInitialized && palette.isLiquidGlass) {
            LiquidGlassLightController.setWindowFocused(this, false)
        }
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::palette.isInitialized && palette.isLiquidGlass) {
            LiquidGlassLightController.setWindowFocused(this, hasFocus)
        }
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


    private fun createTonalRipple(
        content: Drawable?,
        rippleColor: Int = withAlpha(palette.accent, 0.14f),
        mask: Drawable? = null
    ): Drawable = createTonalRipple(palette, content, rippleColor, mask)

    private fun styleM3ChipPill(
        tv: TextView,
        selected: Boolean,
        preserveTypeface: Boolean = false
    ) = styleM3ChipPill(this, palette, tv, selected, preserveTypeface)

    private fun createAccordionCard(
        title: String,
        initialSummary: String,
        initiallyExpanded: Boolean = false,
        groupPosition: AccordionGroupPosition = AccordionGroupPosition.STANDALONE,
        accordionId: String? = null
    ): AccordionCard {
        val rBig = dp(24).toFloat()
        val rSmall = dp(6).toFloat()
        val collapsedRadii = when (groupPosition) {
            AccordionGroupPosition.TOP -> floatArrayOf(rBig, rBig, rBig, rBig, rSmall, rSmall, rSmall, rSmall)
            AccordionGroupPosition.MIDDLE -> floatArrayOf(rSmall, rSmall, rSmall, rSmall, rSmall, rSmall, rSmall, rSmall)
            AccordionGroupPosition.BOTTOM -> floatArrayOf(rSmall, rSmall, rSmall, rSmall, rBig, rBig, rBig, rBig)
            AccordionGroupPosition.STANDALONE -> floatArrayOf(rBig, rBig, rBig, rBig, rBig, rBig, rBig, rBig)
        }
        val expandedRadii = floatArrayOf(rBig, rBig, rBig, rBig, rBig, rBig, rBig, rBig)
        val headerExpandedRadii = floatArrayOf(rBig, rBig, rBig, rBig, 0f, 0f, 0f, 0f)
        val currentRadii = (if (initiallyExpanded) expandedRadii else collapsedRadii).copyOf()
        val currentHeaderRadii = (if (initiallyExpanded) headerExpandedRadii else collapsedRadii).copyOf()

        val expandedMarginPx = if (groupPosition != AccordionGroupPosition.STANDALONE) dp(5) else 0
        var currentMarginPx = if (initiallyExpanded) expandedMarginPx else 0

        val container = LiquidGlassLinearLayout(
            context = this,
            palette = palette,
            initialCornerRadiusPx = rBig,
            initialCornerRadii = currentRadii.copyOf(),
            initialTintColor = if (palette.isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
        ).apply {
            orientation = LinearLayout.VERTICAL
            sharedAmbientBackdrop = this@MainActivity.sharedAmbientBackdrop
            if (palette.isLiquidGlass) {
                liquidGlassContainers.add(this)
                scrollGlassContainers.add(this)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = currentMarginPx
                bottomMargin = currentMarginPx
            }
        }

        val headerMaskDrawable = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadii = currentHeaderRadii.copyOf()
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(16), dp(15))
            background = createTonalRipple(content = null, mask = headerMaskDrawable)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val titleTv = TextView(this).apply {
            text = title
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val summaryTv = TextView(this).apply {
            text = initialSummary
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }

        if (accordionId != null) {
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            titleTv.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val accDot = WhatsNewUi.createDotBadgeView(this, palette)
            whatsNewAccordionBadgeViews[accordionId] = accDot
            titleRow.addView(titleTv)
            titleRow.addView(accDot)
            textCol.addView(titleRow)
        } else {
            textCol.addView(titleTv)
        }
        textCol.addView(summaryTv)

        val chevronView = M3ExpressiveChevronView(this, palette).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                marginStart = dp(12)
            }
            setExpanded(initiallyExpanded, animate = false)
        }

        headerRow.addView(textCol)
        headerRow.addView(chevronView)

        val contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
            setPadding(dp(16), 0, dp(16), dp(14))
        }
        contentContainer.addView(createThinDivider())
        contentContainer.addView(createSpacer(4))

        var isExpanded = initiallyExpanded
        var cornerMorphAnimator: ValueAnimator? = null

        headerRow.setOnClickListener {
            isExpanded = !isExpanded
            chevronView.setExpanded(isExpanded, animate = true)

            val startRadii = currentRadii.copyOf()
            val targetRadii = if (isExpanded) expandedRadii else collapsedRadii
            val startHeaderRadii = currentHeaderRadii.copyOf()
            val targetHeaderRadii = if (isExpanded) headerExpandedRadii else collapsedRadii
            val startMargin = currentMarginPx
            val targetMargin = if (isExpanded) expandedMarginPx else 0

            cornerMorphAnimator?.cancel()
            cornerMorphAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                interpolator = M3SpringInterpolator(0.68f, 15f)
                addUpdateListener { anim ->
                    val p = anim.animatedValue as Float
                    for (i in 0 until 8) {
                        currentRadii[i] = (startRadii[i] + (targetRadii[i] - startRadii[i]) * p).coerceAtLeast(0f)
                        currentHeaderRadii[i] = (startHeaderRadii[i] + (targetHeaderRadii[i] - startHeaderRadii[i]) * p).coerceAtLeast(0f)
                    }
                    container.setGlassCornerRadii(currentRadii.copyOf())
                    headerMaskDrawable.cornerRadii = currentHeaderRadii.copyOf()
                    if (groupPosition != AccordionGroupPosition.STANDALONE) {
                        val m = (startMargin + (targetMargin - startMargin) * p).roundToInt().coerceAtLeast(0)
                        if (m != currentMarginPx) {
                            currentMarginPx = m
                            val lp = container.layoutParams as? LinearLayout.LayoutParams
                            if (lp != null) {
                                lp.topMargin = m
                                lp.bottomMargin = m
                                container.layoutParams = lp
                            }
                        }
                    }
                }
                start()
            }

            val measureWidth = container.width
                .takeIf { it > 0 }
                ?: (resources.displayMetrics.widthPixels - dp(36)).coerceAtLeast(dp(200))
            animateExpandCollapse(contentContainer, isExpanded, measureWidth) {
                if (palette.isLiquidGlass) {
                    invalidateVisibleScrollGlassContainers()
                    scrollEdgeBlurView?.refreshEdgeState()
                    bottomScrollEdgeBlurView?.refreshEdgeState()
                    floatingNavBarRef?.invalidateBackdrop()
                }
            }
        }

        if (accordionId != null) {
            whatsNewTargetViews[accordionId] = container
            whatsNewAccordionExpanders[accordionId] = {
                if (!isExpanded) {
                    headerRow.performClick()
                }
            }
        }
        container.addView(headerRow)
        container.addView(contentContainer)
        return AccordionCard(container, contentContainer, summaryTv, chevronView)
    }

    private fun createCardLayout(): LinearLayout {
        return LiquidGlassLinearLayout(
            context = this,
            palette = palette,
            initialCornerRadiusPx = dp(24).toFloat(),
            initialTintColor = if (palette.isLiquidGlass) palette.glassSurfaceBg else palette.cardBg
        ).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            sharedAmbientBackdrop = this@MainActivity.sharedAmbientBackdrop
            if (palette.isLiquidGlass) {
                liquidGlassContainers.add(this)
                scrollGlassContainers.add(this)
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
        val btnBg = createGlassOrTonalBackground(
            this,
            palette,
            if (palette.isLiquidGlass) palette.glassPillBg else palette.secondaryBtnBg,
            dp(99).toFloat(),
            drawInnerSheen = true
        )
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(palette.secondaryBtnText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = createTonalRipple(btnBg)
            stateListAnimator = null
            setPadding(dp(16), dp(11), dp(16), dp(11))
            minHeight = 0
            minimumHeight = 0
            attachPressMorph(this, btnBg, dp(99).toFloat(), dp(14).toFloat())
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
            if (requestCode == spotifyLoginRequest) {
                val spDc = data?.getStringExtra(SpotifyLoginActivity.EXTRA_SP_DC)
                if (SpotifyPreferences.saveSpDcCookie(this, spDc)) {
                    refreshSpotifyCardUi?.invoke()
                    notifySettingsChanged()
                    Toast.makeText(this, getString(R.string.toast_spotify_login_success), Toast.LENGTH_SHORT).show()
                }
                return
            }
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
        val hasCustomHomeBlur = isHomeBlurVideoActive || homeBlurPngFile.exists()
        btnClearHomeBlurWallpaper?.visibility = if (hasCustomHomeBlur) View.VISIBLE else View.GONE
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
        val hasCustomHome = isHomeVideoActive || homePngFile.exists()
        btnClearHomeWallpaper?.visibility = if (hasCustomHome) View.VISIBLE else View.GONE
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

    private fun clearHomeStandbyWallpaper() {
        try {
            File(filesDir, "home_wallpaper.png").delete()
            File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_NAME).delete()
            File(filesDir, BlurVideoWallpaperService.HOME_WALLPAPER_VIDEO_THUMB_NAME).delete()
            getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                .edit()
                .putBoolean(BlurVideoWallpaperService.KEY_HOME_WALLPAPER_IS_VIDEO, false)
                .apply()
            updatePhotoStatusUI()
            loadLatestCachedCoverForPreview()
            Toast.makeText(this, getString(R.string.toast_home_wallpaper_cleared), Toast.LENGTH_SHORT).show()
            sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED").apply {
                setPackage(packageName)
            })
        } catch (_: Throwable) {
            Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearHomeBlurStandbyWallpaper() {
        try {
            File(filesDir, "home_blur_wallpaper.png").delete()
            File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_NAME).delete()
            File(filesDir, BlurVideoWallpaperService.HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME).delete()
            getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
                .edit()
                .putBoolean(BlurVideoWallpaperService.KEY_HOME_BLUR_WALLPAPER_IS_VIDEO, false)
                .apply()
            updatePhotoStatusUI()
            loadLatestCachedCoverForPreview()
            Toast.makeText(this, getString(R.string.toast_home_wallpaper_cleared), Toast.LENGTH_SHORT).show()
            sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED").apply {
                setPackage(packageName)
            })
        } catch (_: Throwable) {
            Toast.makeText(this, getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }
}
