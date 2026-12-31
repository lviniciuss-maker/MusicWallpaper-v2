package com.lucasvinicius.musicwallpaper2

import android.Manifest
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.util.TypedValue
import android.view.Surface
import android.view.SurfaceHolder
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@OptIn(UnstableApi::class)
class BlurVideoWallpaperService : WallpaperService() {

    private data class CachedLocalVideo(
        val file: File,
        val path: String,
        val modifiedMs: Long,
        val signature: String
    )

    private val activeEngines = CopyOnWriteArraySet<BlurVideoEngine>()
    private val serviceMainHandler = Handler(Looper.getMainLooper())
    private val artworkResolver: ArtworkResolver by lazy {
        ArtworkResolver(applicationContext, serviceMainHandler)
    }
    private val lyricsEngine: LyricsEngine by lazy {
        LyricsEngine(
            artworkCacheDirProvider = { artworkResolver.getArtworkCacheDir() },
            diskCacheLock = artworkResolver.diskCacheLock
        )
    }
    private val lyricsRomanizer: LyricsRomanizer by lazy {
        LyricsRomanizer(
            artworkCacheDirProvider = { artworkResolver.getArtworkCacheDir() },
            diskCacheLock = artworkResolver.diskCacheLock
        )
    }

    override fun onCreate() {
        super.onCreate()
        val savedLimitMb = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
            .getInt(KEY_ARTWORK_CACHE_LIMIT_MB, 200)
        artworkResolver.applyCacheQuotaFromLimitMb(savedLimitMb)
        AodTriggerController.attach(this, "wallpaper")
        artworkResolver.preloadDiskCachesAsync()
    }

    override fun onDestroy() {
        AodTriggerController.detach("wallpaper")
        AodStateBus.setWallpaperEngineActive(false)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        for (engine in activeEngines) {
            engine.onSystemConfigurationChanged()
        }
    }

    override fun onCreateEngine(): Engine {
        return BlurVideoEngine()
    }

    @OptIn(UnstableApi::class)
    private fun getOrCreateVideoCache(): SimpleCache? {
        synchronized(videoCacheLock) {
            val targetBytes = artworkResolver.maxDiskVideoBytes
            val existing = sharedVideoCache
            if (existing != null && sharedVideoCacheLimitBytes == targetBytes) {
                return existing
            }
            if (existing != null) {
                try {
                    existing.release()
                } catch (_: Throwable) {}
                sharedVideoCache = null
                sharedVideoCacheLimitBytes = 0L
            }
            return try {
                val videoDir = artworkResolver.getVideosCacheDir()
                val evictor = LeastRecentlyUsedCacheEvictor(targetBytes)
                val dbProvider = StandaloneDatabaseProvider(applicationContext)
                SimpleCache(videoDir, evictor, dbProvider).also {
                    sharedVideoCache = it
                    sharedVideoCacheLimitBytes = targetBytes
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao inicializar SimpleCache de vídeo", e)
                null
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun releaseSharedVideoCache() {
        synchronized(videoCacheLock) {
            try {
                sharedVideoCache?.release()
            } catch (_: Throwable) {}
            sharedVideoCache = null
            sharedVideoCacheLimitBytes = 0L
        }
    }

    @OptIn(UnstableApi::class)
    private fun purgeVideoCacheUrls(urlsToPurge: Set<String>) {
        if (urlsToPurge.isEmpty()) return
        synchronized(videoCacheLock) {
            val videoCache = sharedVideoCache ?: return
            try {
                val basePrefixes = urlsToPurge.mapNotNull { u ->
                    val clean = u.substringBefore("?")
                    val dirPrefix = clean.substringBeforeLast("/", "")
                    if (dirPrefix.length > 24) "$dirPrefix/" else null
                }.distinct()

                val keysSnapshot = videoCache.keys.toList()
                for (cacheKey in keysSnapshot) {
                    val matchesExact = urlsToPurge.any {
                        cacheKey == it || cacheKey.startsWith(it.substringBefore("?"))
                    }
                    val matchesSegmentDir = basePrefixes.any { cacheKey.startsWith(it) }
                    if (matchesExact || matchesSegmentDir) {
                        try {
                            videoCache.removeResource(cacheKey)
                        } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun clearAllArtworkCaches(onComplete: (() -> Unit)? = null) {
        artworkResolver.clearAllArtworkCaches(
            onReleaseVideoCache = { releaseSharedVideoCache() },
            onClearLyricsRam = {
                lyricsEngine.clearRam()
                lyricsRomanizer.clearRam()
            },
            onComplete = onComplete
        )
    }

    private fun clearSingleTrackArtworkCache(
        trackKey: String,
        cachedVariants: M3u8Variants?,
        activeM3u8Url: String?,
        onComplete: (() -> Unit)? = null
    ) {
        artworkResolver.clearSingleTrackArtworkCache(
            trackKey = trackKey,
            cachedVariants = cachedVariants,
            activeM3u8Url = activeM3u8Url,
            onRemoveLyricsRam = { key ->
                lyricsEngine.removeFromRam(key)
                lyricsRomanizer.removeFromRam(key)
            },
            onDeleteLyricsDiskLocked = { key ->
                lyricsEngine.deleteDiskEntryLocked(key)
                lyricsRomanizer.deleteDiskEntryLocked(key)
            },
            onPurgeVideoCacheUrls = { urls -> purgeVideoCacheUrls(urls) },
            onComplete = onComplete
        )
    }

    inner class BlurVideoEngine : Engine(), SurfaceTexture.OnFrameAvailableListener {

        private var exoPlayer: ExoPlayer? = null
        private val mainHandler = Handler(Looper.getMainLooper())
        private var keyguardManager: KeyguardManager? = null
        private var powerManager: PowerManager? = null
        private var connectivityManager: ConnectivityManager? = null

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var eglConfig: EGLConfig? = null

        private var videoSurfaceTexture: SurfaceTexture? = null
        private var decoderSurface: Surface? = null
        private var oesTextureId: Int = 0
        private var staticTextureId: Int = 0
        private var homeTextureId: Int = 0
        private var metadataTextureId: Int = 0
        private var hasMetadataTexture = false
        private var metadataTextureDirty = false
        private var metadataTexWidth = 0
        private var metadataTexHeight = 0
        private var metadataRenderedHeightPx = 0f

        private var lyricsTextureId: Int = 0
        private var hasLyricsTexture = false
        private var lyricsTextureDirty = false
        private var lyricsTexWidth = 0
        private var lyricsTexHeight = 0
        private var lyricsRenderedHeightPx = 0f
        private val lyricClock = LyricPlaybackClock()
        @Volatile private var lyricsGeneration = 0
        @Volatile private var romanizeGeneration = 0
        private var currentTrackDurationMs: Long = 0L
        private var rawLoadedLyricsTrackKey: String = ""
        private var rawLoadedLyricsEntry: CachedLyricsEntry? = null
        private var currentLyricsLines: List<LyricLine> = emptyList()
        private var currentLyricsSourceLabel: String = ""
        private var currentLyricsWordSynced: Boolean = false
        private var activeLyricLineIndex: Int = -1
        private var activeSecondaryLyricLineIndex: Int = -1
        private var lastRenderedLyricsPosMs: Long = -1L
        private var lyricsLineTransitionProgress: Float = 1f
        private var lyricsSlideDirection: Float = 1f
        private var lyricsEnteringFromIntro: Boolean = false
        private var lyricsLineFadeAnimator: ValueAnimator? = null
        private var isInsideDrawFrame: Boolean = false
        private var pendingLyricsTrackKey: String = ""
        private var pendingLyricsArtist: String = ""
        private var pendingLyricsAlbum: String = ""
        private var pendingLyricsTitle: String = ""
        private var pendingLyricsDurationMs: Long = 0L
        private var activeUnlockedHomeBlend: Float = 0f
        private var currentTrackTitle: String = ""
        private var currentTrackArtist: String = ""
        private var currentTrackAlbum: String = ""
        private var currentTrackPackageName: String = ""
        private var aodLockscreenEnabled: Boolean = false
        private var pendingMetaTitle: String = ""
        private var pendingMetaArtist: String = ""
        private var pendingMetaAlbum: String = ""
        private var currentDynamicMetadataColor: Int = Color.WHITE
        private var pendingDynamicMetadataColor: Int? = null
        private var hasDynamicMetadataColorForCurrentTrack: Boolean = false
        private var hasVideoDynamicColorExtractedForCurrentTrack: Boolean = false
        private var currentVibrantHaloColor: Int = DEFAULT_VIBRANT_HALO_COLOR
        private var pendingVibrantHaloColor: Int? = null
        private var hasVibrantHaloColorForCurrentTrack: Boolean = false
        private var hasVideoVibrantHaloColorExtractedForCurrentTrack: Boolean = false
        private var currentText3Colors: IntArray = defaultText3ColorsCopy()
        private var pendingText3Colors: IntArray? = null
        private var hasText3ColorsForCurrentTrack: Boolean = false
        private var hasVideoText3ColorsExtractedForCurrentTrack: Boolean = false
        private val lyricsOverlayRenderer = LyricsOverlayRenderer()
        private var currentMetadataBgLuma: Float = 0.20f
        private var currentLyricsBgLuma: Float = 0.20f
        private var hasSampledBgLumaForCurrentTrack: Boolean = false
        private var currentOrbColors: IntArray = ArtworkFetcher.defaultOrbColorsCopy()
        private var pendingOrbColors: IntArray? = null
        private var hasOrbPaletteForCurrentTrack: Boolean = false

        // Framebuffers em resolução 256x340 para Blur Gaussiano Puro (suave + pesado - congelado v2.1)
        private var fboPass1Id: Int = 0
        private var texPass1Id: Int = 0
        private var fboPass2Id: Int = 0
        private var texPass2Id: Int = 0
        private var fboSoftBlurId: Int = 0
        private var texSoftBlurId: Int = 0
        private var fboHomeBlurId: Int = 0
        private var texHomeBlurId: Int = 0
        private val fboWidth = 256
        private val fboHeight = 340

        // Framebuffers leves em 64x85 para Difusão Progressiva à Distância e Sombra Tingida
        private var fboFarPass1Id: Int = 0
        private var texFarPass1Id: Int = 0
        private var fboFarBlurId: Int = 0
        private var texFarBlurId: Int = 0
        private val farFboWidth = 64
        private val farFboHeight = 85

        // FBO auxiliar de snapshot para Crossfade suave (350ms) entre músicas
        private var fboPrevFrameId: Int = 0
        private var texPrevFrameId: Int = 0
        private var snapshotWidth = 0
        private var snapshotHeight = 0
        private var hasPrevFrameSnapshot = false
        private var hasRenderedAtLeastOneFrame = false
        private var pendingVideoCrossfade = false
        private var trackTransitionAlpha = 1f
        private var trackFadeAnimator: ValueAnimator? = null

        private var pass1Program: Int = 0
        private var pass2Program: Int = 0
        private var compositeProgram: Int = 0

        private var surfaceWidth = 1080
        private var surfaceHeight = 2400

        // Dimensões separadas para evitar esticamento lateral na troca de m3u8 para imagem estática
        private var currentVideoWidth = 1080
        private var currentVideoHeight = 1440
        private var currentStaticWidth = 1080
        private var currentStaticHeight = 1080

        private var homeMediaWidth = 1080
        private var homeMediaHeight = 2400

        // Preferências dinâmicas do usuário
        private var userTopOffset = 0.20f
        private var userHomeTopOffset = 0.20f
        private var activeTopOffset = 0.20f
        private var userCoverExpansion = 0.00f
        private var userHomeCoverExpansion = 0.00f
        private var activeCoverExpansion = 0.00f
        private var userBlurScale = 1.00f
        private var userHomeBlurScale = 1.00f
        private var activeBlurScale = 1.00f
        private var userLockEdgeSoftness = 0.35f
        private var userHomeEdgeSoftness = 0.35f
        private var activeEdgeSoftness = 0.35f
        private var activeCoverFluidMix = 0.00f
        private var wasUnlockedForOffset = false
        private var offsetSlideAnimator: ValueAnimator? = null

        private var userLandscapeHorizontal = 0.50f
        private var userBgToneBalance = 0.50f
        private var userProgressiveFarBlur = false
        private var userForceSquareCover = false
        private var userCoverDim = 0.00f
        private var userClockGradient = false
        private var userBottomGradient = false
        private var userTintedGradients = false
        private var userFilmGrainEnabled = false
        private var userGyroParallaxEnabled = false
        // 0 = Suave (padrão) | 1 = Médio | 2 = Intenso
        private var userGyroParallaxIntensity = 0
        private var userHomeBlurBrightness = 0.82f
        private var userHomeBlurFluidEnabled = false
        // 0 = Clássico | 1 = Fluido | 2 = Giro Suave | 3 = Aurora | 4 = Orbes
        private var userHomeBlurStyle = 0
        // 0 = Lento (0.55x) | 1 = Médio (1.0x) | 2 = Dinâmico (1.75x)
        private var userHomeBlurFluidSpeed = 1
        private var userHomeBlurFluidFrosted = false
        private var userLockStaticFluidBg = false
        private var userLockStaticBgStyle = 0
        // 0 = Lento (0.55x) | 1 = Médio (1.0x) | 2 = Dinâmico (1.75x)
        private var userLockStaticFluidSpeed = 1
        private var userLockStaticFluidFrosted = false
        private var userLockFluidOnAnimated = false
        private var userHomeCoverFluidBg = false
        private var userHomeCoverBgStyle = 0
        private var userHomeCoverFluidSpeed = 1
        private var userHomeCoverFluidFrosted = false
        private var userHomeCoverFluidOnAnimated = false
        private var trackTransitionStyle = 0
        private var activeTrackTransitionStyle = 0
        private var userTrackTransitionRandom = false
        private var lastRandomTransitionStyle = -1
        private var trackTransitionSpeed = 1
        private var nightDimmerMode = 0
        private var nightDimmerExtra = 0.20f
        private var nightDimmerStartMin = 1320
        private var nightDimmerEndMin = 360
        private var lastAppliedNightDimmerFraction = -1f
        private var animationFpsCap = 1
        private var userShowTrackMetadata = false
        private var userMetadataScreenTarget = 0
        private var userMetadataVerticalPercent = 78
        private var userMetadataLockVerticalPercent = 78
        private var userMetadataHomeVerticalPercent = 22
        private var userMetadataAlignment = 1
        private var userMetadataTextSizePercent = 100
        private var userMetadataWidthPercent = 100
        private var userMetadataFontStyle = 0
        private var userMetadataAnimation = 0
        private var userMetadataColorMode = 0
        private var userMetadataCustomColor = Color.WHITE
        private var userMetadataTextColorMode = 0
        private var userMetadataTextColorSpeed = 1
        private var userMetadataCustomColor1 = DEFAULT_CUSTOM_TEXT_COLOR_1
        private var userMetadataCustomColor2 = DEFAULT_CUSTOM_TEXT_COLOR_2
        private var userMetadataCustomColor3 = DEFAULT_CUSTOM_TEXT_COLOR_3
        private var userMetadataGlowMode = 0
        private var userShowSyncedLyrics = false
        private var userLyricsScreenTarget = 0
        private var userLyricsLayoutLines = 2
        private var userLyricsSyncMode = 0
        private var userLyricsSyllableAnim = 0
        private var userLyricsOffsetMs = 0
        private var userLyricsLockVerticalPercent = 76
        private var userLyricsHomeVerticalPercent = 22
        private var userLyricsHideMetadata = true
        private var userLyricsRomanize = false
        private var userLyricsAlignment = 1
        private var userLyricsTextSizePercent = 100
        private var userLyricsWidthPercent = 100
        private var userLyricsFontStyle = 0
        private var userLyricsColorMode = 0
        private var userLyricsCustomColor = Color.WHITE
        private var userLyricsTextColorMode = 0
        private var userLyricsTextColorSpeed = 1
        private var userLyricsCustomColor1 = DEFAULT_CUSTOM_TEXT_COLOR_1
        private var userLyricsCustomColor2 = DEFAULT_CUSTOM_TEXT_COLOR_2
        private var userLyricsCustomColor3 = DEFAULT_CUSTOM_TEXT_COLOR_3
        private var userLyricsGlowMode = 0
        private var pauseDelayMs = 5000L
        private var staticCoverZoomEnabled = false
        private var coverZoomOnAnimated = false
        private var staticCoverZoomCycleMs = 12_000L
        private var staticZoomMaxDelta = 0.06f
        private var excludedPackages: Set<String> = emptySet()

        // Paralaxe por giroscópio (baixa frequência + retorno elástico suave sem drift, pausado com !isEngineVisible)
        private var sensorManager: SensorManager? = null
        private var gyroSensor: Sensor? = null
        private var isGyroRegistered = false
        private var lastGyroTimestampNs = 0L
        private var lastParallaxStepMs = 0L
        @Volatile private var parallaxTargetX = 0f
        @Volatile private var parallaxTargetY = 0f
        private var parallaxCurrentX = 0f
        private var parallaxCurrentY = 0f
        private var isParallaxLoopRunning = false
        private var lastVideoFrameDrawMs = 0L

        private val parallaxLoopRunnable = object : Runnable {
            override fun run() {
                if (!shouldRunGyroParallax()) {
                    isParallaxLoopRunning = false
                    return
                }
                val now = SystemClock.elapsedRealtime()
                val isVideoActivelyDrawing = displayMode == 2 &&
                        exoPlayer?.isPlaying == true &&
                        homeTransitionAlpha < 0.999f &&
                        (now - lastVideoFrameDrawMs) < 45L
                val otherAnimationDriving = isVideoActivelyDrawing ||
                        isAnimationLoopRunning ||
                        trackFadeAnimator?.isRunning == true ||
                        homeFadeAnimator?.isRunning == true ||
                        offsetSlideAnimator?.isRunning == true

                if (!otherAnimationDriving) {
                    drawFrame(updateTex = false)
                }

                val stillMoving = abs(parallaxTargetX) > 0.0015f ||
                        abs(parallaxTargetY) > 0.0015f ||
                        abs(parallaxCurrentX) > 0.0015f ||
                        abs(parallaxCurrentY) > 0.0015f

                if (stillMoving) {
                    mainHandler.postDelayed(this, getAnimationFrameIntervalMs())
                } else {
                    parallaxTargetX = 0f
                    parallaxTargetY = 0f
                    parallaxCurrentX = 0f
                    parallaxCurrentY = 0f
                    lastParallaxStepMs = 0L
                    isParallaxLoopRunning = false
                    if (!otherAnimationDriving) {
                        drawFrame(updateTex = false)
                    }
                }
            }
        }

        private val gyroSensorListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (!isEngineVisible || !userGyroParallaxEnabled) return
                val ts = event.timestamp
                if (lastGyroTimestampNs == 0L) {
                    lastGyroTimestampNs = ts
                    return
                }
                val dt = ((ts - lastGyroTimestampNs) * 1e-9f).coerceIn(0f, 0.08f)
                lastGyroTimestampNs = ts

                val rawX = event.values[0]
                val rawY = event.values[1]
                // Deadzone calibrada por nível para filtrar micro-tremores da mão
                val deadzone = getParallaxDeadzoneRad()
                if (abs(rawX) < deadzone && abs(rawY) < deadzone) return

                val deltaX = if (isLandscapeOrientation()) rawX else rawY
                val deltaY = if (isLandscapeOrientation()) -rawY else rawX
                val gain = getParallaxGain()

                val nextX = (parallaxTargetX + deltaX * dt * gain).coerceIn(-1f, 1f)
                val nextY = (parallaxTargetY + deltaY * dt * gain).coerceIn(-1f, 1f)

                if (abs(nextX - parallaxTargetX) > 0.001f || abs(nextY - parallaxTargetY) > 0.001f) {
                    parallaxTargetX = nextX
                    parallaxTargetY = nextY
                    ensureParallaxLoopRunning()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        // Modo de Busca: 0 = Online | 1 = Auto (Offline-first + Online) | 2 = Offline (100%)
        private var searchMode: Int = 0
        private var offlineOnlyMode: Boolean = false
        @Volatile
        private var slowNetworkCircuitUntilMs: Long = 0L
        @Volatile
        private var lastAnyHttpResponseRealtimeMs: Long = 0L

        private val networkPolicy = object : ArtworkNetworkPolicy {
            override fun isDeviceOffline(): Boolean = this@BlurVideoEngine.isDeviceOffline()
            override fun getNetworkTimeoutMs(defaultMs: Int): Int = this@BlurVideoEngine.getNetworkTimeoutMs(defaultMs)
            override fun onHttpResponse() {
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
            }
        }
        private val slowNetworkCooldownMs = 30_000L

        // 0 = Sempre | 1 = Apenas Wi-Fi | 2 = Desativadas (só estáticas HD)
        private var animatedCoversMode: Int = 0
        private var wifiOnlyAnimatedMode: Boolean = false
        private var pauseOnBatterySaver: Boolean = true
        private var lockscreenOnlyMode: Boolean = false
        private var keepLastCoverOnPause: Boolean = false
        private var pauseCoverOnMusicPause: Boolean = false
        private var homeUseAlbumBlur: Boolean = false
        private var pixelDynamicColorsEnabled: Boolean = false

        // Verificação de atualização em segundo plano (a cada 12h, 1 notificação por versão)
        private var updateNotificationsEnabled: Boolean = false
        @Volatile
        private var isBgUpdateCheckRunning: Boolean = false
        private var lastBgUpdateAttemptRealtimeMs: Long = 0L
        private val bgUpdateIntervalMs = 12L * 60L * 60L * 1000L
        private val bgUpdateRetryBackoffMs = 15L * 60L * 1000L

        // Loop unificado de animações contínuas (Zoom estático + Fundo Fluido Bloqueio/Home) com teto de FPS configurável
        private var currentStaticZoom = 1.0f
        private var staticZoomPhaseMs = 0L
        private var lastZoomTickMs = 0L
        private var lastVideoEffectTickMs = 0L
        private var homeFluidPhaseSec = 0f
        private var lockFluidPhaseSec = 0f
        private var lastFluidTickMs = 0L
        private var metaColorPhaseSec = 0f
        private var lyricsColorPhaseSec = 0f
        private var lastTextColorTickMs = 0L
        private var isAnimationLoopRunning = false
        private val fluidPhaseWrapRad = 628.3185f
        private val textColorPhaseWrapSec = 312.5f

        private val nextLineLyricsRunnable = Runnable {
            if (!isEngineVisible || isMusicPlaybackPaused || !userShowSyncedLyrics || currentLyricsLines.isEmpty()) {
                return@Runnable
            }
            if (!isLyricsVisibleOnCurrentScreen()) return@Runnable
            advanceLyricsStateAndSchedule(triggerDraw = true)
        }

        private val animationLoopRunnable = object : Runnable {
            override fun run() {
                val runZoom = shouldRunStaticZoom()
                val runHomeFluid = shouldRunHomeFluid()
                val runLockFluid = shouldRunLockStaticFluid()
                val runFluid = runHomeFluid || runLockFluid
                val runWordLyrics = shouldRunWordSyncedLyricsLoop()
                val runTextColor = shouldRunTextColorAnimLoop()
                if (!runZoom && !runFluid && !runWordLyrics && !runTextColor) {
                    isAnimationLoopRunning = false
                    lastFluidTickMs = 0L
                    lastTextColorTickMs = 0L
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (runZoom) {
                    if (lastZoomTickMs == 0L) {
                        lastZoomTickMs = now
                    } else {
                        val dtMs = (now - lastZoomTickMs).coerceIn(0L, 120L)
                        lastZoomTickMs = now
                        val cycle = staticCoverZoomCycleMs.coerceAtLeast(4000L)
                        staticZoomPhaseMs = (staticZoomPhaseMs + dtMs) % cycle
                        val phase = staticZoomPhaseMs.toDouble() / cycle.toDouble()
                        val wave = (1.0 - cos(phase * 2.0 * PI)) * 0.5
                        currentStaticZoom = 1.0f + (staticZoomMaxDelta * wave.toFloat())
                    }
                } else {
                    lastZoomTickMs = 0L
                }
                if (runFluid) {
                    if (lastFluidTickMs == 0L) {
                        lastFluidTickMs = now
                    } else {
                        val dtSec = ((now - lastFluidTickMs) / 1000f).coerceIn(0f, 0.1f)
                        lastFluidTickMs = now
                        if (runHomeFluid) {
                            homeFluidPhaseSec = (homeFluidPhaseSec + dtSec * getFluidSpeedMultiplier(userHomeBlurFluidSpeed)) % fluidPhaseWrapRad
                        }
                        if (runLockFluid) {
                            val coverFluidSpeed = resolveActiveCoverFluidSpeed(displayMode)
                            lockFluidPhaseSec = (lockFluidPhaseSec + dtSec * getFluidSpeedMultiplier(coverFluidSpeed)) % fluidPhaseWrapRad
                        }
                    }
                } else {
                    lastFluidTickMs = 0L
                }
                if (runTextColor) {
                    advanceTextColorPhasesIfNeeded(now, computeEffectiveHomeAlpha())
                } else {
                    lastTextColorTickMs = 0L
                }
                if (runWordLyrics) {
                    advanceLyricsStateAndSchedule(triggerDraw = false)
                }

                if (trackFadeAnimator?.isRunning != true &&
                    homeFadeAnimator?.isRunning != true &&
                    offsetSlideAnimator?.isRunning != true &&
                    lyricsLineFadeAnimator?.isRunning != true
                ) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
                if (shouldRunStaticZoom() || shouldRunAnyFluid() || shouldRunWordSyncedLyricsLoop() || shouldRunTextColorAnimLoop()) {
                    mainHandler.postDelayed(this, getAnimationFrameIntervalMs())
                } else {
                    isAnimationLoopRunning = false
                    lastFluidTickMs = 0L
                    lastTextColorTickMs = 0L
                }
            }
        }

        // 0 = Foto padrão da galeria (PNG 100% Lossless com Nitidez Nativa na GPU)
        // 1 = Capa estática da música (proporcional) com Blur espelhado
        // 2 = Capa animada .m3u8 (proporcional) com Blur espelhado
        // 3 = Vídeo de espera local (center-crop em tempo real na GPU, sem blur e sem cache de rede)
        private var displayMode = 0
        private var activeVideoRole = VIDEO_ROLE_NONE
        private var awaitingFirstVideoFrame = false
        private var hasHomeVideoFrame = false
        private var pendingStandbyVideo = false
        private var currentLocalVideoPath: String = ""
        private var currentLocalVideoModifiedMs = 0L
        private var failedLocalVideoSignature: String = ""
        private var isSyncingLockAndHomeState = false
        // Cache em memória dos arquivos locais de espera e Tela Inicial (elimina File.exists()/SharedPreferences no poll de 1s)
        private var cachedStandbyVideo: CachedLocalVideo? = null
        private var cachedHomeVideo: CachedLocalVideo? = null
        private var cachedHomeBlurVideo: CachedLocalVideo? = null
        private var hasCachedHomePhoto = false
        private var hasCachedHomeBlurPhoto = false
        private var hasStaticTexture = false
        private var hasHomeTexture = false
        private var hasValidBlurTexture = false
        private var hasValidHomeBlurTexture = false
        private var hasValidFarBlurTexture = false
        private var wasOnHomeScreen = false

        // Controle de transição suave (Fade 0.0f = Tela de Bloqueio | 1.0f = Tela Inicial)
        private var homeTransitionAlpha = 0f
        private var homeFadeAnimator: ValueAnimator? = null

        private val stMatrix = FloatArray(16)
        private var hasVideoFrame = false
        private var hasPendingSurfaceFrame = false
        private var isEngineVisible = false
        private var currentPlayingM3u8Url: String? = null

        // Watchdog passivo de stall em vídeos (roda apenas no activePollRunnable quando visível)
        private var exoBufferingSinceMs = 0L
        private var lastVideoStallRecoveryMs = 0L
        private var consecutiveStallRecoveries = 0
        private var lastVideoHealthySinceMs = 0L

        // Controle de economia de dados com a tela apagada (adiamento seguro de vídeo e buscas online)
        private var spotifyCanvasEnabled: Boolean = false
        private var spotifyCanvasPriority: Int = SpotifyPreferences.PRIORITY_FALLBACK
        private var spotifyCookieSig: Int = 0
        private var isPlayingSpotifyCanvas: Boolean = false
        private var isCurrentSpotifyVideoFromCache: Boolean = false
        private var spotifyFailedForCurrentTrack: Boolean = false
        private var spotifyRetriedExpiredCacheForTrack: Boolean = false
        private var pendingM3u8Url: String? = null
        private var pendingVideoAllowCrossfade: Boolean = true
        private var pendingVideoIsSpotifyCanvas: Boolean = false
        private var pendingVideoFromSpotifyCache: Boolean = false
        private var pendingPreResolveRunnable: Runnable? = null
        private var pendingOnlineFetchTrackKey: String = ""
        private var pendingOnlineFetchArtist: String = ""
        private var pendingOnlineFetchAlbum: String = ""
        private var pendingOnlineFetchTitle: String = ""
        private var pendingOnlineFetchArtUri: String = ""
        private var forceOnlineReloadWhileAppOpen: Boolean = false

        private var currentTrackKey: String = ""
        @Volatile private var searchGeneration = 0
        private var isUsingOnlineCover = false
        private var isSearchInProgress = false
        private var hasUpdatedCoverForCurrentTrack = false
        private var hasAppliedOnlineCoverToGl = false
        private var hasTransitionedForCurrentTrack = false

        // Assinaturas para controle de atualização tardia da capa da notificação (Bitmap e URI)
        private var lastNotificationBitmapSignature: Int = 0
        private var stalePreviousTrackSignature: Int = 0
        private var lastAttemptedArtUriForTrack: String = ""

        // Controle de Cores Dinâmicas Material You (Exclusivo Pixel 7+ na Tela de Bloqueio com Cooldown de 60s)
        private var latestCalculatedWallpaperColors: WallpaperColors? = null
        private var lastColorNotifyRealtimeMs: Long = 0L
        private val colorCooldownMs = 60_000L
        private var pendingColorNotifyRunnable: Runnable? = null

        private var mediaSessionManager: MediaSessionManager? = null
        private val controllerCallbacks = mutableMapOf<MediaController, MediaController.Callback>()

        private var isWaitingForPauseDelay = false
        private var isMusicPlaybackPaused = false
        private val noMusicDelayRunnable = Runnable {
            isWaitingForPauseDelay = false
            applyNoMusicStateNow()
        }
        private val pauseCoverFreezeRunnable = Runnable {
            if (shouldFreezeMusicVideoForPause() && hasVideoFrame) {
                lastVideoEffectTickMs = 0L
                exoPlayer?.pause()
            }
        }

        private fun shouldFreezeMusicVideoForPause(): Boolean {
            return pauseCoverOnMusicPause &&
                    isMusicPlaybackPaused &&
                    activeVideoRole == VIDEO_ROLE_MUSIC &&
                    displayMode == 2
        }

        // Checagens agendadas em 2s e 4s após troca de faixa
        private var twoSecCheckRunnable: Runnable? = null
        private var fourSecCheckRunnable: Runnable? = null

        private val activePollRunnable = object : Runnable {
            override fun run() {
                if (isEngineVisible) {
                    checkCurrentMusic()
                    syncLockAndHomeState()
                    checkAndRecoverVideoStallIfNeeded()
                    if (nightDimmerMode != 0 && abs(computeNightDimmerFraction() - lastAppliedNightDimmerFraction) > 0.001f) {
                        drawFrame(updateTex = false)
                    }
                    mainHandler.postDelayed(this, 1000L)
                }
            }
        }

        private val vertexData = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
            1f,  1f, 1f, 1f
        )
        private lateinit var vertexBuffer: FloatBuffer

        private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            setupMediaControllers(controllers)
        }

        private val wallpaperUpdatesReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                mainHandler.post {
                    when (intent?.action) {
                        "com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED" -> {
                            failedLocalVideoSignature = ""
                            refreshLocalWallpaperCache()
                            loadHomeWallpaperToOpenGL()
                            if (activeVideoRole == VIDEO_ROLE_HOME) {
                                stopActiveVideoPlayback(clearHomeFrame = true)
                            }
                            if (displayMode == 0 || displayMode == 3) {
                                showDefaultWallpaper(forceRestartStandbyVideo = true)
                            }
                            syncLockAndHomeState(immediate = true)
                            drawFrame(updateTex = false)
                        }
                        "com.lucasvinicius.musicwallpaper2.ACTION_CLEAR_CACHE" -> {
                            val wasInStandby = (displayMode == 0 || displayMode == 3) && currentTrackKey.isEmpty()
                            mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
                            isMusicPlaybackPaused = false
                            searchGeneration++
                            isSearchInProgress = false
                            hasAppliedOnlineCoverToGl = false
                            artworkResolver.resetInFlightHdStatic()
                            cancelDelayedVerifications()
                            clearPendingDeferredPlayback()
                            resetLyricsState(clearDebug = true)
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            currentPlayingM3u8Url = null
                            clearAllArtworkCaches {
                                mainHandler.post {
                                    if (decoderSurface != null && shouldPreinitializePlayer()) {
                                        initPlayer()
                                    }
                                    currentTrackKey = ""
                                    hasTransitionedForCurrentTrack = false
                                    if (wasInStandby) {
                                        showDefaultWallpaper(forceRestartStandbyVideo = true)
                                    }
                                    checkCurrentMusic()
                                }
                            }
                        }
                        ACTION_RELOAD_CURRENT_TRACK -> {
                            reloadCurrentTrackArtworkOnly()
                        }
                        "com.lucasvinicius.musicwallpaper2.ACTION_SETTINGS_UPDATED" -> {
                            val prevSearchMode = searchMode
                            val prevAnimatedMode = animatedCoversMode
                            val prevForceSquare = userForceSquareCover
                            val prevCacheLimitMb = artworkResolver.artworkCacheLimitMb
                            val prevShowSyncedLyrics = userShowSyncedLyrics
                            val prevLyricsRomanize = userLyricsRomanize
                            val prevSpotifyEnabled = spotifyCanvasEnabled
                            val prevSpotifyPriority = spotifyCanvasPriority
                            val prevSpotifyCookieSig = spotifyCookieSig
                            loadUserPreferences()
                            loadHomeWallpaperToOpenGL()
                            val cacheLimitChanged = (prevCacheLimitMb != artworkResolver.artworkCacheLimitMb)
                            val spotifyChanged = (prevSpotifyEnabled != spotifyCanvasEnabled) ||
                                    (prevSpotifyPriority != spotifyCanvasPriority) ||
                                    (prevSpotifyCookieSig != spotifyCookieSig)
                            if (prevSpotifyCookieSig != spotifyCookieSig) {
                                SpotifyTokenManager.invalidate(this@BlurVideoWallpaperService)
                                SpotifyCanvasClient.clearCache(this@BlurVideoWallpaperService)
                            }
                            if (prevSearchMode != searchMode || prevAnimatedMode != animatedCoversMode || spotifyChanged) {
                                slowNetworkCircuitUntilMs = 0L
                                clearPendingDeferredPlayback()
                                if ((animatedCoversMode == 2 || (!spotifyCanvasEnabled && isPlayingSpotifyCanvas)) &&
                                    (activeVideoRole == VIDEO_ROLE_MUSIC || activeVideoRole == VIDEO_ROLE_NONE)
                                ) {
                                    stopActiveVideoPlayback(clearHomeFrame = false)
                                    currentPlayingM3u8Url = null
                                    isPlayingSpotifyCanvas = false
                                    if (!shouldPreinitializePlayer()) {
                                        exoPlayer?.release()
                                        exoPlayer = null
                                    }
                                }
                                currentTrackKey = ""
                            } else if (!cacheLimitChanged &&
                                prevForceSquare != userForceSquareCover &&
                                displayMode == 2 &&
                                currentTrackKey.isNotEmpty() &&
                                !offlineOnlyMode &&
                                !shouldBlockAnimatedForNetwork() &&
                                !isAutoSlowOfflineActive()
                            ) {
                                val cachedVariants = artworkResolver.getCachedVariants(currentTrackKey)
                                val preferredUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                                if (userForceSquareCover && cachedVariants?.squareUrl.isNullOrEmpty()) {
                                    currentTrackKey = ""
                                } else if (!preferredUrl.isNullOrEmpty() && preferredUrl != currentPlayingM3u8Url) {
                                    val formatTag = if (preferredUrl == cachedVariants?.squareUrl) "1:1" else "3:4"
                                    saveAndBroadcastDebugMetadata(status = "🔄 Animated ($formatTag)")
                                    startVideoPlayback(preferredUrl, allowCrossfade = false)
                                }
                            }
                            if (!staticCoverZoomEnabled || (displayMode == 2 && !coverZoomOnAnimated)) {
                                currentStaticZoom = 1.0f
                                staticZoomPhaseMs = 0L
                            }
                            if (userShowTrackMetadata &&
                                (displayMode == 1 || displayMode == 2) &&
                                currentTrackTitle.isEmpty() &&
                                (pendingMetaTitle.isNotEmpty() || pendingMetaArtist.isNotEmpty())
                            ) {
                                commitPendingTrackMetadata()
                            }
                            if (!userShowSyncedLyrics) {
                                cancelLyricsSchedulers()
                                hasLyricsTexture = false
                                lyricsTextureDirty = false
                                if (prevShowSyncedLyrics) {
                                    saveAndBroadcastDebugMetadata(lyricsStatus = "")
                                }
                            }
                            if (shouldTrackLyricsForWallpaperOrAod() && currentTrackKey.isNotEmpty()) {
                                if ((!prevShowSyncedLyrics && userShowSyncedLyrics) || currentLyricsLines.isEmpty()) {
                                    startOrRestoreLyricsForCurrentTrack()
                                } else if (prevLyricsRomanize != userLyricsRomanize &&
                                    rawLoadedLyricsEntry != null &&
                                    rawLoadedLyricsTrackKey == currentTrackKey
                                ) {
                                    applyDisplayLyricsFromRaw(currentTrackKey, rawLoadedLyricsEntry!!, resetIndices = false)
                                } else if (userShowSyncedLyrics) {
                                    lyricsTextureDirty = true
                                    advanceLyricsStateAndSchedule(triggerDraw = false)
                                }
                            }
                            publishAodState()
                            if (cacheLimitChanged) {
                                recreatePlayerForUpdatedCacheLimit()
                            } else {
                                checkCurrentMusic()
                                syncLockAndHomeState(immediate = true)
                                updateGyroRegistration()
                                drawFrame(updateTex = false, forceBlurPass = true)
                                updateAnimationLoopState(forceReschedule = true)
                            }
                        }
                        PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                        Intent.ACTION_USER_PRESENT,
                        Intent.ACTION_SCREEN_OFF,
                        Intent.ACTION_SCREEN_ON -> {
                            syncLockAndHomeState()
                            updateAnimationLoopState()
                            updateGyroRegistration()
                        }
                    }
                }
            }
        }

        internal fun onSystemConfigurationChanged() {
            mainHandler.post {
                if (isEngineVisible && nightDimmerMode == 1) {
                    drawFrame(updateTex = false)
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            activeEngines.add(this)
            AodStateBus.setWallpaperEngineActive(true)
            mainHandler.post {
                try {
                    keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                    gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
                    loadUserPreferences()
                    initOpenGL(holder.surface)
                    if (shouldPreinitializePlayer()) {
                        initPlayer()
                    }
                    registerUpdatesReceiver()
                    loadHomeWallpaperToOpenGL()
                    showDefaultWallpaper()
                    syncLockAndHomeState(immediate = true)
                    startListeningToMusic()
                } catch (e: Throwable) {
                    Log.e("BlurWallpaper", "Erro em onSurfaceCreated", e)
                }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            mainHandler.post {
                val prevW = surfaceWidth
                val prevH = surfaceHeight
                val wasLandscape = prevW > prevH
                surfaceWidth = width.coerceAtLeast(1)
                surfaceHeight = height.coerceAtLeast(1)
                val isLandscapeNow = surfaceWidth > surfaceHeight

                if (prevW != surfaceWidth || prevH != surfaceHeight) {
                    if (prevW != surfaceWidth) {
                        metadataTextureDirty = true
                        lyricsTextureDirty = true
                    }
                    trackFadeAnimator?.cancel()
                    trackTransitionAlpha = 1f
                    hasPrevFrameSnapshot = false
                    pendingVideoCrossfade = false
                    recreateWindowSurface(holder.surface)
                }

                ensureSnapshotFboSize()
                drawFrame(updateTex = false, forceBlurPass = true)

                if (wasLandscape != isLandscapeNow) {
                    mainHandler.postDelayed({
                        if (isEngineVisible) {
                            drawFrame(updateTex = false)
                        }
                    }, 120L)

                    if (displayMode == 2 &&
                        currentTrackKey.isNotEmpty() &&
                        !offlineOnlyMode &&
                        !shouldBlockAnimatedForNetwork() &&
                        !isAutoSlowOfflineActive()
                    ) {
                        val cachedVariants = artworkResolver.getCachedVariants(currentTrackKey)
                        val targetUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                        if (!targetUrl.isNullOrEmpty() && targetUrl != currentPlayingM3u8Url) {
                            val formatTag = if (targetUrl == cachedVariants?.squareUrl) "1:1" else "3:4"
                            saveAndBroadcastDebugMetadata(status = "🔄 Animated ($formatTag)")
                            startVideoPlayback(targetUrl, allowCrossfade = false)
                        }
                    }
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            isEngineVisible = visible
            mainHandler.post {
                mainHandler.removeCallbacks(activePollRunnable)
                if (visible) {
                    cancelPendingPreResolve()
                    loadUserPreferences()
                    checkForBackgroundUpdateIfNeeded()
                    drainPendingSurfaceFrameIfNeeded()
                    checkCurrentMusic()
                    resumeDeferredPlaybackIfNeeded()
                    syncLockAndHomeState()
                    updateGyroRegistration()
                    mainHandler.postDelayed(activePollRunnable, 1000L)
                    val needFarOnResume = (homeUseAlbumBlur && !hasReadyHomeBlur()) ||
                            (isAnyCoverFluidActiveNow(displayMode) && !hasValidFarBlurTexture) ||
                            (userBgToneBalance > 0.501f && (displayMode == 1 || displayMode == 2) && !hasValidFarBlurTexture)
                    if (userShowSyncedLyrics && currentLyricsLines.isNotEmpty() && !isMusicPlaybackPaused) {
                        lyricsTextureDirty = true
                        advanceLyricsStateAndSchedule(triggerDraw = false)
                    }
                    drawFrame(updateTex = false, forceBlurPass = !hasValidBlurTexture || needFarOnResume)
                    updateAnimationLoopState()
                } else {
                    cancelLyricsSchedulers()
                    stopAnimationLoop()
                    stopParallaxLoop()
                    unregisterGyro()
                    resetParallaxState()
                    cancelDelayedVerifications()
                    homeFadeAnimator?.cancel()
                    offsetSlideAnimator?.cancel()
                    trackFadeAnimator?.cancel()
                    trackTransitionAlpha = 1f
                    hasPrevFrameSnapshot = false
                    val lockedNow = keyguardManager?.isKeyguardLocked ?: false
                    if (lockedNow) {
                        wasUnlockedForOffset = false
                        activeUnlockedHomeBlend = 0f
                        activeTopOffset = userTopOffset
                        activeCoverExpansion = userCoverExpansion
                        activeEdgeSoftness = userLockEdgeSoftness
                        activeCoverFluidMix = getTargetCoverFluidMixFor(useHomeParamsNow = false, mode = displayMode)
                        if (abs(activeBlurScale - userBlurScale) > 0.0005f) {
                            activeBlurScale = userBlurScale
                            hasValidBlurTexture = false
                            hasValidFarBlurTexture = false
                        }
                        if (activeVideoRole == VIDEO_ROLE_HOME) {
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            homeTransitionAlpha = 0f
                            wasOnHomeScreen = false
                        } else if (shouldUseHomeStandbyWallpaper()) {
                            homeTransitionAlpha = 0f
                            wasOnHomeScreen = false
                        }
                    }
                    exoPlayer?.pause()
                }
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
            activeEngines.remove(this)
            if (activeEngines.isEmpty()) {
                AodStateBus.setWallpaperEngineActive(false)
            }
            isEngineVisible = false
            mainHandler.post {
                cancelLyricsSchedulers()
                stopAnimationLoop()
                stopParallaxLoop()
                unregisterGyro()
                resetParallaxState()
                clearPendingDeferredPlayback()
                homeFadeAnimator?.cancel()
                offsetSlideAnimator?.cancel()
                trackFadeAnimator?.cancel()
                cancelDelayedVerifications()
                pendingColorNotifyRunnable?.let { mainHandler.removeCallbacks(it) }
                mainHandler.removeCallbacks(activePollRunnable)
                mainHandler.removeCallbacks(noMusicDelayRunnable)
                mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
                isWaitingForPauseDelay = false
                isMusicPlaybackPaused = false
                unregisterUpdatesReceiver()
                stopListeningToMusic()
                releasePlayer()
                releaseOpenGL()
            }
        }

        override fun onComputeColors(): WallpaperColors? {
            if (!pixelDynamicColorsEnabled || !isGooglePixel7OrNewerDevice()) {
                return super.onComputeColors()
            }
            return latestCalculatedWallpaperColors ?: super.onComputeColors()
        }

        private fun shouldRunGyroParallax(): Boolean {
            if (!isEngineVisible || !userGyroParallaxEnabled || gyroSensor == null) return false
            if (isBatterySaverActive()) return false
            if (displayMode != 1 && displayMode != 2) return false
            val onStaticHomePhoto = homeTransitionAlpha >= 0.999f && !homeUseAlbumBlur
            return !onStaticHomePhoto
        }

        private fun updateGyroRegistration() {
            val shouldRun = shouldRunGyroParallax()
            if (shouldRun && !isGyroRegistered) {
                lastGyroTimestampNs = 0L
                try {
                    sensorManager?.registerListener(
                        gyroSensorListener,
                        gyroSensor,
                        SensorManager.SENSOR_DELAY_GAME
                    )
                    isGyroRegistered = true
                } catch (_: Throwable) {
                    isGyroRegistered = false
                }
            } else if (!shouldRun) {
                unregisterGyro()
                stopParallaxLoop()
                resetParallaxState()
            }
        }

        private fun unregisterGyro() {
            if (isGyroRegistered) {
                try {
                    sensorManager?.unregisterListener(gyroSensorListener)
                } catch (_: Throwable) {}
                isGyroRegistered = false
            }
            lastGyroTimestampNs = 0L
        }

        private fun ensureParallaxLoopRunning() {
            if (isParallaxLoopRunning || !shouldRunGyroParallax()) return
            isParallaxLoopRunning = true
            mainHandler.removeCallbacks(parallaxLoopRunnable)
            mainHandler.post(parallaxLoopRunnable)
        }

        private fun stopParallaxLoop() {
            isParallaxLoopRunning = false
            mainHandler.removeCallbacks(parallaxLoopRunnable)
        }

        private fun resetParallaxState() {
            parallaxTargetX = 0f
            parallaxTargetY = 0f
            parallaxCurrentX = 0f
            parallaxCurrentY = 0f
            lastGyroTimestampNs = 0L
            lastParallaxStepMs = 0L
        }

        private fun getParallaxDeadzoneRad(): Float = when (userGyroParallaxIntensity) {
            1 -> 0.032f
            2 -> 0.022f
            else -> 0.045f
        }

        private fun getParallaxGain(): Float = when (userGyroParallaxIntensity) {
            1 -> 1.35f
            2 -> 1.80f
            else -> 0.95f
        }

        private fun getParallaxSpringDecayRate(): Float = when (userGyroParallaxIntensity) {
            1 -> 0.75f
            2 -> 0.68f
            else -> 0.85f
        }

        private fun getParallaxLerpRate(): Float = when (userGyroParallaxIntensity) {
            1 -> 8.5f
            2 -> 11.0f
            else -> 6.5f
        }

        private fun getParallaxShaderStrength(): Float = when (userGyroParallaxIntensity) {
            1 -> 1.55f
            2 -> 2.20f
            else -> 1.00f
        }

        private fun stepParallaxForFrame() {
            if (!userGyroParallaxEnabled || !isEngineVisible) {
                parallaxCurrentX = 0f
                parallaxCurrentY = 0f
                lastParallaxStepMs = 0L
                return
            }
            val now = SystemClock.elapsedRealtime()
            val dtSec = if (lastParallaxStepMs == 0L) {
                0.016f
            } else {
                ((now - lastParallaxStepMs) / 1000f).coerceIn(0.001f, 0.08f)
            }
            lastParallaxStepMs = now

            // Retorno elástico suave ao centro + amortecimento calibrado por nível (sem tremor)
            val springDecay = exp((-getParallaxSpringDecayRate() * dtSec).toDouble()).toFloat()
            parallaxTargetX *= springDecay
            parallaxTargetY *= springDecay

            val smoothFactor = 1f - exp((-getParallaxLerpRate() * dtSec).toDouble()).toFloat()
            parallaxCurrentX += (parallaxTargetX - parallaxCurrentX) * smoothFactor
            parallaxCurrentY += (parallaxTargetY - parallaxCurrentY) * smoothFactor

            if (abs(parallaxTargetX) < 0.001f) parallaxTargetX = 0f
            if (abs(parallaxTargetY) < 0.001f) parallaxTargetY = 0f
            if (abs(parallaxCurrentX) < 0.001f) parallaxCurrentX = 0f
            if (abs(parallaxCurrentY) < 0.001f) parallaxCurrentY = 0f
        }

        private fun resolveActiveTrackKeyFromControllers(): String {
            return try {
                val componentName = ComponentName(this@BlurVideoWallpaperService, MusicNotificationListener::class.java)
                val controllers = mediaSessionManager?.getActiveSessions(componentName) ?: controllerCallbacks.keys.toList()
                val playingController = controllers.firstOrNull {
                    it.packageName !in excludedPackages && isActivePlaybackState(it.playbackState?.state)
                } ?: return ""
                val metadata = playingController.metadata ?: return ""
                val title = (
                        metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                            ?: ""
                        ).trim()
                var artist = (
                        metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_AUTHOR)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_WRITER)
                            ?: ""
                        ).trim()
                var album = (
                        metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
                            ?: ""
                        ).trim()
                if (album.isEmpty() && artist.contains(" - ")) {
                    val parts = artist.split(" - ", limit = 2)
                    artist = parts[0].trim()
                    album = parts[1].trim()
                } else if (album.isEmpty() && artist.contains(" • ")) {
                    val parts = artist.split(" • ", limit = 2)
                    artist = parts[0].trim()
                    album = parts[1].trim()
                }
                if (artist.isEmpty() && title.isEmpty()) "" else "$artist|$album|$title"
            } catch (_: Throwable) {
                ""
            }
        }

        private fun reloadCurrentTrackArtworkOnly() {
            val targetKey = currentTrackKey.ifEmpty { resolveActiveTrackKeyFromControllers() }
            val activeUrl = currentPlayingM3u8Url ?: pendingM3u8Url
            val cachedVariants = if (targetKey.isNotEmpty()) artworkResolver.getCachedVariants(targetKey) else null

            mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
            isMusicPlaybackPaused = false
            clearPendingDeferredPlayback()
            cancelDelayedVerifications()
            resetLyricsState(clearDebug = true)
            stopActiveVideoPlayback(clearHomeFrame = true)
            currentPlayingM3u8Url = null
            searchGeneration++
            isUsingOnlineCover = false
            isSearchInProgress = false
            hasUpdatedCoverForCurrentTrack = false
            hasAppliedOnlineCoverToGl = false
            artworkResolver.resetInFlightHdStatic()
            hasTransitionedForCurrentTrack = false
            lastAttemptedArtUriForTrack = ""
            slowNetworkCircuitUntilMs = 0L

            val isScreenInteractive = try {
                powerManager?.isInteractive != false
            } catch (_: Throwable) {
                true
            }

            if (targetKey.isNotEmpty()) {
                saveAndBroadcastDebugMetadata(status = "🔄 Reloading current track artwork...")
                clearSingleTrackArtworkCache(targetKey, cachedVariants, activeUrl) {
                    mainHandler.post {
                        currentTrackKey = ""
                        forceOnlineReloadWhileAppOpen = isScreenInteractive && !offlineOnlyMode
                        checkCurrentMusic()
                        forceOnlineReloadWhileAppOpen = false
                    }
                }
            } else {
                currentTrackKey = ""
                forceOnlineReloadWhileAppOpen = isScreenInteractive && !offlineOnlyMode
                checkCurrentMusic()
                forceOnlineReloadWhileAppOpen = false
            }
        }

        private fun recreatePlayerForUpdatedCacheLimit() {
            val prevRole = activeVideoRole
            val prevM3u8 = currentPlayingM3u8Url
            val prevHomeVideo = if (prevRole == VIDEO_ROLE_HOME) resolveActiveHomeVideo() else null
            val prevStandbyVideo = if (prevRole == VIDEO_ROLE_STANDBY) getValidStandbyVideo() else null

            stopActiveVideoPlayback(clearHomeFrame = true)
            exoPlayer?.release()
            exoPlayer = null

            thread {
                artworkResolver.trimDiskCachesForUpdatedLimit()
                releaseSharedVideoCache()
                // Inicializa o SimpleCache em background para aplicar eventual evicção LRU sem travar a UI
                getOrCreateVideoCache()
                mainHandler.post {
                    if (decoderSurface != null && eglDisplay != EGL14.EGL_NO_DISPLAY && shouldPreinitializePlayer()) {
                        initPlayer()
                    }
                    when (prevRole) {
                        VIDEO_ROLE_MUSIC -> {
                            val targetUrl = prevM3u8
                            if (!targetUrl.isNullOrEmpty() &&
                                !offlineOnlyMode &&
                                !shouldBlockAnimatedForNetwork() &&
                                !isAutoSlowOfflineActive()
                            ) {
                                currentPlayingM3u8Url = null
                                if (isEngineVisible) {
                                    startVideoPlayback(targetUrl, allowCrossfade = false)
                                } else {
                                    pendingM3u8Url = targetUrl
                                    pendingVideoAllowCrossfade = false
                                }
                            }
                        }
                        VIDEO_ROLE_HOME -> {
                            if (prevHomeVideo != null && isEngineVisible && !isBatterySaverActive() && shouldShowHomeStaticOverride()) {
                                startHomeVideoPlayback(prevHomeVideo, forceRestart = true)
                            }
                        }
                        VIDEO_ROLE_STANDBY -> {
                            if (prevStandbyVideo != null && currentTrackKey.isEmpty()) {
                                startStandbyVideoPlayback(prevStandbyVideo, forceRestart = true)
                            }
                        }
                    }
                    checkCurrentMusic()
                    syncLockAndHomeState(immediate = true)
                    updateGyroRegistration()
                    drawFrame(updateTex = false, forceBlurPass = true)
                    updateAnimationLoopState(forceReschedule = true)
                }
            }
        }

        private fun cancelPendingPreResolve() {
            pendingPreResolveRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingPreResolveRunnable = null
        }

        private fun logCanvasPerf(
            visible: Boolean,
            source: String,
            appleMs: Long,
            tokenMs: Long,
            searchMs: Long,
            canvazMs: Long,
            cacheHit: Boolean
        ) {
            ArtworkResolver.logCanvasPerf(visible, source, appleMs, tokenMs, searchMs, canvazMs, cacheHit)
        }

        private fun clearPendingDeferredPlayback() {
            cancelPendingPreResolve()
            pendingM3u8Url = null
            pendingVideoIsSpotifyCanvas = false
            pendingVideoFromSpotifyCache = false
            pendingOnlineFetchTrackKey = ""
            pendingOnlineFetchArtist = ""
            pendingOnlineFetchAlbum = ""
            pendingOnlineFetchTitle = ""
            pendingOnlineFetchArtUri = ""
            pendingLyricsTrackKey = ""
            pendingLyricsArtist = ""
            pendingLyricsAlbum = ""
            pendingLyricsTitle = ""
            pendingLyricsDurationMs = 0L
        }

        private fun isScreenInteractiveNow(): Boolean {
            return try {
                powerManager?.isInteractive != false
            } catch (_: Throwable) {
                true
            }
        }

        private fun broadcastCoverCacheUpdated() {
            try {
                sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEBUG_METADATA_UPDATED").apply {
                    setPackage(packageName)
                })
            } catch (_: Throwable) {}
        }

        private fun ensureHdStaticCoverCachedAsync(
            trackKey: String,
            artist: String,
            album: String,
            title: String,
            generation: Int,
            ampStaticHint: String = "",
            itunesHint: ItunesCandidate? = null
        ) {
            if (trackKey.isEmpty() || offlineOnlyMode) return
            if (!isEngineVisible && (!isScreenInteractiveNow() || isMusicPlaybackPaused)) return
            artworkResolver.ensureHdStaticCoverCachedAsync(
                trackKey = trackKey,
                artist = artist,
                album = album,
                title = title,
                ampStaticHint = ampStaticHint,
                itunesHint = itunesHint,
                networkPolicy = networkPolicy,
                isStillCurrent = { generation == searchGeneration && currentTrackKey == trackKey && !offlineOnlyMode },
                onSavedToDisk = { broadcastCoverCacheUpdated() },
                onBitmapReady = { bmp ->
                    if (isEngineVisible && displayMode != 2 && !hasAppliedOnlineCoverToGl) {
                        isUsingOnlineCover = true
                        hasUpdatedCoverForCurrentTrack = true
                        hasAppliedOnlineCoverToGl = true
                        updateCoverColorsForPixelLockscreen(bmp)
                        uploadStaticBitmapToOpenGL(bmp, isDefaultFullWallpaper = false)
                    }
                }
            )
        }

        private fun resumeDeferredPlaybackIfNeeded() {
            if (!isEngineVisible) return

            val onHomeStatic = shouldShowHomeStaticOverride()

            if (currentTrackKey.isEmpty()) {
                if (!onHomeStatic && pendingStandbyVideo && isStandbyVideoConfigured() && !isBatterySaverActive()) {
                    pendingStandbyVideo = false
                    showDefaultWallpaper(forceRestartStandbyVideo = true)
                }
                return
            }

            if (offlineOnlyMode) return

            if (userShowSyncedLyrics &&
                pendingLyricsTrackKey.isNotEmpty() &&
                pendingLyricsTrackKey == currentTrackKey &&
                !isDeviceOffline()
            ) {
                val ltk = pendingLyricsTrackKey
                val lar = pendingLyricsArtist
                val lal = pendingLyricsAlbum
                val lti = pendingLyricsTitle
                val ldur = pendingLyricsDurationMs
                pendingLyricsTrackKey = ""
                fetchLyricsForTrack(ltk, lar, lal, lti, ldur)
            }

            // Se estamos na Tela Inicial em "Apenas Tela de Bloqueio", mantém o stream .m3u8 adiado até voltar ao Bloqueio
            if (lockscreenOnlyMode && onHomeStatic) return

            val deferredUrl = pendingM3u8Url
            if (!deferredUrl.isNullOrEmpty()) {
                val deferredIsSpotify = pendingVideoIsSpotifyCanvas
                val deferredFromSpotifyCache = pendingVideoFromSpotifyCache
                if (!shouldBlockAnimatedForNetwork() && !isAutoSlowOfflineActive()) {
                    pendingM3u8Url = null
                    pendingVideoIsSpotifyCanvas = false
                    pendingVideoFromSpotifyCache = false
                    isUsingOnlineCover = true
                    if (artworkResolver.getCachedStaticCover(currentTrackKey) == null) {
                        val parts = currentTrackKey.split("|", limit = 3)
                        ensureHdStaticCoverCachedAsync(
                            trackKey = currentTrackKey,
                            artist = parts.getOrElse(0) { pendingMetaArtist },
                            album = parts.getOrElse(1) { pendingMetaAlbum },
                            title = parts.getOrElse(2) { pendingMetaTitle },
                            generation = searchGeneration
                        )
                    }
                    if (deferredIsSpotify) {
                        saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Resumed)")
                        startVideoPlayback(
                            deferredUrl,
                            allowCrossfade = pendingVideoAllowCrossfade,
                            isSpotifyCanvas = true,
                            fromSpotifyCache = deferredFromSpotifyCache
                        )
                    } else {
                        val cachedV = artworkResolver.getCachedVariants(currentTrackKey)
                        val aspectLabel = if (deferredUrl == cachedV?.squareUrl) "1:1" else "3:4"
                        saveAndBroadcastDebugMetadata(status = "⚡ Animated $aspectLabel .m3u8 (Resumed)")
                        startVideoPlayback(deferredUrl, allowCrossfade = pendingVideoAllowCrossfade, isSpotifyCanvas = false)
                    }
                    return
                } else {
                    pendingM3u8Url = null
                    pendingVideoIsSpotifyCanvas = false
                    pendingVideoFromSpotifyCache = false
                }
            }

            // Garante upgrade da capa estática HD no OpenGL (substituindo eventual miniatura da notificação)
            if (!hasAppliedOnlineCoverToGl && displayMode != 2 && !isSearchInProgress && pendingOnlineFetchTrackKey.isEmpty()) {
                val preResolvedStatic = artworkResolver.getCachedStaticCover(currentTrackKey)
                if (preResolvedStatic != null) {
                    isUsingOnlineCover = true
                    hasUpdatedCoverForCurrentTrack = true
                    hasAppliedOnlineCoverToGl = true
                    updateCoverColorsForPixelLockscreen(preResolvedStatic)
                    uploadStaticBitmapToOpenGL(preResolvedStatic, isDefaultFullWallpaper = false)
                    return
                } else if (isUsingOnlineCover) {
                    loadDiskStaticWhileHidden(currentTrackKey, searchGeneration)
                    return
                }
            }

            if (pendingOnlineFetchTrackKey.isNotEmpty() &&
                pendingOnlineFetchTrackKey == currentTrackKey &&
                !isUsingOnlineCover &&
                !isSearchInProgress
            ) {
                val tk = pendingOnlineFetchTrackKey
                val ar = pendingOnlineFetchArtist
                val al = pendingOnlineFetchAlbum
                val ti = pendingOnlineFetchTitle
                val au = pendingOnlineFetchArtUri
                clearPendingDeferredPlayback()
                fetchCoverForTrack(tk, ar, al, ti, au, searchGeneration, retryStage = 0)
                scheduleDelayedVerifications(tk, ar, al, ti, au, searchGeneration)
            }
        }

        private fun loadDiskStaticWhileHidden(trackKey: String, generation: Int) {
            artworkResolver.loadDiskStaticAsync(trackKey) { diskBmp ->
                if (generation != searchGeneration || currentTrackKey != trackKey) return@loadDiskStaticAsync
                if (!isEngineVisible || displayMode == 2 || hasAppliedOnlineCoverToGl) return@loadDiskStaticAsync
                isUsingOnlineCover = true
                hasUpdatedCoverForCurrentTrack = true
                hasAppliedOnlineCoverToGl = true
                updateCoverColorsForPixelLockscreen(diskBmp)
                uploadStaticBitmapToOpenGL(diskBmp, isDefaultFullWallpaper = false)
            }
        }

        private fun getEffectiveBlurScale(rawScale: Float): Float {
            val t = ((rawScale - 0.20f) / 0.80f).coerceIn(0f, 1f)
            return 0.10f + 0.90f * (t * t)
        }

        private fun needsSeparateHomeBlurFbo(): Boolean {
            return homeUseAlbumBlur && abs(userHomeBlurScale - userBlurScale) > 0.0001f
        }

        private fun hasReadyHomeBlur(): Boolean {
            if (!hasValidBlurTexture) return false
            if (needsSeparateHomeBlurFbo() && !hasValidHomeBlurTexture) return false
            if ((userHomeBlurStyle != 0 || userBgToneBalance > 0.501f) && !hasValidFarBlurTexture) return false
            return true
        }

        private fun isLandscapeOrientation(): Boolean = surfaceWidth > surfaceHeight

        private fun shouldPreferSquareArtwork(): Boolean = isLandscapeOrientation() || userForceSquareCover

        private fun resolvePreferredM3u8Url(variants: M3u8Variants): String? {
            return if (shouldPreferSquareArtwork()) {
                variants.squareUrl ?: variants.tallUrl
            } else {
                variants.tallUrl ?: variants.squareUrl
            }
        }

        private fun getAnimationFrameIntervalMs(): Long = when (animationFpsCap) {
            0 -> 50L
            2 -> 16L
            else -> 33L
        }

        private fun getTrackTransitionDurationMs(style: Int = activeTrackTransitionStyle): Long {
            return when (style) {
                3, 7 -> when (trackTransitionSpeed) {
                    0 -> 750L
                    2 -> 1850L
                    else -> 1250L
                }
                4, 5, 6 -> when (trackTransitionSpeed) {
                    0 -> 500L
                    2 -> 1300L
                    else -> 850L
                }
                else -> when (trackTransitionSpeed) {
                    0 -> 380L
                    2 -> 1000L
                    else -> 650L
                }
            }
        }

        private fun computeNightDimmerFraction(): Float {
            return when (nightDimmerMode) {
                1 -> {
                    val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                    if (isNight) nightDimmerExtra else 0f
                }
                2 -> {
                    val cal = Calendar.getInstance()
                    val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                    val startMin = nightDimmerStartMin.coerceIn(0, 1439)
                    val endMin = nightDimmerEndMin.coerceIn(0, 1439)
                    val inSchedule = when {
                        startMin == endMin -> true
                        startMin > endMin -> nowMin >= startMin || nowMin < endMin
                        else -> nowMin in startMin until endMin
                    }
                    if (inSchedule) nightDimmerExtra else 0f
                }
                else -> 0f
            }
        }

        private fun isLockFluidWantedForMode(mode: Int): Boolean {
            return userLockStaticFluidBg && (mode == 1 || (mode == 2 && userLockFluidOnAnimated))
        }

        private fun isHomeCoverFluidWantedForMode(mode: Int): Boolean {
            return userHomeCoverFluidBg && (mode == 1 || (mode == 2 && userHomeCoverFluidOnAnimated))
        }

        private fun getTargetCoverFluidMixFor(useHomeParamsNow: Boolean, mode: Int = displayMode): Float {
            if (mode != 1 && mode != 2) return 0f
            return if (useHomeParamsNow) {
                if (isHomeCoverFluidWantedForMode(mode)) 1f else 0f
            } else {
                if (isLockFluidWantedForMode(mode)) 1f else 0f
            }
        }

        private fun isAnyCoverFluidActiveNow(mode: Int = displayMode): Boolean {
            if (mode != 1 && mode != 2) return false
            return activeCoverFluidMix > 0.001f || getTargetCoverFluidMixFor(shouldUseHomeTopOffset(), mode) > 0.001f
        }

        private fun resolveActiveCoverFluidStyle(mode: Int = displayMode): Int {
            if (lockscreenOnlyMode || homeUseAlbumBlur || isPreview) return userLockStaticBgStyle
            val lockWants = isLockFluidWantedForMode(mode)
            val homeWants = isHomeCoverFluidWantedForMode(mode)
            return when {
                homeWants && !lockWants -> userHomeCoverBgStyle
                lockWants && !homeWants -> userLockStaticBgStyle
                activeUnlockedHomeBlend >= 0.5f -> userHomeCoverBgStyle
                else -> userLockStaticBgStyle
            }
        }

        private fun resolveActiveCoverFluidFrosted(mode: Int = displayMode): Boolean {
            if (lockscreenOnlyMode || homeUseAlbumBlur || isPreview) return userLockStaticFluidFrosted
            val lockWants = isLockFluidWantedForMode(mode)
            val homeWants = isHomeCoverFluidWantedForMode(mode)
            return when {
                homeWants && !lockWants -> userHomeCoverFluidFrosted
                lockWants && !homeWants -> userLockStaticFluidFrosted
                activeUnlockedHomeBlend >= 0.5f -> userHomeCoverFluidFrosted
                else -> userLockStaticFluidFrosted
            }
        }

        private fun resolveActiveCoverFluidSpeed(mode: Int = displayMode): Int {
            if (lockscreenOnlyMode || homeUseAlbumBlur || isPreview) return userLockStaticFluidSpeed
            val lockWants = isLockFluidWantedForMode(mode)
            val homeWants = isHomeCoverFluidWantedForMode(mode)
            return when {
                homeWants && !lockWants -> userHomeCoverFluidSpeed
                lockWants && !homeWants -> userLockStaticFluidSpeed
                activeUnlockedHomeBlend >= 0.5f -> userHomeCoverFluidSpeed
                else -> userLockStaticFluidSpeed
            }
        }

        private fun isCoverZoomEnabledForMode(mode: Int): Boolean {
            return staticCoverZoomEnabled && (mode == 1 || (mode == 2 && coverZoomOnAnimated))
        }

        private fun shouldRunStaticZoom(): Boolean {
            return staticCoverZoomEnabled &&
                    displayMode == 1 &&
                    hasStaticTexture &&
                    isEngineVisible &&
                    homeTransitionAlpha < 0.999f &&
                    !isBatterySaverActive()
        }

        private fun getFluidSpeedMultiplier(speedLevel: Int): Float = when (speedLevel) {
            0 -> 0.55f
            2 -> 1.75f
            else -> 1.0f
        }

        private fun shouldRunHomeFluid(): Boolean {
            return isEngineVisible &&
                    homeUseAlbumBlur &&
                    userHomeBlurStyle != 0 &&
                    (displayMode == 1 || displayMode == 2) &&
                    homeTransitionAlpha > 0.001f &&
                    !isBatterySaverActive() &&
                    hasReadyHomeBlur()
        }

        private fun shouldRunLockStaticFluid(): Boolean {
            if (!isEngineVisible || displayMode != 1 || !hasStaticTexture || homeTransitionAlpha >= 0.999f || isBatterySaverActive()) {
                return false
            }
            if (!isAnyCoverFluidActiveNow(1)) return false
            val style = resolveActiveCoverFluidStyle(1)
            return style == 3 || hasValidFarBlurTexture
        }

        private fun shouldRunAnyFluid(): Boolean {
            return shouldRunHomeFluid() || shouldRunLockStaticFluid()
        }

        private fun getTextColorSpeedMultiplier(speedLevel: Int): Float = when (speedLevel) {
            TEXT_COLOR_SPEED_STATIC -> 0f
            0 -> 0.55f
            2 -> 1.85f
            else -> 1.0f
        }

        private fun isMetadataTextColorAnimActiveNow(effectiveHomeAlpha: Float = computeEffectiveHomeAlpha()): Boolean {
            if (!isEngineVisible || isBatterySaverActive()) return false
            if (displayMode != 1 && displayMode != 2) return false
            if (!userShowTrackMetadata || userMetadataTextColorMode == 0 || userMetadataTextColorSpeed == TEXT_COLOR_SPEED_STATIC) return false
            val homeBlend = getHomeLyricsBlend(effectiveHomeAlpha)
            val lyrAlpha = computeLyricsScreenAlpha(homeBlend)
            val hideMetaFactor = if (userLyricsHideMetadata) (1f - lyrAlpha).coerceIn(0f, 1f) else 1f
            return computeMetadataScreenAlpha(homeBlend) * hideMetaFactor > 0.01f
        }

        private fun isLyricsTextColorAnimActiveNow(effectiveHomeAlpha: Float = computeEffectiveHomeAlpha()): Boolean {
            if (!isEngineVisible || isBatterySaverActive()) return false
            if (displayMode != 1 && displayMode != 2) return false
            if (!userShowSyncedLyrics || userLyricsTextColorMode == 0 || userLyricsTextColorSpeed == TEXT_COLOR_SPEED_STATIC || currentLyricsLines.isEmpty()) return false
            val homeBlend = getHomeLyricsBlend(effectiveHomeAlpha)
            return computeLyricsScreenAlpha(homeBlend) > 0.01f
        }

        private fun shouldRunTextColorAnimLoop(): Boolean {
            val effHome = computeEffectiveHomeAlpha()
            val wantMeta = isMetadataTextColorAnimActiveNow(effHome)
            val wantLyr = isLyricsTextColorAnimActiveNow(effHome)
            if (!wantMeta && !wantLyr) return false
            // Se um vídeo .m3u8 está tocando ativamente na tela visível, os frames do vídeo já conduzem a animação na GPU
            val videoDrivingFrames = displayMode == 2 &&
                    activeVideoRole == VIDEO_ROLE_MUSIC &&
                    hasVideoFrame &&
                    effHome < 0.999f &&
                    !shouldFreezeMusicVideoForPause() &&
                    exoPlayer?.isPlaying == true
            return !videoDrivingFrames
        }

        private fun advanceTextColorPhasesIfNeeded(now: Long, effectiveHomeAlpha: Float) {
            val wantMeta = isMetadataTextColorAnimActiveNow(effectiveHomeAlpha)
            val wantLyr = isLyricsTextColorAnimActiveNow(effectiveHomeAlpha)
            if (!wantMeta && !wantLyr) {
                lastTextColorTickMs = 0L
                return
            }
            if (lastTextColorTickMs == 0L) {
                lastTextColorTickMs = now
                return
            }
            val dtSec = ((now - lastTextColorTickMs) / 1000f).coerceIn(0f, 0.1f)
            lastTextColorTickMs = now
            if (wantMeta) {
                metaColorPhaseSec = (metaColorPhaseSec + dtSec * getTextColorSpeedMultiplier(userMetadataTextColorSpeed)) % textColorPhaseWrapSec
            }
            if (wantLyr) {
                lyricsColorPhaseSec = (lyricsColorPhaseSec + dtSec * getTextColorSpeedMultiplier(userLyricsTextColorSpeed)) % textColorPhaseWrapSec
            }
        }

        private fun advanceVideoSyncedEffectsIfNeeded(effectiveHomeAlpha: Float) {
            val now = SystemClock.elapsedRealtime()
            advanceTextColorPhasesIfNeeded(now, effectiveHomeAlpha)
            if (displayMode != 2 || activeVideoRole != VIDEO_ROLE_MUSIC) {
                lastVideoEffectTickMs = 0L
                return
            }
            if (!isEngineVisible ||
                effectiveHomeAlpha >= 0.999f ||
                isBatterySaverActive() ||
                shouldFreezeMusicVideoForPause()
            ) {
                // Congela fase do fluido e do zoom sincronizado com a pausa do vídeo
                lastVideoEffectTickMs = 0L
                return
            }
            val wantFluid = isAnyCoverFluidActiveNow(2)
            val wantZoom = isCoverZoomEnabledForMode(2)
            if (!wantFluid && !wantZoom) {
                lastVideoEffectTickMs = 0L
                if (!isCoverZoomEnabledForMode(displayMode)) {
                    currentStaticZoom = 1.0f
                }
                return
            }
            if (lastVideoEffectTickMs == 0L) {
                lastVideoEffectTickMs = now
                return
            }
            val dtMs = (now - lastVideoEffectTickMs).coerceIn(0L, 100L)
            lastVideoEffectTickMs = now
            if (wantFluid) {
                val dtSec = dtMs / 1000f
                val speed = resolveActiveCoverFluidSpeed(2)
                lockFluidPhaseSec = (lockFluidPhaseSec + dtSec * getFluidSpeedMultiplier(speed)) % fluidPhaseWrapRad
            }
            if (wantZoom) {
                val cycle = staticCoverZoomCycleMs.coerceAtLeast(4000L)
                staticZoomPhaseMs = (staticZoomPhaseMs + dtMs) % cycle
                val phase = staticZoomPhaseMs.toDouble() / cycle.toDouble()
                val wave = (1.0 - cos(phase * 2.0 * PI)) * 0.5
                currentStaticZoom = 1.0f + (staticZoomMaxDelta * wave.toFloat())
            }
        }

        private fun updateAnimationLoopState(
            resetZoomPhase: Boolean = false,
            forceReschedule: Boolean = false
        ) {
            if (resetZoomPhase) {
                staticZoomPhaseMs = 0L
                lastZoomTickMs = 0L
                lastVideoEffectTickMs = 0L
                currentStaticZoom = 1.0f
            }
            val runZoom = shouldRunStaticZoom()
            val runFluid = shouldRunAnyFluid()
            val runWordLyrics = shouldRunWordSyncedLyricsLoop()
            val runTextColor = shouldRunTextColorAnimLoop()
            if (!runZoom && !isCoverZoomEnabledForMode(displayMode)) {
                currentStaticZoom = 1.0f
                staticZoomPhaseMs = 0L
                lastZoomTickMs = 0L
            }
            if (!runFluid) {
                lastFluidTickMs = 0L
            }
            if (!runTextColor && !isMetadataTextColorAnimActiveNow() && !isLyricsTextColorAnimActiveNow()) {
                lastTextColorTickMs = 0L
            }
            if (runZoom || runFluid || runWordLyrics || runTextColor) {
                val now = SystemClock.elapsedRealtime()
                if (runZoom && lastZoomTickMs == 0L) {
                    lastZoomTickMs = now
                }
                if (runFluid && lastFluidTickMs == 0L) {
                    lastFluidTickMs = now
                }
                if (runTextColor && lastTextColorTickMs == 0L) {
                    lastTextColorTickMs = now
                }
                if (!isAnimationLoopRunning || forceReschedule) {
                    isAnimationLoopRunning = true
                    mainHandler.removeCallbacks(animationLoopRunnable)
                    mainHandler.postDelayed(animationLoopRunnable, getAnimationFrameIntervalMs())
                }
            } else {
                stopAnimationLoop()
            }
        }

        private fun stopAnimationLoop() {
            isAnimationLoopRunning = false
            lastFluidTickMs = 0L
            lastZoomTickMs = 0L
            lastTextColorTickMs = 0L
            mainHandler.removeCallbacks(animationLoopRunnable)
        }

        private fun isBatterySaverActive(): Boolean {
            if (!pauseOnBatterySaver) return false
            return try {
                powerManager?.isPowerSaveMode == true
            } catch (_: Throwable) {
                false
            }
        }

        private fun isOnWifiNetwork(): Boolean {
            return try {
                val cm = connectivityManager ?: (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                val network = cm?.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } catch (_: Throwable) {
                true
            }
        }

        private fun isDeviceOffline(): Boolean {
            return try {
                val cm = connectivityManager ?: (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                val network = cm?.activeNetwork ?: return true
                val caps = cm.getNetworkCapabilities(network) ?: return true
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } catch (_: Throwable) {
                false
            }
        }

        private fun isAutoSlowOfflineActive(): Boolean {
            if (searchMode != 1) return false
            if (isDeviceOffline()) return true
            return SystemClock.elapsedRealtime() < slowNetworkCircuitUntilMs
        }

        private fun tripSlowNetworkCircuit() {
            if (searchMode == 1) {
                slowNetworkCircuitUntilMs = SystemClock.elapsedRealtime() + slowNetworkCooldownMs
                Log.d("BlurWallpaper", "Modo Auto: Sem resposta dos servidores. Usando fallback local por 30s.")
            }
        }

        private fun getNetworkTimeoutMs(defaultMs: Int): Int {
            return if (searchMode == 1) defaultMs.coerceAtMost(5000) else defaultMs
        }

        private fun shouldBlockAnimatedForNetwork(): Boolean {
            return animatedCoversMode == 2 || (animatedCoversMode == 1 && !isOnWifiNetwork())
        }

        private fun shouldPreinitializePlayer(): Boolean {
            return animatedCoversMode != 2 ||
                    isStandbyVideoConfigured() ||
                    getValidHomeLockscreenVideo() != null ||
                    getValidHomeBlurVideo() != null
        }

        private fun ensurePlayerInitialized() {
            if (exoPlayer == null && decoderSurface != null) {
                initPlayer()
            }
        }

        private fun isGooglePixel7OrNewerDevice(): Boolean {
            val isGoogle = Build.BRAND.equals("google", ignoreCase = true) ||
                    Build.MANUFACTURER.equals("google", ignoreCase = true)
            if (!isGoogle) return false
            val model = Build.MODEL?.lowercase() ?: ""
            if (!model.contains("pixel")) return false
            val numMatch = Regex("""pixel\s*(\d+)""").find(model)?.groupValues?.get(1)?.toIntOrNull()
            if (numMatch != null) return numMatch >= 7
            return model.contains("fold") || model.contains("tablet")
        }

        private fun updateCoverColorsForPixelLockscreen(sourceBitmap: Bitmap?) {
            if (!pixelDynamicColorsEnabled || !isGooglePixel7OrNewerDevice() || sourceBitmap == null || sourceBitmap.isRecycled) return
            thread {
                try {
                    val tiny = Bitmap.createScaledBitmap(sourceBitmap, 64, 64, true)
                    val computed = WallpaperColors.fromBitmap(tiny)
                    latestCalculatedWallpaperColors = computed
                    mainHandler.post {
                        requestPixelLockscreenColorNotify()
                    }
                } catch (_: Throwable) {}
            }
        }

        private fun requestPixelLockscreenColorNotify() {
            if (!pixelDynamicColorsEnabled || !isGooglePixel7OrNewerDevice()) return
            val isLocked = keyguardManager?.isKeyguardLocked ?: false
            if (!isLocked) return

            val now = SystemClock.elapsedRealtime()
            val elapsed = now - lastColorNotifyRealtimeMs

            if (lastColorNotifyRealtimeMs == 0L || elapsed >= colorCooldownMs) {
                lastColorNotifyRealtimeMs = now
                pendingColorNotifyRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingColorNotifyRunnable = null
                try {
                    notifyColorsChanged()
                    Log.d("BlurWallpaper", "Pixel 7+ Material You: Cores da capa aplicadas na Tela de Bloqueio.")
                } catch (_: Throwable) {}
            } else if (pendingColorNotifyRunnable == null) {
                val remaining = (colorCooldownMs - elapsed).coerceAtLeast(1000L)
                val runnable = Runnable {
                    pendingColorNotifyRunnable = null
                    if (pixelDynamicColorsEnabled && (keyguardManager?.isKeyguardLocked == true)) {
                        lastColorNotifyRealtimeMs = SystemClock.elapsedRealtime()
                        try {
                            notifyColorsChanged()
                            Log.d("BlurWallpaper", "Pixel 7+ Material You (Cooldown 60s concluído): Cores aplicadas.")
                        } catch (_: Throwable) {}
                    }
                }
                pendingColorNotifyRunnable = runnable
                mainHandler.postDelayed(runnable, remaining)
            }
        }

        private fun resetVideoStallWatchdog() {
            exoBufferingSinceMs = 0L
            lastVideoStallRecoveryMs = 0L
            consecutiveStallRecoveries = 0
            lastVideoHealthySinceMs = 0L
        }

        private fun drainPendingSurfaceFrameIfNeeded() {
            if (!hasPendingSurfaceFrame) return
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            try {
                if (EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                    videoSurfaceTexture?.updateTexImage()
                    videoSurfaceTexture?.getTransformMatrix(stMatrix)
                    hasPendingSurfaceFrame = false
                }
            } catch (_: Throwable) {}
        }

        private fun checkAndRecoverVideoStallIfNeeded() {
            if (!isEngineVisible ||
                isBatterySaverActive() ||
                awaitingFirstVideoFrame ||
                homeFadeAnimator?.isRunning == true
            ) {
                return
            }
            val player = exoPlayer ?: return
            val effHome = computeEffectiveHomeAlpha()
            val shouldVideoBePlaying = when (activeVideoRole) {
                VIDEO_ROLE_HOME -> hasHomeVideoFrame && effHome >= 0.999f
                VIDEO_ROLE_STANDBY -> displayMode == 3 && hasVideoFrame && effHome < 0.001f
                VIDEO_ROLE_MUSIC -> displayMode == 2 && hasVideoFrame && effHome < 0.001f && !shouldFreezeMusicVideoForPause()
                else -> false
            }
            if (!shouldVideoBePlaying) {
                lastVideoHealthySinceMs = 0L
                return
            }

            val now = SystemClock.elapsedRealtime()
            val state = player.playbackState
            val frameAgeMs = if (lastVideoFrameDrawMs > 0L) now - lastVideoFrameDrawMs else 0L

            if (lastVideoFrameDrawMs > 0L && frameAgeMs < 2_500L && state == Player.STATE_READY) {
                if (lastVideoHealthySinceMs == 0L) {
                    lastVideoHealthySinceMs = now
                } else if ((now - lastVideoHealthySinceMs) >= 4_000L) {
                    consecutiveStallRecoveries = 0
                }
                return
            }

            lastVideoHealthySinceMs = 0L

            val isStalled = (state == Player.STATE_IDLE || state == Player.STATE_ENDED) ||
                    (state == Player.STATE_BUFFERING && exoBufferingSinceMs > 0L && (now - exoBufferingSinceMs) >= 3_500L) ||
                    (player.isPlaying && lastVideoFrameDrawMs > 0L && frameAgeMs >= 3_500L)

            if (!isStalled) return

            // Trava rigorosa de bateria: cooldown mínimo de 12s e no máximo 2 recuperações consecutivas
            if (consecutiveStallRecoveries >= 2) return
            if (lastVideoStallRecoveryMs > 0L && (now - lastVideoStallRecoveryMs) < 12_000L) return

            drainPendingSurfaceFrameIfNeeded()
            lastVideoStallRecoveryMs = now
            consecutiveStallRecoveries++
            exoBufferingSinceMs = 0L
            lastVideoFrameDrawMs = now

            try {
                if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                    player.seekTo(0L)
                    player.prepare()
                    player.play()
                } else {
                    player.seekTo(player.currentPosition.coerceAtLeast(0L))
                    player.play()
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro na recuperação leve de stall de vídeo", e)
            }
        }

        private fun stopActiveVideoPlayback(clearHomeFrame: Boolean = true) {
            resetVideoStallWatchdog()
            activeVideoRole = VIDEO_ROLE_NONE
            awaitingFirstVideoFrame = false
            hasVideoFrame = false
            if (clearHomeFrame) {
                hasHomeVideoFrame = false
            }
            pendingVideoCrossfade = false
            currentLocalVideoPath = ""
            currentLocalVideoModifiedMs = 0L
            try {
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
            } catch (_: Throwable) {}
            drainPendingSurfaceFrameIfNeeded()
        }

        private fun inspectLocalVideo(
            prefs: SharedPreferences,
            prefKey: String,
            fileName: String
        ): CachedLocalVideo? {
            if (!prefs.getBoolean(prefKey, false)) return null
            val f = File(filesDir, fileName)
            if (!f.exists() || f.length() <= 0L) return null
            val path = f.absolutePath
            val modMs = f.lastModified()
            return CachedLocalVideo(
                file = f,
                path = path,
                modifiedMs = modMs,
                signature = "$path|$modMs"
            )
        }

        private fun refreshLocalWallpaperCache(
            prefs: SharedPreferences = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
        ) {
            cachedStandbyVideo = inspectLocalVideo(prefs, KEY_DEFAULT_WALLPAPER_IS_VIDEO, DEFAULT_WALLPAPER_VIDEO_NAME)
            cachedHomeVideo = inspectLocalVideo(prefs, KEY_HOME_WALLPAPER_IS_VIDEO, HOME_WALLPAPER_VIDEO_NAME)
            cachedHomeBlurVideo = inspectLocalVideo(prefs, KEY_HOME_BLUR_WALLPAPER_IS_VIDEO, HOME_BLUR_WALLPAPER_VIDEO_NAME)
            hasCachedHomePhoto = File(filesDir, "home_wallpaper.png").exists()
            hasCachedHomeBlurPhoto = File(filesDir, "home_blur_wallpaper.png").exists()
        }

        private fun getValidStandbyVideo(): CachedLocalVideo? {
            val v = cachedStandbyVideo ?: return null
            return if (v.signature != failedLocalVideoSignature) v else null
        }

        private fun getValidHomeLockscreenVideo(): CachedLocalVideo? {
            val v = cachedHomeVideo ?: return null
            return if (v.signature != failedLocalVideoSignature) v else null
        }

        private fun getValidHomeBlurVideo(): CachedLocalVideo? {
            val v = cachedHomeBlurVideo ?: return null
            return if (v.signature != failedLocalVideoSignature) v else null
        }

        private fun hasCustomHomeCoverWallpaper(): Boolean {
            return hasCachedHomePhoto || getValidHomeLockscreenVideo() != null
        }

        private fun hasCustomHomeBlurWallpaper(): Boolean {
            return hasCachedHomeBlurPhoto || getValidHomeBlurVideo() != null
        }

        private fun shouldUseHomeStandbyWallpaper(): Boolean {
            if (isPreview || lockscreenOnlyMode || homeUseAlbumBlur) return false
            if (displayMode != 0 && displayMode != 3) return false
            return hasCustomHomeCoverWallpaper()
        }

        private fun computeEffectiveHomeAlpha(): Float {
            if (isPreview) return 0f
            return if (lockscreenOnlyMode || homeUseAlbumBlur || shouldUseHomeStandbyWallpaper()) {
                homeTransitionAlpha
            } else {
                0f
            }
        }

        private fun isStandbyVideoConfigured(): Boolean = getValidStandbyVideo() != null

        private fun resolveActiveHomeVideo(): CachedLocalVideo? {
            if (isPreview || isBatterySaverActive()) return null
            if (lockscreenOnlyMode) {
                return getValidHomeLockscreenVideo()
            }
            val musicActive = currentTrackKey.isNotEmpty() || displayMode == 1 || displayMode == 2
            if (musicActive) return null
            return if (homeUseAlbumBlur) {
                getValidHomeBlurVideo()
            } else {
                // Modo Com Capa: vídeo de espera próprio da Tela Inicial quando não há música tocando
                getValidHomeLockscreenVideo()
            }
        }

        private fun shouldShowHomeStaticOverride(): Boolean {
            if (isPreview) return false
            val locked = keyguardManager?.isKeyguardLocked ?: false
            if (locked) return false
            if (lockscreenOnlyMode) return true
            if (homeUseAlbumBlur) {
                // No modo Difusão da Tela Inicial, quando não há música tocando e não há foto/vídeo exclusivo da Home,
                // mantém o papel de parede principal de espera (inclusive vídeo) ativo também na Tela Inicial.
                if (currentTrackKey.isEmpty() && (displayMode == 0 || displayMode == 3) && !hasCustomHomeBlurWallpaper()) {
                    return false
                }
                return true
            }
            // Modo Com Capa: exibe papel de parede próprio da Tela Inicial apenas em espera (sem música)
            return shouldUseHomeStandbyWallpaper()
        }

        private fun startHomeVideoPlayback(video: CachedLocalVideo, forceRestart: Boolean = false) {
            if (!isEngineVisible || isBatterySaverActive()) return
            val path = video.path
            val modMs = video.modifiedMs
            if (!forceRestart &&
                activeVideoRole == VIDEO_ROLE_HOME &&
                currentLocalVideoPath == path &&
                currentLocalVideoModifiedMs == modMs
            ) {
                if (exoPlayer?.isPlaying == false) {
                    exoPlayer?.play()
                }
                return
            }

            // Preserva a URL .m3u8 ativa para retomar automaticamente ao voltar à Tela de Bloqueio
            if (activeVideoRole == VIDEO_ROLE_MUSIC && !currentPlayingM3u8Url.isNullOrEmpty() && currentTrackKey.isNotEmpty()) {
                pendingM3u8Url = currentPlayingM3u8Url
                pendingVideoAllowCrossfade = false
            }

            resetVideoStallWatchdog()
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            currentPlayingM3u8Url = null
            pendingStandbyVideo = false
            activeVideoRole = VIDEO_ROLE_HOME
            awaitingFirstVideoFrame = true
            hasVideoFrame = false
            hasHomeVideoFrame = false
            currentLocalVideoPath = path
            currentLocalVideoModifiedMs = modMs
            updateGyroRegistration()

            try {
                val localDataSourceFactory = DefaultDataSource.Factory(this@BlurVideoWallpaperService)
                val localMediaSource = ProgressiveMediaSource.Factory(localDataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(video.file)))

                ensurePlayerInitialized()
                exoPlayer?.apply {
                    stop()
                    setMediaSource(localMediaSource)
                    prepare()
                    playWhenReady = isEngineVisible && !isBatterySaverActive() && homeTransitionAlpha >= 0.999f
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao iniciar vídeo da Tela Inicial", e)
                stopActiveVideoPlayback(clearHomeFrame = true)
                drawFrame(updateTex = false)
            }
        }

        private fun resumeLockscreenContentAfterHomeVideo() {
            if (!isEngineVisible) return
            if (currentTrackKey.isEmpty()) {
                if (isStandbyVideoConfigured() && !isBatterySaverActive()) {
                    if (activeVideoRole == VIDEO_ROLE_STANDBY && displayMode == 3) {
                        if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                            exoPlayer?.play()
                        }
                    } else {
                        showDefaultWallpaper(forceRestartStandbyVideo = false)
                    }
                } else if (displayMode == 3) {
                    showDefaultStaticWallpaperOnly()
                }
            } else if (!offlineOnlyMode && !pendingM3u8Url.isNullOrEmpty()) {
                resumeDeferredPlaybackIfNeeded()
            } else if (displayMode == 2 && activeVideoRole != VIDEO_ROLE_MUSIC && !hasVideoFrame && !offlineOnlyMode) {
                val cachedVariants = artworkResolver.getCachedVariants(currentTrackKey)
                val preferredUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                if (!preferredUrl.isNullOrEmpty() && !shouldBlockAnimatedForNetwork() && !isAutoSlowOfflineActive()) {
                    startVideoPlayback(preferredUrl, allowCrossfade = false)
                }
            }
        }

        private fun shouldUseHomeTopOffset(): Boolean {
            if (lockscreenOnlyMode || homeUseAlbumBlur || isPreview) return false
            val locked = keyguardManager?.isKeyguardLocked ?: false
            return !locked
        }

        private fun syncVerticalOffsetState(immediate: Boolean) {
            val useHomeParamsNow = shouldUseHomeTopOffset()
            val targetOffset = if (useHomeParamsNow) userHomeTopOffset else userTopOffset
            val targetExpansion = if (useHomeParamsNow) userHomeCoverExpansion else userCoverExpansion
            val targetBlur = if (useHomeParamsNow) userHomeBlurScale else userBlurScale
            val targetEdgeSoftness = if (useHomeParamsNow) userHomeEdgeSoftness else userLockEdgeSoftness
            val targetFluidMix = getTargetCoverFluidMixFor(useHomeParamsNow, displayMode)

            if (immediate || !isEngineVisible || !useHomeParamsNow) {
                offsetSlideAnimator?.cancel()
                val blurChanged = abs(activeBlurScale - targetBlur) > 0.0005f
                val changed = abs(activeTopOffset - targetOffset) > 0.0005f ||
                        abs(activeCoverExpansion - targetExpansion) > 0.0005f ||
                        abs(activeEdgeSoftness - targetEdgeSoftness) > 0.0005f ||
                        abs(activeCoverFluidMix - targetFluidMix) > 0.0005f ||
                        blurChanged
                wasUnlockedForOffset = useHomeParamsNow
                activeUnlockedHomeBlend = if (useHomeParamsNow) 1f else 0f
                activeTopOffset = targetOffset
                activeCoverExpansion = targetExpansion
                activeBlurScale = targetBlur
                activeEdgeSoftness = targetEdgeSoftness
                activeCoverFluidMix = targetFluidMix
                if (blurChanged) {
                    hasValidBlurTexture = false
                    hasValidFarBlurTexture = false
                }
                if (!immediate && changed && isEngineVisible) {
                    drawFrame(updateTex = false, forceBlurPass = blurChanged)
                }
                return
            }

            if (useHomeParamsNow != wasUnlockedForOffset) {
                wasUnlockedForOffset = useHomeParamsNow
                offsetSlideAnimator?.cancel()
                val startOffset = activeTopOffset
                val startExpansion = activeCoverExpansion
                val startBlur = activeBlurScale
                val startEdgeSoftness = activeEdgeSoftness
                val startFluidMix = activeCoverFluidMix
                val blurWillAnimate = abs(startBlur - targetBlur) > 0.0005f
                if (abs(startOffset - targetOffset) > 0.0005f ||
                    abs(startExpansion - targetExpansion) > 0.0005f ||
                    abs(startEdgeSoftness - targetEdgeSoftness) > 0.0005f ||
                    abs(startFluidMix - targetFluidMix) > 0.0005f ||
                    blurWillAnimate
                ) {
                    var lastOffsetDrawMs = 0L
                    offsetSlideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 260L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            val t = anim.animatedValue as Float
                            val isBoundary = t >= 0.999f || t <= 0.001f
                            activeUnlockedHomeBlend = t
                            activeTopOffset = startOffset + (targetOffset - startOffset) * t
                            activeCoverExpansion = startExpansion + (targetExpansion - startExpansion) * t
                            activeBlurScale = startBlur + (targetBlur - startBlur) * t
                            activeEdgeSoftness = startEdgeSoftness + (targetEdgeSoftness - startEdgeSoftness) * t
                            activeCoverFluidMix = startFluidMix + (targetFluidMix - startFluidMix) * t
                            val now = SystemClock.elapsedRealtime()
                            if (isBoundary || (now - lastOffsetDrawMs) >= getAnimationFrameIntervalMs()) {
                                lastOffsetDrawMs = now
                                val allowBlurPass = blurWillAnimate && (displayMode != 1 || t >= 0.999f)
                                drawFrame(updateTex = false, forceBlurPass = allowBlurPass)
                            }
                            if (isBoundary) {
                                updateAnimationLoopState()
                            }
                        }
                        start()
                    }
                } else {
                    activeUnlockedHomeBlend = if (useHomeParamsNow) 1f else 0f
                    activeTopOffset = targetOffset
                    activeCoverExpansion = targetExpansion
                    activeBlurScale = targetBlur
                    activeEdgeSoftness = targetEdgeSoftness
                    activeCoverFluidMix = targetFluidMix
                }
            } else if (offsetSlideAnimator?.isRunning != true) {
                val blurChanged = abs(activeBlurScale - targetBlur) > 0.0005f
                val changed = abs(activeTopOffset - targetOffset) > 0.0005f ||
                        abs(activeCoverExpansion - targetExpansion) > 0.0005f ||
                        abs(activeEdgeSoftness - targetEdgeSoftness) > 0.0005f ||
                        abs(activeCoverFluidMix - targetFluidMix) > 0.0005f ||
                        blurChanged
                activeTopOffset = targetOffset
                activeCoverExpansion = targetExpansion
                activeBlurScale = targetBlur
                activeEdgeSoftness = targetEdgeSoftness
                activeCoverFluidMix = targetFluidMix
                if (blurChanged) {
                    hasValidBlurTexture = false
                    hasValidFarBlurTexture = false
                }
                if (changed) {
                    drawFrame(updateTex = false, forceBlurPass = blurChanged)
                }
            }
        }

        private fun syncLockAndHomeState(immediate: Boolean = false) {
            if (isSyncingLockAndHomeState) return
            isSyncingLockAndHomeState = true
            try {
                syncVerticalOffsetState(immediate)

                val onHomeNow = shouldShowHomeStaticOverride()
                val targetAlpha = if (onHomeNow) 1f else 0f
                val batterySaver = isBatterySaverActive()

                val homeVideoFile = if (onHomeNow) resolveActiveHomeVideo() else null

                if (immediate) {
                    homeFadeAnimator?.cancel()
                    wasOnHomeScreen = onHomeNow
                    homeTransitionAlpha = targetAlpha
                    if (!isEngineVisible || batterySaver) {
                        if (batterySaver && activeVideoRole == VIDEO_ROLE_HOME) {
                            stopActiveVideoPlayback(clearHomeFrame = true)
                        } else {
                            exoPlayer?.pause()
                        }
                    } else if (onHomeNow) {
                        if (homeVideoFile != null) {
                            startHomeVideoPlayback(homeVideoFile)
                        } else {
                            if (activeVideoRole == VIDEO_ROLE_HOME) {
                                stopActiveVideoPlayback(clearHomeFrame = true)
                            }
                            if (!homeUseAlbumBlur || hasReadyHomeBlur() || displayMode == 3) {
                                exoPlayer?.pause()
                            }
                        }
                    } else {
                        when (activeVideoRole) {
                            VIDEO_ROLE_HOME -> {
                                stopActiveVideoPlayback(clearHomeFrame = true)
                                resumeLockscreenContentAfterHomeVideo()
                            }
                            VIDEO_ROLE_STANDBY -> {
                                if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                    exoPlayer?.play()
                                }
                            }
                            VIDEO_ROLE_MUSIC -> {
                                if (shouldFreezeMusicVideoForPause()) {
                                    if (exoPlayer?.isPlaying == true) {
                                        exoPlayer?.pause()
                                    }
                                } else if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                    exoPlayer?.play()
                                }
                            }
                            else -> {
                                if (displayMode == 0 && currentTrackKey.isEmpty() && isStandbyVideoConfigured()) {
                                    showDefaultWallpaper(forceRestartStandbyVideo = false)
                                    return
                                } else {
                                    resumeLockscreenContentAfterHomeVideo()
                                }
                            }
                        }
                    }
                    updateGyroRegistration()
                    val needFar = (onHomeNow && homeUseAlbumBlur && !hasReadyHomeBlur()) ||
                            (!onHomeNow && isAnyCoverFluidActiveNow(displayMode) && !hasValidFarBlurTexture) ||
                            (userBgToneBalance > 0.501f && (displayMode == 1 || displayMode == 2) && !hasValidFarBlurTexture)
                    if (userShowSyncedLyrics && currentLyricsLines.isNotEmpty() && isEngineVisible && !isMusicPlaybackPaused) {
                        advanceLyricsStateAndSchedule(triggerDraw = false)
                    }
                    drawFrame(updateTex = false, forceBlurPass = needFar)
                    updateAnimationLoopState()
                    return
                }

                if (onHomeNow != wasOnHomeScreen) {
                    wasOnHomeScreen = onHomeNow
                    homeFadeAnimator?.cancel()

                    if (!onHomeNow) {
                        if (activeVideoRole == VIDEO_ROLE_HOME) {
                            stopActiveVideoPlayback(clearHomeFrame = true)
                        }
                        if (!batterySaver && isEngineVisible) {
                            when (activeVideoRole) {
                                VIDEO_ROLE_STANDBY -> {
                                    if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                        exoPlayer?.play()
                                    }
                                }
                                VIDEO_ROLE_MUSIC -> {
                                    if (shouldFreezeMusicVideoForPause()) {
                                        if (exoPlayer?.isPlaying == true) {
                                            exoPlayer?.pause()
                                        }
                                    } else if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                        exoPlayer?.play()
                                    }
                                }
                                else -> {
                                    resumeLockscreenContentAfterHomeVideo()
                                }
                            }
                        }
                    }

                    var lastHomeFadeDrawMs = 0L
                    homeFadeAnimator = ValueAnimator.ofFloat(homeTransitionAlpha, targetAlpha).apply {
                        duration = 260L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            homeTransitionAlpha = anim.animatedValue as Float
                            val isBoundary = homeTransitionAlpha >= 0.999f || homeTransitionAlpha <= 0.001f
                            if (homeTransitionAlpha >= 0.999f) {
                                homeTransitionAlpha = 1f
                                val resolvedHomeVid = resolveActiveHomeVideo()
                                if (resolvedHomeVid != null && isEngineVisible && !isBatterySaverActive()) {
                                    startHomeVideoPlayback(resolvedHomeVid)
                                } else if (exoPlayer?.isPlaying == true) {
                                    exoPlayer?.pause()
                                }
                                if (userShowSyncedLyrics && currentLyricsLines.isNotEmpty() && isEngineVisible && !isMusicPlaybackPaused) {
                                    advanceLyricsStateAndSchedule(triggerDraw = false)
                                }
                                updateAnimationLoopState()
                                updateGyroRegistration()
                            } else if (homeTransitionAlpha <= 0.001f) {
                                homeTransitionAlpha = 0f
                                if (userShowSyncedLyrics && currentLyricsLines.isNotEmpty() && isEngineVisible && !isMusicPlaybackPaused) {
                                    advanceLyricsStateAndSchedule(triggerDraw = false)
                                }
                                updateAnimationLoopState()
                                updateGyroRegistration()
                            }
                            val now = SystemClock.elapsedRealtime()
                            if (isBoundary || (now - lastHomeFadeDrawMs) >= getAnimationFrameIntervalMs()) {
                                lastHomeFadeDrawMs = now
                                drawFrame(updateTex = false)
                            }
                        }
                        start()
                    }
                } else if (homeFadeAnimator?.isRunning != true) {
                    homeTransitionAlpha = targetAlpha
                    if (!isEngineVisible || batterySaver) {
                        if (batterySaver && activeVideoRole == VIDEO_ROLE_HOME) {
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            drawFrame(updateTex = false)
                        } else if (exoPlayer?.isPlaying == true && (!isEngineVisible || !batterySaver || hasVideoFrame || hasHomeVideoFrame)) {
                            exoPlayer?.pause()
                        }
                    } else if (onHomeNow) {
                        if (homeVideoFile != null) {
                            startHomeVideoPlayback(homeVideoFile)
                        } else {
                            if (activeVideoRole == VIDEO_ROLE_HOME) {
                                stopActiveVideoPlayback(clearHomeFrame = true)
                                drawFrame(updateTex = false)
                            }
                            if ((!homeUseAlbumBlur || hasReadyHomeBlur() || displayMode == 3) && exoPlayer?.isPlaying == true) {
                                exoPlayer?.pause()
                            }
                        }
                    } else {
                        when (activeVideoRole) {
                            VIDEO_ROLE_HOME -> {
                                stopActiveVideoPlayback(clearHomeFrame = true)
                                resumeLockscreenContentAfterHomeVideo()
                            }
                            VIDEO_ROLE_STANDBY -> {
                                if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                    exoPlayer?.play()
                                }
                            }
                            VIDEO_ROLE_MUSIC -> {
                                if (shouldFreezeMusicVideoForPause()) {
                                    if (exoPlayer?.isPlaying == true) {
                                        exoPlayer?.pause()
                                    }
                                } else if (!awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                                    exoPlayer?.play()
                                }
                            }
                            else -> {
                                if (displayMode == 0 && currentTrackKey.isEmpty() && isStandbyVideoConfigured()) {
                                    showDefaultWallpaper(forceRestartStandbyVideo = false)
                                } else {
                                    resumeLockscreenContentAfterHomeVideo()
                                }
                            }
                        }
                    }
                    updateAnimationLoopState()
                    updateGyroRegistration()
                }
            } finally {
                isSyncingLockAndHomeState = false
            }
        }

        private fun loadUserPreferences() {
            val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
            val percent = prefs.getInt("top_offset_percent", 20).coerceIn(0, 60)
            userTopOffset = percent / 100f

            val homePercent = if (prefs.contains("home_top_offset_percent")) {
                prefs.getInt("home_top_offset_percent", percent).coerceIn(0, 60)
            } else {
                percent
            }
            userHomeTopOffset = homePercent / 100f

            val landscapePercent = prefs.getInt("landscape_horizontal_percent", 50).coerceIn(0, 100)
            userLandscapeHorizontal = landscapePercent / 100f

            val prevBlurScale = userBlurScale
            val prevHomeBlurScale = userHomeBlurScale
            val blurPercent = prefs.getInt("blur_strength_percent", 100).coerceIn(20, 100)
            userBlurScale = blurPercent / 100f

            val homeBlurPercent = if (prefs.contains("home_blur_strength_percent")) {
                prefs.getInt("home_blur_strength_percent", blurPercent).coerceIn(20, 100)
            } else {
                blurPercent
            }
            userHomeBlurScale = homeBlurPercent / 100f

            if (abs(prevBlurScale - userBlurScale) > 0.0001f) {
                hasValidBlurTexture = false
                hasValidFarBlurTexture = false
            }
            if (abs(prevHomeBlurScale - userHomeBlurScale) > 0.0001f) {
                hasValidHomeBlurTexture = false
                if (shouldUseHomeTopOffset()) {
                    hasValidBlurTexture = false
                    hasValidFarBlurTexture = false
                }
            }

            val lockEdgePct = prefs.getInt(KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35).coerceIn(0, 100)
            userLockEdgeSoftness = lockEdgePct / 100f
            val homeEdgePct = resolveHomeEdgeSoftnessPercent(prefs)
            userHomeEdgeSoftness = homeEdgePct / 100f

            userBgToneBalance = resolveBgToneBalance(prefs)

            userProgressiveFarBlur = prefs.getBoolean("progressive_far_blur_enabled", false)
            userForceSquareCover = prefs.getBoolean("force_square_cover", false)

            val expandPercent = prefs.getInt("cover_expansion_percent", 0).coerceIn(0, 100)
            userCoverExpansion = expandPercent / 100f

            val homeExpandPercent = if (prefs.contains("home_cover_expansion_percent")) {
                prefs.getInt("home_cover_expansion_percent", expandPercent).coerceIn(0, 100)
            } else {
                expandPercent
            }
            userHomeCoverExpansion = homeExpandPercent / 100f

            val dimPercent = prefs.getInt("cover_dim_percent", 0).coerceIn(0, 40)
            userCoverDim = dimPercent / 100f

            userClockGradient = prefs.getBoolean("clock_top_gradient", false)
            userBottomGradient = prefs.getBoolean("bottom_footer_gradient", false)
            userTintedGradients = prefs.getBoolean("tinted_edge_gradients", false)
            userFilmGrainEnabled = prefs.getBoolean(KEY_FILM_GRAIN_ENABLED, false)
            userGyroParallaxEnabled = prefs.getBoolean(KEY_GYRO_PARALLAX_ENABLED, false)
            userGyroParallaxIntensity = prefs.getInt(KEY_GYRO_PARALLAX_INTENSITY, 0).coerceIn(0, 2)
            if (!userGyroParallaxEnabled) {
                unregisterGyro()
                stopParallaxLoop()
                resetParallaxState()
            }

            staticCoverZoomEnabled = prefs.getBoolean("static_cover_zoom_enabled", false)
            coverZoomOnAnimated = prefs.getBoolean(KEY_COVER_ZOOM_ON_ANIMATED, false)
            val zoomCycleSec = prefs.getInt("static_cover_zoom_cycle_sec", 12).coerceIn(6, 30)
            staticCoverZoomCycleMs = zoomCycleSec * 1000L

            val zoomIntensityPct = prefs.getInt("static_cover_zoom_intensity_percent", 6).let {
                if (it in listOf(6, 8, 10)) it else 6
            }
            staticZoomMaxDelta = zoomIntensityPct / 100f

            val homeBrightPercent = prefs.getInt("home_blur_brightness_percent", 82).coerceIn(40, 100)
            userHomeBlurBrightness = homeBrightPercent / 100f

            userHomeBlurStyle = if (prefs.contains(KEY_HOME_BLUR_STYLE)) {
                prefs.getInt(KEY_HOME_BLUR_STYLE, 0).coerceIn(0, 4)
            } else {
                if (prefs.getBoolean(KEY_HOME_BLUR_FLUID_ENABLED, false)) 1 else 0
            }
            userHomeBlurFluidEnabled = (userHomeBlurStyle != 0)
            userHomeBlurFluidSpeed = prefs.getInt(KEY_HOME_BLUR_FLUID_SPEED, 1).coerceIn(0, 2)
            userHomeBlurFluidFrosted = prefs.getBoolean(KEY_HOME_BLUR_FLUID_FROSTED, false)
            userLockStaticFluidBg = prefs.getBoolean(KEY_LOCK_STATIC_FLUID_BG, false)
            userLockStaticBgStyle = prefs.getInt(KEY_LOCK_STATIC_BG_STYLE, 0).coerceIn(0, 3)
            userLockStaticFluidSpeed = prefs.getInt(KEY_LOCK_STATIC_FLUID_SPEED, 1).coerceIn(0, 2)
            userLockStaticFluidFrosted = prefs.getBoolean(KEY_LOCK_STATIC_FLUID_FROSTED, false)
            userLockFluidOnAnimated = prefs.getBoolean(KEY_LOCK_FLUID_ON_ANIMATED, false)
            userHomeCoverFluidBg = resolveHomeCoverFluidBg(prefs)
            userHomeCoverBgStyle = resolveHomeCoverBgStyle(prefs)
            userHomeCoverFluidSpeed = resolveHomeCoverFluidSpeed(prefs)
            userHomeCoverFluidFrosted = resolveHomeCoverFluidFrosted(prefs)
            userHomeCoverFluidOnAnimated = prefs.getBoolean(KEY_HOME_COVER_FLUID_ON_ANIMATED, false)
            trackTransitionStyle = prefs.getInt(KEY_TRACK_TRANSITION_STYLE, 0).coerceIn(0, 7)
            userTrackTransitionRandom = prefs.getBoolean(KEY_TRACK_TRANSITION_RANDOM, false)
            if (!userTrackTransitionRandom) {
                activeTrackTransitionStyle = trackTransitionStyle
            }
            trackTransitionSpeed = prefs.getInt(KEY_TRACK_TRANSITION_SPEED, 1).coerceIn(0, 2)
            nightDimmerMode = prefs.getInt(KEY_NIGHT_DIMMER_MODE, 0).coerceIn(0, 2)
            nightDimmerExtra = prefs.getInt(KEY_NIGHT_DIMMER_EXTRA, 20).coerceIn(10, 45) / 100f
            nightDimmerStartMin = prefs.getInt(KEY_NIGHT_DIMMER_START_MIN, 1320).coerceIn(0, 1439)
            nightDimmerEndMin = prefs.getInt(KEY_NIGHT_DIMMER_END_MIN, 360).coerceIn(0, 1439)
            animationFpsCap = prefs.getInt(KEY_ANIMATION_FPS_CAP, 1).coerceIn(0, 2)
            val prevShowMetadata = userShowTrackMetadata
            val prevMetadataScreenTarget = userMetadataScreenTarget
            val prevMetadataLockVertical = userMetadataLockVerticalPercent
            val prevMetadataHomeVertical = userMetadataHomeVerticalPercent
            val prevMetadataAlignment = userMetadataAlignment
            val prevMetadataTextSize = userMetadataTextSizePercent
            val prevMetadataWidth = userMetadataWidthPercent
            val prevMetadataFontStyle = userMetadataFontStyle
            migrateGlowScaleIfNeeded(prefs)
            val prevMetadataColorMode = userMetadataColorMode
            val prevMetadataCustomColor = userMetadataCustomColor
            val prevMetadataTextColorMode = userMetadataTextColorMode
            val prevMetadataGlowMode = userMetadataGlowMode
            userShowTrackMetadata = prefs.getBoolean(KEY_SHOW_TRACK_METADATA, false)
            userMetadataScreenTarget = prefs.getInt(KEY_METADATA_SCREEN_TARGET, 0).coerceIn(0, 2)
            val legacyMetaVertical = prefs.getInt(KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100)
            userMetadataVerticalPercent = legacyMetaVertical
            userMetadataLockVerticalPercent = if (prefs.contains(KEY_METADATA_LOCK_VERTICAL_PERCENT)) {
                prefs.getInt(KEY_METADATA_LOCK_VERTICAL_PERCENT, legacyMetaVertical).coerceIn(0, 100)
            } else {
                legacyMetaVertical
            }
            userMetadataHomeVerticalPercent = prefs.getInt(KEY_METADATA_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100)
            userMetadataAlignment = prefs.getInt(KEY_METADATA_ALIGNMENT, 1).coerceIn(0, 2)
            userMetadataTextSizePercent = normalizeTextSizePercent(prefs.getInt(KEY_METADATA_TEXT_SIZE, 100))
            userMetadataWidthPercent = prefs.getInt(KEY_METADATA_WIDTH_PERCENT, 100).coerceIn(40, 100)
            userMetadataFontStyle = prefs.getInt(KEY_METADATA_FONT_STYLE, 0).coerceIn(0, 6)
            userMetadataAnimation = prefs.getInt(KEY_METADATA_ANIMATION, 0).coerceIn(0, 2)
            userMetadataColorMode = prefs.getInt(KEY_METADATA_COLOR_MODE, 0).coerceIn(0, 2)
            userMetadataCustomColor = prefs.getInt(KEY_METADATA_CUSTOM_COLOR, Color.WHITE)
            userMetadataTextColorMode = prefs.getInt(KEY_METADATA_TEXT_COLOR_MODE, 0).coerceIn(0, 3)
            userMetadataTextColorSpeed = prefs.getInt(KEY_METADATA_TEXT_COLOR_SPEED, 1).coerceIn(0, 3)
            userMetadataCustomColor1 = prefs.getInt(KEY_METADATA_CUSTOM_COLOR_1, DEFAULT_CUSTOM_TEXT_COLOR_1) or (0xFF shl 24)
            userMetadataCustomColor2 = prefs.getInt(KEY_METADATA_CUSTOM_COLOR_2, DEFAULT_CUSTOM_TEXT_COLOR_2) or (0xFF shl 24)
            userMetadataCustomColor3 = prefs.getInt(KEY_METADATA_CUSTOM_COLOR_3, DEFAULT_CUSTOM_TEXT_COLOR_3) or (0xFF shl 24)
            userMetadataGlowMode = resolveMetadataGlowMode(prefs)
            if (prevMetadataLockVertical != userMetadataLockVerticalPercent ||
                prevMetadataHomeVertical != userMetadataHomeVerticalPercent ||
                prevMetadataScreenTarget != userMetadataScreenTarget
            ) {
                hasSampledBgLumaForCurrentTrack = false
            }
            if (prevShowMetadata != userShowTrackMetadata ||
                prevMetadataAlignment != userMetadataAlignment ||
                prevMetadataTextSize != userMetadataTextSizePercent ||
                prevMetadataWidth != userMetadataWidthPercent ||
                prevMetadataFontStyle != userMetadataFontStyle ||
                prevMetadataColorMode != userMetadataColorMode ||
                prevMetadataCustomColor != userMetadataCustomColor ||
                prevMetadataTextColorMode != userMetadataTextColorMode ||
                prevMetadataGlowMode != userMetadataGlowMode
            ) {
                metadataTextureDirty = true
            }
            val prevLyricsLines = userLyricsLayoutLines
            val prevLyricsSync = userLyricsSyncMode
            val prevLyricsSyllableAnim = userLyricsSyllableAnim
            val prevLyricsOffset = userLyricsOffsetMs
            val prevLyricsShow = userShowSyncedLyrics
            val prevLyricsRomanizePref = userLyricsRomanize
            val prevLyricsAlignment = userLyricsAlignment
            val prevLyricsTextSize = userLyricsTextSizePercent
            val prevLyricsWidth = userLyricsWidthPercent
            val prevLyricsFontStyle = userLyricsFontStyle
            val prevLyricsColorMode = userLyricsColorMode
            val prevLyricsCustomColor = userLyricsCustomColor
            val prevLyricsTextColorMode = userLyricsTextColorMode
            val prevLyricsGlowMode = userLyricsGlowMode
            userShowSyncedLyrics = prefs.getBoolean(KEY_SHOW_SYNCED_LYRICS, false)
            userLyricsScreenTarget = prefs.getInt(KEY_LYRICS_SCREEN_TARGET, 0).coerceIn(0, 2)
            userLyricsLayoutLines = prefs.getInt(KEY_LYRICS_LAYOUT_LINES, 2).let { if (it in 1..3) it else 2 }
            userLyricsSyncMode = prefs.getInt(KEY_LYRICS_SYNC_MODE, 0).coerceIn(0, 1)
            userLyricsSyllableAnim = prefs.getInt(KEY_LYRICS_SYLLABLE_ANIM, 0).coerceIn(0, 1)
            userLyricsOffsetMs = prefs.getInt(KEY_LYRICS_OFFSET_MS, 0).coerceIn(-1500, 1500)
            val prevLyricsLockV = userLyricsLockVerticalPercent
            val prevLyricsHomeV = userLyricsHomeVerticalPercent
            userLyricsLockVerticalPercent = prefs.getInt(KEY_LYRICS_LOCK_VERTICAL_PERCENT, 76).coerceIn(0, 100)
            userLyricsHomeVerticalPercent = prefs.getInt(KEY_LYRICS_HOME_VERTICAL_PERCENT, 22).coerceIn(0, 100)
            if (prevLyricsLockV != userLyricsLockVerticalPercent || prevLyricsHomeV != userLyricsHomeVerticalPercent) {
                hasSampledBgLumaForCurrentTrack = false
            }
            userLyricsHideMetadata = prefs.getBoolean(KEY_LYRICS_HIDE_METADATA, true)
            userLyricsRomanize = prefs.getBoolean(KEY_LYRICS_ROMANIZE, false)
            userLyricsAlignment = prefs.getInt(KEY_LYRICS_ALIGNMENT, 1).coerceIn(0, 2)
            userLyricsTextSizePercent = normalizeTextSizePercent(prefs.getInt(KEY_LYRICS_TEXT_SIZE, 100))
            userLyricsWidthPercent = prefs.getInt(KEY_LYRICS_WIDTH_PERCENT, 100).coerceIn(40, 100)
            userLyricsFontStyle = prefs.getInt(KEY_LYRICS_FONT_STYLE, 0).coerceIn(0, 6)
            userLyricsColorMode = prefs.getInt(KEY_LYRICS_COLOR_MODE, 0).coerceIn(0, 2)
            userLyricsCustomColor = prefs.getInt(KEY_LYRICS_CUSTOM_COLOR, Color.WHITE) or (0xFF shl 24)
            userLyricsTextColorMode = prefs.getInt(KEY_LYRICS_TEXT_COLOR_MODE, 0).coerceIn(0, 3)
            userLyricsTextColorSpeed = prefs.getInt(KEY_LYRICS_TEXT_COLOR_SPEED, 1).coerceIn(0, 3)
            userLyricsCustomColor1 = prefs.getInt(KEY_LYRICS_CUSTOM_COLOR_1, DEFAULT_CUSTOM_TEXT_COLOR_1) or (0xFF shl 24)
            userLyricsCustomColor2 = prefs.getInt(KEY_LYRICS_CUSTOM_COLOR_2, DEFAULT_CUSTOM_TEXT_COLOR_2) or (0xFF shl 24)
            userLyricsCustomColor3 = prefs.getInt(KEY_LYRICS_CUSTOM_COLOR_3, DEFAULT_CUSTOM_TEXT_COLOR_3) or (0xFF shl 24)
            userLyricsGlowMode = resolveLyricsGlowMode(prefs)
            if (prevLyricsShow != userShowSyncedLyrics ||
                prevLyricsLines != userLyricsLayoutLines ||
                prevLyricsSync != userLyricsSyncMode ||
                prevLyricsSyllableAnim != userLyricsSyllableAnim ||
                prevLyricsOffset != userLyricsOffsetMs ||
                prevLyricsAlignment != userLyricsAlignment ||
                prevLyricsTextSize != userLyricsTextSizePercent ||
                prevLyricsWidth != userLyricsWidthPercent ||
                prevLyricsFontStyle != userLyricsFontStyle ||
                prevLyricsColorMode != userLyricsColorMode ||
                prevLyricsCustomColor != userLyricsCustomColor ||
                prevLyricsTextColorMode != userLyricsTextColorMode ||
                prevLyricsGlowMode != userLyricsGlowMode ||
                prevLyricsRomanizePref != userLyricsRomanize
            ) {
                if (prevLyricsGlowMode != userLyricsGlowMode ||
                    prevLyricsSyllableAnim != userLyricsSyllableAnim ||
                    prevLyricsAlignment != userLyricsAlignment ||
                    prevLyricsTextSize != userLyricsTextSizePercent ||
                    prevLyricsWidth != userLyricsWidthPercent ||
                    prevLyricsFontStyle != userLyricsFontStyle ||
                    prevLyricsRomanizePref != userLyricsRomanize
                ) {
                    lyricsOverlayRenderer.clearCache()
                }
                lyricsTextureDirty = true
            }
            artworkResolver.applyCacheQuotaFromLimitMb(prefs.getInt(KEY_ARTWORK_CACHE_LIMIT_MB, 200))

            val delaySec = prefs.getInt("pause_delay_seconds", 5).coerceIn(1, 60)
            pauseDelayMs = delaySec * 1000L

            excludedPackages = prefs.getStringSet("excluded_packages", emptySet())?.toSet() ?: emptySet()
            searchMode = if (prefs.contains("search_mode")) {
                prefs.getInt("search_mode", 0).coerceIn(0, 2)
            } else if (prefs.getBoolean("offline_only_mode", false)) {
                2
            } else {
                0
            }
            offlineOnlyMode = (searchMode == 2)
            animatedCoversMode = resolveAnimatedCoversMode(prefs)
            wifiOnlyAnimatedMode = (animatedCoversMode == 1)
            pauseOnBatterySaver = prefs.getBoolean("pause_on_battery_saver", true)
            lockscreenOnlyMode = prefs.getBoolean("lockscreen_only_mode", false)
            keepLastCoverOnPause = prefs.getBoolean("keep_last_cover_on_pause", false)
            pauseCoverOnMusicPause = prefs.getBoolean(KEY_PAUSE_COVER_ON_MUSIC_PAUSE, false)
            homeUseAlbumBlur = prefs.getBoolean("home_use_album_blur", false)
            pixelDynamicColorsEnabled = prefs.getBoolean("pixel_dynamic_colors", false)
            updateNotificationsEnabled = prefs.getBoolean("update_notifications_enabled", false)
            aodLockscreenEnabled = prefs.getBoolean(AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED, false)
            spotifyCanvasEnabled = SpotifyPreferences.isCanvasEnabled(prefs)
            spotifyCanvasPriority = SpotifyPreferences.getCanvasPriority(prefs)
            spotifyCookieSig = SpotifyPreferences.getSpDcSignature(this@BlurVideoWallpaperService)
            refreshLocalWallpaperCache(prefs)
        }

        private fun checkForBackgroundUpdateIfNeeded() {
            if (!updateNotificationsEnabled || isBgUpdateCheckRunning) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    this@BlurVideoWallpaperService,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val prefs = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
            val nowWall = System.currentTimeMillis()
            val lastCheck = prefs.getLong("last_bg_update_check_ms", 0L)
            if (nowWall - lastCheck < bgUpdateIntervalMs) return

            val nowRealtime = SystemClock.elapsedRealtime()
            if (lastBgUpdateAttemptRealtimeMs != 0L && (nowRealtime - lastBgUpdateAttemptRealtimeMs) < bgUpdateRetryBackoffMs) {
                return
            }

            isBgUpdateCheckRunning = true
            lastBgUpdateAttemptRealtimeMs = nowRealtime

            thread {
                try {
                    val currentVersion = try {
                        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
                    } catch (_: Throwable) {
                        "1.0"
                    }

                    val url = URL("https://api.github.com/repos/lviniciuss-maker/MusicWallpaper-v2/releases/latest")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 6000
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("User-Agent", "MusicWallpaper-Android")
                    }

                    if (conn.responseCode in 200..299) {
                        prefs.edit().putLong("last_bg_update_check_ms", System.currentTimeMillis()).apply()
                        val json = JSONObject(conn.inputStream.bufferedReader().readText())
                        val latestTag = json.optString("tag_name", "").removePrefix("v").removePrefix("V").trim()
                        val releaseUrl = json.optString("html_url", "https://github.com/lviniciuss-maker/MusicWallpaper-v2/releases")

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

                        val lastNotifiedTag = prefs.getString("last_notified_update_tag", "") ?: ""
                        if (latestTag.isNotEmpty() && isNewerVersionName(currentVersion, latestTag) && lastNotifiedTag != latestTag) {
                            prefs.edit().putString("last_notified_update_tag", latestTag).apply()
                            showUpdateAvailableNotification(latestTag, downloadUrl)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    isBgUpdateCheckRunning = false
                }
            }
        }

        private fun isNewerVersionName(current: String, latest: String): Boolean {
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

        private fun showUpdateAvailableNotification(versionTag: String, downloadUrl: String) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channelId = "musicwallpaper_updates"
                val channel = NotificationChannel(
                    channelId,
                    getString(R.string.notif_channel_updates_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = getString(R.string.notif_channel_updates_desc)
                }
                nm.createNotificationChannel(channel)

                val openApkIntent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                val pendingIntent = PendingIntent.getActivity(
                    this@BlurVideoWallpaperService,
                    2002,
                    openApkIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val notification = Notification.Builder(this@BlurVideoWallpaperService, channelId)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(getString(R.string.notif_update_title, versionTag))
                    .setContentText(getString(R.string.notif_update_body))
                    .setContentIntent(pendingIntent)
                    .setAutoCancel(true)
                    .build()

                nm.notify(2002, notification)
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao exibir notificação de atualização", e)
            }
        }

        private fun saveAndBroadcastDebugMetadata(
            pkg: String? = null,
            rawTitle: String? = null,
            rawArtist: String? = null,
            rawAlbum: String? = null,
            parsedArtist: String? = null,
            parsedAlbum: String? = null,
            parsedTitle: String? = null,
            status: String? = null,
            lyricsStatus: String? = null
        ) {
            try {
                val editor = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE).edit()
                if (pkg != null) editor.putString("debug_last_pkg", pkg)
                if (rawTitle != null) editor.putString("debug_raw_title", rawTitle)
                if (rawArtist != null) editor.putString("debug_raw_artist", rawArtist)
                if (rawAlbum != null) editor.putString("debug_raw_album", rawAlbum)
                if (parsedArtist != null) editor.putString("debug_parsed_artist", parsedArtist)
                if (parsedAlbum != null) editor.putString("debug_parsed_album", parsedAlbum)
                if (parsedTitle != null) editor.putString("debug_parsed_title", parsedTitle)
                if (status != null) editor.putString("debug_result_status", status)
                if (lyricsStatus != null) editor.putString("debug_lyrics_status", lyricsStatus)
                editor.apply()

                sendBroadcast(Intent("com.lucasvinicius.musicwallpaper2.ACTION_DEBUG_METADATA_UPDATED").apply {
                    setPackage(packageName)
                })
            } catch (_: Throwable) {}
        }

        private fun registerUpdatesReceiver() {
            try {
                val filter = IntentFilter().apply {
                    addAction("com.lucasvinicius.musicwallpaper2.ACTION_DEFAULT_WALLPAPER_UPDATED")
                    addAction("com.lucasvinicius.musicwallpaper2.ACTION_SETTINGS_UPDATED")
                    addAction("com.lucasvinicius.musicwallpaper2.ACTION_CLEAR_CACHE")
                    addAction(ACTION_RELOAD_CURRENT_TRACK)
                    addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                ContextCompat.registerReceiver(
                    this@BlurVideoWallpaperService,
                    wallpaperUpdatesReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            } catch (_: Throwable) {}
        }

        private fun unregisterUpdatesReceiver() {
            try {
                unregisterReceiver(wallpaperUpdatesReceiver)
            } catch (_: Throwable) {}
        }

        private fun startListeningToMusic() {
            try {
                val componentName = ComponentName(this@BlurVideoWallpaperService, MusicNotificationListener::class.java)
                mediaSessionManager = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
                mediaSessionManager?.addOnActiveSessionsChangedListener(sessionListener, componentName, mainHandler)
                val controllers = mediaSessionManager?.getActiveSessions(componentName)
                setupMediaControllers(controllers)
            } catch (_: SecurityException) {
                showDefaultWallpaper()
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao iniciar ouvinte de música", e)
            }
        }

        private fun stopListeningToMusic() {
            try {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener)
            } catch (_: Throwable) {}
            clearControllerCallbacks()
        }

        private fun clearControllerCallbacks() {
            for ((controller, callback) in controllerCallbacks) {
                try {
                    controller.unregisterCallback(callback)
                } catch (_: Throwable) {}
            }
            controllerCallbacks.clear()
        }

        private fun setupMediaControllers(controllers: List<MediaController>?) {
            clearControllerCallbacks()
            if (controllers.isNullOrEmpty()) {
                scheduleNoMusicFallback()
                return
            }

            for (controller in controllers) {
                val callback = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        checkCurrentMusic()
                    }
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        checkCurrentMusic()
                    }
                }
                try {
                    controller.registerCallback(callback, mainHandler)
                    controllerCallbacks[controller] = callback
                } catch (_: Throwable) {}
            }
            checkCurrentMusic()
        }

        private fun isActivePlaybackState(state: Int?): Boolean {
            return state == PlaybackState.STATE_PLAYING ||
                    state == PlaybackState.STATE_BUFFERING ||
                    state == PlaybackState.STATE_FAST_FORWARDING ||
                    state == PlaybackState.STATE_SKIPPING_TO_NEXT ||
                    state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
                    state == PlaybackState.STATE_CONNECTING
        }

        private fun loadArtUriFallbackAsync(
            trackKey: String,
            artUri: String,
            generation: Int,
            allowNetwork: Boolean
        ) {
            artworkResolver.loadArtUriFallbackAsync(
                trackKey = trackKey,
                artUri = artUri,
                allowNetwork = allowNetwork,
                networkPolicy = networkPolicy
            ) { bmp ->
                if (generation != searchGeneration || currentTrackKey != trackKey) return@loadArtUriFallbackAsync
                if (isUsingOnlineCover) return@loadArtUriFallbackAsync
                if (bmp != null) {
                    hasUpdatedCoverForCurrentTrack = true
                    saveAndBroadcastDebugMetadata(
                        status = when {
                            offlineOnlyMode -> "Offline Mode (Local Art URI)"
                            searchMode == 1 && isSearchInProgress -> "⚡ Auto Mode (Player Art URI -> Searching online...)"
                            else -> "🖼️ Static (Player Art URI)"
                        }
                    )
                    updateCoverColorsForPixelLockscreen(bmp)
                    uploadStaticBitmapToOpenGL(bmp, isDefaultFullWallpaper = false)
                }
            }
        }

        private fun cancelDelayedVerifications() {
            twoSecCheckRunnable?.let { mainHandler.removeCallbacks(it) }
            twoSecCheckRunnable = null
            fourSecCheckRunnable?.let { mainHandler.removeCallbacks(it) }
            fourSecCheckRunnable = null
        }

        private fun scheduleDelayedVerifications(
            trackKey: String,
            artist: String,
            album: String,
            title: String,
            artUri: String,
            generation: Int
        ) {
            cancelDelayedVerifications()
            if (!isEngineVisible) return

            val check2s = Runnable {
                twoSecCheckRunnable = null
                if (!isEngineVisible || generation != searchGeneration || currentTrackKey != trackKey) return@Runnable
                if (isUsingOnlineCover) return@Runnable
                checkCurrentMusic()
                if (!offlineOnlyMode && !isAutoSlowOfflineActive() && !isUsingOnlineCover && !isSearchInProgress) {
                    Log.d("BlurWallpaper", "Checagem de 2s: Reiniciando busca online para $title")
                    fetchCoverForTrack(trackKey, artist, album, title, artUri, generation, retryStage = 1)
                }
            }

            val check4s = Runnable {
                fourSecCheckRunnable = null
                if (!isEngineVisible || generation != searchGeneration || currentTrackKey != trackKey) return@Runnable
                if (isUsingOnlineCover) return@Runnable
                checkCurrentMusic()
                if (!offlineOnlyMode && !isAutoSlowOfflineActive() && !isUsingOnlineCover && !isSearchInProgress) {
                    Log.d("BlurWallpaper", "Checagem de 4s: Reiniciando busca online para $title (Wi-Fi lento)")
                    fetchCoverForTrack(trackKey, artist, album, title, artUri, generation, retryStage = 2)
                } else if ((offlineOnlyMode || isAutoSlowOfflineActive()) && !hasUpdatedCoverForCurrentTrack) {
                    if (!offlineOnlyMode && !isDeviceOffline() && artUri.isNotEmpty() && artUri != lastAttemptedArtUriForTrack) {
                        lastAttemptedArtUriForTrack = artUri
                        loadArtUriFallbackAsync(trackKey, artUri, generation, allowNetwork = true)
                    } else if (offlineOnlyMode || isDeviceOffline()) {
                        showDefaultWallpaper()
                    }
                }
            }

            twoSecCheckRunnable = check2s
            fourSecCheckRunnable = check4s
            mainHandler.postDelayed(check2s, 2000L)
            mainHandler.postDelayed(check4s, 4000L)
        }

        private fun checkCurrentMusic() {
            try {
                val componentName = ComponentName(this@BlurVideoWallpaperService, MusicNotificationListener::class.java)
                val controllers = mediaSessionManager?.getActiveSessions(componentName) ?: controllerCallbacks.keys.toList()

                val playingController = controllers.firstOrNull {
                    it.packageName !in excludedPackages && isActivePlaybackState(it.playbackState?.state)
                }

                if (playingController == null) {
                    scheduleNoMusicFallback()
                    return
                }

                val metadata = playingController.metadata
                if (metadata == null) {
                    scheduleNoMusicFallback()
                    return
                }

                val rawTitle = (
                        metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                            ?: ""
                        ).trim()

                val rawArtist = (
                        metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_AUTHOR)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_WRITER)
                            ?: ""
                        ).trim()

                val rawAlbum = (
                        metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)
                            ?: ""
                        ).trim()

                val rawArtUri = (
                        metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
                            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                            ?: ""
                        ).trim()

                var title = rawTitle
                var artist = rawArtist
                var album = rawAlbum

                if (album.isEmpty() && artist.contains(" - ")) {
                    val parts = artist.split(" - ", limit = 2)
                    artist = parts[0].trim()
                    album = parts[1].trim()
                } else if (album.isEmpty() && artist.contains(" • ")) {
                    val parts = artist.split(" • ", limit = 2)
                    artist = parts[0].trim()
                    album = parts[1].trim()
                }

                if (artist.isEmpty() && title.isEmpty()) {
                    scheduleNoMusicFallback()
                    return
                }

                mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
                isMusicPlaybackPaused = false
                if (isWaitingForPauseDelay) {
                    mainHandler.removeCallbacks(noMusicDelayRunnable)
                    isWaitingForPauseDelay = false
                }

                val trackDurationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
                val playbackState = playingController.playbackState

                val rawBitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                val safeFallbackBitmap = ArtworkResolver.makeGlSafeBitmap(rawBitmap)
                val currentBmpSignature = ArtworkResolver.computeBitmapSignature(safeFallbackBitmap)

                val newKey = "$artist|$album|$title"
                currentTrackPackageName = playingController.packageName ?: ""
                if (newKey != currentTrackKey) {
                    currentTrackDurationMs = trackDurationMs
                    resetLyricsState(clearDebug = true)
                    lyricClock.updateFromPlaybackState(playbackState, forceSnap = true)
                    val previousTrackKey = currentTrackKey
                    currentTrackKey = newKey
                    pendingMetaTitle = title
                    pendingMetaArtist = artist
                    pendingMetaAlbum = album
                    pendingDynamicMetadataColor = null
                    hasDynamicMetadataColorForCurrentTrack = false
                    hasVideoDynamicColorExtractedForCurrentTrack = false
                    pendingVibrantHaloColor = null
                    hasVibrantHaloColorForCurrentTrack = false
                    hasVideoVibrantHaloColorExtractedForCurrentTrack = false
                    pendingText3Colors = null
                    hasText3ColorsForCurrentTrack = false
                    hasVideoText3ColorsExtractedForCurrentTrack = false
                    hasSampledBgLumaForCurrentTrack = false
                    currentMetadataBgLuma = 0.20f
                    currentLyricsBgLuma = 0.20f
                    pendingOrbColors = null
                    hasOrbPaletteForCurrentTrack = false
                    searchGeneration++
                    val currentGen = searchGeneration
                    isUsingOnlineCover = false
                    hasUpdatedCoverForCurrentTrack = false
                    hasAppliedOnlineCoverToGl = false
                    artworkResolver.resetInFlightHdStatic()
                    hasTransitionedForCurrentTrack = false
                    lastAttemptedArtUriForTrack = ""
                    clearPendingDeferredPlayback()
                    cancelDelayedVerifications()

                    if (previousTrackKey.isNotEmpty() && lastNotificationBitmapSignature != 0) {
                        stalePreviousTrackSignature = lastNotificationBitmapSignature
                    }
                    if (currentBmpSignature != 0) {
                        lastNotificationBitmapSignature = currentBmpSignature
                    }

                    val isFreshNotificationBitmap = safeFallbackBitmap != null &&
                            (stalePreviousTrackSignature == 0 || currentBmpSignature != stalePreviousTrackSignature)

                    Log.d("BlurWallpaper", "App: ${playingController.packageName} -> Artista: $artist | Álbum: $album | Música: $title | Visible: $isEngineVisible | FreshBmp: $isFreshNotificationBitmap | ArtUri: ${rawArtUri.isNotEmpty()}")

                    val blockAnimated = shouldBlockAnimatedForNetwork()
                    val autoSlowOffline = isAutoSlowOfflineActive()
                    val isAutoMode = (searchMode == 1)
                    val explicitForegroundReload = forceOnlineReloadWhileAppOpen
                    val isScreenInteractive = try {
                        powerManager?.isInteractive != false
                    } catch (_: Throwable) {
                        true
                    }

                    saveAndBroadcastDebugMetadata(
                        pkg = playingController.packageName,
                        rawTitle = rawTitle,
                        rawArtist = rawArtist,
                        rawAlbum = rawAlbum,
                        parsedArtist = artist,
                        parsedAlbum = album,
                        parsedTitle = title,
                        status = when {
                            offlineOnlyMode -> "Offline Mode (Local Notification Cover)"
                            !isEngineVisible && !explicitForegroundReload && !isScreenInteractive -> "💤 Deferred (Screen Off - Zero Data)"
                            !isEngineVisible && !explicitForegroundReload -> "⚡ Pre-resolving URL (Wallpaper Hidden)"
                            autoSlowOffline -> "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                            animatedCoversMode == 2 -> "🖼️ Static HD Mode (Animated Off)"
                            blockAnimated -> "Wi-Fi Only Mode (Searching Static Cover)"
                            isAutoMode -> "⚡ Auto Mode (Local Cover -> Searching online...)"
                            else -> "Searching online..."
                        }
                    )

                    currentPlayingM3u8Url = null
                    isPlayingSpotifyCanvas = false
                    isCurrentSpotifyVideoFromCache = false
                    spotifyFailedForCurrentTrack = false
                    spotifyRetriedExpiredCacheForTrack = false

                    if (shouldTrackLyricsForWallpaperOrAod() && !offlineOnlyMode) {
                        val fetchImmediatelyForAod = aodLockscreenEnabled || AodStateBus.hasActiveObservers()
                        if ((isEngineVisible || fetchImmediatelyForAod) && !isDeviceOffline()) {
                            fetchLyricsForTrack(newKey, artist, album, title, trackDurationMs)
                        } else if (!isEngineVisible) {
                            pendingLyricsTrackKey = newKey
                            pendingLyricsArtist = artist
                            pendingLyricsAlbum = album
                            pendingLyricsTitle = title
                            pendingLyricsDurationMs = trackDurationMs
                            val ramCachedLyrics = lyricsEngine.getFromRam(newKey)
                            if (ramCachedLyrics != null) {
                                pendingLyricsTrackKey = ""
                                applyLoadedLyricsEntry(newKey, ramCachedLyrics)
                            }
                        }
                    }

                    if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                        pendingDynamicMetadataColor = ArtworkFetcher.extractReadableCoverAccentColor(safeFallbackBitmap)
                        pendingVibrantHaloColor = extractVibrantHaloColorFromBitmap(safeFallbackBitmap)
                        pendingText3Colors = extractText3ColorPaletteFromBitmap(safeFallbackBitmap)
                        pendingOrbColors = ArtworkFetcher.extractOrbPaletteFromBitmap(safeFallbackBitmap)
                        updateCoverColorsForPixelLockscreen(safeFallbackBitmap)
                    }
                    publishAodState(forcePlayingState = lyricClock.isActivelyPlaying())

                    if (offlineOnlyMode) {
                        if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                            hasUpdatedCoverForCurrentTrack = true
                            uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                        } else if (ArtworkResolver.isLocalArtUri(rawArtUri)) {
                            lastAttemptedArtUriForTrack = rawArtUri
                            loadArtUriFallbackAsync(newKey, rawArtUri, currentGen, allowNetwork = false)
                        }
                        scheduleDelayedVerifications(newKey, artist, album, title, rawArtUri, currentGen)
                        return
                    }

                    // Separação estrita: nunca inicializa ExoPlayer/GPU quando !isEngineVisible.
                    // Tela apagada -> zero dados; tela acesa com música tocando -> pré-resolução leve de URL (debounce 350 ms).
                    if (!isEngineVisible && !explicitForegroundReload) {
                        exoPlayer?.pause()

                        val cachedOnlineBitmap = artworkResolver.getCachedStaticCover(newKey)
                        val canUseSpotifyNow = spotifyCanvasEnabled &&
                                !blockAnimated &&
                                !autoSlowOffline &&
                                SpotifyPreferences.hasSpDcCookie(this@BlurVideoWallpaperService)
                        val preferSpotifyNow = canUseSpotifyNow &&
                                spotifyCanvasPriority == SpotifyPreferences.PRIORITY_PRIORITIZE_SPOTIFY

                        if (!blockAnimated && !autoSlowOffline) {
                            if (preferSpotifyNow) {
                                val cachedSpotifyUrl = SpotifyCanvasClient.getCachedCanvasUrl(newKey, this@BlurVideoWallpaperService)
                                if (!cachedSpotifyUrl.isNullOrEmpty()) {
                                    pendingM3u8Url = cachedSpotifyUrl
                                    pendingVideoIsSpotifyCanvas = true
                                    pendingVideoFromSpotifyCache = true
                                    pendingVideoAllowCrossfade = true
                                    if (isScreenInteractive && !isDeviceOffline()) {
                                        ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                    }
                                    logCanvasPerf(false, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                    return
                                }
                            }
                            val allowAppleCacheHit = !preferSpotifyNow || SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                            if (allowAppleCacheHit) {
                                val cachedVariants = artworkResolver.getCachedVariants(newKey)
                                val needsMissingSquareLookup = shouldPreferSquareArtwork() &&
                                        cachedVariants != null &&
                                        cachedVariants.squareUrl.isNullOrEmpty()
                                val preferredCachedUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                                if (!preferredCachedUrl.isNullOrEmpty() && !needsMissingSquareLookup) {
                                    artworkResolver.touchM3u8Timestamp(newKey)
                                    pendingM3u8Url = preferredCachedUrl
                                    pendingVideoIsSpotifyCanvas = false
                                    pendingVideoFromSpotifyCache = false
                                    pendingVideoAllowCrossfade = true
                                    if (isScreenInteractive && !isDeviceOffline()) {
                                        ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                    }
                                    logCanvasPerf(false, "apple_cache", 0L, 0L, 0L, 0L, true)
                                    return
                                }
                            }
                            if (canUseSpotifyNow && !preferSpotifyNow) {
                                val cachedSpotifyUrl = SpotifyCanvasClient.getCachedCanvasUrl(newKey, this@BlurVideoWallpaperService)
                                if (!cachedSpotifyUrl.isNullOrEmpty()) {
                                    pendingM3u8Url = cachedSpotifyUrl
                                    pendingVideoIsSpotifyCanvas = true
                                    pendingVideoFromSpotifyCache = true
                                    pendingVideoAllowCrossfade = true
                                    if (isScreenInteractive && !isDeviceOffline()) {
                                        ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                    }
                                    logCanvasPerf(false, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                    return
                                }
                            }
                        }

                        if (cachedOnlineBitmap != null && (!canUseSpotifyNow || SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService))) {
                            isUsingOnlineCover = true
                            logCanvasPerf(false, "static_cache", 0L, 0L, 0L, 0L, true)
                            return
                        }

                        pendingOnlineFetchTrackKey = newKey
                        pendingOnlineFetchArtist = artist
                        pendingOnlineFetchAlbum = album
                        pendingOnlineFetchTitle = title
                        pendingOnlineFetchArtUri = rawArtUri

                        // Pré-resolução leve de URL (somente texto/metadados) quando a tela está acesa e a música tocando
                        if (isScreenInteractive && !autoSlowOffline && !isDeviceOffline()) {
                            val preResolveTask = Runnable {
                                pendingPreResolveRunnable = null
                                if (currentGen != searchGeneration || currentTrackKey != newKey) return@Runnable
                                if (isEngineVisible || offlineOnlyMode || isMusicPlaybackPaused) return@Runnable
                                if (isSearchInProgress || !pendingM3u8Url.isNullOrEmpty()) return@Runnable
                                val interactiveNow = try {
                                    powerManager?.isInteractive != false
                                } catch (_: Throwable) {
                                    false
                                }
                                if (!interactiveNow || isDeviceOffline() || isAutoSlowOfflineActive()) return@Runnable
                                pendingOnlineFetchTrackKey = ""
                                fetchCoverForTrack(
                                    trackKey = newKey,
                                    artist = artist,
                                    album = album,
                                    title = title,
                                    artUri = rawArtUri,
                                    generation = currentGen,
                                    retryStage = 0,
                                    preResolveOnly = true
                                )
                            }
                            pendingPreResolveRunnable = preResolveTask
                            mainHandler.postDelayed(preResolveTask, 350L)
                        }
                        return
                    }

                    val canUseSpotifyVisible = spotifyCanvasEnabled &&
                            !blockAnimated &&
                            !autoSlowOffline &&
                            SpotifyPreferences.hasSpDcCookie(this@BlurVideoWallpaperService)
                    val preferSpotifyVisible = canUseSpotifyVisible &&
                            spotifyCanvasPriority == SpotifyPreferences.PRIORITY_PRIORITIZE_SPOTIFY

                    if (!blockAnimated && !autoSlowOffline) {
                        if (preferSpotifyVisible) {
                            val cachedSpotifyUrl = SpotifyCanvasClient.getCachedCanvasUrl(newKey, this@BlurVideoWallpaperService)
                            if (!cachedSpotifyUrl.isNullOrEmpty()) {
                                if (isAutoMode) {
                                    val cachedStatic = artworkResolver.getCachedStaticCover(newKey)
                                    if (cachedStatic != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        hasAppliedOnlineCoverToGl = true
                                        updateCoverColorsForPixelLockscreen(cachedStatic)
                                        uploadStaticBitmapToOpenGL(cachedStatic, isDefaultFullWallpaper = false)
                                    } else if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                                    }
                                }
                                ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                isUsingOnlineCover = true
                                logCanvasPerf(true, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Priority • Cache)")
                                startVideoPlayback(cachedSpotifyUrl, isSpotifyCanvas = true, fromSpotifyCache = true)
                                return
                            }
                        }

                        val allowAppleCacheShortcut = !preferSpotifyVisible || SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                        if (allowAppleCacheShortcut) {
                            val cachedVariants = artworkResolver.getCachedVariants(newKey)
                            val needsMissingSquareLookup = shouldPreferSquareArtwork() &&
                                    cachedVariants != null &&
                                    cachedVariants.squareUrl.isNullOrEmpty()
                            val preferredCachedUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                            if (!preferredCachedUrl.isNullOrEmpty() && !needsMissingSquareLookup) {
                                // No Modo Auto (offline-first), aplica imediatamente a capa local antes de tentar o vídeo
                                // para evitar tela congelada na música anterior caso os dados móveis estejam bloqueados no sistema
                                if (isAutoMode) {
                                    val cachedStatic = artworkResolver.getCachedStaticCover(newKey)
                                    if (cachedStatic != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        hasAppliedOnlineCoverToGl = true
                                        updateCoverColorsForPixelLockscreen(cachedStatic)
                                        uploadStaticBitmapToOpenGL(cachedStatic, isDefaultFullWallpaper = false)
                                    } else if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                                    } else if (ArtworkResolver.isLocalArtUri(rawArtUri)) {
                                        lastAttemptedArtUriForTrack = rawArtUri
                                        loadArtUriFallbackAsync(newKey, rawArtUri, currentGen, allowNetwork = false)
                                    }
                                }
                                ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                isUsingOnlineCover = true
                                artworkResolver.touchM3u8Timestamp(newKey)
                                val aspectLabel = if (preferredCachedUrl == cachedVariants.squareUrl) "1:1" else "3:4"
                                logCanvasPerf(true, "apple_cache", 0L, 0L, 0L, 0L, true)
                                saveAndBroadcastDebugMetadata(status = "⚡ Animated $aspectLabel .m3u8 (Disk/RAM Cache)")
                                startVideoPlayback(preferredCachedUrl, isSpotifyCanvas = false)
                                return
                            }
                        }

                        if (canUseSpotifyVisible && !preferSpotifyVisible) {
                            val cachedSpotifyUrl = SpotifyCanvasClient.getCachedCanvasUrl(newKey, this@BlurVideoWallpaperService)
                            if (!cachedSpotifyUrl.isNullOrEmpty()) {
                                ensureHdStaticCoverCachedAsync(newKey, artist, album, title, currentGen)
                                isUsingOnlineCover = true
                                logCanvasPerf(true, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Fallback • Cache)")
                                startVideoPlayback(cachedSpotifyUrl, isSpotifyCanvas = true, fromSpotifyCache = true)
                                return
                            }
                        }
                    }

                    val cachedOnlineBitmap = artworkResolver.getCachedStaticCover(newKey)
                    val needsSpotifyLookupOverStatic = canUseSpotifyVisible && !SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                    if (cachedOnlineBitmap != null && !needsSpotifyLookupOverStatic) {
                        isUsingOnlineCover = true
                        hasUpdatedCoverForCurrentTrack = true
                        hasAppliedOnlineCoverToGl = true
                        saveAndBroadcastDebugMetadata(
                            status = when {
                                autoSlowOffline -> "⚡ Static (RAM Cache - Auto Offline)"
                                animatedCoversMode == 2 -> "⚡ Static HD (RAM Cache - Animated Off)"
                                blockAnimated -> "⚡ Static (RAM Cache - Wi-Fi Only)"
                                else -> "⚡ Static (RAM Cache)"
                            }
                        )
                        updateCoverColorsForPixelLockscreen(cachedOnlineBitmap)
                        uploadStaticBitmapToOpenGL(cachedOnlineBitmap, isDefaultFullWallpaper = false)
                        return
                    } else if (cachedOnlineBitmap != null && needsSpotifyLookupOverStatic) {
                        hasUpdatedCoverForCurrentTrack = true
                        updateCoverColorsForPixelLockscreen(cachedOnlineBitmap)
                        uploadStaticBitmapToOpenGL(cachedOnlineBitmap, isDefaultFullWallpaper = false)
                    } else if ((displayMode != 2 || autoSlowOffline || isAutoMode) && isFreshNotificationBitmap && safeFallbackBitmap != null) {
                        hasUpdatedCoverForCurrentTrack = true
                        uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                    } else if (isAutoMode && !hasUpdatedCoverForCurrentTrack && rawArtUri.isNotEmpty()) {
                        val allowNetUri = !isDeviceOffline()
                        if (ArtworkResolver.isLocalArtUri(rawArtUri) || allowNetUri) {
                            lastAttemptedArtUriForTrack = rawArtUri
                            loadArtUriFallbackAsync(newKey, rawArtUri, currentGen, allowNetwork = allowNetUri)
                        }
                    }

                    fetchCoverForTrack(newKey, artist, album, title, rawArtUri, currentGen, retryStage = 0)
                    scheduleDelayedVerifications(newKey, artist, album, title, rawArtUri, currentGen)
                } else {
                    if (trackDurationMs > 0L) currentTrackDurationMs = trackDurationMs
                    val prevPosBeforeUpdate = lyricClock.getEffectivePositionMs(userLyricsOffsetMs)
                    val wasClockPlaying = lyricClock.isActivelyPlaying()
                    lyricClock.updateFromPlaybackState(playbackState, forceSnap = false)
                    val newPosAfterUpdate = lyricClock.getEffectivePositionMs(userLyricsOffsetMs)
                    if (userShowSyncedLyrics && currentLyricsLines.isNotEmpty() && isEngineVisible) {
                        if (!wasClockPlaying || abs(newPosAfterUpdate - prevPosBeforeUpdate) > 450L) {
                            advanceLyricsStateAndSchedule(triggerDraw = true)
                            updateAnimationLoopState()
                        }
                    }
                    pendingMetaTitle = title
                    pendingMetaArtist = artist
                    pendingMetaAlbum = album
                    publishAodState(forcePlayingState = lyricClock.isActivelyPlaying())
                    if (hasUpdatedCoverForCurrentTrack) {
                        if (currentTrackTitle != title || currentTrackArtist != artist || currentTrackAlbum != album) {
                            commitPendingTrackMetadata()
                            if (userShowTrackMetadata && isEngineVisible) {
                                drawFrame(updateTex = false)
                            }
                        } else if (userShowTrackMetadata && !hasMetadataTexture && (title.isNotBlank() || artist.isNotBlank())) {
                            metadataTextureDirty = true
                            if (isEngineVisible) {
                                drawFrame(updateTex = false)
                            }
                        }
                    }
                    val allowLocalDuringSearch = (searchMode == 1)
                    if (isEngineVisible && safeFallbackBitmap != null && !isUsingOnlineCover && (!isSearchInProgress || allowLocalDuringSearch)) {
                        val isNoLongerStale = (stalePreviousTrackSignature == 0 || currentBmpSignature != stalePreviousTrackSignature)
                        if (isNoLongerStale && (!hasUpdatedCoverForCurrentTrack || displayMode == 0 || displayMode == 3 || currentBmpSignature != lastNotificationBitmapSignature)) {
                            lastNotificationBitmapSignature = currentBmpSignature
                            stalePreviousTrackSignature = 0
                            hasUpdatedCoverForCurrentTrack = true
                            Log.d("BlurWallpaper", "Aplicando capa da notificação após confirmação.")
                            updateCoverColorsForPixelLockscreen(safeFallbackBitmap)
                            uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                        }
                    } else if (isEngineVisible && safeFallbackBitmap == null &&
                        !isUsingOnlineCover &&
                        (!isSearchInProgress || allowLocalDuringSearch) &&
                        !hasUpdatedCoverForCurrentTrack &&
                        rawArtUri.isNotEmpty() &&
                        rawArtUri != lastAttemptedArtUriForTrack
                    ) {
                        val allowNet = isEngineVisible && !offlineOnlyMode && !isDeviceOffline()
                        if (ArtworkResolver.isLocalArtUri(rawArtUri) || allowNet) {
                            lastAttemptedArtUriForTrack = rawArtUri
                            loadArtUriFallbackAsync(newKey, rawArtUri, searchGeneration, allowNetwork = allowNet)
                        }
                    }
                    if (!offlineOnlyMode && !isBatterySaverActive() && activeVideoRole == VIDEO_ROLE_MUSIC && displayMode == 2 && !awaitingFirstVideoFrame && !shouldFreezeMusicVideoForPause() && isEngineVisible && computeEffectiveHomeAlpha() < 1f && exoPlayer?.isPlaying == false) {
                        exoPlayer?.play()
                    }
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao checar música", e)
            }
        }

        private fun startVideoPlayback(
            m3u8Url: String,
            allowCrossfade: Boolean = true,
            isSpotifyCanvas: Boolean = false,
            fromSpotifyCache: Boolean = false
        ) {
            if (!isEngineVisible) {
                pendingM3u8Url = m3u8Url
                pendingVideoAllowCrossfade = allowCrossfade
                pendingVideoIsSpotifyCanvas = isSpotifyCanvas
                pendingVideoFromSpotifyCache = isSpotifyCanvas && fromSpotifyCache
                exoPlayer?.pause()
                return
            }
            // Se o usuário está na Tela Inicial em "Apenas Tela de Bloqueio", adia o vídeo da música
            // para não interromper o vídeo/foto da Tela Inicial nem gastar decodificador à toa.
            if (lockscreenOnlyMode && shouldShowHomeStaticOverride() && homeTransitionAlpha >= 0.999f) {
                pendingM3u8Url = m3u8Url
                pendingVideoAllowCrossfade = false
                pendingVideoIsSpotifyCanvas = isSpotifyCanvas
                pendingVideoFromSpotifyCache = isSpotifyCanvas && fromSpotifyCache
                return
            }
            if (currentPlayingM3u8Url == m3u8Url && activeVideoRole == VIDEO_ROLE_MUSIC && (displayMode == 2 || awaitingFirstVideoFrame)) return
            val canStartVideoFade = allowCrossfade &&
                    !hasTransitionedForCurrentTrack &&
                    hasRenderedAtLeastOneFrame &&
                    !(lockscreenOnlyMode && homeTransitionAlpha >= 0.999f)
            if (canStartVideoFade) {
                capturePreviousFrameSnapshot()
                pendingVideoCrossfade = hasPrevFrameSnapshot
            } else {
                pendingVideoCrossfade = false
                if (trackFadeAnimator?.isRunning != true) {
                    hasPrevFrameSnapshot = false
                    trackTransitionAlpha = 1f
                }
            }
            resetVideoStallWatchdog()
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            activeVideoRole = VIDEO_ROLE_MUSIC
            awaitingFirstVideoFrame = true
            hasHomeVideoFrame = false
            pendingStandbyVideo = false
            currentLocalVideoPath = ""
            currentLocalVideoModifiedMs = 0L
            pendingM3u8Url = null
            pendingVideoIsSpotifyCanvas = false
            isPlayingSpotifyCanvas = isSpotifyCanvas
            isCurrentSpotifyVideoFromCache = isSpotifyCanvas && fromSpotifyCache
            currentPlayingM3u8Url = m3u8Url
            hasVideoFrame = false
            ensurePlayerInitialized()
            exoPlayer?.apply {
                stop()
                setMediaItem(MediaItem.fromUri(m3u8Url))
                prepare()
                playWhenReady = isEngineVisible && (!lockscreenOnlyMode || homeTransitionAlpha < 1f) && !shouldFreezeMusicVideoForPause()
            }
        }

        private fun scheduleNoMusicFallback() {
            cancelPendingPreResolve()
            val hasActiveMusicCover = (displayMode == 1 || displayMode == 2)
            if (hasActiveMusicCover || currentTrackKey.isNotEmpty()) {
                val wasAlreadyPaused = isMusicPlaybackPaused
                isMusicPlaybackPaused = true
                lyricClock.setPaused()
                cancelLyricsSchedulers()
                publishAodState(forcePlayingState = false)
                if (pauseCoverOnMusicPause && activeVideoRole == VIDEO_ROLE_MUSIC && displayMode == 2) {
                    if (!wasAlreadyPaused || exoPlayer?.isPlaying == true) {
                        mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
                        mainHandler.postDelayed(pauseCoverFreezeRunnable, 250L)
                    }
                }
            }

            if (keepLastCoverOnPause && hasActiveMusicCover) {
                if (isWaitingForPauseDelay) {
                    mainHandler.removeCallbacks(noMusicDelayRunnable)
                    isWaitingForPauseDelay = false
                }
                return
            }

            if ((displayMode == 0 || displayMode == 3) && currentTrackKey.isEmpty()) return
            if (!isWaitingForPauseDelay) {
                isWaitingForPauseDelay = true
                mainHandler.postDelayed(noMusicDelayRunnable, pauseDelayMs)
            }
        }

        private fun applyNoMusicStateNow() {
            if (keepLastCoverOnPause && (displayMode == 1 || displayMode == 2)) return

            if (currentTrackKey.isNotEmpty() || (displayMode != 0 && displayMode != 3)) {
                mainHandler.removeCallbacks(pauseCoverFreezeRunnable)
                isMusicPlaybackPaused = false
                cancelDelayedVerifications()
                clearPendingDeferredPlayback()
                resetLyricsState(clearDebug = true)
                currentTrackKey = ""
                currentTrackTitle = ""
                currentTrackArtist = ""
                currentTrackAlbum = ""
                currentTrackPackageName = ""
                pendingMetaTitle = ""
                pendingMetaArtist = ""
                pendingMetaAlbum = ""
                currentDynamicMetadataColor = Color.WHITE
                pendingDynamicMetadataColor = null
                hasDynamicMetadataColorForCurrentTrack = false
                hasVideoDynamicColorExtractedForCurrentTrack = false
                currentVibrantHaloColor = DEFAULT_VIBRANT_HALO_COLOR
                pendingVibrantHaloColor = null
                hasVibrantHaloColorForCurrentTrack = false
                hasVideoVibrantHaloColorExtractedForCurrentTrack = false
                currentText3Colors = defaultText3ColorsCopy()
                pendingText3Colors = null
                hasText3ColorsForCurrentTrack = false
                hasVideoText3ColorsExtractedForCurrentTrack = false
                hasSampledBgLumaForCurrentTrack = false
                currentMetadataBgLuma = 0.20f
                currentLyricsBgLuma = 0.20f
                currentOrbColors = ArtworkFetcher.defaultOrbColorsCopy()
                pendingOrbColors = null
                hasOrbPaletteForCurrentTrack = false
                metadataTextureDirty = true
                currentPlayingM3u8Url = null
                isPlayingSpotifyCanvas = false
                spotifyFailedForCurrentTrack = false
                isUsingOnlineCover = false
                isSearchInProgress = false
                hasUpdatedCoverForCurrentTrack = false
                hasAppliedOnlineCoverToGl = false
                artworkResolver.resetInFlightHdStatic()
                hasTransitionedForCurrentTrack = false
                lastNotificationBitmapSignature = 0
                stalePreviousTrackSignature = 0
                lastAttemptedArtUriForTrack = ""
                searchGeneration++
                publishAodState(forcePlayingState = false)
                showDefaultWallpaper()
            }
        }



        private fun loadHomeWallpaperToOpenGL() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            try {
                val primaryHomeVideoThumb = if (homeUseAlbumBlur) {
                    if (getValidHomeBlurVideo() != null) {
                        File(filesDir, HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME)
                    } else null
                } else {
                    if (getValidHomeLockscreenVideo() != null) {
                        File(filesDir, HOME_WALLPAPER_VIDEO_THUMB_NAME)
                    } else null
                }
                val primaryHomeFile = if (homeUseAlbumBlur) {
                    File(filesDir, "home_blur_wallpaper.png")
                } else {
                    File(filesDir, "home_wallpaper.png")
                }
                val lockPngFile = File(filesDir, "default_wallpaper.png")
                val lockJpgFile = File(filesDir, "default_wallpaper.jpg")
                val videoThumbFile = File(filesDir, DEFAULT_WALLPAPER_VIDEO_THUMB_NAME)

                val fileToLoad = when {
                    primaryHomeVideoThumb != null && primaryHomeVideoThumb.exists() -> primaryHomeVideoThumb
                    primaryHomeFile.exists() -> primaryHomeFile
                    lockPngFile.exists() -> lockPngFile
                    lockJpgFile.exists() -> lockJpgFile
                    videoThumbFile.exists() -> videoThumbFile
                    else -> null
                }

                if (fileToLoad != null && fileToLoad.exists()) {
                    val options = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inScaled = false
                    }
                    val raw = BitmapFactory.decodeFile(fileToLoad.absolutePath, options)
                    if (raw != null && EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                        homeMediaWidth = raw.width.coerceAtLeast(1)
                        homeMediaHeight = raw.height.coerceAtLeast(1)
                        hasHomeTexture = true
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, homeTextureId)
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, raw, 0)
                        return
                    }
                }
            } catch (_: Throwable) {}
            hasHomeTexture = false
        }

        private fun loadStandbyThumbnailIntoStaticTexture(): Bitmap? {
            return try {
                val thumbFile = File(filesDir, DEFAULT_WALLPAPER_VIDEO_THUMB_NAME)
                val pngFile = File(filesDir, "default_wallpaper.png")
                val jpgFile = File(filesDir, "default_wallpaper.jpg")
                val file = when {
                    thumbFile.exists() -> thumbFile
                    pngFile.exists() -> pngFile
                    jpgFile.exists() -> jpgFile
                    else -> null
                } ?: return null
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                    inScaled = false
                }
                BitmapFactory.decodeFile(file.absolutePath, options)
            } catch (_: Throwable) {
                null
            }
        }

        private fun showDefaultStaticWallpaperOnly() {
            pendingStandbyVideo = false
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            try {
                val pngFile = File(filesDir, "default_wallpaper.png")
                val jpgFile = File(filesDir, "default_wallpaper.jpg")
                val thumbFile = File(filesDir, DEFAULT_WALLPAPER_VIDEO_THUMB_NAME)
                val file = when {
                    pngFile.exists() -> pngFile
                    jpgFile.exists() -> jpgFile
                    thumbFile.exists() -> thumbFile
                    else -> null
                }

                if (file != null && file.exists()) {
                    val options = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inScaled = false
                    }
                    val raw = BitmapFactory.decodeFile(file.absolutePath, options)
                    if (raw != null) {
                        uploadStaticBitmapToOpenGL(raw, isDefaultFullWallpaper = true)
                        syncLockAndHomeState()
                        return
                    }
                }
            } catch (_: Throwable) {}
            val enteringHomeOverrideNoLockFile = !isPreview &&
                    !(keyguardManager?.isKeyguardLocked ?: false) &&
                    (lockscreenOnlyMode ||
                            (homeUseAlbumBlur && hasCustomHomeBlurWallpaper()) ||
                            (!homeUseAlbumBlur && hasCustomHomeCoverWallpaper()))
            val keepHomeVideoRunning = (activeVideoRole == VIDEO_ROLE_HOME && enteringHomeOverrideNoLockFile && resolveActiveHomeVideo() != null)
            val shouldFadeToHomeOnly = isEngineVisible &&
                    hasRenderedAtLeastOneFrame &&
                    enteringHomeOverrideNoLockFile &&
                    !keepHomeVideoRunning &&
                    hasHomeTexture &&
                    (displayMode == 1 || displayMode == 2)
            if (shouldFadeToHomeOnly) {
                capturePreviousFrameSnapshot()
            }
            if (!keepHomeVideoRunning) {
                stopActiveVideoPlayback(clearHomeFrame = true)
            }
            hasValidBlurTexture = false
            hasValidHomeBlurTexture = false
            hasValidFarBlurTexture = false
            pendingVideoCrossfade = false
            currentPlayingM3u8Url = null
            displayMode = 0
            hasStaticTexture = false
            updateGyroRegistration()
            if (enteringHomeOverrideNoLockFile && hasHomeTexture) {
                homeFadeAnimator?.cancel()
                wasOnHomeScreen = true
                homeTransitionAlpha = 1f
                if (shouldFadeToHomeOnly && hasPrevFrameSnapshot) {
                    trackTransitionAlpha = 0f
                    drawFrame(updateTex = false, forceBlurPass = false)
                    startTrackCrossfade()
                } else {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
                val homeVid = resolveActiveHomeVideo()
                if (homeVid != null && isEngineVisible && !isBatterySaverActive()) {
                    startHomeVideoPlayback(homeVid)
                }
            } else {
                syncLockAndHomeState()
                if (!keepHomeVideoRunning) {
                    drawInitialBackground()
                }
            }
        }

        private fun startStandbyVideoPlayback(video: CachedLocalVideo, forceRestart: Boolean = false) {
            val filePath = video.path
            val fileModMs = video.modifiedMs
            if (!forceRestart &&
                activeVideoRole == VIDEO_ROLE_STANDBY &&
                displayMode == 3 &&
                currentLocalVideoPath == filePath &&
                currentLocalVideoModifiedMs == fileModMs &&
                (hasVideoFrame || awaitingFirstVideoFrame)
            ) {
                if (isEngineVisible && !isBatterySaverActive() && !shouldShowHomeStaticOverride() && !awaitingFirstVideoFrame && exoPlayer?.isPlaying == false) {
                    exoPlayer?.play()
                }
                return
            }

            // No Modo Economia de Bateria, exibe a miniatura estática do 1º frame sem acordar o MediaCodec
            if (isBatterySaverActive()) {
                val thumbBmp = loadStandbyThumbnailIntoStaticTexture()
                if (thumbBmp != null) {
                    uploadStaticBitmapToOpenGL(thumbBmp, isDefaultFullWallpaper = true)
                    syncLockAndHomeState()
                    return
                }
            }

            // Com a tela apagada, carrega apenas a miniatura na textura estática e adia o decodificador até acender
            if (!isEngineVisible) {
                val thumbBmp = loadStandbyThumbnailIntoStaticTexture()
                if (thumbBmp != null) {
                    uploadStaticBitmapToOpenGL(thumbBmp, isDefaultFullWallpaper = true)
                }
                pendingStandbyVideo = true
                exoPlayer?.pause()
                return
            }

            // Se estamos na Tela Inicial com override ativo (Foto Fixa, ou Difusão / Com Capa com mídia própria da Home),
            // prepara apenas o thumbnail de fallback do Bloqueio e faz transição direta para o papel de parede da Home
            val enteringHomeStandbyOverride = !isPreview &&
                    !(keyguardManager?.isKeyguardLocked ?: false) &&
                    (lockscreenOnlyMode ||
                            (homeUseAlbumBlur && hasCustomHomeBlurWallpaper()) ||
                            (!homeUseAlbumBlur && hasCustomHomeCoverWallpaper()))
            if (enteringHomeStandbyOverride) {
                val keepHomeVidRunning = (activeVideoRole == VIDEO_ROLE_HOME && homeTransitionAlpha >= 0.999f)
                val shouldFadeDirect = isEngineVisible &&
                        hasRenderedAtLeastOneFrame &&
                        !keepHomeVidRunning &&
                        !(lockscreenOnlyMode && homeTransitionAlpha >= 0.999f) &&
                        (displayMode == 1 || displayMode == 2)
                if (shouldFadeDirect) {
                    capturePreviousFrameSnapshot()
                }
                if (!keepHomeVidRunning) {
                    stopActiveVideoPlayback(clearHomeFrame = true)
                }
                val thumbBmp = loadStandbyThumbnailIntoStaticTexture()
                if (thumbBmp != null && eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
                    try {
                        if (EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                            currentStaticWidth = thumbBmp.width.coerceAtLeast(1)
                            currentStaticHeight = thumbBmp.height.coerceAtLeast(1)
                            hasStaticTexture = true
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, thumbBmp, 0)
                        }
                    } catch (_: Throwable) {}
                }
                displayMode = 0
                hasValidBlurTexture = false
                hasValidHomeBlurTexture = false
                hasValidFarBlurTexture = false
                pendingVideoCrossfade = false
                currentPlayingM3u8Url = null
                pendingStandbyVideo = true
                homeFadeAnimator?.cancel()
                wasOnHomeScreen = true
                homeTransitionAlpha = 1f
                updateGyroRegistration()
                if (shouldFadeDirect && hasPrevFrameSnapshot) {
                    trackTransitionAlpha = 0f
                    drawFrame(updateTex = false, forceBlurPass = false)
                    startTrackCrossfade()
                } else {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
                val homeVid = resolveActiveHomeVideo()
                if (homeVid != null && isEngineVisible && !isBatterySaverActive()) {
                    startHomeVideoPlayback(homeVid)
                }
                return
            }

            // Captura o snapshot da capa atual ANTES de sobrescrever staticTextureId com a miniatura do vídeo de espera
            val shouldFade = hasRenderedAtLeastOneFrame &&
                    !(lockscreenOnlyMode && homeTransitionAlpha >= 0.999f)
            if (shouldFade) {
                capturePreviousFrameSnapshot()
                pendingVideoCrossfade = hasPrevFrameSnapshot
                if (pendingVideoCrossfade) {
                    trackTransitionAlpha = 0f
                }
            } else {
                pendingVideoCrossfade = false
                hasPrevFrameSnapshot = false
                trackTransitionAlpha = 1f
            }

            // Carrega a miniatura do 1º frame na textura estática para evitar frame preto durante startup do codec
            val thumbBmp = loadStandbyThumbnailIntoStaticTexture()
            if (thumbBmp != null && eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
                try {
                    if (EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                        currentStaticWidth = thumbBmp.width.coerceAtLeast(1)
                        currentStaticHeight = thumbBmp.height.coerceAtLeast(1)
                        hasStaticTexture = true
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, thumbBmp, 0)
                    }
                } catch (_: Throwable) {}
            }

            resetVideoStallWatchdog()
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            hasValidBlurTexture = false
            hasValidHomeBlurTexture = false
            hasValidFarBlurTexture = false
            pendingM3u8Url = null
            currentPlayingM3u8Url = null
            pendingStandbyVideo = false
            activeVideoRole = VIDEO_ROLE_STANDBY
            awaitingFirstVideoFrame = true
            hasHomeVideoFrame = false
            currentLocalVideoPath = filePath
            currentLocalVideoModifiedMs = fileModMs
            displayMode = 3
            hasVideoFrame = false
            homeFadeAnimator?.cancel()
            wasOnHomeScreen = false
            homeTransitionAlpha = 0f
            updateGyroRegistration()

            try {
                // Usa ProgressiveMediaSource local (DefaultDataSource) para NÃO gravar nada no SimpleCache de 175 MB
                val localDataSourceFactory = DefaultDataSource.Factory(this@BlurVideoWallpaperService)
                val localMediaSource = ProgressiveMediaSource.Factory(localDataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.fromFile(video.file)))

                ensurePlayerInitialized()
                exoPlayer?.apply {
                    stop()
                    setMediaSource(localMediaSource)
                    prepare()
                    playWhenReady = isEngineVisible && !isBatterySaverActive() && !shouldShowHomeStaticOverride()
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao iniciar vídeo de espera local", e)
                showDefaultStaticWallpaperOnly()
            }
        }

        private fun showDefaultWallpaper(forceRestartStandbyVideo: Boolean = false) {
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            val standbyVideo = getValidStandbyVideo()
            if (standbyVideo != null) {
                startStandbyVideoPlayback(standbyVideo, forceRestart = forceRestartStandbyVideo)
                return
            }
            showDefaultStaticWallpaperOnly()
        }

        private fun uploadStaticBitmapToOpenGL(bitmap: Bitmap, isDefaultFullWallpaper: Boolean) {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            try {
                if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return

                // Se estamos na Tela Inicial reproduzindo o vídeo exclusivo da Home (em "Apenas Tela de Bloqueio"
                // ou em espera do modo Difusão), atualiza a textura de fundo sem interromper o vídeo da Home!
                val preserveHomeVideo = (activeVideoRole == VIDEO_ROLE_HOME) &&
                        homeTransitionAlpha >= 0.999f &&
                        shouldShowHomeStaticOverride() &&
                        (lockscreenOnlyMode || (isDefaultFullWallpaper && resolveActiveHomeVideo() != null))

                val allowFadeForThisUpload = isDefaultFullWallpaper || !hasTransitionedForCurrentTrack
                val shouldFade = isEngineVisible &&
                        hasRenderedAtLeastOneFrame &&
                        !preserveHomeVideo &&
                        !(lockscreenOnlyMode && homeTransitionAlpha >= 0.999f) &&
                        allowFadeForThisUpload
                if (shouldFade) {
                    capturePreviousFrameSnapshot()
                }
                pendingVideoCrossfade = false

                if (!preserveHomeVideo) {
                    // Para e limpa o ExoPlayer + marca VIDEO_ROLE_NONE para descartar qualquer frame
                    // enfileirado do vídeo de espera no SurfaceTexture (evita congelar vídeo como capa!)
                    stopActiveVideoPlayback(clearHomeFrame = true)
                    pendingStandbyVideo = false
                    currentPlayingM3u8Url = null
                } else {
                    pendingM3u8Url = null
                    currentPlayingM3u8Url = null
                }

                currentStaticWidth = bitmap.width.coerceAtLeast(1)
                currentStaticHeight = bitmap.height.coerceAtLeast(1)

                displayMode = if (isDefaultFullWallpaper) 0 else 1
                hasStaticTexture = true
                if (!isDefaultFullWallpaper) {
                    pendingDynamicMetadataColor = ArtworkFetcher.extractReadableCoverAccentColor(bitmap)
                    hasDynamicMetadataColorForCurrentTrack = true
                    pendingVibrantHaloColor = extractVibrantHaloColorFromBitmap(bitmap)
                    hasVibrantHaloColorForCurrentTrack = true
                    pendingText3Colors = extractText3ColorPaletteFromBitmap(bitmap)
                    hasText3ColorsForCurrentTrack = true
                    hasSampledBgLumaForCurrentTrack = false
                    pendingOrbColors = ArtworkFetcher.extractOrbPaletteFromBitmap(bitmap)
                    hasOrbPaletteForCurrentTrack = true
                    commitPendingTrackMetadata(markDynamicColorFinal = true)
                }
                if (isDefaultFullWallpaper || preserveHomeVideo) {
                    hasValidBlurTexture = false
                    hasValidHomeBlurTexture = false
                    hasValidFarBlurTexture = false
                }

                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)

                val enterHomeStandbyDirectly = isDefaultFullWallpaper && !preserveHomeVideo && shouldShowHomeStaticOverride()
                if (enterHomeStandbyDirectly) {
                    homeFadeAnimator?.cancel()
                    wasOnHomeScreen = true
                    homeTransitionAlpha = 1f
                } else if (!isDefaultFullWallpaper && !lockscreenOnlyMode && !homeUseAlbumBlur) {
                    // Ao iniciar música na Tela Inicial no modo Com Capa, limpa o estado de espera da Home
                    // antes do crossfade para evitar fade duplicado ou corte seco de effectiveHomeAlpha
                    homeFadeAnimator?.cancel()
                    wasOnHomeScreen = false
                    homeTransitionAlpha = 0f
                }

                updateGyroRegistration()
                if (!isDefaultFullWallpaper && !preserveHomeVideo) {
                    syncLockAndHomeState()
                }

                if (preserveHomeVideo) {
                    updateAnimationLoopState(resetZoomPhase = true)
                    return
                }

                if (shouldFade && hasPrevFrameSnapshot) {
                    if (!isDefaultFullWallpaper) {
                        hasTransitionedForCurrentTrack = true
                    }
                    trackTransitionAlpha = 0f
                    drawFrame(updateTex = false, forceBlurPass = !isDefaultFullWallpaper)
                    startTrackCrossfade()
                } else {
                    if (!isDefaultFullWallpaper && isEngineVisible) {
                        hasTransitionedForCurrentTrack = true
                    }
                    // Se já há uma transição em andamento para a mesma faixa, preserva trackTransitionAlpha
                    // e fboPrevFrameId para atualizar a textura silenciosamente sem piscar ou reiniciar.
                    if (trackFadeAnimator?.isRunning != true) {
                        trackTransitionAlpha = 1f
                    }
                    drawFrame(updateTex = false, forceBlurPass = !isDefaultFullWallpaper)
                }
                if (enterHomeStandbyDirectly) {
                    val homeVid = resolveActiveHomeVideo()
                    if (homeVid != null && isEngineVisible && !isBatterySaverActive()) {
                        startHomeVideoPlayback(homeVid)
                    }
                }
                updateAnimationLoopState(resetZoomPhase = true)
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro no uploadStaticBitmapToOpenGL", e)
            }
        }

        private fun startTrackCrossfade() {
            if (!hasPrevFrameSnapshot || !isEngineVisible) {
                trackTransitionAlpha = 1f
                hasPrevFrameSnapshot = false
                drawFrame(updateTex = false)
                return
            }
            activeTrackTransitionStyle = if (userTrackTransitionRandom) {
                val chosen = (0..7).filter { it != lastRandomTransitionStyle }.random()
                lastRandomTransitionStyle = chosen
                chosen
            } else {
                trackTransitionStyle
            }
            trackFadeAnimator?.cancel()
            trackTransitionAlpha = 0f
            var lastTrackFadeDrawMs = 0L
            trackFadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = getTrackTransitionDurationMs(activeTrackTransitionStyle)
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    trackTransitionAlpha = anim.animatedValue as Float
                    val isBoundary = trackTransitionAlpha >= 0.999f || trackTransitionAlpha <= 0.001f
                    if (trackTransitionAlpha >= 0.999f) {
                        trackTransitionAlpha = 1f
                        hasPrevFrameSnapshot = false
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (isBoundary || (now - lastTrackFadeDrawMs) >= getAnimationFrameIntervalMs()) {
                        lastTrackFadeDrawMs = now
                        drawFrame(updateTex = false)
                    }
                }
                start()
            }
        }

        @OptIn(UnstableApi::class)
        private fun initPlayer() {
            exoPlayer?.release()

            val isTablet = resources.configuration.smallestScreenWidthDp >= 600
            val maxVideoW = if (isTablet) 1440 else 1080
            val maxVideoH = if (isTablet) 1920 else 1440
            val maxVideoBitrate = if (isTablet) 7_500_000 else 4_500_000

            val trackSelector = DefaultTrackSelector(this@BlurVideoWallpaperService).apply {
                setParameters(
                    buildUponParameters()
                        .setMaxVideoSize(maxVideoW, maxVideoH)
                        .setMaxVideoBitrate(maxVideoBitrate)
                        .setExceedVideoConstraintsIfNecessary(true)
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                )
            }

            // Back-buffer de 30s na RAM mantém o loop inteiro na memória com rebuffer rápido (1s)
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(10_000, 20_000, 500, 1_000)
                .setBackBuffer(30_000, true)
                .build()

            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0")
                .setConnectTimeoutMs(8_000)
                .setReadTimeoutMs(8_000)
                .setAllowCrossProtocolRedirects(true)

            val videoCache = getOrCreateVideoCache()
            val dataSourceFactory = if (videoCache != null) {
                CacheDataSource.Factory()
                    .setCache(videoCache)
                    .setUpstreamDataSourceFactory(httpFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            } else {
                httpFactory
            }

            val mediaSourceFactory = DefaultMediaSourceFactory(this@BlurVideoWallpaperService)
                .setDataSourceFactory(dataSourceFactory)

            exoPlayer = ExoPlayer.Builder(this@BlurVideoWallpaperService)
                .setTrackSelector(trackSelector)
                .setLoadControl(loadControl)
                .setMediaSourceFactory(mediaSourceFactory)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            when (playbackState) {
                                Player.STATE_BUFFERING -> {
                                    if (exoBufferingSinceMs == 0L) {
                                        exoBufferingSinceMs = SystemClock.elapsedRealtime()
                                    }
                                }
                                Player.STATE_READY -> {
                                    exoBufferingSinceMs = 0L
                                }
                            }
                        }

                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                val pixelRatio = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
                                currentVideoWidth = (videoSize.width * pixelRatio).toInt().coerceAtLeast(1)
                                currentVideoHeight = videoSize.height
                            }
                        }

                        override fun onRenderedFirstFrame() {
                            val role = activeVideoRole
                            if (role == VIDEO_ROLE_NONE) return
                            awaitingFirstVideoFrame = false

                            if (role == VIDEO_ROLE_HOME) {
                                hasHomeVideoFrame = true
                                drawFrame(updateTex = true, forceBlurPass = false)
                                if (!isEngineVisible || homeTransitionAlpha < 0.999f || isBatterySaverActive()) {
                                    exoPlayer?.pause()
                                }
                                return
                            }

                            val standbyMode = (role == VIDEO_ROLE_STANDBY)
                            displayMode = if (standbyMode) 3 else 2
                            hasVideoFrame = true
                            if (!standbyMode) {
                                hasUpdatedCoverForCurrentTrack = true
                                hasAppliedOnlineCoverToGl = true
                                hasDynamicMetadataColorForCurrentTrack = false
                                hasVideoDynamicColorExtractedForCurrentTrack = false
                                hasVibrantHaloColorForCurrentTrack = false
                                hasVideoVibrantHaloColorExtractedForCurrentTrack = false
                                hasText3ColorsForCurrentTrack = false
                                hasVideoText3ColorsExtractedForCurrentTrack = false
                                hasSampledBgLumaForCurrentTrack = false
                                commitPendingTrackMetadata(markDynamicColorFinal = false)
                            }
                            if (!standbyMode && !lockscreenOnlyMode && !homeUseAlbumBlur) {
                                homeFadeAnimator?.cancel()
                                wasOnHomeScreen = false
                                homeTransitionAlpha = 0f
                            }
                            stopAnimationLoop()
                            currentStaticZoom = 1.0f
                            staticZoomPhaseMs = 0L
                            lastVideoEffectTickMs = 0L
                            activeCoverFluidMix = getTargetCoverFluidMixFor(shouldUseHomeTopOffset(), displayMode)
                            updateGyroRegistration()
                            syncLockAndHomeState()
                            val triggerFade = isEngineVisible &&
                                    pendingVideoCrossfade &&
                                    hasPrevFrameSnapshot &&
                                    (standbyMode || !hasTransitionedForCurrentTrack)
                            pendingVideoCrossfade = false
                            if (!standbyMode && isEngineVisible) {
                                hasTransitionedForCurrentTrack = true
                            }
                            if (triggerFade) {
                                trackTransitionAlpha = 0f
                            }
                            drawFrame(updateTex = true, forceBlurPass = !standbyMode)
                            if (triggerFade) {
                                startTrackCrossfade()
                            }
                            updateAnimationLoopState()
                            if (!isEngineVisible || computeEffectiveHomeAlpha() >= 1f || isBatterySaverActive() || (!standbyMode && shouldFreezeMusicVideoForPause())) {
                                exoPlayer?.pause()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            Log.e("BlurWallpaper", "Erro no ExoPlayer: ${error.message}", error)
                            val failedRole = activeVideoRole
                            if (failedRole == VIDEO_ROLE_HOME) {
                                if (currentLocalVideoPath.isNotEmpty()) {
                                    failedLocalVideoSignature = "$currentLocalVideoPath|$currentLocalVideoModifiedMs"
                                }
                                stopActiveVideoPlayback(clearHomeFrame = true)
                                drawFrame(updateTex = false)
                                return
                            }
                            if (failedRole == VIDEO_ROLE_STANDBY) {
                                if (currentLocalVideoPath.isNotEmpty()) {
                                    failedLocalVideoSignature = "$currentLocalVideoPath|$currentLocalVideoModifiedMs"
                                }
                                stopActiveVideoPlayback(clearHomeFrame = true)
                                pendingStandbyVideo = false
                                showDefaultStaticWallpaperOnly()
                                return
                            }
                            val failedTrackKey = currentTrackKey
                            val failedGen = searchGeneration
                            val failedWasSpotify = isPlayingSpotifyCanvas
                            val failedWasCachedSpotify = isCurrentSpotifyVideoFromCache
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            currentPlayingM3u8Url = null
                            isPlayingSpotifyCanvas = false
                            isCurrentSpotifyVideoFromCache = false
                            isUsingOnlineCover = false
                            hasAppliedOnlineCoverToGl = false

                            if (failedWasSpotify && failedTrackKey.isNotEmpty()) {
                                SpotifyCanvasClient.removeTrackFromCache(failedTrackKey, this@BlurVideoWallpaperService)
                                val parts = failedTrackKey.split("|", limit = 3)
                                val fArtist = parts.getOrElse(0) { "" }
                                val fAlbum = parts.getOrElse(1) { "" }
                                val fTitle = parts.getOrElse(2) { "" }

                                // Se o link do Canvas veio do cache (ex.: URL expirada), invalida só esta entrada e rebusca 1 única vez
                                if (failedWasCachedSpotify &&
                                    !spotifyRetriedExpiredCacheForTrack &&
                                    !offlineOnlyMode &&
                                    !isDeviceOffline()
                                ) {
                                    spotifyRetriedExpiredCacheForTrack = true
                                    spotifyFailedForCurrentTrack = false
                                    saveAndBroadcastDebugMetadata(status = "🔄 Spotify Canvas cache expired -> Refreshing...")
                                    fetchCoverForTrack(failedTrackKey, fArtist, fAlbum, fTitle, lastAttemptedArtUriForTrack, failedGen, retryStage = 1)
                                    return
                                }

                                spotifyFailedForCurrentTrack = true
                                if (spotifyCanvasPriority == SpotifyPreferences.PRIORITY_PRIORITIZE_SPOTIFY &&
                                    !offlineOnlyMode &&
                                    !isDeviceOffline()
                                ) {
                                    saveAndBroadcastDebugMetadata(status = "⚠️ Spotify Canvas failed -> Trying Apple / Static...")
                                    fetchCoverForTrack(failedTrackKey, fArtist, fAlbum, fTitle, lastAttemptedArtUriForTrack, failedGen, retryStage = 1)
                                    return
                                }
                            }

                            if (searchMode == 1) {
                                tripSlowNetworkCircuit()
                            }

                            if (failedTrackKey.isNotEmpty()) {
                                saveAndBroadcastDebugMetadata(
                                    status = if (searchMode == 1) {
                                        "📶 Auto Mode (Stream Blocked/Failed -> Local Cover)"
                                    } else {
                                        "⚠️ Stream Error -> Local Cover"
                                    }
                                )
                                if (!hasUpdatedCoverForCurrentTrack || displayMode == 2) {
                                    hasUpdatedCoverForCurrentTrack = false
                                    stalePreviousTrackSignature = 0
                                    val cachedStatic = artworkResolver.getCachedStaticCover(failedTrackKey)
                                    if (cachedStatic != null) {
                                        isUsingOnlineCover = true
                                        hasUpdatedCoverForCurrentTrack = true
                                        hasAppliedOnlineCoverToGl = true
                                        updateCoverColorsForPixelLockscreen(cachedStatic)
                                        uploadStaticBitmapToOpenGL(cachedStatic, isDefaultFullWallpaper = false)
                                    } else {
                                        checkCurrentMusic()
                                        if (!hasUpdatedCoverForCurrentTrack) {
                                            loadDiskStaticWhileHidden(failedTrackKey, failedGen)
                                        }
                                    }
                                }
                            }
                        }
                    })
                    setVideoSurface(decoderSurface)
                }
        }

        // =========================================================================
        // MOTOR DE MATCHING E RANKING DE EDIÇÕES / VERSÕES
        // =========================================================================


        private fun fetchCoverForTrack(
            trackKey: String,
            artist: String,
            album: String,
            title: String,
            artUri: String,
            generation: Int,
            retryStage: Int = 0,
            preResolveOnly: Boolean = false
        ) {
            isSearchInProgress = true
            val blockAnimated = shouldBlockAnimatedForNetwork()
            val autoSlowOfflineStart = isAutoSlowOfflineActive()
            val canUseSpotifyForFetch = spotifyCanvasEnabled &&
                    !blockAnimated &&
                    !autoSlowOfflineStart &&
                    !isDeviceOffline() &&
                    !spotifyFailedForCurrentTrack &&
                    SpotifyPreferences.hasSpDcCookie(this@BlurVideoWallpaperService)
            val prioritizeSpotifyForFetch = canUseSpotifyForFetch &&
                    spotifyCanvasPriority == SpotifyPreferences.PRIORITY_PRIORITIZE_SPOTIFY

            val request = ArtworkResolveRequest(
                trackKey = trackKey,
                artist = artist,
                album = album,
                title = title,
                artUri = artUri,
                generation = generation,
                retryStage = retryStage,
                preResolveOnly = preResolveOnly,
                blockAnimated = blockAnimated,
                autoSlowOfflineStart = autoSlowOfflineStart,
                canUseSpotifyForFetch = canUseSpotifyForFetch,
                prioritizeSpotifyForFetch = prioritizeSpotifyForFetch,
                shouldPreferSquareArtwork = shouldPreferSquareArtwork(),
                animatedCoversMode = animatedCoversMode,
                searchMode = searchMode
            )

            artworkResolver.fetchCoverForTrackAsync(
                request = request,
                networkPolicy = networkPolicy,
                isStillCurrent = { generation == searchGeneration && !offlineOnlyMode },
                isEngineVisibleNow = { isEngineVisible },
                isAutoSlowOfflineNow = { isAutoSlowOfflineActive() },
                getLastAnyHttpResponseMs = { lastAnyHttpResponseRealtimeMs },
                onTripSlowNetworkCircuit = { tripSlowNetworkCircuit() },
                onDiskStaticFallbackImmediate = { diskStatic ->
                    if (generation != searchGeneration || offlineOnlyMode || !isEngineVisible) return@fetchCoverForTrackAsync
                    if (displayMode != 2) {
                        hasUpdatedCoverForCurrentTrack = true
                        updateCoverColorsForPixelLockscreen(diskStatic)
                        uploadStaticBitmapToOpenGL(diskStatic, isDefaultFullWallpaper = false)
                    }
                },
                onEnsureHdStatic = { ampStaticHint, itunesHint ->
                    ensureHdStaticCoverCachedAsync(
                        trackKey = trackKey,
                        artist = artist,
                        album = album,
                        title = title,
                        generation = generation,
                        ampStaticHint = ampStaticHint,
                        itunesHint = itunesHint
                    )
                },
                onStaticCoverSavedToDisk = {
                    if (generation == searchGeneration && currentTrackKey == trackKey) {
                        broadcastCoverCacheUpdated()
                    }
                },
                onOutcome = { outcome ->
                    isSearchInProgress = false
                    if (generation != searchGeneration || offlineOnlyMode) return@fetchCoverForTrackAsync
                    when (outcome) {
                        is ArtworkResolveOutcome.DiskStaticHit -> {
                            isUsingOnlineCover = true
                            cancelDelayedVerifications()
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = outcome.status
                            )
                            if (isEngineVisible) {
                                hasUpdatedCoverForCurrentTrack = true
                                hasAppliedOnlineCoverToGl = true
                                updateCoverColorsForPixelLockscreen(outcome.bitmap)
                                uploadStaticBitmapToOpenGL(outcome.bitmap, isDefaultFullWallpaper = false)
                            }
                        }
                        is ArtworkResolveOutcome.AutoSlowOffline -> {
                            isUsingOnlineCover = false
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = outcome.status
                            )
                            if (outcome.uriBitmap != null) {
                                hasUpdatedCoverForCurrentTrack = true
                                updateCoverColorsForPixelLockscreen(outcome.uriBitmap)
                                uploadStaticBitmapToOpenGL(outcome.uriBitmap, isDefaultFullWallpaper = false)
                            } else {
                                checkCurrentMusic()
                            }
                        }
                        is ArtworkResolveOutcome.SpotifyCanvasFound -> {
                            cancelDelayedVerifications()
                            if (!isEngineVisible) {
                                pendingM3u8Url = outcome.canvasUrl
                                pendingVideoIsSpotifyCanvas = true
                                pendingVideoFromSpotifyCache = outcome.fromSpotifyCache
                                pendingVideoAllowCrossfade = true
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = outcome.primaryArtist,
                                    parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                    parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                    status = "✅ Spotify Canvas (${outcome.modeLabel} • Ready)"
                                )
                                return@fetchCoverForTrackAsync
                            }
                            isUsingOnlineCover = true
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = "✅ Spotify Canvas (${outcome.modeLabel})"
                            )
                            startVideoPlayback(
                                outcome.canvasUrl,
                                isSpotifyCanvas = true,
                                fromSpotifyCache = outcome.fromSpotifyCache
                            )
                        }
                        is ArtworkResolveOutcome.AppleAnimatedFound -> {
                            val selectedUrl = resolvePreferredM3u8Url(outcome.variants) ?: return@fetchCoverForTrackAsync
                            cancelDelayedVerifications()
                            val aspectLabel = if (selectedUrl == outcome.variants.squareUrl) "1:1" else "3:4"
                            if (!isEngineVisible) {
                                pendingM3u8Url = selectedUrl
                                pendingVideoIsSpotifyCanvas = false
                                pendingVideoFromSpotifyCache = false
                                pendingVideoAllowCrossfade = true
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = outcome.primaryArtist,
                                    parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                    parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                    status = "✅ Animated $aspectLabel (${outcome.sourceLabel} • Ready)"
                                )
                                return@fetchCoverForTrackAsync
                            }
                            isUsingOnlineCover = true
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = "✅ Animated $aspectLabel (${outcome.sourceLabel})"
                            )
                            startVideoPlayback(selectedUrl)
                        }
                        is ArtworkResolveOutcome.OnlineStaticFound -> {
                            isUsingOnlineCover = true
                            cancelDelayedVerifications()
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = outcome.status
                            )
                            if (isEngineVisible) {
                                hasUpdatedCoverForCurrentTrack = true
                                hasAppliedOnlineCoverToGl = true
                                updateCoverColorsForPixelLockscreen(outcome.bitmap)
                                uploadStaticBitmapToOpenGL(outcome.bitmap, isDefaultFullWallpaper = false)
                            }
                        }
                        is ArtworkResolveOutcome.FallbackOnly -> {
                            isUsingOnlineCover = false
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = outcome.primaryArtist,
                                parsedAlbum = album.ifEmpty { outcome.cleanAlbum },
                                parsedTitle = title.ifEmpty { outcome.cleanTitle },
                                status = outcome.status
                            )
                            checkCurrentMusic()
                            if (outcome.retryStage >= 2 && !hasUpdatedCoverForCurrentTrack) {
                                showDefaultWallpaper()
                            }
                        }
                        is ArtworkResolveOutcome.Failed -> Unit
                    }
                }
            )
        }

        private fun releasePlayer() {
            exoPlayer?.release()
            exoPlayer = null
            decoderSurface?.release()
            decoderSurface = null
            videoSurfaceTexture?.release()
            videoSurfaceTexture = null
            hasVideoFrame = false
            hasPendingSurfaceFrame = false
        }

        override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
            if (!isEngineVisible) {
                hasPendingSurfaceFrame = true
                exoPlayer?.pause()
                drainPendingSurfaceFrameIfNeeded()
                return
            }
            val role = activeVideoRole
            // Descarta qualquer frame residual do SurfaceTexture quando o player já foi parado
            // ou enquanto aguarda o primeiro frame real de um novo vídeo (evita congelar vídeo de espera como capa).
            if (role == VIDEO_ROLE_NONE) {
                hasPendingSurfaceFrame = true
                drainPendingSurfaceFrameIfNeeded()
                return
            }
            if (awaitingFirstVideoFrame) {
                hasPendingSurfaceFrame = true
                return
            }

            if (role == VIDEO_ROLE_HOME) {
                if (homeTransitionAlpha < 0.999f || isBatterySaverActive()) {
                    hasPendingSurfaceFrame = true
                    exoPlayer?.pause()
                    return
                }
                hasHomeVideoFrame = true
                drawFrame(updateTex = true)
                return
            }

            val standbyMode = (role == VIDEO_ROLE_STANDBY)
            val targetMode = if (standbyMode) 3 else 2
            hasVideoFrame = true
            if (!standbyMode) {
                hasUpdatedCoverForCurrentTrack = true
            }
            if (displayMode != targetMode) {
                displayMode = targetMode
                stopAnimationLoop()
                currentStaticZoom = 1.0f
            }
            val triggerFade = pendingVideoCrossfade &&
                    hasPrevFrameSnapshot &&
                    (standbyMode || !hasTransitionedForCurrentTrack)
            if (triggerFade) {
                pendingVideoCrossfade = false
                if (!standbyMode) {
                    hasTransitionedForCurrentTrack = true
                }
                trackTransitionAlpha = 0f
            }
            if (computeEffectiveHomeAlpha() >= 1f) {
                if (!standbyMode && homeUseAlbumBlur) {
                    drawFrame(updateTex = true, forceBlurPass = true)
                    if (triggerFade) startTrackCrossfade()
                    updateAnimationLoopState()
                } else {
                    hasPendingSurfaceFrame = true
                }
                exoPlayer?.pause()
                return
            }
            drawFrame(updateTex = true)
            if (triggerFade) {
                startTrackCrossfade()
            }
            if (isBatterySaverActive() || (!standbyMode && shouldFreezeMusicVideoForPause())) {
                exoPlayer?.pause()
            }
        }

        private fun initOpenGL(surface: Surface) {
            vertexBuffer = ByteBuffer.allocateDirect(vertexData.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .put(vertexData)
            vertexBuffer.position(0)

            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
            eglConfig = configs[0]

            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

            val initW = IntArray(1)
            val initH = IntArray(1)
            EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, initW, 0)
            EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, initH, 0)
            if (initW[0] > 0 && initH[0] > 0) {
                surfaceWidth = initW[0]
                surfaceHeight = initH[0]
            }

            val textures = IntArray(12)
            GLES20.glGenTextures(12, textures, 0)

            oesTextureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            staticTextureId = textures[1]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            texPass1Id = textures[2]
            texPass2Id = textures[3]
            homeTextureId = textures[4]
            texPrevFrameId = textures[5]
            texSoftBlurId = textures[6]
            texFarPass1Id = textures[7]
            texFarBlurId = textures[8]
            texHomeBlurId = textures[9]
            metadataTextureId = textures[10]
            lyricsTextureId = textures[11]

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, homeTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, metadataTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lyricsTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val fbos = IntArray(7)
            GLES20.glGenFramebuffers(7, fbos, 0)
            fboPass1Id = fbos[0]
            fboPass2Id = fbos[1]
            fboPrevFrameId = fbos[2]
            fboSoftBlurId = fbos[3]
            fboFarPass1Id = fbos[4]
            fboFarBlurId = fbos[5]
            fboHomeBlurId = fbos[6]

            setupFboTexture(texPass1Id, fboPass1Id, fboWidth, fboHeight)
            setupFboTexture(texPass2Id, fboPass2Id, fboWidth, fboHeight)
            setupFboTexture(texSoftBlurId, fboSoftBlurId, fboWidth, fboHeight)
            setupFboTexture(texHomeBlurId, fboHomeBlurId, fboWidth, fboHeight)
            setupFboTexture(texFarPass1Id, fboFarPass1Id, farFboWidth, farFboHeight)
            setupFboTexture(texFarBlurId, fboFarBlurId, farFboWidth, farFboHeight)
            ensureSnapshotFboSize()
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

            videoSurfaceTexture = SurfaceTexture(oesTextureId).apply {
                setOnFrameAvailableListener(this@BlurVideoEngine, mainHandler)
            }
            decoderSurface = Surface(videoSurfaceTexture)

            pass1Program = WallpaperShaders.createShaderProgram(WallpaperShaders.VERTEX_SHADER, WallpaperShaders.PASS1_HORIZONTAL_BLUR_SHADER)
            pass2Program = WallpaperShaders.createShaderProgram(WallpaperShaders.VERTEX_SHADER, WallpaperShaders.PASS2_VERTICAL_BLUR_SHADER)
            compositeProgram = WallpaperShaders.createShaderProgram(WallpaperShaders.VERTEX_SHADER, WallpaperShaders.COMPOSITE_FRAGMENT_SHADER)
        }

        private fun recreateWindowSurface(surface: Surface?) {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT || eglConfig == null) return
            if (surface == null || !surface.isValid) return
            try {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
                eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, surfaceAttribs, 0)
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao recriar EGLSurface após rotação", e)
            }
        }

        private fun ensureSnapshotFboSize() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE || fboPrevFrameId == 0) return
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return

            val maxSnapDim = 1080
            val maxSurf = max(surfaceWidth, surfaceHeight).coerceAtLeast(1)
            val scale = if (maxSurf > maxSnapDim) maxSnapDim.toFloat() / maxSurf else 1f
            val targetW = (surfaceWidth * scale).toInt().coerceAtLeast(1)
            val targetH = (surfaceHeight * scale).toInt().coerceAtLeast(1)

            if (targetW != snapshotWidth || targetH != snapshotHeight) {
                snapshotWidth = targetW
                snapshotHeight = targetH
                hasPrevFrameSnapshot = false
                setupFboTexture(texPrevFrameId, fboPrevFrameId, snapshotWidth, snapshotHeight)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            }
        }

        private fun setupFboTexture(texId: Int, fboId: Int, w: Int, h: Int) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                w, h, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                texId,
                0
            )
        }

        private fun capturePreviousFrameSnapshot() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE || fboPrevFrameId == 0) return
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
            ensureSnapshotFboSize()
            if (snapshotWidth <= 0 || snapshotHeight <= 0) return

            val effectiveHomeAlpha = computeEffectiveHomeAlpha()
            val canUseAlbumBlurOnHome = homeUseAlbumBlur && hasReadyHomeBlur() && (displayMode == 1 || displayMode == 2)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPrevFrameId)
            GLES20.glViewport(0, 0, snapshotWidth, snapshotHeight)
            GLES20.glClearColor(0.05f, 0.05f, 0.08f, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            renderCompositePass(
                effectiveHomeAlpha = effectiveHomeAlpha,
                canUseAlbumBlurOnHome = canUseAlbumBlurOnHome,
                fadeAlpha = 1f,
                bindPrevSnapshotTex = false
            )

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            hasPrevFrameSnapshot = true
        }

        private fun drawInitialBackground() {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClearColor(0.05f, 0.05f, 0.08f, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        private fun bindQuadAttributes(program: Int) {
            val posHandle = GLES20.glGetAttribLocation(program, "aPosition")
            val texHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)
            vertexBuffer.position(2)
            GLES20.glEnableVertexAttribArray(texHandle)
            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)
        }

        private fun readBoundFarFboPixels(): IntArray? {
            return try {
                val buf = ByteBuffer.allocateDirect(farFboWidth * farFboHeight * 4).order(ByteOrder.nativeOrder())
                GLES20.glReadPixels(0, 0, farFboWidth, farFboHeight, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                buf.position(0)
                val total = farFboWidth * farFboHeight
                val pixels = IntArray(total)
                for (i in 0 until total) {
                    val idx = i * 4
                    val r = buf.get(idx).toInt() and 0xFF
                    val g = buf.get(idx + 1).toInt() and 0xFF
                    val b = buf.get(idx + 2).toInt() and 0xFF
                    pixels[i] = Color.rgb(r, g, b)
                }
                pixels
            } catch (_: Throwable) {
                null
            }
        }

        private fun sampleFromBoundFarFbo(
            sampleDynamicColor: Boolean,
            sampleVibrantHalo: Boolean,
            sampleText3Colors: Boolean,
            sampleOrbPalette: Boolean,
            sampleBgLuma: Boolean,
            effectiveHomeAlpha: Float
        ) {
            val fullPixels = readBoundFarFboPixels() ?: return
            val homeBlend = if (sampleBgLuma) getHomeLyricsBlend(effectiveHomeAlpha) else 0f
            val metaCenterFrac = if (sampleBgLuma) (resolveActiveMetadataVerticalPercent(homeBlend) / 100f) else 0.78f
            val lyrCenterFrac = if (sampleBgLuma) (resolveActiveLyricsVerticalPercent(homeBlend) / 100f) else 0.76f
            val dimFactor = (1f - (userCoverDim + computeNightDimmerFraction()).coerceIn(0f, 0.75f))

            val sample = CoverPaletteExtractor.extractFarFboSample(
                fullPixels = fullPixels,
                fboWidth = farFboWidth,
                fboHeight = farFboHeight,
                sampleDynamicColor = sampleDynamicColor,
                sampleVibrantHalo = sampleVibrantHalo,
                sampleText3Colors = sampleText3Colors,
                sampleOrbPalette = sampleOrbPalette,
                sampleBgLuma = sampleBgLuma,
                metaCenterFrac = metaCenterFrac,
                lyricsCenterFrac = lyrCenterFrac,
                dimFactor = dimFactor
            )

            sample.dynamicColor?.let { extracted ->
                hasDynamicMetadataColorForCurrentTrack = true
                if (displayMode == 2) {
                    hasVideoDynamicColorExtractedForCurrentTrack = true
                }
                if (currentDynamicMetadataColor != extracted) {
                    currentDynamicMetadataColor = extracted
                    metadataTextureDirty = true
                    lyricsTextureDirty = true
                }
            }
            sample.vibrantHaloColor?.let { extractedHalo ->
                hasVibrantHaloColorForCurrentTrack = true
                if (displayMode == 2) {
                    hasVideoVibrantHaloColorExtractedForCurrentTrack = true
                }
                if (currentVibrantHaloColor != extractedHalo) {
                    currentVibrantHaloColor = extractedHalo
                    lyricsOverlayRenderer.clearCache()
                    if (userMetadataGlowMode != 0) metadataTextureDirty = true
                    if (userLyricsGlowMode != 0) lyricsTextureDirty = true
                }
            }
            sample.text3Colors?.let { extractedText3 ->
                currentText3Colors = extractedText3
                hasText3ColorsForCurrentTrack = true
                if (displayMode == 2) {
                    hasVideoText3ColorsExtractedForCurrentTrack = true
                }
            }
            sample.orbColors?.let { extractedOrbs ->
                currentOrbColors = extractedOrbs
                hasOrbPaletteForCurrentTrack = true
            }
            if (sampleBgLuma && sample.metadataBgLuma != null && sample.lyricsBgLuma != null) {
                hasSampledBgLumaForCurrentTrack = true
                if (abs(sample.metadataBgLuma - currentMetadataBgLuma) >= 0.07f) {
                    currentMetadataBgLuma = sample.metadataBgLuma
                    metadataTextureDirty = true
                }
                if (abs(sample.lyricsBgLuma - currentLyricsBgLuma) >= 0.07f) {
                    currentLyricsBgLuma = sample.lyricsBgLuma
                    lyricsTextureDirty = true
                }
            }
            if (sampleVibrantHalo || sampleText3Colors) {
                publishAodState()
            }
        }

        private fun commitPendingTrackMetadata(markDynamicColorFinal: Boolean = true) {
            val nextDynamic = pendingDynamicMetadataColor ?: currentDynamicMetadataColor
            val colorChanged = pendingDynamicMetadataColor != null && currentDynamicMetadataColor != nextDynamic
            val nextHalo = pendingVibrantHaloColor ?: currentVibrantHaloColor
            val haloChanged = pendingVibrantHaloColor != null && currentVibrantHaloColor != nextHalo
            val changed = currentTrackTitle != pendingMetaTitle ||
                    currentTrackArtist != pendingMetaArtist ||
                    currentTrackAlbum != pendingMetaAlbum ||
                    colorChanged ||
                    (haloChanged && userMetadataGlowMode != 0)
            currentTrackTitle = pendingMetaTitle
            currentTrackArtist = pendingMetaArtist
            currentTrackAlbum = pendingMetaAlbum
            if (pendingDynamicMetadataColor != null) {
                currentDynamicMetadataColor = nextDynamic
                if (markDynamicColorFinal) {
                    hasDynamicMetadataColorForCurrentTrack = true
                }
                if (colorChanged) lyricsTextureDirty = true
            }
            if (pendingVibrantHaloColor != null) {
                currentVibrantHaloColor = nextHalo
                if (markDynamicColorFinal) {
                    hasVibrantHaloColorForCurrentTrack = true
                }
                if (haloChanged) {
                    lyricsOverlayRenderer.clearCache()
                    if (userLyricsGlowMode != 0) lyricsTextureDirty = true
                }
            }
            if (pendingText3Colors != null) {
                currentText3Colors = pendingText3Colors!!.copyOf()
                if (markDynamicColorFinal) {
                    hasText3ColorsForCurrentTrack = true
                }
            }
            if (pendingOrbColors != null) {
                currentOrbColors = pendingOrbColors!!.copyOf()
                if (markDynamicColorFinal) {
                    hasOrbPaletteForCurrentTrack = true
                }
            }
            if (changed || (userShowTrackMetadata && !hasMetadataTexture && (currentTrackTitle.isNotBlank() || currentTrackArtist.isNotBlank()))) {
                metadataTextureDirty = true
            }
            publishAodState()
        }



        private fun refreshMetadataTextureIfDirty() {
            renderMetadataBitmapToTexture()
        }

        private fun renderMetadataBitmapToTexture() {
            if (metadataTextureId == 0) {
                hasMetadataTexture = false
                return
            }
            if (!userShowTrackMetadata) {
                hasMetadataTexture = false
                metadataTextureDirty = false
                return
            }
            val targetW = surfaceWidth.coerceIn(320, 2048)
            if (!metadataTextureDirty && hasMetadataTexture && metadataTexWidth == targetW) {
                return
            }
            metadataTextureDirty = false

            val (typefaces, fontLetterSpacing, useUppercase) = LyricsOverlayRenderer.resolveFontSpec(userMetadataFontStyle)
            val (titleTypeface, bodyTypeface) = typefaces
            val rawTitle = currentTrackTitle.trim()
            val rawArtist = currentTrackArtist.trim()
            val rawAlbum = currentTrackAlbum.trim()
            val filteredAlbum = if (rawAlbum.isNotEmpty() && !rawAlbum.equals(rawTitle, ignoreCase = true)) rawAlbum else ""

            val locale = Locale.getDefault()
            val title = if (useUppercase) rawTitle.uppercase(locale) else rawTitle
            val artist = if (useUppercase) rawArtist.uppercase(locale) else rawArtist
            val album = if (useUppercase) filteredAlbum.uppercase(locale) else filteredAlbum

            if (title.isEmpty() && artist.isEmpty() && album.isEmpty()) {
                hasMetadataTexture = false
                return
            }

            try {
                val texScale = targetW.toFloat() / surfaceWidth.coerceAtLeast(1).toFloat()
                val dm = resources.displayMetrics
                val density = dm.density * texScale
                val scale = userMetadataTextSizePercent / 100f
                val titleSp = 17.5f * scale
                val artistSp = 13.5f * scale
                val albumSp = 12f * scale
                val gapScale = scale
                val minGlowMarginDp = when (userMetadataGlowMode) {
                    3 -> 32f
                    2 -> 28f
                    else -> 24f
                }
                val sideMarginPx = (minGlowMarginDp * density).toInt().coerceAtLeast(8)
                val availWidthPx = (targetW - sideMarginPx * 2).coerceAtLeast(64)
                val boxWidthPx = (availWidthPx * (userMetadataWidthPercent / 100f)).toInt().coerceAtLeast(64)
                val padVPx = (8f * density).toInt().coerceAtLeast(4)
                val gapTitleArtistPx = (3f * density * gapScale).toInt().coerceAtLeast(2)
                val gapArtistAlbumPx = (2f * density * gapScale).toInt().coerceAtLeast(1)

                val alignment = when (userMetadataAlignment) {
                    0 -> Layout.Alignment.ALIGN_NORMAL
                    2 -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_CENTER
                }
                val boxLeftPx = when (alignment) {
                    Layout.Alignment.ALIGN_NORMAL -> sideMarginPx
                    Layout.Alignment.ALIGN_OPPOSITE -> targetW - sideMarginPx - boxWidthPx
                    else -> sideMarginPx + (availWidthPx - boxWidthPx) / 2
                }

                // Quando a cor animada do texto está ligada, renderiza glifos em branco puro para o shader GPU colorir com precisão
                val (titleColor, artistColor, albumColor) = if (userMetadataTextColorMode != 0) {
                    Triple(
                        Color.WHITE,
                        Color.argb(228, 255, 255, 255),
                        Color.argb(182, 255, 255, 255)
                    )
                } else {
                    Triple(
                        Color.WHITE,
                        Color.argb(217, 255, 255, 255),
                        Color.argb(166, 255, 255, 255)
                    )
                }

                val bgLuma = currentMetadataBgLuma.coerceIn(0f, 1f)
                val brightBoost = ((bgLuma - 0.42f) / 0.34f).coerceIn(0f, 1f)
                val hasMetaColorGlow = (userMetadataGlowMode != 0)
                // Micro-sombra escura super justa (1.2-2.0 px) quando o halo colorido está ativo para não acinzentar a cor
                val titleShadowRadius = if (hasMetaColorGlow) (1.4f + 0.6f * brightBoost) else (4.5f + 4.5f * brightBoost) * density
                val artistShadowRadius = if (hasMetaColorGlow) (1.3f + 0.5f * brightBoost) else (4.0f + 4.0f * brightBoost) * density
                val albumShadowRadius = if (hasMetaColorGlow) (1.2f + 0.5f * brightBoost) else (3.5f + 3.5f * brightBoost) * density
                val titleShadowDy = if (hasMetaColorGlow) 0.9f else (1.5f + 0.7f * brightBoost) * density
                val artistShadowDy = if (hasMetaColorGlow) 0.8f else (1.2f + 0.6f * brightBoost) * density
                val albumShadowDy = if (hasMetaColorGlow) 0.7f else (1.0f + 0.5f * brightBoost) * density
                val titleShadowAlpha = if (hasMetaColorGlow) (185f + 50f * brightBoost).toInt().coerceIn(0, 235) else (190f + 60f * brightBoost).toInt().coerceIn(0, 250)
                val artistShadowAlpha = if (hasMetaColorGlow) (175f + 50f * brightBoost).toInt().coerceIn(0, 225) else (180f + 65f * brightBoost).toInt().coerceIn(0, 245)
                val albumShadowAlpha = if (hasMetaColorGlow) (160f + 50f * brightBoost).toInt().coerceIn(0, 215) else (165f + 70f * brightBoost).toInt().coerceIn(0, 235)
                val useExtraHalo = !hasMetaColorGlow && brightBoost > 0.25f

                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = titleColor
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, titleSp, dm) * texScale
                    typeface = titleTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(titleShadowRadius, 0f, titleShadowDy, Color.argb(titleShadowAlpha, 0, 0, 0))
                }
                val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = artistColor
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, artistSp, dm) * texScale
                    typeface = bodyTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(artistShadowRadius, 0f, artistShadowDy, Color.argb(artistShadowAlpha, 0, 0, 0))
                }
                val albumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = albumColor
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, albumSp, dm) * texScale
                    typeface = bodyTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(albumShadowRadius, 0f, albumShadowDy, Color.argb(albumShadowAlpha, 0, 0, 0))
                }

                val titleMaxLines = if (userMetadataWidthPercent <= 65) 3 else 2
                val artistMaxLines = if (userMetadataWidthPercent <= 65) 2 else 1
                val titleLayout = if (title.isNotEmpty()) LyricsOverlayRenderer.buildStaticLayout(title, titlePaint, boxWidthPx, alignment, titleMaxLines) else null
                val artistLayout = if (artist.isNotEmpty()) LyricsOverlayRenderer.buildStaticLayout(artist, artistPaint, boxWidthPx, alignment, artistMaxLines) else null
                val albumLayout = if (album.isNotEmpty()) LyricsOverlayRenderer.buildStaticLayout(album, albumPaint, boxWidthPx, alignment, 1) else null

                var contentH = 0
                if (titleLayout != null) contentH += titleLayout.height
                if (artistLayout != null) {
                    if (contentH > 0) contentH += gapTitleArtistPx
                    contentH += artistLayout.height
                }
                if (albumLayout != null) {
                    if (contentH > 0) contentH += gapArtistAlbumPx
                    contentH += albumLayout.height
                }

                if (contentH <= 0) {
                    hasMetadataTexture = false
                    return
                }

                val glowExtraPadVPx = when (userMetadataGlowMode) {
                    3 -> (32f * density).toInt()
                    2 -> (24f * density).toInt()
                    1 -> (16f * density).toInt()
                    else -> 0
                }
                val totalPadVPx = padVPx + glowExtraPadVPx
                val texH = (contentH + totalPadVPx * 2).coerceIn(16, 1440)
                val bmp = Bitmap.createBitmap(targetW, texH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                var drawY = totalPadVPx.toFloat()

                val isMonoCover = isHaloColorMonochrome(currentVibrantHaloColor)
                val monoAtten = if (isMonoCover) 0.50f else 1.0f
                val resolvedMetaHalo = clampVibrantHaloColor(currentVibrantHaloColor, userMetadataGlowMode)
                val haloR = Color.red(resolvedMetaHalo)
                val haloG = Color.green(resolvedMetaHalo)
                val haloB = Color.blue(resolvedMetaHalo)

                fun drawColoredGlowBehind(
                    textStr: String,
                    basePaint: TextPaint,
                    maxLines: Int,
                    yPos: Float,
                    strengthScale: Float
                ) {
                    if (!hasMetaColorGlow || textStr.isEmpty()) return
                    val (outerDp, coreDp, baseOuterA, baseCoreA) = when (userMetadataGlowMode) {
                        1 -> floatArrayOf(9.0f, 3.6f, 118f, 105f)
                        2 -> floatArrayOf(13.0f, 5.0f, 152f, 135f)
                        else -> floatArrayOf(17.5f, 6.2f, 186f, 165f)
                    }
                    val outerRadius = (outerDp * density * strengthScale).coerceAtLeast(1f)
                    val coreRadius = (coreDp * density * strengthScale).coerceAtLeast(1f)
                    val outerAlpha = (baseOuterA * strengthScale * monoAtten).toInt().coerceIn(0, 225)
                    val coreAlpha = (baseCoreA * strengthScale * monoAtten).toInt().coerceIn(0, 210)

                    val glowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                        textSize = basePaint.textSize
                        typeface = basePaint.typeface
                        letterSpacing = basePaint.letterSpacing
                        color = Color.argb(outerAlpha, haloR, haloG, haloB)
                        maskFilter = BlurMaskFilter(outerRadius, BlurMaskFilter.Blur.NORMAL)
                    }
                    val outerLayout = LyricsOverlayRenderer.buildStaticLayout(textStr, glowPaint, boxWidthPx, alignment, maxLines)
                    canvas.save()
                    canvas.translate(boxLeftPx.toFloat(), yPos)
                    // 1. Halo externo suave (sem empilhamento opaco)
                    outerLayout.draw(canvas)
                    // 2. Núcleo interno macio
                    glowPaint.color = Color.argb(coreAlpha, haloR, haloG, haloB)
                    glowPaint.maskFilter = BlurMaskFilter(coreRadius, BlurMaskFilter.Blur.NORMAL)
                    val coreLayout = LyricsOverlayRenderer.buildStaticLayout(textStr, glowPaint, boxWidthPx, alignment, maxLines)
                    coreLayout.draw(canvas)
                    canvas.restore()
                }

                fun drawLayoutWithAdaptiveContrast(layout: StaticLayout, yPos: Float) {
                    canvas.save()
                    canvas.translate(boxLeftPx.toFloat(), yPos)
                    if (useExtraHalo) {
                        layout.draw(canvas)
                    }
                    layout.draw(canvas)
                    canvas.restore()
                }

                if (titleLayout != null) {
                    drawColoredGlowBehind(title, titlePaint, titleMaxLines, drawY, 1.0f)
                    drawLayoutWithAdaptiveContrast(titleLayout, drawY)
                    drawY += titleLayout.height + gapTitleArtistPx
                }
                if (artistLayout != null) {
                    drawColoredGlowBehind(artist, artistPaint, artistMaxLines, drawY, 0.80f)
                    drawLayoutWithAdaptiveContrast(artistLayout, drawY)
                    drawY += artistLayout.height + gapArtistAlbumPx
                }
                if (albumLayout != null) {
                    drawColoredGlowBehind(album, albumPaint, 1, drawY, 0.68f)
                    drawLayoutWithAdaptiveContrast(albumLayout, drawY)
                }

                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, metadataTextureId)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()

                metadataTexWidth = targetW
                metadataTexHeight = texH
                metadataRenderedHeightPx = texH.toFloat() / texScale
                hasMetadataTexture = true
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao renderizar textura de metadados", e)
                hasMetadataTexture = false
            }
        }

        // =========================================================================
        // MOTOR DE LETRAS SINCRONIZADAS (TTML + LRC + 4 FONTES PÚBLICAS + KARAOKÊ)
        // =========================================================================

        private fun cancelLyricsSchedulers() {
            mainHandler.removeCallbacks(nextLineLyricsRunnable)
            lyricsLineFadeAnimator?.cancel()
            lyricsLineFadeAnimator = null
            lyricsLineTransitionProgress = 1f
            lyricsSlideDirection = 1f
            lyricsEnteringFromIntro = false
        }

        private fun resetLyricsState(clearDebug: Boolean = false) {
            lyricsGeneration++
            romanizeGeneration++
            cancelLyricsSchedulers()
            lyricClock.reset(0L)
            rawLoadedLyricsTrackKey = ""
            rawLoadedLyricsEntry = null
            currentLyricsLines = emptyList()
            currentLyricsSourceLabel = ""
            currentLyricsWordSynced = false
            activeLyricLineIndex = -1
            activeSecondaryLyricLineIndex = -1
            lastRenderedLyricsPosMs = -1L
            lyricsOverlayRenderer.clearCache()
            hasLyricsTexture = false
            lyricsTextureDirty = false
            lyricsRenderedHeightPx = 0f
            if (clearDebug) {
                saveAndBroadcastDebugMetadata(lyricsStatus = "")
            }
        }

        private fun shouldTrackLyricsForWallpaperOrAod(): Boolean {
            return userShowSyncedLyrics || aodLockscreenEnabled || AodStateBus.hasActiveObservers()
        }

        private fun publishAodState(forcePlayingState: Boolean? = null) {
            val (anchorPos, anchorTs, speed) = lyricClock.exportAnchor()
            val resolvedPlaying = forcePlayingState
                ?: (!isMusicPlaybackPaused && currentTrackKey.isNotEmpty() && lyricClock.isActivelyPlaying())
            val resolvedTitle = pendingMetaTitle.ifEmpty { currentTrackTitle }
            val resolvedArtist = pendingMetaArtist.ifEmpty { currentTrackArtist }
            val resolvedAlbum = pendingMetaAlbum.ifEmpty { currentTrackAlbum }
            val resolvedHalo = pendingVibrantHaloColor ?: currentVibrantHaloColor
            val resolvedText3 = (pendingText3Colors ?: currentText3Colors).copyOf()
            AodStateBus.publish(
                AodNowPlayingState(
                    trackKey = currentTrackKey,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    album = resolvedAlbum,
                    packageName = currentTrackPackageName,
                    isPlaying = resolvedPlaying,
                    positionMs = anchorPos,
                    positionTimestampElapsedMs = anchorTs,
                    playbackSpeed = speed,
                    lyricsOffsetMs = userLyricsOffsetMs,
                    lines = currentLyricsLines,
                    isWordSynced = currentLyricsWordSynced,
                    vibrantHaloColor = resolvedHalo,
                    text3Colors = resolvedText3,
                    updatedAtElapsedMs = anchorTs
                )
            )
        }

        private fun startOrRestoreLyricsForCurrentTrack() {
            if (!shouldTrackLyricsForWallpaperOrAod() || offlineOnlyMode || currentTrackKey.isEmpty()) return
            val parts = currentTrackKey.split("|", limit = 3)
            val ar = parts.getOrElse(0) { "" }
            val al = parts.getOrElse(1) { "" }
            val ti = parts.getOrElse(2) { "" }
            val ramEntry = lyricsEngine.getFromRam(currentTrackKey)
            if (ramEntry != null) {
                applyLoadedLyricsEntry(currentTrackKey, ramEntry)
                return
            }
            val allowFetchHidden = aodLockscreenEnabled || AodStateBus.hasActiveObservers()
            if ((isEngineVisible || allowFetchHidden) && !isDeviceOffline()) {
                fetchLyricsForTrack(currentTrackKey, ar, al, ti, currentTrackDurationMs)
            } else {
                pendingLyricsTrackKey = currentTrackKey
                pendingLyricsArtist = ar
                pendingLyricsAlbum = al
                pendingLyricsTitle = ti
                pendingLyricsDurationMs = currentTrackDurationMs
            }
        }

        private fun getHomeLyricsBlend(effectiveHomeAlpha: Float): Float {
            if (isPreview) return 0f
            return if (lockscreenOnlyMode || homeUseAlbumBlur) {
                effectiveHomeAlpha.coerceIn(0f, 1f)
            } else {
                activeUnlockedHomeBlend.coerceIn(0f, 1f)
            }
        }

        private fun computeMetadataScreenAlpha(homeBlend: Float): Float {
            if (!userShowTrackMetadata) return 0f
            return when (userMetadataScreenTarget) {
                0 -> (1f - homeBlend).coerceIn(0f, 1f)
                1 -> if (lockscreenOnlyMode) 0f else homeBlend.coerceIn(0f, 1f)
                else -> if (lockscreenOnlyMode) (1f - homeBlend).coerceIn(0f, 1f) else 1f
            }
        }

        private fun resolveActiveMetadataVerticalPercent(homeBlend: Float): Float {
            return when (userMetadataScreenTarget) {
                0 -> userMetadataLockVerticalPercent.toFloat()
                1 -> userMetadataHomeVerticalPercent.toFloat()
                else -> if (lockscreenOnlyMode) {
                    userMetadataLockVerticalPercent.toFloat()
                } else {
                    userMetadataLockVerticalPercent.toFloat() +
                            (userMetadataHomeVerticalPercent - userMetadataLockVerticalPercent).toFloat() * homeBlend
                }
            }
        }

        private fun resolveActiveLyricsVerticalPercent(homeBlend: Float): Float {
            return when (userLyricsScreenTarget) {
                0 -> userLyricsLockVerticalPercent.toFloat()
                1 -> userLyricsHomeVerticalPercent.toFloat()
                else -> if (lockscreenOnlyMode) {
                    userLyricsLockVerticalPercent.toFloat()
                } else {
                    userLyricsLockVerticalPercent.toFloat() +
                            (userLyricsHomeVerticalPercent - userLyricsLockVerticalPercent).toFloat() * homeBlend
                }
            }
        }

        private fun computeLyricsScreenAlpha(homeBlend: Float): Float {
            if (!userShowSyncedLyrics || currentLyricsLines.isEmpty()) return 0f
            return when (userLyricsScreenTarget) {
                0 -> (1f - homeBlend).coerceIn(0f, 1f)
                1 -> if (lockscreenOnlyMode) 0f else homeBlend.coerceIn(0f, 1f)
                else -> if (lockscreenOnlyMode) (1f - homeBlend).coerceIn(0f, 1f) else 1f
            }
        }

        private fun isLyricsVisibleOnCurrentScreen(): Boolean {
            if (!userShowSyncedLyrics || currentLyricsLines.isEmpty()) return false
            if (displayMode != 1 && displayMode != 2) return false
            val effHome = computeEffectiveHomeAlpha()
            return computeLyricsScreenAlpha(getHomeLyricsBlend(effHome)) > 0.01f
        }

        private fun resolveSecondaryActiveIndex(primaryIdx: Int, positionMs: Long): Int {
            val lines = currentLyricsLines
            if (primaryIdx <= 0 || primaryIdx !in lines.indices) return -1
            // Detecta vocal simultâneo (até 2 linhas ativas sobrepostas reais: endMs > lineB.timeMs + 250ms)
            val primaryLine = lines[primaryIdx]
            val lookbackStart = (primaryIdx - 2).coerceAtLeast(0)
            for (candIdx in (primaryIdx - 1) downTo lookbackStart) {
                val cand = lines[candIdx]
                if (cand.endMs > primaryLine.timeMs + 250L && positionMs <= cand.endMs + 140L) {
                    return candIdx
                }
            }
            return -1
        }

        private fun findActiveLyricIndicesAt(
            positionMs: Long,
            applyBackwardHysteresis: Boolean = false
        ): Pair<Int, Int> {
            val lines = currentLyricsLines
            if (lines.isEmpty()) return Pair(-1, -1)
            var rawPrimaryIdx = -1
            if (positionMs >= lines[0].timeMs) {
                var lo = 0
                var hi = lines.lastIndex
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    if (lines[mid].timeMs <= positionMs) {
                        rawPrimaryIdx = mid
                        lo = mid + 1
                    } else {
                        hi = mid - 1
                    }
                }
            }

            // Histerese contra micro-oscilações negativas de clock na fronteira do verso:
            // avanços para frente são imediatos; retrocessos exigem recuo real (> 180 ms) para não cancelar a animação.
            val prevIdx = activeLyricLineIndex
            val primaryIdx = if (applyBackwardHysteresis &&
                prevIdx in lines.indices &&
                rawPrimaryIdx < prevIdx &&
                positionMs >= lines[prevIdx].timeMs - 180L
            ) {
                prevIdx
            } else {
                rawPrimaryIdx
            }

            val secondaryIdx = resolveSecondaryActiveIndex(primaryIdx, positionMs)
            return Pair(primaryIdx, secondaryIdx)
        }

        private fun getKaraokeTailWindowMs(): Long {
            return if (userLyricsSyllableAnim == 1) 340L else 140L
        }

        private fun isLineKaraokeActiveAt(line: LyricLine, posMs: Long): Boolean {
            val tailMs = getKaraokeTailWindowMs()
            if (line.isWordSynced && posMs in line.timeMs..(line.endMs + tailMs)) return true
            for (bg in line.backgroundVocals) {
                if (bg.isWordSynced && posMs in bg.startMs..(bg.endMs + tailMs)) return true
            }
            return false
        }

        private fun shouldRunWordSyncedLyricsLoop(): Boolean {
            if (!isEngineVisible || isMusicPlaybackPaused || isBatterySaverActive()) return false
            if (!userShowSyncedLyrics || userLyricsSyncMode != 1) return false
            if (!lyricClock.isActivelyPlaying()) return false
            if (!isLyricsVisibleOnCurrentScreen()) return false
            val lines = currentLyricsLines
            if (lines.isEmpty()) return false
            val posMs = lyricClock.getEffectivePositionMs(userLyricsOffsetMs)
            val (primaryIdx, secondaryIdx) = findActiveLyricIndicesAt(posMs, applyBackwardHysteresis = true)
            val primaryActive = primaryIdx in lines.indices && isLineKaraokeActiveAt(lines[primaryIdx], posMs)
            val secondaryActive = secondaryIdx in lines.indices && isLineKaraokeActiveAt(lines[secondaryIdx], posMs)
            return primaryActive || secondaryActive
        }

        private fun startLyricsLineFadeAnimation(
            direction: Float = 1f,
            enteringFromIntro: Boolean = false,
            allowImmediateDraw: Boolean = true
        ) {
            lyricsLineFadeAnimator?.cancel()
            lyricsLineFadeAnimator = null
            lyricsSlideDirection = if (direction < 0f) -1f else 1f
            lyricsEnteringFromIntro = enteringFromIntro
            if (!isEngineVisible || isBatterySaverActive()) {
                lyricsLineTransitionProgress = 1f
                lyricsEnteringFromIntro = false
                lyricsTextureDirty = true
                if (isEngineVisible && allowImmediateDraw && !isInsideDrawFrame) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
                return
            }
            lyricsLineTransitionProgress = 0f
            lyricsTextureDirty = true
            var lastDrawMs = 0L
            lyricsLineFadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380L
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val p = (anim.animatedValue as Float).coerceIn(0f, 1f)
                    lyricsLineTransitionProgress = p
                    val isBoundary = p >= 0.999f || p <= 0.001f
                    if (p >= 0.999f) {
                        lyricsLineTransitionProgress = 1f
                        lyricsEnteringFromIntro = false
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (isInsideDrawFrame) {
                        // O drawFrame() atual já renderizará o frame inicial em 0f; evita reentrância
                        if (lastDrawMs == 0L) lastDrawMs = now
                        return@addUpdateListener
                    }
                    if (isBoundary || (now - lastDrawMs) >= getAnimationFrameIntervalMs()) {
                        lastDrawMs = now
                        lyricsTextureDirty = true
                        drawFrame(updateTex = false, forceBlurPass = false)
                    }
                }
                start()
            }
        }

        private fun scheduleNextLyricsEvent(
            posMs: Long,
            primaryIdx: Int,
            secondaryIdx: Int,
            karaokeActive: Boolean
        ) {
            mainHandler.removeCallbacks(nextLineLyricsRunnable)
            val lines = currentLyricsLines
            if (!userShowSyncedLyrics || lines.isEmpty() || !isEngineVisible) return

            // Agendamento econômico de bateria:
            // - Em modo Karaokê ativo dentro de uma linha/x-bg, o loop unificado (animationLoopRunnable) dirige os frames.
            // - Em Linha-a-linha sem outras animações, acorda com 1 único postDelayed exato no próximo evento.
            if (isMusicPlaybackPaused || !lyricClock.isActivelyPlaying() || !isLyricsVisibleOnCurrentScreen()) {
                return
            }

            val nextWakeIdx = if (primaryIdx < 0) 0 else primaryIdx + 1
            var earliestTargetMs = if (nextWakeIdx in lines.indices) lines[nextWakeIdx].timeMs else Long.MAX_VALUE
            if (secondaryIdx in lines.indices) {
                val secEndWake = lines[secondaryIdx].endMs + 150L
                if (secEndWake > posMs && secEndWake < earliestTargetMs) {
                    earliestTargetMs = secEndWake
                }
            }

            if (karaokeActive) {
                updateAnimationLoopState()
            }

            if (earliestTargetMs != Long.MAX_VALUE) {
                val speed = lyricClock.getPlaybackSpeed().coerceAtLeast(0.25f)
                val waitMs = ((earliestTargetMs - posMs) / speed).toLong().coerceAtLeast(40L)
                mainHandler.postDelayed(nextLineLyricsRunnable, waitMs)
            }
        }

        private fun syncActiveLyricsState(
            posMs: Long,
            calledFromDrawFrame: Boolean,
            triggerDraw: Boolean
        ): Pair<Int, Int> {
            val lines = currentLyricsLines
            if (!userShowSyncedLyrics || lines.isEmpty()) {
                return Pair(-1, -1)
            }

            val prevIdx = activeLyricLineIndex
            val prevSecIdx = activeSecondaryLyricLineIndex
            val (newIdx, newSecIdx) = findActiveLyricIndicesAt(posMs, applyBackwardHysteresis = true)
            val primaryChanged = (newIdx != prevIdx)
            val secondaryChanged = (newSecIdx != prevSecIdx)
            val lineChanged = primaryChanged || secondaryChanged
            activeLyricLineIndex = newIdx
            activeSecondaryLyricLineIndex = newSecIdx

            val karaokeActive = (userLyricsSyncMode == 1 &&
                    !isBatterySaverActive() &&
                    ((newIdx in lines.indices && isLineKaraokeActiveAt(lines[newIdx], posMs)) ||
                            (newSecIdx in lines.indices && isLineKaraokeActiveAt(lines[newSecIdx], posMs))))

            if (primaryChanged) {
                lyricsTextureDirty = true
                lastRenderedLyricsPosMs = posMs
                val direction = if (prevIdx >= 0 && newIdx >= 0 && newIdx < prevIdx) -1f else 1f
                val enteringFromIntro = (prevIdx < 0 && newIdx >= 0)
                if (newIdx in lines.indices &&
                    isEngineVisible &&
                    !isBatterySaverActive() &&
                    isLyricsVisibleOnCurrentScreen()
                ) {
                    startLyricsLineFadeAnimation(
                        direction = direction,
                        enteringFromIntro = enteringFromIntro,
                        allowImmediateDraw = !calledFromDrawFrame
                    )
                } else {
                    lyricsLineFadeAnimator?.cancel()
                    lyricsLineFadeAnimator = null
                    lyricsLineTransitionProgress = 1f
                    lyricsEnteringFromIntro = false
                    if (triggerDraw && !calledFromDrawFrame && isEngineVisible && !isInsideDrawFrame) {
                        drawFrame(updateTex = false, forceBlurPass = false)
                    }
                }
            } else if (secondaryChanged) {
                // Entrada/saída da 2ª linha simultânea apenas remarca a textura sem cancelar a transição principal
                lyricsTextureDirty = true
                lastRenderedLyricsPosMs = posMs
                if (triggerDraw && !calledFromDrawFrame && isEngineVisible && !isInsideDrawFrame) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
            } else if (karaokeActive && abs(posMs - lastRenderedLyricsPosMs) >= 12L) {
                lyricsTextureDirty = true
                lastRenderedLyricsPosMs = posMs
                if (triggerDraw && !calledFromDrawFrame && isEngineVisible && !isInsideDrawFrame) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
            } else if (triggerDraw && !calledFromDrawFrame && isEngineVisible && !isInsideDrawFrame) {
                drawFrame(updateTex = false, forceBlurPass = false)
            }

            if (!calledFromDrawFrame || lineChanged) {
                scheduleNextLyricsEvent(posMs, newIdx, newSecIdx, karaokeActive)
            }

            return Pair(newIdx, newSecIdx)
        }

        private fun advanceLyricsStateAndSchedule(triggerDraw: Boolean) {
            mainHandler.removeCallbacks(nextLineLyricsRunnable)
            if (!userShowSyncedLyrics || currentLyricsLines.isEmpty() || !isEngineVisible) return
            val posMs = lyricClock.getEffectivePositionMs(userLyricsOffsetMs)
            syncActiveLyricsState(posMs = posMs, calledFromDrawFrame = false, triggerDraw = triggerDraw)
        }

        private fun applyLoadedLyricsEntry(trackKey: String, entry: CachedLyricsEntry) {
            if (trackKey != currentTrackKey || !shouldTrackLyricsForWallpaperOrAod()) return
            rawLoadedLyricsTrackKey = trackKey
            rawLoadedLyricsEntry = entry
            applyDisplayLyricsFromRaw(trackKey, entry, resetIndices = true)
        }

        private fun applyDisplayLyricsFromRaw(
            trackKey: String,
            rawEntry: CachedLyricsEntry,
            resetIndices: Boolean
        ) {
            if (trackKey != currentTrackKey || !shouldTrackLyricsForWallpaperOrAod()) return
            val romGen = ++romanizeGeneration

            val immediateResult = if (userLyricsRomanize && rawEntry.hasLyrics && rawEntry.lines.isNotEmpty()) {
                lyricsRomanizer.romanizeImmediate(trackKey, rawEntry)
            } else {
                RomanizeImmediateResult(rawEntry, needsOnlineKanji = false, appliedRomanization = false)
            }

            val displayEntry = immediateResult.entry
            currentLyricsLines = displayEntry.lines
            currentLyricsSourceLabel = displayEntry.sourceLabel
            currentLyricsWordSynced = displayEntry.isWordSynced
            if (resetIndices) {
                activeLyricLineIndex = -1
                activeSecondaryLyricLineIndex = -1
            }
            lastRenderedLyricsPosMs = -1L
            lyricsOverlayRenderer.clearCache()
            lyricsTextureDirty = userShowSyncedLyrics && displayEntry.hasLyrics && displayEntry.lines.isNotEmpty()
            if (!lyricsTextureDirty) {
                hasLyricsTexture = false
            }

            publishAodState()

            val diagLabel = if (displayEntry.hasLyrics && displayEntry.lines.isNotEmpty()) {
                val modeTag = if (displayEntry.isWordSynced) "Syllable" else "Line"
                val romTag = if (immediateResult.appliedRomanization) " • Romanized" else ""
                "🎵 Lyrics: ${displayEntry.sourceLabel} ($modeTag$romTag)"
            } else {
                "🎵 Lyrics: None"
            }
            saveAndBroadcastDebugMetadata(lyricsStatus = diagLabel)

            if (userShowSyncedLyrics) {
                if (displayEntry.hasLyrics && displayEntry.lines.isNotEmpty() && isEngineVisible) {
                    advanceLyricsStateAndSchedule(triggerDraw = true)
                    updateAnimationLoopState()
                } else if (isEngineVisible) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
            }

            if (immediateResult.needsOnlineKanji && !offlineOnlyMode && !isDeviceOffline()) {
                lyricsRomanizer.fetchJapaneseKanjiRomanizationAsync(
                    trackKey = trackKey,
                    rawEntry = rawEntry,
                    net = networkPolicy,
                    isStillCurrent = {
                        romGen == romanizeGeneration &&
                                trackKey == currentTrackKey &&
                                shouldTrackLyricsForWallpaperOrAod() &&
                                userLyricsRomanize
                    },
                    onComplete = { updatedEntry ->
                        mainHandler.post {
                            if (romGen == romanizeGeneration &&
                                trackKey == currentTrackKey &&
                                shouldTrackLyricsForWallpaperOrAod() &&
                                userLyricsRomanize
                            ) {
                                currentLyricsLines = updatedEntry.lines
                                lyricsOverlayRenderer.clearCache()
                                lastRenderedLyricsPosMs = -1L
                                publishAodState()
                                if (userShowSyncedLyrics) {
                                    lyricsTextureDirty = true
                                    if (isEngineVisible) {
                                        advanceLyricsStateAndSchedule(triggerDraw = false)
                                        drawFrame(updateTex = false, forceBlurPass = false)
                                        updateAnimationLoopState()
                                    }
                                }
                            }
                        }
                    }
                )
            }
        }


        private fun fetchLyricsForTrack(
            trackKey: String,
            artist: String,
            album: String,
            title: String,
            durationMs: Long
        ) {
            if (!shouldTrackLyricsForWallpaperOrAod() || offlineOnlyMode || isDeviceOffline()) return

            val ramCached = lyricsEngine.getFromRam(trackKey)
            if (ramCached != null) {
                applyLoadedLyricsEntry(trackKey, ramCached)
                return
            }

            val gen = ++lyricsGeneration
            lyricsEngine.fetchLyricsAsync(
                trackKey = trackKey,
                artist = artist,
                album = album,
                title = title,
                durationMs = durationMs,
                net = networkPolicy,
                isStillCurrent = { gen == lyricsGeneration },
                onResult = { entry ->
                    mainHandler.post {
                        if (gen == lyricsGeneration && trackKey == currentTrackKey) {
                            applyLoadedLyricsEntry(trackKey, entry)
                        }
                    }
                }
            )
        }

        // --- Renderização da Textura de Letras (Canvas -> GL_TEXTURE9) ---

        private fun refreshLyricsTextureIfDirty() {
            if (lyricsTextureId == 0) {
                hasLyricsTexture = false
                return
            }
            if (!userShowSyncedLyrics || currentLyricsLines.isEmpty()) {
                hasLyricsTexture = false
                lyricsTextureDirty = false
                return
            }
            val lines = currentLyricsLines
            val posMs = lyricClock.getEffectivePositionMs(userLyricsOffsetMs)
            val (currentIdx, secondaryIdx) = syncActiveLyricsState(
                posMs = posMs,
                calledFromDrawFrame = true,
                triggerDraw = false
            )

            // Antes do primeiro verso, mostra a prévia sutil do primeiro verso apenas se faltar <= 2.5s;
            // fora disso mantém limpo durante intros longas
            val effectiveIdx = when {
                currentIdx in lines.indices -> currentIdx
                lines.isNotEmpty() && (lines[0].timeMs - posMs) in 0L..2500L -> -1
                else -> -2
            }
            if (effectiveIdx == -2) {
                hasLyricsTexture = false
                lyricsTextureDirty = false
                return
            }

            val activeIndices = ArrayList<Int>(2)
            if (secondaryIdx in lines.indices && secondaryIdx != effectiveIdx) {
                activeIndices.add(secondaryIdx)
            }
            if (effectiveIdx in lines.indices) {
                activeIndices.add(effectiveIdx)
            }

            val targetW = surfaceWidth.coerceIn(320, 2048)
            val allowKaraoke = (userLyricsSyncMode == 1 && !isBatterySaverActive())
            val isAnyKaraokeFrame = allowKaraoke && activeIndices.any { idx ->
                isLineKaraokeActiveAt(lines[idx], posMs)
            }

            val transRaw = lyricsLineTransitionProgress.coerceIn(0f, 1f)
            val invTrans = 1f - transRaw
            val transEase = 1f - invTrans * invTrans * invTrans
            val isTransitioning = (transRaw < 0.999f)

            if (!lyricsTextureDirty && hasLyricsTexture && lyricsTexWidth == targetW && !isAnyKaraokeFrame && !isTransitioning) {
                return
            }
            lyricsTextureDirty = false
            lastRenderedLyricsPosMs = posMs

            val rendered = lyricsOverlayRenderer.renderLyricsFrame(
                LyricsRenderRequest(
                    lines = lines,
                    activeIndices = activeIndices,
                    effectiveIdx = effectiveIdx,
                    posMs = posMs,
                    surfaceWidth = surfaceWidth,
                    displayMetrics = resources.displayMetrics,
                    fontStyle = userLyricsFontStyle,
                    textSizePercent = userLyricsTextSizePercent,
                    widthPercent = userLyricsWidthPercent,
                    alignmentMode = userLyricsAlignment,
                    layoutLines = userLyricsLayoutLines,
                    glowMode = userLyricsGlowMode,
                    vibrantHaloColor = currentVibrantHaloColor,
                    bgLuma = currentLyricsBgLuma,
                    allowKaraoke = allowKaraoke,
                    syllableAnimMode = userLyricsSyllableAnim,
                    karaokeTailMs = getKaraokeTailWindowMs(),
                    isAnyKaraokeFrame = isAnyKaraokeFrame,
                    isTransitioning = isTransitioning,
                    transEase = transEase,
                    slideDirection = lyricsSlideDirection
                )
            )
            if (rendered == null) {
                hasLyricsTexture = false
                return
            }

            // Upload exclusivo na thread EGL sem reciclar o bitmap reutilizável do LyricsOverlayRenderer
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lyricsTextureId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, rendered.bitmap, 0)

            lyricsTexWidth = rendered.texWidth
            lyricsTexHeight = rendered.texHeight
            lyricsRenderedHeightPx = rendered.renderedHeightPx
            hasLyricsTexture = true
        }

        private fun renderCompositePass(
            effectiveHomeAlpha: Float,
            canUseAlbumBlurOnHome: Boolean,
            fadeAlpha: Float,
            bindPrevSnapshotTex: Boolean
        ) {
            GLES20.glUseProgram(compositeProgram)
            bindQuadAttributes(compositeProgram)

            val useHomeVideoOnHome = (activeVideoRole == VIDEO_ROLE_HOME) &&
                    hasHomeVideoFrame &&
                    !canUseAlbumBlurOnHome &&
                    effectiveHomeAlpha >= 0.999f
            val effectiveMode = if (displayMode == 3 && (activeVideoRole != VIDEO_ROLE_STANDBY || !hasVideoFrame) && hasStaticTexture) 0 else displayMode
            val activeMediaW = if (useHomeVideoOnHome || effectiveMode == 2 || effectiveMode == 3) currentVideoWidth.toFloat() else currentStaticWidth.toFloat()
            val activeMediaH = if (useHomeVideoOnHome || effectiveMode == 2 || effectiveMode == 3) currentVideoHeight.toFloat() else currentStaticHeight.toFloat()

            val homeTexToBind = if (hasHomeTexture) homeTextureId else staticTextureId
            val homeWToUse = if (hasHomeTexture) homeMediaWidth else currentStaticWidth
            val homeHToUse = if (hasHomeTexture) homeMediaHeight else currentStaticHeight

            val activeStaticZoom = if (isCoverZoomEnabledForMode(effectiveMode)) currentStaticZoom else 1.0f
            val effectiveFarBlur = if (userProgressiveFarBlur && hasValidFarBlurTexture) 1 else 0
            val effectiveTintedGradients = if (userTintedGradients && hasValidFarBlurTexture) 1 else 0
            val effectiveBgToneBalance = when {
                !hasValidBlurTexture -> 0.5f
                userBgToneBalance > 0.501f && !hasValidFarBlurTexture -> 0.5f
                else -> userBgToneBalance
            }

            val rawMainBlurScale = if (homeUseAlbumBlur || lockscreenOnlyMode) userBlurScale else activeBlurScale
            val effectiveBlurScale = getEffectiveBlurScale(rawMainBlurScale)
            val effectiveHomeBlurScale = getEffectiveBlurScale(userHomeBlurScale)
            val homeBlurTexToBind = if (needsSeparateHomeBlurFbo() && hasValidHomeBlurTexture) texHomeBlurId else texPass2Id

            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uResolution"), surfaceWidth.toFloat(), surfaceHeight.toFloat())
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uVideoSize"), activeMediaW, activeMediaH)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uHomeSize"), homeWToUse.toFloat(), homeHToUse.toFloat())
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(compositeProgram, "uSTMatrix"), 1, false, stMatrix, 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uMode"), effectiveMode)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uTopOffset"), activeTopOffset)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uLandscapeHorizontal"), userLandscapeHorizontal)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uBlurScale"), effectiveBlurScale)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeBlurScale"), effectiveHomeBlurScale)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uBgToneBalance"), effectiveBgToneBalance)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uProgressiveFarBlur"), effectiveFarBlur)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uForceSquare"), if (userForceSquareCover) 1 else 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uCoverExpansion"), activeCoverExpansion)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uEdgeSoftness"), activeEdgeSoftness.coerceIn(0f, 1f))
            val nightDim = computeNightDimmerFraction()
            lastAppliedNightDimmerFraction = nightDim
            val effectiveCoverDim = (userCoverDim + nightDim).coerceIn(0f, 0.75f)
            val effectiveHomeBrightness = (userHomeBlurBrightness * (1f - nightDim)).coerceIn(0.25f, 1f)
            val activeCoverFluidStyle = resolveActiveCoverFluidStyle(effectiveMode)
            val canRenderCoverFluid = (effectiveMode == 1 || effectiveMode == 2) &&
                    (activeCoverFluidStyle == 3 || hasValidFarBlurTexture)
            val effectiveCoverFluidMix = if (canRenderCoverFluid) activeCoverFluidMix.coerceIn(0f, 1f) else 0.0f
            val effectiveCoverFluidFrosted = if (effectiveCoverFluidMix > 0.001f && resolveActiveCoverFluidFrosted(effectiveMode)) 1 else 0

            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uCoverDim"), effectiveCoverDim)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uClockGradient"), if (userClockGradient) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uBottomGradient"), if (userBottomGradient) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uTintedGradients"), effectiveTintedGradients)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uStaticZoom"), activeStaticZoom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeBlurBrightness"), effectiveHomeBrightness)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeAlpha"), effectiveHomeAlpha)
            val effectiveHomeBlurStyle = if (canUseAlbumBlurOnHome && userHomeBlurStyle != 0 && hasValidFarBlurTexture) userHomeBlurStyle else 0
            val effectiveHomeFluidFrosted = if (canUseAlbumBlurOnHome && userHomeBlurFluidFrosted) 1 else 0
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeUseBlur"), if (canUseAlbumBlurOnHome) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeBlurStyle"), effectiveHomeBlurStyle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeFluidFrosted"), effectiveHomeFluidFrosted)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uCoverFluidMix"), effectiveCoverFluidMix)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uLockStaticBgStyle"), activeCoverFluidStyle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uLockStaticFluidFrosted"), effectiveCoverFluidFrosted)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeFluidTime"), homeFluidPhaseSec)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uLockFluidTime"), lockFluidPhaseSec)
            val oc0 = currentOrbColors[0]
            val oc1 = currentOrbColors[1]
            val oc2 = currentOrbColors[2]
            val oc3 = currentOrbColors[3]
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uOrbColor0"), Color.red(oc0) / 255f, Color.green(oc0) / 255f, Color.blue(oc0) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uOrbColor1"), Color.red(oc1) / 255f, Color.green(oc1) / 255f, Color.blue(oc1) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uOrbColor2"), Color.red(oc2) / 255f, Color.green(oc2) / 255f, Color.blue(oc2) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uOrbColor3"), Color.red(oc3) / 255f, Color.green(oc3) / 255f, Color.blue(oc3) / 255f)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeUseVideo"), if (useHomeVideoOnHome) 1 else 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uTrackFadeAlpha"), fadeAlpha)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uTrackTransitionStyle"), activeTrackTransitionStyle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uFilmGrainEnabled"), if (userFilmGrainEnabled) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uGyroParallax"), if (userGyroParallaxEnabled && isEngineVisible) 1 else 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uParallaxOffset"), parallaxCurrentX, parallaxCurrentY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uParallaxStrength"), getParallaxShaderStrength())

            val homeBlendForText = getHomeLyricsBlend(effectiveHomeAlpha)
            val lyricsScreenAlphaForMeta = computeLyricsScreenAlpha(homeBlendForText)
            val metaBaseScreenAlpha = computeMetadataScreenAlpha(homeBlendForText)
            val hideMetaFactor = if (userLyricsHideMetadata) (1f - lyricsScreenAlphaForMeta).coerceIn(0f, 1f) else 1f
            val metaScreenAlpha = (metaBaseScreenAlpha * hideMetaFactor).coerceIn(0f, 1f)

            val metaHeightFrac = (metadataRenderedHeightPx / surfaceHeight.coerceAtLeast(1).toFloat()).coerceIn(0.01f, 0.88f)
            val metaMinTop = 0.06f
            val metaMaxTop = (0.94f - metaHeightFrac).coerceAtLeast(metaMinTop)
            val metaVerticalPct = resolveActiveMetadataVerticalPercent(homeBlendForText)
            val metaYTop = (metaMinTop + (metaMaxTop - metaMinTop) * (metaVerticalPct.coerceIn(0f, 100f) / 100f)).coerceIn(0.02f, 0.94f)
            val metaYBottom = (metaYTop + metaHeightFrac).coerceAtMost(0.98f)
            var metaAnimAlpha = 1.0f
            var metaOffsetY = 0.0f
            if (bindPrevSnapshotTex && fadeAlpha < 0.999f) {
                val ft = fadeAlpha.coerceIn(0f, 1f)
                when (userMetadataAnimation) {
                    1 -> {
                        val inv = 1f - ft
                        val easeOut = 1f - inv * inv * inv
                        metaOffsetY = (1f - easeOut) * 0.045f
                        val aLin = ((ft - 0.05f) / 0.80f).coerceIn(0f, 1f)
                        metaAnimAlpha = aLin * aLin * (3f - 2f * aLin)
                    }
                    2 -> {
                        val aLin = ((ft - 0.15f) / 0.80f).coerceIn(0f, 1f)
                        metaAnimAlpha = aLin * aLin * (3f - 2f * aLin)
                    }
                }
            }
            val finalMetaAlpha = (metaScreenAlpha * metaAnimAlpha).coerceIn(0f, 1f)
            val effectiveShowMetadata = if (userShowTrackMetadata &&
                hasMetadataTexture &&
                (effectiveMode == 1 || effectiveMode == 2) &&
                finalMetaAlpha > 0.001f
            ) 1 else 0
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uShowMetadata"), effectiveShowMetadata)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataUvBounds"), metaYTop, metaYBottom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataAlpha"), finalMetaAlpha)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataOffsetY"), metaOffsetY)
            val metaC0 = if (userMetadataTextColorMode == 3) currentText3Colors[0] else userMetadataCustomColor1
            val metaC1 = if (userMetadataTextColorMode == 3) currentText3Colors[1] else userMetadataCustomColor2
            val metaC2 = if (userMetadataTextColorMode == 3) currentText3Colors[2] else userMetadataCustomColor3
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uMetaColorAnimMode"), userMetadataTextColorMode)
            val effMetaColorTime = if (userMetadataTextColorSpeed == TEXT_COLOR_SPEED_STATIC) 0f else metaColorPhaseSec
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uMetaColorTime"), effMetaColorTime)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uMetaColor0"), Color.red(metaC0) / 255f, Color.green(metaC0) / 255f, Color.blue(metaC0) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uMetaColor1"), Color.red(metaC1) / 255f, Color.green(metaC1) / 255f, Color.blue(metaC1) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uMetaColor2"), Color.red(metaC2) / 255f, Color.green(metaC2) / 255f, Color.blue(metaC2) / 255f)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sOesTexture"), 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sStaticTexture"), 1)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass2Id)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sBlurTexture"), 2)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, homeTexToBind)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sHomeTexture"), 3)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (bindPrevSnapshotTex) texPrevFrameId else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sPrevFrameTexture"), 4)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSoftBlurId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sSoftBlurTexture"), 5)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE6)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarBlurId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sFarBlurTexture"), 6)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE7)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, homeBlurTexToBind)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sHomeBlurTexture"), 7)

            val homeBlendForLyrics = getHomeLyricsBlend(effectiveHomeAlpha)
            val lyricsScreenAlpha = computeLyricsScreenAlpha(homeBlendForLyrics)
            val introFadeMultiplier = if (lyricsEnteringFromIntro && lyricsLineTransitionProgress < 0.999f) {
                val t = lyricsLineTransitionProgress.coerceIn(0f, 1f)
                val inv = 1f - t
                (1f - inv * inv * inv).coerceIn(0f, 1f)
            } else {
                1f
            }
            val finalLyricsAlpha = (lyricsScreenAlpha * introFadeMultiplier).coerceIn(0f, 1f)
            val effectiveShowLyrics = if (userShowSyncedLyrics &&
                hasLyricsTexture &&
                currentLyricsLines.isNotEmpty() &&
                (effectiveMode == 1 || effectiveMode == 2) &&
                finalLyricsAlpha > 0.001f
            ) 1 else 0

            val lyrHeightFrac = (lyricsRenderedHeightPx / surfaceHeight.coerceAtLeast(1).toFloat()).coerceIn(0.01f, 0.88f)
            val lyrMinTop = 0.06f
            val lyrMaxTop = (0.94f - lyrHeightFrac).coerceAtLeast(lyrMinTop)
            val lyrVerticalPct = when (userLyricsScreenTarget) {
                0 -> userLyricsLockVerticalPercent.toFloat()
                1 -> userLyricsHomeVerticalPercent.toFloat()
                else -> if (lockscreenOnlyMode) {
                    userLyricsLockVerticalPercent.toFloat()
                } else {
                    userLyricsLockVerticalPercent.toFloat() +
                            (userLyricsHomeVerticalPercent - userLyricsLockVerticalPercent).toFloat() * homeBlendForLyrics
                }
            }
            val lyrYTop = (lyrMinTop + (lyrMaxTop - lyrMinTop) * (lyrVerticalPct.coerceIn(0f, 100f) / 100f)).coerceIn(0.02f, 0.94f)
            val lyrYBottom = (lyrYTop + lyrHeightFrac).coerceAtMost(0.98f)

            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uShowLyrics"), effectiveShowLyrics)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsUvBounds"), lyrYTop, lyrYBottom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsAlpha"), finalLyricsAlpha)
            val lyrC0 = if (userLyricsTextColorMode == 3) currentText3Colors[0] else userLyricsCustomColor1
            val lyrC1 = if (userLyricsTextColorMode == 3) currentText3Colors[1] else userLyricsCustomColor2
            val lyrC2 = if (userLyricsTextColorMode == 3) currentText3Colors[2] else userLyricsCustomColor3
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uLyricsColorAnimMode"), userLyricsTextColorMode)
            val effLyricsColorTime = if (userLyricsTextColorSpeed == TEXT_COLOR_SPEED_STATIC) 0f else lyricsColorPhaseSec
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsColorTime"), effLyricsColorTime)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsColor0"), Color.red(lyrC0) / 255f, Color.green(lyrC0) / 255f, Color.blue(lyrC0) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsColor1"), Color.red(lyrC1) / 255f, Color.green(lyrC1) / 255f, Color.blue(lyrC1) / 255f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(compositeProgram, "uLyricsColor2"), Color.red(lyrC2) / 255f, Color.green(lyrC2) / 255f, Color.blue(lyrC2) / 255f)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE8)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (effectiveShowMetadata == 1) metadataTextureId else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sMetadataTexture"), 8)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE9)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (effectiveShowLyrics == 1) lyricsTextureId else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sLyricsTexture"), 9)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun drawFrame(updateTex: Boolean, forceBlurPass: Boolean = false) {
            if (isInsideDrawFrame) return
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
            isInsideDrawFrame = true
            try {

            val eglW = IntArray(1)
            val eglH = IntArray(1)
            EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, eglW, 0)
            EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, eglH, 0)
            if (eglW[0] > 0 && eglH[0] > 0 && (eglW[0] != surfaceWidth || eglH[0] != surfaceHeight)) {
                recreateWindowSurface(surfaceHolder?.surface)
                if (eglSurface == EGL14.EGL_NO_SURFACE) return
                if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return
            }

            try {
                if (updateTex) {
                    videoSurfaceTexture?.updateTexImage()
                    videoSurfaceTexture?.getTransformMatrix(stMatrix)
                    hasPendingSurfaceFrame = false
                    lastVideoFrameDrawMs = SystemClock.elapsedRealtime()
                }
            } catch (_: Throwable) {
                return
            }

            val effectiveHomeAlpha = computeEffectiveHomeAlpha()
            val hasMusicVideoFrame = (displayMode == 2 && activeVideoRole == VIDEO_ROLE_MUSIC && hasVideoFrame)
            val hasMediaForBlur = hasMusicVideoFrame || (displayMode == 1 && hasStaticTexture)

            val needsBlurForCurrentFrame = when {
                hasMusicVideoFrame -> (effectiveHomeAlpha < 1f || forceBlurPass || (homeUseAlbumBlur && !hasValidBlurTexture))
                displayMode == 1 && hasStaticTexture -> (!hasValidBlurTexture || forceBlurPass)
                else -> false
            }

            if (needsBlurForCurrentFrame) {
                val rawMainBlurScale = if (homeUseAlbumBlur || lockscreenOnlyMode) userBlurScale else activeBlurScale
                val blurScale = getEffectiveBlurScale(rawMainBlurScale)
                GLES20.glViewport(0, 0, fboWidth, fboHeight)

                // Estágio 1 (Blur Gaussiano Suave Real -> fboSoftBlurId, 100% idêntico à v3.0 quando blurScale = 1.0)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUseProgram(pass1Program)
                bindQuadAttributes(pass1Program)
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pass1Program, "uSTMatrix"), 1, false, stMatrix, 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "uMode"), displayMode)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(pass1Program, "uSpread"), 0.0042f * blurScale)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "sOesTexture"), 0)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "sStaticTexture"), 1)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboSoftBlurId)
                GLES20.glUseProgram(pass2Program)
                bindQuadAttributes(pass2Program)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0038f * blurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass2Program, "sInputTexture"), 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                // Estágio 2 (Blur Médio)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0105f * blurScale, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSoftBlurId)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass2Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0095f * blurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                // Estágio 3 (Blur Pesado Cremoso -> texPass2Id)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0195f * blurScale, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass2Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass2Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0170f * blurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                hasValidBlurTexture = true
                hasValidHomeBlurTexture = false
                hasValidFarBlurTexture = false
            }

            // Passada dedicada para Difusão da Tela Inicial (somente quando o slider da Tela Inicial difere do de Bloqueio)
            if (needsSeparateHomeBlurFbo() &&
                hasMediaForBlur &&
                (effectiveHomeAlpha > 0.001f || (displayMode == 1 && !hasValidHomeBlurTexture)) &&
                (!hasValidHomeBlurTexture || forceBlurPass || (displayMode == 2 && updateTex))
            ) {
                val homeBlurScale = getEffectiveBlurScale(userHomeBlurScale)
                GLES20.glViewport(0, 0, fboWidth, fboHeight)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUseProgram(pass1Program)
                bindQuadAttributes(pass1Program)
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pass1Program, "uSTMatrix"), 1, false, stMatrix, 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "uMode"), displayMode)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(pass1Program, "uSpread"), 0.0042f * homeBlurScale)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "sOesTexture"), 0)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass1Program, "sStaticTexture"), 1)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboHomeBlurId)
                GLES20.glUseProgram(pass2Program)
                bindQuadAttributes(pass2Program)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0038f * homeBlurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass2Program, "sInputTexture"), 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0105f * homeBlurScale, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texHomeBlurId)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboHomeBlurId)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0095f * homeBlurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0195f * homeBlurScale, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texHomeBlurId)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboHomeBlurId)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.0170f * homeBlurScale)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                hasValidHomeBlurTexture = true
            }

            // Estágio 4 opcional (64x85 atmosférico -> texFarBlurId, usado por Difusão Progressiva, Sombra Tingida, Difusão Fluida da Home e/ou Fundo Fluido Estático no Bloqueio)
            val wantsDynamicColor = (userShowTrackMetadata && userMetadataColorMode == 1) ||
                    (userShowSyncedLyrics && userLyricsColorMode == 1)
            val needsDynamicColorSample = wantsDynamicColor &&
                    (displayMode == 1 || displayMode == 2) &&
                    (!hasDynamicMetadataColorForCurrentTrack ||
                            (displayMode == 2 && !hasVideoDynamicColorExtractedForCurrentTrack))
            val wantsVibrantHaloColor = (userShowTrackMetadata && userMetadataGlowMode != 0) ||
                    (userShowSyncedLyrics && userLyricsGlowMode != 0)
            val needsVibrantHaloSample = wantsVibrantHaloColor &&
                    (displayMode == 1 || displayMode == 2) &&
                    (!hasVibrantHaloColorForCurrentTrack ||
                            (displayMode == 2 && !hasVideoVibrantHaloColorExtractedForCurrentTrack))
            val wantsText3Colors = (userShowTrackMetadata && userMetadataTextColorMode == 3) ||
                    (userShowSyncedLyrics && userLyricsTextColorMode == 3)
            val needsText3ColorsSample = wantsText3Colors &&
                    (displayMode == 1 || displayMode == 2) &&
                    (!hasText3ColorsForCurrentTrack ||
                            (displayMode == 2 && !hasVideoText3ColorsExtractedForCurrentTrack))
            val coverOrbsActive = (displayMode == 1 || displayMode == 2) &&
                    ((isLockFluidWantedForMode(displayMode) && userLockStaticBgStyle == 3) ||
                            (!lockscreenOnlyMode && !homeUseAlbumBlur && isHomeCoverFluidWantedForMode(displayMode) && userHomeCoverBgStyle == 3))
            val isOrbsStyleActive = (homeUseAlbumBlur && userHomeBlurStyle == 4) || coverOrbsActive
            val needsOrbPaletteSample = isOrbsStyleActive &&
                    !hasOrbPaletteForCurrentTrack &&
                    (displayMode == 1 || displayMode == 2)
            val needsBgLumaSample = (userShowTrackMetadata || userShowSyncedLyrics) &&
                    !hasSampledBgLumaForCurrentTrack &&
                    (displayMode == 1 || displayMode == 2)
            val coverFluidNeedsFar = isAnyCoverFluidActiveNow(displayMode) &&
                    (resolveActiveCoverFluidStyle(displayMode) != 3)
            val needsFarBlur = userProgressiveFarBlur ||
                    (userTintedGradients && (userClockGradient || userBottomGradient)) ||
                    (homeUseAlbumBlur && userHomeBlurStyle != 0) ||
                    coverFluidNeedsFar ||
                    (userBgToneBalance > 0.501f && (displayMode == 1 || displayMode == 2)) ||
                    needsDynamicColorSample ||
                    needsVibrantHaloSample ||
                    needsText3ColorsSample ||
                    needsOrbPaletteSample ||
                    needsBgLumaSample
            if (needsFarBlur &&
                hasValidBlurTexture &&
                !hasValidFarBlurTexture &&
                hasMediaForBlur
            ) {
                GLES20.glViewport(0, 0, farFboWidth, farFboHeight)
                GLES20.glUseProgram(pass2Program)
                bindQuadAttributes(pass2Program)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.048f, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texPass2Id)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pass2Program, "sInputTexture"), 0)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarBlurId)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.042f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.095f, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarBlurId)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarBlurId)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.085f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarPass1Id)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.145f, 0.0f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarBlurId)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarBlurId)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pass2Program, "uDir"), 0.0f, 0.130f)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFarPass1Id)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                hasValidFarBlurTexture = true
                if (needsDynamicColorSample || needsVibrantHaloSample || needsText3ColorsSample || needsOrbPaletteSample || needsBgLumaSample) {
                    sampleFromBoundFarFbo(
                        sampleDynamicColor = needsDynamicColorSample,
                        sampleVibrantHalo = needsVibrantHaloSample,
                        sampleText3Colors = needsText3ColorsSample,
                        sampleOrbPalette = needsOrbPaletteSample,
                        sampleBgLuma = needsBgLumaSample,
                        effectiveHomeAlpha = effectiveHomeAlpha
                    )
                }
            } else if ((needsDynamicColorSample || needsVibrantHaloSample || needsText3ColorsSample || needsOrbPaletteSample || needsBgLumaSample) && hasValidFarBlurTexture && hasMediaForBlur) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboFarBlurId)
                sampleFromBoundFarFbo(
                    sampleDynamicColor = needsDynamicColorSample,
                    sampleVibrantHalo = needsVibrantHaloSample,
                    sampleText3Colors = needsText3ColorsSample,
                    sampleOrbPalette = needsOrbPaletteSample,
                    sampleBgLuma = needsBgLumaSample,
                    effectiveHomeAlpha = effectiveHomeAlpha
                )
            }

            val canUseAlbumBlurOnHome = homeUseAlbumBlur && hasReadyHomeBlur() && (displayMode == 1 || displayMode == 2)
            val canUseHomeVideoOnHome = (activeVideoRole == VIDEO_ROLE_HOME) && hasHomeVideoFrame && !canUseAlbumBlurOnHome

            if (effectiveHomeAlpha >= 1f && !canUseAlbumBlurOnHome && !canUseHomeVideoOnHome && !hasHomeTexture && !hasStaticTexture) {
                drawInitialBackground()
                return
            }

            if (effectiveHomeAlpha < 1f) {
                if (displayMode == 0 && !hasStaticTexture) {
                    if (effectiveHomeAlpha > 0f && hasHomeTexture) {
                        // Permite desenhar a transição se tiver foto da tela inicial
                    } else {
                        drawInitialBackground()
                        return
                    }
                }
                if (displayMode == 2 && !hasVideoFrame && effectiveHomeAlpha <= 0f) {
                    return
                }
                if (displayMode == 3 && !hasVideoFrame && !hasStaticTexture && effectiveHomeAlpha <= 0f) {
                    drawInitialBackground()
                    return
                }
            }

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
            GLES20.glClearColor(0.05f, 0.05f, 0.08f, 1.0f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            if (updateTex && displayMode == 2 && activeVideoRole == VIDEO_ROLE_MUSIC) {
                advanceVideoSyncedEffectsIfNeeded(effectiveHomeAlpha)
            }
            stepParallaxForFrame()
            refreshMetadataTextureIfDirty()
            refreshLyricsTextureIfDirty()
            val effectiveFadeAlpha = if (hasPrevFrameSnapshot) trackTransitionAlpha else 1f
            renderCompositePass(
                effectiveHomeAlpha = effectiveHomeAlpha,
                canUseAlbumBlurOnHome = canUseAlbumBlurOnHome,
                fadeAlpha = effectiveFadeAlpha,
                bindPrevSnapshotTex = hasPrevFrameSnapshot && effectiveFadeAlpha < 0.999f
            )

            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            hasRenderedAtLeastOneFrame = true
            } finally {
                isInsideDrawFrame = false
            }
        }

        private fun releaseOpenGL() {
            try {
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                    EGL14.eglTerminate(eglDisplay)
                }
            } catch (_: Throwable) {}
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
            eglConfig = null
            hasValidBlurTexture = false
            hasValidHomeBlurTexture = false
            hasValidFarBlurTexture = false
            hasMetadataTexture = false
            metadataTextureDirty = true
            metadataTexWidth = 0
            metadataTexHeight = 0
            metadataRenderedHeightPx = 0f
            lyricsOverlayRenderer.release()
            hasLyricsTexture = false
            lyricsTextureDirty = true
            lyricsTexWidth = 0
            lyricsTexHeight = 0
            lyricsRenderedHeightPx = 0f
            hasPrevFrameSnapshot = false
            hasRenderedAtLeastOneFrame = false
            snapshotWidth = 0
            snapshotHeight = 0
        }

    }

    companion object {
        const val ACTION_RELOAD_CURRENT_TRACK = "com.lucasvinicius.musicwallpaper2.ACTION_RELOAD_CURRENT_TRACK"
        const val KEY_BG_TONE_BALANCE = "bg_tone_balance"
        const val KEY_FILM_GRAIN_ENABLED = "film_grain_enabled"

        fun migrateLegacyTintToBalance(legacyPercent: Int): Float {
            val clamped = legacyPercent.coerceIn(0, 100)
            return if (clamped <= 0) 0.5f else (0.5f + (clamped / 100f) * 0.5f).coerceIn(0.5f, 1f)
        }

        fun resolveBgToneBalance(prefs: SharedPreferences): Float {
            if (prefs.contains(KEY_BG_TONE_BALANCE)) {
                return prefs.getFloat(KEY_BG_TONE_BALANCE, 0.5f).coerceIn(0f, 1f)
            }
            val legacyPercent = prefs.getInt("blur_color_tint_percent", 0).coerceIn(0, 100)
            return migrateLegacyTintToBalance(legacyPercent)
        }
        const val KEY_GYRO_PARALLAX_ENABLED = "gyro_parallax_enabled"
        const val KEY_GYRO_PARALLAX_INTENSITY = "gyro_parallax_intensity"
        const val KEY_HOME_BLUR_FLUID_ENABLED = "home_blur_fluid_enabled"
        const val KEY_HOME_BLUR_STYLE = "home_blur_style"
        const val KEY_HOME_BLUR_FLUID_SPEED = "home_blur_fluid_speed"
        const val KEY_HOME_BLUR_FLUID_FROSTED = "home_blur_fluid_frosted"
        const val KEY_ARTWORK_CACHE_LIMIT_MB = "artwork_cache_limit_mb"
        const val KEY_PAUSE_COVER_ON_MUSIC_PAUSE = "pause_cover_on_music_pause"
        const val KEY_LOCK_STATIC_FLUID_BG = "lock_static_fluid_bg"
        const val KEY_LOCK_STATIC_BG_STYLE = "lock_static_bg_style"
        const val KEY_LOCK_STATIC_FLUID_SPEED = "lock_static_fluid_speed"
        const val KEY_LOCK_STATIC_FLUID_FROSTED = "lock_static_fluid_frosted"
        const val KEY_LOCK_FLUID_ON_ANIMATED = "lock_fluid_on_animated"
        const val KEY_HOME_COVER_FLUID_BG = "home_cover_fluid_bg"
        const val KEY_HOME_COVER_BG_STYLE = "home_cover_bg_style"
        const val KEY_HOME_COVER_FLUID_SPEED = "home_cover_fluid_speed"
        const val KEY_HOME_COVER_FLUID_FROSTED = "home_cover_fluid_frosted"
        const val KEY_HOME_COVER_FLUID_ON_ANIMATED = "home_cover_fluid_on_animated"
        const val KEY_LOCK_EDGE_SOFTNESS_PERCENT = "lock_edge_softness_percent"
        const val KEY_HOME_EDGE_SOFTNESS_PERCENT = "home_edge_softness_percent"
        const val KEY_COVER_ZOOM_ON_ANIMATED = "cover_zoom_on_animated"
        const val KEY_ANIMATED_COVERS_MODE = "animated_covers_mode"

        fun resolveAnimatedCoversMode(prefs: SharedPreferences): Int {
            if (prefs.contains(KEY_ANIMATED_COVERS_MODE)) {
                return prefs.getInt(KEY_ANIMATED_COVERS_MODE, 0).coerceIn(0, 2)
            }
            return if (prefs.getBoolean("wifi_only_animated", false)) 1 else 0
        }

        fun resolveHomeCoverFluidBg(prefs: SharedPreferences): Boolean {
            return if (prefs.contains(KEY_HOME_COVER_FLUID_BG)) {
                prefs.getBoolean(KEY_HOME_COVER_FLUID_BG, false)
            } else {
                prefs.getBoolean(KEY_LOCK_STATIC_FLUID_BG, false)
            }
        }

        fun resolveHomeCoverBgStyle(prefs: SharedPreferences): Int {
            return if (prefs.contains(KEY_HOME_COVER_BG_STYLE)) {
                prefs.getInt(KEY_HOME_COVER_BG_STYLE, 0).coerceIn(0, 3)
            } else {
                prefs.getInt(KEY_LOCK_STATIC_BG_STYLE, 0).coerceIn(0, 3)
            }
        }

        fun resolveHomeCoverFluidSpeed(prefs: SharedPreferences): Int {
            return if (prefs.contains(KEY_HOME_COVER_FLUID_SPEED)) {
                prefs.getInt(KEY_HOME_COVER_FLUID_SPEED, 1).coerceIn(0, 2)
            } else {
                prefs.getInt(KEY_LOCK_STATIC_FLUID_SPEED, 1).coerceIn(0, 2)
            }
        }

        fun resolveHomeCoverFluidFrosted(prefs: SharedPreferences): Boolean {
            return if (prefs.contains(KEY_HOME_COVER_FLUID_FROSTED)) {
                prefs.getBoolean(KEY_HOME_COVER_FLUID_FROSTED, false)
            } else {
                prefs.getBoolean(KEY_LOCK_STATIC_FLUID_FROSTED, false)
            }
        }

        fun resolveHomeEdgeSoftnessPercent(prefs: SharedPreferences): Int {
            val lockPct = prefs.getInt(KEY_LOCK_EDGE_SOFTNESS_PERCENT, 35).coerceIn(0, 100)
            return if (prefs.contains(KEY_HOME_EDGE_SOFTNESS_PERCENT)) {
                prefs.getInt(KEY_HOME_EDGE_SOFTNESS_PERCENT, lockPct).coerceIn(0, 100)
            } else {
                lockPct
            }
        }
        const val KEY_TRACK_TRANSITION_STYLE = "track_transition_style"
        const val KEY_TRACK_TRANSITION_RANDOM = "track_transition_random"
        const val KEY_TRACK_TRANSITION_SPEED = "track_transition_speed"
        const val KEY_NIGHT_DIMMER_MODE = "night_dimmer_mode"
        const val KEY_NIGHT_DIMMER_EXTRA = "night_dimmer_extra_percent"
        const val KEY_NIGHT_DIMMER_START_MIN = "night_dimmer_start_min"
        const val KEY_NIGHT_DIMMER_END_MIN = "night_dimmer_end_min"
        const val KEY_ANIMATION_FPS_CAP = "animation_fps_cap"
        const val KEY_SHOW_TRACK_METADATA = "show_track_metadata"
        const val KEY_METADATA_SCREEN_TARGET = "metadata_screen_target"
        const val KEY_METADATA_VERTICAL_PERCENT = "metadata_vertical_percent"
        const val KEY_METADATA_LOCK_VERTICAL_PERCENT = "metadata_lock_vertical_percent"
        const val KEY_METADATA_HOME_VERTICAL_PERCENT = "metadata_home_vertical_percent"
        const val KEY_METADATA_ALIGNMENT = "metadata_alignment"
        const val KEY_METADATA_TEXT_SIZE = "metadata_text_size"
        const val KEY_METADATA_WIDTH_PERCENT = "metadata_width_percent"
        const val KEY_METADATA_FONT_STYLE = "metadata_font_style"
        const val KEY_METADATA_ANIMATION = "metadata_animation"
        const val KEY_METADATA_COLOR_MODE = "metadata_color_mode"
        const val KEY_METADATA_CUSTOM_COLOR = "metadata_custom_color"
        const val KEY_SHOW_SYNCED_LYRICS = "show_synced_lyrics"
        const val KEY_LYRICS_SCREEN_TARGET = "lyrics_screen_target"
        const val KEY_LYRICS_LAYOUT_LINES = "lyrics_layout_lines"
        const val KEY_LYRICS_SYNC_MODE = "lyrics_sync_mode"
        const val KEY_LYRICS_SYLLABLE_ANIM = "lyrics_syllable_anim"
        const val KEY_LYRICS_OFFSET_MS = "lyrics_offset_ms"
        const val KEY_LYRICS_LOCK_VERTICAL_PERCENT = "lyrics_lock_vertical_percent"
        const val KEY_LYRICS_HOME_VERTICAL_PERCENT = "lyrics_home_vertical_percent"
        const val KEY_LYRICS_HIDE_METADATA = "lyrics_hide_metadata"
        const val KEY_LYRICS_ROMANIZE = "lyrics_romanize_enabled"
        const val KEY_LYRICS_ALIGNMENT = "lyrics_alignment"
        const val KEY_LYRICS_TEXT_SIZE = "lyrics_text_size"
        const val KEY_LYRICS_WIDTH_PERCENT = "lyrics_width_percent"
        const val KEY_LYRICS_FONT_STYLE = "lyrics_font_style"
        const val KEY_METADATA_GLOW_MODE = "metadata_glow_mode"
        const val KEY_METADATA_TEXT_COLOR_MODE = "metadata_text_color_mode"
        const val KEY_METADATA_TEXT_COLOR_SPEED = "metadata_text_color_speed"
        const val KEY_METADATA_CUSTOM_COLOR_1 = "metadata_custom_color_1"
        const val KEY_METADATA_CUSTOM_COLOR_2 = "metadata_custom_color_2"
        const val KEY_METADATA_CUSTOM_COLOR_3 = "metadata_custom_color_3"
        const val KEY_LYRICS_COLOR_MODE = "lyrics_color_mode"
        const val KEY_LYRICS_CUSTOM_COLOR = "lyrics_custom_color"
        const val KEY_LYRICS_GLOW_MODE = "lyrics_glow_mode"
        const val KEY_LYRICS_TEXT_COLOR_MODE = "lyrics_text_color_mode"
        const val KEY_LYRICS_TEXT_COLOR_SPEED = "lyrics_text_color_speed"
        const val KEY_LYRICS_CUSTOM_COLOR_1 = "lyrics_custom_color_1"
        const val KEY_LYRICS_CUSTOM_COLOR_2 = "lyrics_custom_color_2"
        const val KEY_LYRICS_CUSTOM_COLOR_3 = "lyrics_custom_color_3"
        const val KEY_GLOW_SCALE_V43_MIGRATED = "glow_scale_v43_migrated"

        const val TEXT_COLOR_SPEED_STATIC = 3
        const val DEFAULT_VIBRANT_HALO_COLOR = CoverPaletteExtractor.DEFAULT_VIBRANT_HALO_COLOR
        const val DEFAULT_CUSTOM_TEXT_COLOR_1 = 0xFFFF6B9D.toInt()
        const val DEFAULT_CUSTOM_TEXT_COLOR_2 = 0xFFA66CFF.toInt()
        const val DEFAULT_CUSTOM_TEXT_COLOR_3 = 0xFF5CE1E6.toInt()

        fun defaultText3ColorsCopy(): IntArray = CoverPaletteExtractor.defaultText3ColorsCopy()

        fun migrateGlowScaleIfNeeded(prefs: SharedPreferences) {
            if (prefs.getBoolean(KEY_GLOW_SCALE_V43_MIGRATED, false)) return
            val oldMeta = prefs.getInt(KEY_METADATA_GLOW_MODE, 0).coerceIn(0, 3)
            val oldLyrics = prefs.getInt(KEY_LYRICS_GLOW_MODE, 0).coerceIn(0, 3)
            // Mapeamento limpo: 0->0 (Desligado), 1->1 (Suave), 2->2 (Médio recalibrado)
            prefs.edit()
                .putInt(KEY_METADATA_GLOW_MODE, oldMeta)
                .putInt(KEY_LYRICS_GLOW_MODE, oldLyrics)
                .putBoolean(KEY_GLOW_SCALE_V43_MIGRATED, true)
                .apply()
        }

        fun resolveMetadataGlowMode(prefs: SharedPreferences): Int {
            return prefs.getInt(KEY_METADATA_GLOW_MODE, 0).coerceIn(0, 3)
        }

        fun resolveLyricsGlowMode(prefs: SharedPreferences): Int {
            return prefs.getInt(KEY_LYRICS_GLOW_MODE, 0).coerceIn(0, 3)
        }

        fun isHaloColorMonochrome(rawColor: Int): Boolean =
            CoverPaletteExtractor.isHaloColorMonochrome(rawColor)

        fun clampVibrantHaloColor(rawColor: Int, glowMode: Int = 1): Int =
            CoverPaletteExtractor.clampVibrantHaloColor(rawColor, glowMode)

        fun extractText3ColorPaletteFromPixels(pixels: IntArray): IntArray =
            CoverPaletteExtractor.extractText3ColorPaletteFromPixels(pixels)

        fun extractText3ColorPaletteFromBitmap(src: Bitmap?): IntArray =
            CoverPaletteExtractor.extractText3ColorPaletteFromBitmap(src)

        fun extractVibrantHaloColorFromPixels(pixels: IntArray): Int =
            CoverPaletteExtractor.extractVibrantHaloColorFromPixels(pixels)

        fun extractVibrantHaloColorFromBitmap(src: Bitmap?): Int =
            CoverPaletteExtractor.extractVibrantHaloColorFromBitmap(src)

        fun normalizeTextSizePercent(raw: Int): Int {
            return when (raw) {
                0 -> 85
                1 -> 100
                2 -> 115
                else -> raw.coerceIn(60, 140)
            }
        }
        const val KEY_DEFAULT_WALLPAPER_IS_VIDEO = "default_wallpaper_is_video"
        const val DEFAULT_WALLPAPER_VIDEO_NAME = "default_wallpaper_video.mp4"
        const val DEFAULT_WALLPAPER_VIDEO_THUMB_NAME = "default_wallpaper_video_thumb.jpg"

        const val KEY_HOME_WALLPAPER_IS_VIDEO = "home_wallpaper_is_video"
        const val HOME_WALLPAPER_VIDEO_NAME = "home_wallpaper_video.mp4"
        const val HOME_WALLPAPER_VIDEO_THUMB_NAME = "home_wallpaper_video_thumb.jpg"

        const val KEY_HOME_BLUR_WALLPAPER_IS_VIDEO = "home_blur_wallpaper_is_video"
        const val HOME_BLUR_WALLPAPER_VIDEO_NAME = "home_blur_wallpaper_video.mp4"
        const val HOME_BLUR_WALLPAPER_VIDEO_THUMB_NAME = "home_blur_wallpaper_video_thumb.jpg"

        private const val VIDEO_ROLE_NONE = 0
        private const val VIDEO_ROLE_MUSIC = 1
        private const val VIDEO_ROLE_STANDBY = 2
        private const val VIDEO_ROLE_HOME = 3

        private val videoCacheLock = Any()

        @Volatile
        private var sharedVideoCache: SimpleCache? = null

        @Volatile
        private var sharedVideoCacheLimitBytes: Long = 0L

    }
}
