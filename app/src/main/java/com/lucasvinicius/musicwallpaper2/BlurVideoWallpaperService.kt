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
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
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
import android.text.TextUtils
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
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.BreakIterator
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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

    private data class CacheQuota(
        val totalLimitMb: Int,
        val videoBytes: Long,
        val coverBytes: Long,
        val m3u8Entries: Int
    )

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


    private val activeEngines = CopyOnWriteArraySet<BlurVideoEngine>()
    private val m3u8Cache = ConcurrentHashMap<String, M3u8Variants>()
    private val m3u8Timestamps = ConcurrentHashMap<String, Long>()
    private val staticCoverCache = ConcurrentHashMap<String, Bitmap>()
    private val diskCacheLock = Any()
    private val lyricsEngine = LyricsEngine(
        artworkCacheDirProvider = { getArtworkCacheDir() },
        diskCacheLock = diskCacheLock
    )
    private val lyricsRomanizer = LyricsRomanizer(
        artworkCacheDirProvider = { getArtworkCacheDir() },
        diskCacheLock = diskCacheLock
    )

    // Limite dinâmico em cacheDir/artwork_cache/ (200 MB padrão | 1 GB | 5 GB)
    @Volatile private var artworkCacheLimitMb = 200
    @Volatile private var maxDiskM3u8Entries = 200
    @Volatile private var maxDiskCoverBytes = 25L * 1024L * 1024L
    @Volatile private var maxDiskVideoBytes = 175L * 1024L * 1024L
    private val maxRamStaticCovers = 20

    private fun sanitizeCacheLimitMb(rawMb: Int): Int {
        return when (rawMb) {
            1024 -> 1024
            5120 -> 5120
            else -> 200
        }
    }

    private fun resolveCacheQuota(limitMb: Int): CacheQuota {
        return when (sanitizeCacheLimitMb(limitMb)) {
            1024 -> CacheQuota(
                totalLimitMb = 1024,
                videoBytes = 924L * 1024L * 1024L,
                coverBytes = 100L * 1024L * 1024L,
                m3u8Entries = 800
            )
            5120 -> CacheQuota(
                totalLimitMb = 5120,
                videoBytes = 4820L * 1024L * 1024L,
                coverBytes = 300L * 1024L * 1024L,
                m3u8Entries = 2500
            )
            else -> CacheQuota(
                totalLimitMb = 200,
                videoBytes = 175L * 1024L * 1024L,
                coverBytes = 25L * 1024L * 1024L,
                m3u8Entries = 200
            )
        }
    }

    private fun applyCacheQuotaFromLimitMb(limitMb: Int) {
        val quota = resolveCacheQuota(limitMb)
        artworkCacheLimitMb = quota.totalLimitMb
        maxDiskVideoBytes = quota.videoBytes
        maxDiskCoverBytes = quota.coverBytes
        maxDiskM3u8Entries = quota.m3u8Entries
    }

    override fun onCreate() {
        super.onCreate()
        val savedLimitMb = getSharedPreferences("wallpaper_prefs", MODE_PRIVATE)
            .getInt(KEY_ARTWORK_CACHE_LIMIT_MB, 200)
        applyCacheQuotaFromLimitMb(savedLimitMb)
        AodTriggerController.attach(this, "wallpaper")
        thread {
            loadM3u8DiskIndex()
            SpotifyTokenManager.preloadFromDisk(applicationContext)
            SpotifyCanvasClient.ensureLoaded(applicationContext)
        }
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

    private fun getArtworkCacheDir(): File {
        val dir = File(cacheDir, "artwork_cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getCoversCacheDir(): File {
        val dir = File(getArtworkCacheDir(), "covers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun getVideosCacheDir(): File {
        val dir = File(getArtworkCacheDir(), "videos")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }


    @OptIn(UnstableApi::class)
    private fun getOrCreateVideoCache(): SimpleCache? {
        synchronized(videoCacheLock) {
            val targetBytes = maxDiskVideoBytes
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
                val videoDir = getVideosCacheDir()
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


    private fun loadM3u8DiskIndex() {
        synchronized(diskCacheLock) {
            try {
                val indexFile = File(getArtworkCacheDir(), "m3u8_index.json")
                if (!indexFile.exists()) return
                val json = JSONObject(indexFile.readText())
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val entry = json.optJSONObject(key) ?: continue
                    val tall = entry.optString("tall", "").ifEmpty { entry.optString("url", "") }.ifEmpty { null }
                    val square = entry.optString("square", "").ifEmpty { null }
                    val ts = entry.optLong("ts", 0L)
                    val variants = M3u8Variants(tallUrl = tall, squareUrl = square)
                    if (variants.isValid()) {
                        m3u8Cache[key] = variants
                        m3u8Timestamps[key] = ts
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun trimAndPersistM3u8IndexLocked(now: Long = System.currentTimeMillis()) {
        try {
            val maxEntries = maxDiskM3u8Entries
            if (m3u8Cache.size > maxEntries) {
                val oldestKeys = m3u8Timestamps.entries
                    .sortedBy { it.value }
                    .take(m3u8Cache.size - maxEntries)
                    .map { it.key }
                for (oldKey in oldestKeys) {
                    m3u8Cache.remove(oldKey)
                    m3u8Timestamps.remove(oldKey)
                }
            }
            val root = JSONObject()
            for ((k, v) in m3u8Cache) {
                val obj = JSONObject()
                val primary = v.tallUrl ?: v.squareUrl ?: ""
                obj.put("url", primary)
                if (!v.tallUrl.isNullOrEmpty()) obj.put("tall", v.tallUrl)
                if (!v.squareUrl.isNullOrEmpty()) obj.put("square", v.squareUrl)
                obj.put("ts", m3u8Timestamps[k] ?: now)
                root.put(k, obj)
            }
            File(getArtworkCacheDir(), "m3u8_index.json").writeText(root.toString())
        } catch (_: Throwable) {}
    }

    private fun saveM3u8ToDiskCache(trackKey: String, variants: M3u8Variants) {
        val now = System.currentTimeMillis()
        m3u8Cache[trackKey] = variants
        m3u8Timestamps[trackKey] = now
        thread {
            synchronized(diskCacheLock) {
                trimAndPersistM3u8IndexLocked(now)
            }
        }
    }

    private fun putStaticCoverInRam(trackKey: String, bitmap: Bitmap) {
        if (staticCoverCache.size >= maxRamStaticCovers && !staticCoverCache.containsKey(trackKey)) {
            val firstKey = staticCoverCache.keys().nextElement()
            if (firstKey != null) staticCoverCache.remove(firstKey)
        }
        staticCoverCache[trackKey] = bitmap
    }


    private fun saveStaticCoverToDisk(trackKey: String, bitmap: Bitmap, verifiedStatic: Boolean) {
        putStaticCoverInRam(trackKey, bitmap)
        thread {
            synchronized(diskCacheLock) {
                var tmpFile: File? = null
                try {
                    val dir = getCoversCacheDir()
                    val hash = ArtworkFetcher.hashTrackKey(trackKey)
                    val prefix = if (verifiedStatic) "s_" else "c_"
                    val target = File(dir, "$prefix$hash.jpg")
                    tmpFile = File(dir, "$prefix$hash.jpg.tmp")

                    val compressedOk = FileOutputStream(tmpFile).use { out ->
                        val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                        out.flush()
                        ok
                    }

                    if (compressedOk && tmpFile.length() > 0L) {
                        if (target.exists() && !tmpFile.renameTo(target)) {
                            target.delete()
                            tmpFile.renameTo(target)
                        } else if (!target.exists()) {
                            tmpFile.renameTo(target)
                        }
                        if (verifiedStatic) {
                            File(dir, "c_$hash.jpg").delete()
                        }
                    } else {
                        tmpFile.delete()
                    }
                    trimDiskCoversCache(dir)
                } catch (_: Throwable) {
                    try {
                        tmpFile?.delete()
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun loadStaticCoverFromDisk(trackKey: String, allowCellularTemporary: Boolean): Bitmap? {
        synchronized(diskCacheLock) {
            return try {
                val dir = getCoversCacheDir()
                val hash = ArtworkFetcher.hashTrackKey(trackKey)
                val verifiedFile = File(dir, "s_$hash.jpg")
                val cellularFile = File(dir, "c_$hash.jpg")
                val file = when {
                    verifiedFile.exists() -> verifiedFile
                    allowCellularTemporary && cellularFile.exists() -> cellularFile
                    else -> null
                } ?: return null

                val bytes = file.readBytes()
                if (!ArtworkFetcher.isCompleteImageBytes(bytes)) {
                    file.delete()
                    return null
                }

                file.setLastModified(System.currentTimeMillis())
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
                    file.delete()
                    return null
                }
                bmp
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun trimDiskCoversCache(dir: File) {
        try {
            val files = dir.listFiles()?.toList() ?: return
            var totalBytes = files.sumOf { it.length() }
            if (totalBytes <= maxDiskCoverBytes) return

            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            for (f in sortedOldestFirst) {
                if (totalBytes <= maxDiskCoverBytes) break
                val size = f.length()
                if (f.delete()) {
                    totalBytes -= size
                }
            }
        } catch (_: Throwable) {}
    }

    private fun clearAllArtworkCaches(onComplete: (() -> Unit)? = null) {
        m3u8Cache.clear()
        m3u8Timestamps.clear()
        staticCoverCache.clear()
        SpotifyCanvasClient.clearCache(applicationContext)
        lyricsEngine.clearRam()
        lyricsRomanizer.clearRam()
        thread {
            synchronized(diskCacheLock) {
                try {
                    releaseSharedVideoCache()
                    getArtworkCacheDir().deleteRecursively()
                } catch (_: Throwable) {}
            }
            onComplete?.invoke()
        }
    }

    @OptIn(UnstableApi::class)
    private fun clearSingleTrackArtworkCache(
        trackKey: String,
        cachedVariants: M3u8Variants?,
        activeM3u8Url: String?,
        onComplete: (() -> Unit)? = null
    ) {
        val removedVariants = m3u8Cache.remove(trackKey) ?: cachedVariants
        m3u8Timestamps.remove(trackKey)
        staticCoverCache.remove(trackKey)
        SpotifyCanvasClient.removeTrackFromCache(trackKey, applicationContext)
        lyricsEngine.removeFromRam(trackKey)
        lyricsRomanizer.removeFromRam(trackKey)

        thread {
            synchronized(diskCacheLock) {
                try {
                    val indexFile = File(getArtworkCacheDir(), "m3u8_index.json")
                    if (indexFile.exists()) {
                        val json = JSONObject(indexFile.readText())
                        if (json.has(trackKey)) {
                            json.remove(trackKey)
                            indexFile.writeText(json.toString())
                        }
                    }
                } catch (_: Throwable) {}

                try {
                    val coversDir = getCoversCacheDir()
                    val hash = ArtworkFetcher.hashTrackKey(trackKey)
                    File(coversDir, "s_$hash.jpg").delete()
                    File(coversDir, "c_$hash.jpg").delete()
                    lyricsEngine.deleteDiskEntryLocked(trackKey)
                    lyricsRomanizer.deleteDiskEntryLocked(trackKey)
                } catch (_: Throwable) {}
            }

            // Remove apenas os segmentos de vídeo vinculados a esta faixa (preserva o resto dos 175 MB)
            val urlsToPurge = linkedSetOf<String>()
            removedVariants?.tallUrl?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }
            removedVariants?.squareUrl?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }
            activeM3u8Url?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }

            if (urlsToPurge.isNotEmpty()) {
                synchronized(videoCacheLock) {
                    val videoCache = sharedVideoCache
                    if (videoCache != null) {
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
            }

            onComplete?.invoke()
        }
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
        private val lyricsGlowCache = LinkedHashMap<String, LyricGlowCacheEntry>(8, 0.75f, true)
        private val lyricsWaveLayoutCache = LinkedHashMap<String, LyricWaveLayoutEntry>(8, 0.75f, true)
        private val lyricsGlowRevealMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        private val lyricsGlowBlitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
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
                            val prevCacheLimitMb = artworkCacheLimitMb
                            val prevShowSyncedLyrics = userShowSyncedLyrics
                            val prevLyricsRomanize = userLyricsRomanize
                            val prevSpotifyEnabled = spotifyCanvasEnabled
                            val prevSpotifyPriority = spotifyCanvasPriority
                            val prevSpotifyCookieSig = spotifyCookieSig
                            loadUserPreferences()
                            loadHomeWallpaperToOpenGL()
                            val cacheLimitChanged = (prevCacheLimitMb != artworkCacheLimitMb)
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
                                val cachedVariants = m3u8Cache[currentTrackKey]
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
                        val cachedVariants = m3u8Cache[currentTrackKey]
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
            val cachedVariants = if (targetKey.isNotEmpty()) m3u8Cache[targetKey] else null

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
                synchronized(diskCacheLock) {
                    trimDiskCoversCache(getCoversCacheDir())
                    if (m3u8Cache.size > maxDiskM3u8Entries) {
                        trimAndPersistM3u8IndexLocked()
                    }
                }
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
            Log.i(
                "CanvasPerf",
                "visible=$visible source=$source appleMs=$appleMs tokenMs=$tokenMs searchMs=$searchMs canvazMs=$canvazMs cacheHit=$cacheHit"
            )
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
                    if (deferredIsSpotify) {
                        saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Resumed)")
                        startVideoPlayback(
                            deferredUrl,
                            allowCrossfade = pendingVideoAllowCrossfade,
                            isSpotifyCanvas = true,
                            fromSpotifyCache = deferredFromSpotifyCache
                        )
                    } else {
                        val cachedV = m3u8Cache[currentTrackKey]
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

            if (!hasUpdatedCoverForCurrentTrack && !isSearchInProgress && pendingOnlineFetchTrackKey.isEmpty()) {
                val preResolvedStatic = staticCoverCache[currentTrackKey]
                if (preResolvedStatic != null) {
                    isUsingOnlineCover = true
                    hasUpdatedCoverForCurrentTrack = true
                    updateCoverColorsForPixelLockscreen(preResolvedStatic)
                    uploadStaticBitmapToOpenGL(preResolvedStatic, isDefaultFullWallpaper = false)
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
            thread {
                val diskBmp = loadStaticCoverFromDisk(trackKey, allowCellularTemporary = true) ?: return@thread
                putStaticCoverInRam(trackKey, diskBmp)
                mainHandler.post {
                    if (generation != searchGeneration || currentTrackKey != trackKey) return@post
                    if (displayMode == 2 || isUsingOnlineCover) return@post
                    hasUpdatedCoverForCurrentTrack = true
                    updateCoverColorsForPixelLockscreen(diskBmp)
                    uploadStaticBitmapToOpenGL(diskBmp, isDefaultFullWallpaper = false)
                }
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
                val cachedVariants = m3u8Cache[currentTrackKey]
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
                    clearLyricsGlowCache()
                }
                lyricsTextureDirty = true
            }
            applyCacheQuotaFromLimitMb(prefs.getInt(KEY_ARTWORK_CACHE_LIMIT_MB, 200))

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

        private fun computeBitmapSignature(bmp: Bitmap?): Int {
            if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return 0
            return try {
                val w = bmp.width
                val h = bmp.height
                var hash = w * 31 + h
                val xs = intArrayOf(w / 5, w / 2, (w * 4) / 5)
                val ys = intArrayOf(h / 5, h / 2, (h * 4) / 5)
                for (x in xs) {
                    for (y in ys) {
                        hash = hash * 31 + bmp.getPixel(x, y)
                    }
                }
                hash
            } catch (_: Throwable) {
                0
            }
        }

        private fun isLocalArtUri(artUri: String): Boolean {
            return artUri.startsWith("content://", ignoreCase = true) ||
                    artUri.startsWith("file://", ignoreCase = true)
        }

        private fun upgradeArtUriResolution(artUri: String): String {
            if (!artUri.contains("mzstatic.com", ignoreCase = true)) return artUri
            var result = artUri.replace("{w}x{h}", "1000x1000")
            result = Regex("""/(\d{2,4})x(\d{2,4})(bb|cc|sr)?\.(jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)
                .replace(result) { match ->
                    val ext = match.groupValues[4]
                    "/1000x1000bb.$ext"
                }
            return result
        }

        private fun loadBitmapFromArtUri(artUri: String, allowNetwork: Boolean): Bitmap? {
            if (artUri.isBlank()) return null
            return try {
                when {
                    isLocalArtUri(artUri) -> {
                        val opts = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        contentResolver.openInputStream(Uri.parse(artUri))?.use { input ->
                            BitmapFactory.decodeStream(input, null, opts)
                        }
                    }
                    (artUri.startsWith("http://", ignoreCase = true) ||
                            artUri.startsWith("https://", ignoreCase = true)) && allowNetwork -> {
                        val upgraded = upgradeArtUriResolution(artUri)
                        if (upgraded != artUri) {
                            ArtworkFetcher.downloadBitmapFromUrl(upgraded, networkPolicy) ?: ArtworkFetcher.downloadBitmapFromUrl(artUri, networkPolicy)
                        } else {
                            ArtworkFetcher.downloadBitmapFromUrl(artUri, networkPolicy)
                        }
                    }
                    else -> null
                }
            } catch (_: Throwable) {
                null
            }
        }

        private fun loadArtUriFallbackAsync(
            trackKey: String,
            artUri: String,
            generation: Int,
            allowNetwork: Boolean
        ) {
            if (artUri.isBlank()) return
            thread {
                val bmp = makeGlSafeBitmap(loadBitmapFromArtUri(artUri, allowNetwork))
                mainHandler.post {
                    if (generation != searchGeneration || currentTrackKey != trackKey) return@post
                    if (isUsingOnlineCover) return@post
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
                val safeFallbackBitmap = makeGlSafeBitmap(rawBitmap)
                val currentBmpSignature = computeBitmapSignature(safeFallbackBitmap)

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
                        } else if (isLocalArtUri(rawArtUri)) {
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

                        val cachedOnlineBitmap = staticCoverCache[newKey]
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
                                    logCanvasPerf(false, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                    return
                                }
                            }
                            val allowAppleCacheHit = !preferSpotifyNow || SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                            if (allowAppleCacheHit) {
                                val cachedVariants = m3u8Cache[newKey]
                                val needsMissingSquareLookup = shouldPreferSquareArtwork() &&
                                        cachedVariants != null &&
                                        cachedVariants.squareUrl.isNullOrEmpty()
                                val preferredCachedUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                                if (!preferredCachedUrl.isNullOrEmpty() && !needsMissingSquareLookup) {
                                    m3u8Timestamps[newKey] = System.currentTimeMillis()
                                    pendingM3u8Url = preferredCachedUrl
                                    pendingVideoIsSpotifyCanvas = false
                                    pendingVideoFromSpotifyCache = false
                                    pendingVideoAllowCrossfade = true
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
                                    val cachedStatic = staticCoverCache[newKey]
                                    if (cachedStatic != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        updateCoverColorsForPixelLockscreen(cachedStatic)
                                        uploadStaticBitmapToOpenGL(cachedStatic, isDefaultFullWallpaper = false)
                                    } else if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                                    }
                                }
                                isUsingOnlineCover = true
                                logCanvasPerf(true, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Priority • Cache)")
                                startVideoPlayback(cachedSpotifyUrl, isSpotifyCanvas = true, fromSpotifyCache = true)
                                return
                            }
                        }

                        val allowAppleCacheShortcut = !preferSpotifyVisible || SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                        if (allowAppleCacheShortcut) {
                            val cachedVariants = m3u8Cache[newKey]
                            val needsMissingSquareLookup = shouldPreferSquareArtwork() &&
                                    cachedVariants != null &&
                                    cachedVariants.squareUrl.isNullOrEmpty()
                            val preferredCachedUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                            if (!preferredCachedUrl.isNullOrEmpty() && !needsMissingSquareLookup) {
                                // No Modo Auto (offline-first), aplica imediatamente a capa local antes de tentar o vídeo
                                // para evitar tela congelada na música anterior caso os dados móveis estejam bloqueados no sistema
                                if (isAutoMode) {
                                    val cachedStatic = staticCoverCache[newKey]
                                    if (cachedStatic != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        updateCoverColorsForPixelLockscreen(cachedStatic)
                                        uploadStaticBitmapToOpenGL(cachedStatic, isDefaultFullWallpaper = false)
                                    } else if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                                        hasUpdatedCoverForCurrentTrack = true
                                        uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                                    } else if (isLocalArtUri(rawArtUri)) {
                                        lastAttemptedArtUriForTrack = rawArtUri
                                        loadArtUriFallbackAsync(newKey, rawArtUri, currentGen, allowNetwork = false)
                                    }
                                }
                                isUsingOnlineCover = true
                                m3u8Timestamps[newKey] = System.currentTimeMillis()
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
                                isUsingOnlineCover = true
                                logCanvasPerf(true, "spotify_cache", 0L, 0L, 0L, 0L, true)
                                saveAndBroadcastDebugMetadata(status = "⚡ Spotify Canvas (Fallback • Cache)")
                                startVideoPlayback(cachedSpotifyUrl, isSpotifyCanvas = true, fromSpotifyCache = true)
                                return
                            }
                        }
                    }

                    val cachedOnlineBitmap = staticCoverCache[newKey]
                    val needsSpotifyLookupOverStatic = canUseSpotifyVisible && !SpotifyCanvasClient.hasCachedEntry(newKey, this@BlurVideoWallpaperService)
                    if (cachedOnlineBitmap != null && !needsSpotifyLookupOverStatic) {
                        isUsingOnlineCover = true
                        hasUpdatedCoverForCurrentTrack = true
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
                        if (isLocalArtUri(rawArtUri) || allowNetUri) {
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
                    val allowLocalDuringSearch = (searchMode == 1) || !isEngineVisible
                    if (safeFallbackBitmap != null && !isUsingOnlineCover && (!isSearchInProgress || allowLocalDuringSearch)) {
                        val isNoLongerStale = (stalePreviousTrackSignature == 0 || currentBmpSignature != stalePreviousTrackSignature)
                        if (isNoLongerStale && (!hasUpdatedCoverForCurrentTrack || displayMode == 0 || displayMode == 3 || currentBmpSignature != lastNotificationBitmapSignature)) {
                            lastNotificationBitmapSignature = currentBmpSignature
                            stalePreviousTrackSignature = 0
                            hasUpdatedCoverForCurrentTrack = true
                            Log.d("BlurWallpaper", "Aplicando capa da notificação após confirmação.")
                            updateCoverColorsForPixelLockscreen(safeFallbackBitmap)
                            uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                        }
                    } else if (safeFallbackBitmap == null &&
                        !isUsingOnlineCover &&
                        (!isSearchInProgress || allowLocalDuringSearch) &&
                        !hasUpdatedCoverForCurrentTrack &&
                        rawArtUri.isNotEmpty() &&
                        rawArtUri != lastAttemptedArtUriForTrack
                    ) {
                        val allowNet = isEngineVisible && !offlineOnlyMode && !isDeviceOffline()
                        if (isLocalArtUri(rawArtUri) || allowNet) {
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
                hasTransitionedForCurrentTrack = false
                lastNotificationBitmapSignature = 0
                stalePreviousTrackSignature = 0
                lastAttemptedArtUriForTrack = ""
                searchGeneration++
                publishAodState(forcePlayingState = false)
                showDefaultWallpaper()
            }
        }

        private fun makeGlSafeBitmap(src: Bitmap?, maxAllowedDim: Int = 1400): Bitmap? {
            if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
            return try {
                val maxDim = max(src.width, src.height)
                val scale = if (maxDim > maxAllowedDim) maxAllowedDim.toFloat() / maxDim else 1f
                val targetW = (src.width * scale).toInt().coerceAtLeast(1)
                val targetH = (src.height * scale).toInt().coerceAtLeast(1)

                val safeCopy = src.copy(Bitmap.Config.ARGB_8888, false)
                if (safeCopy != null) {
                    if (scale < 1f) {
                        Bitmap.createScaledBitmap(safeCopy, targetW, targetH, true)
                    } else {
                        safeCopy
                    }
                } else {
                    val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(out)
                    canvas.drawBitmap(src, null, android.graphics.Rect(0, 0, targetW, targetH), null)
                    out
                }
            } catch (_: Throwable) {
                null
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
                                    val cachedStatic = staticCoverCache[failedTrackKey]
                                    if (cachedStatic != null) {
                                        hasUpdatedCoverForCurrentTrack = true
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
            thread {
                val fetchStartMs = SystemClock.elapsedRealtime()
                var perfAppleMs = 0L
                var perfTokenMs = 0L
                var perfSearchMs = 0L
                var perfCanvazMs = 0L
                var perfCacheHit = false
                try {
                    val primaryArtist = artist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: artist
                    val noiseCleanedTitle = ArtworkFetcher.cleanMediaNoise(title)
                    val noiseCleanedAlbum = ArtworkFetcher.cleanMediaNoise(album)
                    val cleanTitle = noiseCleanedTitle.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                    val cleanAlbum = noiseCleanedAlbum.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                    val editionQualifiers = ArtworkFetcher.extractEditionQualifiers(noiseCleanedAlbum, noiseCleanedTitle)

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

                    val diskStatic = loadStaticCoverFromDisk(
                        trackKey,
                        allowCellularTemporary = blockAnimated || autoSlowOfflineStart
                    )
                    if (diskStatic != null) {
                        putStaticCoverInRam(trackKey, diskStatic)
                        val shouldCheckSpotifyDespiteDiskStatic = canUseSpotifyForFetch &&
                                !SpotifyCanvasClient.hasCachedEntry(trackKey, this@BlurVideoWallpaperService)
                        if (!shouldCheckSpotifyDespiteDiskStatic) {
                            logCanvasPerf(isEngineVisible, "static_disk_cache", 0L, 0L, 0L, 0L, true)
                            mainHandler.post {
                                isSearchInProgress = false
                                if (generation != searchGeneration || offlineOnlyMode) return@post
                                isUsingOnlineCover = true
                                cancelDelayedVerifications()
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = when {
                                        autoSlowOfflineStart -> "💾 Static (Disk Cache - Auto Offline)"
                                        animatedCoversMode == 2 -> "💾 Static HD (Disk Cache - Animated Off)"
                                        blockAnimated -> "💾 Static (Disk Cache - Wi-Fi Only)"
                                        else -> "💾 Static (Disk Cache)"
                                    }
                                )
                                if (isEngineVisible) {
                                    hasUpdatedCoverForCurrentTrack = true
                                    updateCoverColorsForPixelLockscreen(diskStatic)
                                    uploadStaticBitmapToOpenGL(diskStatic, isDefaultFullWallpaper = false)
                                }
                            }
                            return@thread
                        } else if (!preResolveOnly) {
                            // Aplica a capa estática em disco como fallback imediato enquanto verifica o Spotify Canvas
                            mainHandler.post {
                                if (generation != searchGeneration || offlineOnlyMode || !isEngineVisible) return@post
                                if (displayMode != 2) {
                                    hasUpdatedCoverForCurrentTrack = true
                                    updateCoverColorsForPixelLockscreen(diskStatic)
                                    uploadStaticBitmapToOpenGL(diskStatic, isDefaultFullWallpaper = false)
                                }
                            }
                        }
                    }

                    if (autoSlowOfflineStart) {
                        val uriBmp = if (artUri.isNotEmpty() && (isLocalArtUri(artUri) || !isDeviceOffline())) {
                            makeGlSafeBitmap(loadBitmapFromArtUri(artUri, allowNetwork = !isDeviceOffline()))
                        } else {
                            null
                        }
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            isUsingOnlineCover = false
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = primaryArtist,
                                parsedAlbum = album.ifEmpty { cleanAlbum },
                                parsedTitle = title.ifEmpty { cleanTitle },
                                status = if (uriBmp != null) {
                                    "📶 Auto Mode (Offline/Cooldown -> Player Art URI)"
                                } else {
                                    "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                                }
                            )
                            if (uriBmp != null) {
                                hasUpdatedCoverForCurrentTrack = true
                                updateCoverColorsForPixelLockscreen(uriBmp)
                                uploadStaticBitmapToOpenGL(uriBmp, isDefaultFullWallpaper = false)
                            } else {
                                checkCurrentMusic()
                            }
                        }
                        return@thread
                    }

                    val encArtist = URLEncoder.encode(primaryArtist, "UTF-8")

                    var m3u8Found: M3u8Variants? = m3u8Cache[trackKey]
                    var m3u8SourceLabel = when (retryStage) {
                        1 -> "Plan A (Retry 2s)"
                        2 -> "Plan A (Retry 4s)"
                        else -> "Plan A (Apple AMP API)"
                    }
                    var ampResult: AmpLookupResult? = null
                    var ampStorefront: String? = null
                    var ampFailTag: String? = null
                    var itunesMatch: ItunesCandidate? = null

                    fun deliverSpotifyCanvas(canvasUrl: String, modeLabel: String, fromSpotifyCache: Boolean) {
                        // Garante capa estática HD em cache em segundo plano somente quando visível (pré-resolução fica só em texto/URL)
                        if (!preResolveOnly && isEngineVisible && staticCoverCache[trackKey] == null && !isDeviceOffline()) {
                            val ampStaticHint = ampResult?.staticArtworkUrl ?: ""
                            val itunesHint = itunesMatch
                            thread {
                                try {
                                    if (generation != searchGeneration || offlineOnlyMode || isDeviceOffline()) return@thread
                                    var bgBmp: Bitmap? = null
                                    if (ampStaticHint.isNotEmpty()) {
                                        bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(ampStaticHint, networkPolicy))
                                    }
                                    if (bgBmp == null && !isDeviceOffline()) {
                                        val itMatch = itunesHint ?: ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                                        val artUrl = itMatch?.artworkUrl ?: ""
                                        if (artUrl.isNotEmpty()) {
                                            bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(artUrl, networkPolicy))
                                        }
                                    }
                                    if (bgBmp == null && !isDeviceOffline()) {
                                        val dzUrl = ArtworkFetcher.queryDeezerCoverUrl(primaryArtist, album, title, networkPolicy)
                                        if (dzUrl.isNotEmpty()) {
                                            bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(dzUrl, networkPolicy))
                                        }
                                    }
                                    if (bgBmp != null) {
                                        saveStaticCoverToDisk(trackKey, bgBmp, verifiedStatic = false)
                                    }
                                } catch (_: Throwable) {}
                            }
                        }
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            cancelDelayedVerifications()
                            if (!isEngineVisible) {
                                pendingM3u8Url = canvasUrl
                                pendingVideoIsSpotifyCanvas = true
                                pendingVideoFromSpotifyCache = fromSpotifyCache
                                pendingVideoAllowCrossfade = true
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = "✅ Spotify Canvas ($modeLabel • Ready)"
                                )
                                return@post
                            }
                            isUsingOnlineCover = true
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = primaryArtist,
                                parsedAlbum = album.ifEmpty { cleanAlbum },
                                parsedTitle = title.ifEmpty { cleanTitle },
                                status = "✅ Spotify Canvas ($modeLabel)"
                            )
                            startVideoPlayback(canvasUrl, isSpotifyCanvas = true, fromSpotifyCache = fromSpotifyCache)
                        }
                    }

                    // Modo Priorizar Spotify Canvas: tenta Spotify antes da Apple Music
                    if (prioritizeSpotifyForFetch) {
                        val spotifyRes = SpotifyCanvasClient.fetchCanvasResult(
                            context = this@BlurVideoWallpaperService,
                            trackKey = trackKey,
                            artist = artist,
                            album = album,
                            title = title,
                            net = networkPolicy
                        )
                        perfTokenMs += spotifyRes.tokenMs
                        perfSearchMs += spotifyRes.searchMs
                        perfCanvazMs += spotifyRes.canvazMs
                        perfCacheHit = perfCacheHit || spotifyRes.cacheHit
                        if (generation != searchGeneration || offlineOnlyMode) return@thread
                        if (!spotifyRes.url.isNullOrBlank()) {
                            logCanvasPerf(isEngineVisible, "spotify_priority", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, spotifyRes.cacheHit)
                            deliverSpotifyCanvas(spotifyRes.url, "Priority", spotifyRes.cacheHit)
                            return@thread
                        }
                    }

                    val appleLookupStartMs = SystemClock.elapsedRealtime()
                    if (!blockAnimated && !isDeviceOffline()) {
                        // Novo Plano A: Busca direta na Apple Music AMP API (com extend=editorialVideo)
                        val needsAmpLookup = (m3u8Found == null) ||
                                (shouldPreferSquareArtwork() && m3u8Found.squareUrl.isNullOrEmpty())
                        if (needsAmpLookup && !isDeviceOffline()) {
                            val ampOutcome = ArtworkFetcher.queryAppleAmpCatalog(artist, primaryArtist, album, title, networkPolicy)
                            ampResult = ampOutcome.result
                            ampStorefront = ampOutcome.storefront
                            ampFailTag = ampOutcome.failTag
                            val ampVariants = ampResult?.variants
                            if (ampVariants != null && ampVariants.isValid()) {
                                val hadNoneBefore = (m3u8Found == null)
                                m3u8Found = ArtworkFetcher.mergeVariants(m3u8Found, ampVariants)
                                if (hadNoneBefore || !ampVariants.squareUrl.isNullOrEmpty()) {
                                    val sfSuffix = if (!ampStorefront.isNullOrEmpty()) " [$ampStorefront]" else ""
                                    m3u8SourceLabel = when (retryStage) {
                                        1 -> "Plan A (Retry 2s$sfSuffix)"
                                        2 -> "Plan A (Retry 4s$sfSuffix)"
                                        else -> "Plan A (Apple AMP API$sfSuffix)"
                                    }
                                }
                            }
                        }

                        val ampConfirmedStatic = (ampResult?.confirmedStatic == true)
                        val ampDiagSuffix = if (!ampFailTag.isNullOrEmpty()) " • AMP: $ampFailTag" else ""

                        // Plano B: artwork.m8tec.top (somente se AMP API falhou ou não encontrou match)
                        if (m3u8Found == null && ampResult == null && !ampConfirmedStatic && !isDeviceOffline()) {
                            if (cleanAlbum.isNotEmpty()) {
                                val encAlbum = URLEncoder.encode(cleanAlbum, "UTF-8")
                                m3u8Found = ArtworkFetcher.requestM3u8FromEndpoint(
                                    "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encAlbum",
                                    primaryArtist,
                                    noiseCleanedAlbum.ifEmpty { cleanAlbum },
                                    editionQualifiers,
                                    networkPolicy
                                )
                            }

                            val allowTitleAsAlbumQuery = cleanAlbum.isEmpty() || ArtworkFetcher.normalizeBase(noiseCleanedAlbum) == ArtworkFetcher.normalizeBase(noiseCleanedTitle)
                            if (m3u8Found == null && !isDeviceOffline() && cleanTitle.isNotEmpty() && allowTitleAsAlbumQuery) {
                                val queryTitleForApi = if (editionQualifiers.isNotEmpty()) noiseCleanedTitle else cleanTitle
                                if (cleanAlbum.isEmpty() || !queryTitleForApi.equals(cleanAlbum, ignoreCase = true)) {
                                    val encTitle = URLEncoder.encode(queryTitleForApi, "UTF-8")
                                    m3u8Found = ArtworkFetcher.requestM3u8FromEndpoint(
                                        "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encTitle",
                                        primaryArtist,
                                        noiseCleanedTitle.ifEmpty { cleanTitle },
                                        editionQualifiers,
                                        networkPolicy
                                    )
                                }
                            }

                            if (m3u8Found == null && !isDeviceOffline()) {
                                itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                                val officialAlbumName = itunesMatch?.albumName ?: ""
                                if (officialAlbumName.isNotEmpty() && !officialAlbumName.equals(cleanAlbum, ignoreCase = true) && !isDeviceOffline()) {
                                    val encItunesAlbum = URLEncoder.encode(officialAlbumName, "UTF-8")
                                    m3u8Found = ArtworkFetcher.requestM3u8FromEndpoint(
                                        "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encItunesAlbum",
                                        primaryArtist,
                                        officialAlbumName,
                                        ArtworkFetcher.extractEditionQualifiers(officialAlbumName, noiseCleanedTitle),
                                        networkPolicy
                                    )
                                }
                            }

                            if (m3u8Found != null && m3u8Found.isValid()) {
                                m3u8SourceLabel = when (retryStage) {
                                    1 -> "Plan B (Retry 2s$ampDiagSuffix)"
                                    2 -> "Plan B (Retry 4s$ampDiagSuffix)"
                                    else -> "Plan B (API$ampDiagSuffix)"
                                }
                            }
                        }

                        // Plano C: iTunes Search + Recorte estrito do cabeçalho HTML Apple (pula se AMP confirmou estático)
                        val needsSquareUpgrade = shouldPreferSquareArtwork() && m3u8Found != null && m3u8Found.squareUrl.isNullOrEmpty()
                        if (((m3u8Found == null && !ampConfirmedStatic) || needsSquareUpgrade) && !isDeviceOffline()) {
                            if (itunesMatch == null) {
                                itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                            }
                            val collectionViewUrl = itunesMatch?.collectionViewUrl ?: ""
                            if (collectionViewUrl.isNotEmpty() && !isDeviceOffline()) {
                                val appleVariants = ArtworkFetcher.extractM3u8FromAppleMusicPage(collectionViewUrl, networkPolicy)
                                if (appleVariants != null) {
                                    val hadNoneBefore = (m3u8Found == null)
                                    m3u8Found = ArtworkFetcher.mergeVariants(m3u8Found, appleVariants)
                                    if (hadNoneBefore || !appleVariants.squareUrl.isNullOrEmpty()) {
                                        m3u8SourceLabel = when (retryStage) {
                                            1 -> "Plan C (Retry 2s$ampDiagSuffix)"
                                            2 -> "Plan C (Retry 4s$ampDiagSuffix)"
                                            else -> "Plan C (Apple Direct .m3u8$ampDiagSuffix)"
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!blockAnimated && !isDeviceOffline()) {
                        perfAppleMs = SystemClock.elapsedRealtime() - appleLookupStartMs
                    }
                    if (generation != searchGeneration || offlineOnlyMode) return@thread

                    // Modo Fallback Spotify Canvas: tenta Spotify somente se a Apple Music não encontrou capa animada
                    if ((m3u8Found == null || !m3u8Found.isValid()) &&
                        canUseSpotifyForFetch &&
                        !prioritizeSpotifyForFetch
                    ) {
                        val spotifyFallbackRes = SpotifyCanvasClient.fetchCanvasResult(
                            context = this@BlurVideoWallpaperService,
                            trackKey = trackKey,
                            artist = artist,
                            album = album,
                            title = title,
                            net = networkPolicy
                        )
                        perfTokenMs += spotifyFallbackRes.tokenMs
                        perfSearchMs += spotifyFallbackRes.searchMs
                        perfCanvazMs += spotifyFallbackRes.canvazMs
                        perfCacheHit = perfCacheHit || spotifyFallbackRes.cacheHit
                        if (generation != searchGeneration || offlineOnlyMode) return@thread
                        if (!spotifyFallbackRes.url.isNullOrBlank()) {
                            logCanvasPerf(isEngineVisible, "spotify_fallback", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, spotifyFallbackRes.cacheHit)
                            deliverSpotifyCanvas(spotifyFallbackRes.url, "Fallback", spotifyFallbackRes.cacheHit)
                            return@thread
                        }
                    }

                    if (m3u8Found != null && m3u8Found.isValid()) {
                        saveM3u8ToDiskCache(trackKey, m3u8Found)
                        logCanvasPerf(isEngineVisible, "apple_animated", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, false)
                        val finalVariants = m3u8Found
                        val finalSourceLabel = m3u8SourceLabel
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            val selectedUrl = resolvePreferredM3u8Url(finalVariants) ?: return@post
                            cancelDelayedVerifications()
                            val aspectLabel = if (selectedUrl == finalVariants.squareUrl) "1:1" else "3:4"
                            if (!isEngineVisible) {
                                pendingM3u8Url = selectedUrl
                                pendingVideoIsSpotifyCanvas = false
                                pendingVideoFromSpotifyCache = false
                                pendingVideoAllowCrossfade = true
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = "✅ Animated $aspectLabel ($finalSourceLabel • Ready)"
                                )
                                return@post
                            }
                            isUsingOnlineCover = true
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = primaryArtist,
                                parsedAlbum = album.ifEmpty { cleanAlbum },
                                parsedTitle = title.ifEmpty { cleanTitle },
                                status = "✅ Animated $aspectLabel ($finalSourceLabel)"
                            )
                            startVideoPlayback(selectedUrl)
                        }
                    } else {
                        var safeOnlineStatic: Bitmap? = null
                        var fromAppleAmpStatic = false
                        var fromDeezer = false
                        var fromPlayerArtUri = false

                        // 1. Capa estática 1000x1000 direta da Apple AMP API (quando álbum exato confirmado estático)
                        val ampStaticUrl = ampResult?.staticArtworkUrl ?: ""
                        if (ampStaticUrl.isNotEmpty() && !isDeviceOffline()) {
                            val ampStaticBmp = ArtworkFetcher.downloadBitmapFromUrl(ampStaticUrl, networkPolicy)
                            safeOnlineStatic = makeGlSafeBitmap(ampStaticBmp)
                            if (safeOnlineStatic != null) {
                                fromAppleAmpStatic = true
                            }
                        }

                        // 2. Fallback estático iTunes 1000x1000
                        if (safeOnlineStatic == null && !isDeviceOffline()) {
                            if (itunesMatch == null) {
                                itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                            }
                            val highResArtUrl = itunesMatch?.artworkUrl ?: ""
                            if (highResArtUrl.isNotEmpty() && !isDeviceOffline()) {
                                val downloadedStatic = ArtworkFetcher.downloadBitmapFromUrl(highResArtUrl, networkPolicy)
                                safeOnlineStatic = makeGlSafeBitmap(downloadedStatic)
                            }
                        }

                        // 3. Fallback estático Deezer 1000x1000
                        if (safeOnlineStatic == null && !isDeviceOffline()) {
                            val deezerCoverUrl = ArtworkFetcher.queryDeezerCoverUrl(primaryArtist, album, title, networkPolicy)
                            if (deezerCoverUrl.isNotEmpty() && !isDeviceOffline()) {
                                val deezerBmp = ArtworkFetcher.downloadBitmapFromUrl(deezerCoverUrl, networkPolicy)
                                safeOnlineStatic = makeGlSafeBitmap(deezerBmp)
                                if (safeOnlineStatic != null) {
                                    fromDeezer = true
                                }
                            }
                        }

                        // 4. Fallback artUri do player
                        if (safeOnlineStatic == null && artUri.isNotEmpty()) {
                            val allowNetForUri = !offlineOnlyMode && !isDeviceOffline()
                            val uriBmp = loadBitmapFromArtUri(artUri, allowNetwork = allowNetForUri)
                            safeOnlineStatic = makeGlSafeBitmap(uriBmp)
                            if (safeOnlineStatic != null) {
                                fromPlayerArtUri = true
                            }
                        }

                        val noServerResponded = (lastAnyHttpResponseRealtimeMs < fetchStartMs)
                        if (safeOnlineStatic == null && searchMode == 1 && noServerResponded) {
                            tripSlowNetworkCircuit()
                        }

                        if (generation != searchGeneration || offlineOnlyMode) return@thread

                        if (safeOnlineStatic != null) {
                            saveStaticCoverToDisk(trackKey, safeOnlineStatic, verifiedStatic = !blockAnimated && !fromPlayerArtUri)
                        }

                        val finalStatic = safeOnlineStatic
                        val finalFromAmpStatic = fromAppleAmpStatic
                        val finalFromDeezer = fromDeezer
                        val finalFromUri = fromPlayerArtUri
                        val finalAmpSfSuffix = if (!ampStorefront.isNullOrEmpty()) " [$ampStorefront]" else ""
                        val finalAmpFailSuffix = if (!ampFailTag.isNullOrEmpty()) " • AMP: $ampFailTag" else ""
                        val trippedAutoOffline = isAutoSlowOfflineActive()
                        logCanvasPerf(
                            isEngineVisible,
                            if (finalStatic != null) "static_online" else "none",
                            perfAppleMs,
                            perfTokenMs,
                            perfSearchMs,
                            perfCanvazMs,
                            perfCacheHit
                        )
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            if (finalStatic != null) {
                                isUsingOnlineCover = true
                                cancelDelayedVerifications()
                                val staticStatus = when {
                                    finalFromUri -> "🖼️ Static (Player Art URI$finalAmpFailSuffix)"
                                    finalFromDeezer -> "🖼️ Static (Deezer 1000x1000$finalAmpFailSuffix)"
                                    finalFromAmpStatic && retryStage == 1 -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix - Retry 2s)"
                                    finalFromAmpStatic && retryStage == 2 -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix - Retry 4s)"
                                    finalFromAmpStatic -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix)"
                                    animatedCoversMode == 2 -> "🖼️ Static HD (iTunes 1000x1000 - Animated Off)"
                                    blockAnimated -> "📶 Static (iTunes 1000x1000 - Wi-Fi Only)"
                                    retryStage == 1 -> "🖼️ Static (iTunes 1000x1000 - Retry 2s$finalAmpFailSuffix)"
                                    retryStage == 2 -> "🖼️ Static (iTunes 1000x1000 - Retry 4s$finalAmpFailSuffix)"
                                    else -> "🖼️ Static (iTunes 1000x1000$finalAmpFailSuffix)"
                                }
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = staticStatus
                                )
                                if (isEngineVisible) {
                                    hasUpdatedCoverForCurrentTrack = true
                                    updateCoverColorsForPixelLockscreen(finalStatic)
                                    uploadStaticBitmapToOpenGL(finalStatic, isDefaultFullWallpaper = false)
                                }
                            } else {
                                isUsingOnlineCover = false
                                val fallbackStatus = when {
                                    trippedAutoOffline -> "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                                    retryStage == 1 -> "📱 Static (Notification Fallback - Verified 2s$finalAmpFailSuffix)"
                                    retryStage == 2 -> "📱 Static (Notification Fallback - Verified 4s$finalAmpFailSuffix)"
                                    else -> "📱 Static (Notification Fallback - Waiting 2s/4s check$finalAmpFailSuffix)"
                                }
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = fallbackStatus
                                )
                                checkCurrentMusic()

                                if (retryStage >= 2 && !hasUpdatedCoverForCurrentTrack) {
                                    showDefaultWallpaper()
                                }
                            }
                        }
                    }
                } catch (e: Throwable) {
                    mainHandler.post { isSearchInProgress = false }
                    Log.e("BlurWallpaper", "Erro ao buscar capa", e)
                }
            }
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

        private fun buildMetadataStaticLayout(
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

        private fun subsampleFarFboPixels(fullPixels: IntArray): IntArray {
            val step = 3
            val out = ArrayList<Int>(640)
            var y = 0
            while (y < farFboHeight) {
                val rowOff = y * farFboWidth
                var x = 0
                while (x < farFboWidth) {
                    out.add(fullPixels[rowOff + x])
                    x += step
                }
                y += step
            }
            return IntArray(out.size) { out[it] }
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
            val subPixels = if (sampleDynamicColor || sampleVibrantHalo || sampleText3Colors || sampleOrbPalette) subsampleFarFboPixels(fullPixels) else null
            if (sampleDynamicColor && subPixels != null) {
                val extracted = ArtworkFetcher.extractReadableCoverAccentColorFromPixels(subPixels)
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
            if (sampleVibrantHalo && subPixels != null) {
                val extractedHalo = extractVibrantHaloColorFromPixels(subPixels)
                hasVibrantHaloColorForCurrentTrack = true
                if (displayMode == 2) {
                    hasVideoVibrantHaloColorExtractedForCurrentTrack = true
                }
                if (currentVibrantHaloColor != extractedHalo) {
                    currentVibrantHaloColor = extractedHalo
                    clearLyricsGlowCache()
                    if (userMetadataGlowMode != 0) metadataTextureDirty = true
                    if (userLyricsGlowMode != 0) lyricsTextureDirty = true
                }
            }
            if (sampleText3Colors && subPixels != null) {
                currentText3Colors = extractText3ColorPaletteFromPixels(subPixels)
                hasText3ColorsForCurrentTrack = true
                if (displayMode == 2) {
                    hasVideoText3ColorsExtractedForCurrentTrack = true
                }
            }
            if (sampleOrbPalette && subPixels != null) {
                currentOrbColors = ArtworkFetcher.extractOrbPaletteFromPixels(subPixels)
                hasOrbPaletteForCurrentTrack = true
            }
            if (sampleBgLuma) {
                val homeBlend = getHomeLyricsBlend(effectiveHomeAlpha)
                val metaCenterFrac = (resolveActiveMetadataVerticalPercent(homeBlend) / 100f).coerceIn(0.06f, 0.94f)
                val lyrCenterFrac = (resolveActiveLyricsVerticalPercent(homeBlend) / 100f).coerceIn(0.06f, 0.94f)
                val rawMetaLuma = ArtworkFetcher.computeVerticalBandLumaFromPixels(
                    fullPixels, farFboWidth, farFboHeight, metaCenterFrac, halfBandFrac = 0.09f
                )
                val rawLyrLuma = ArtworkFetcher.computeVerticalBandLumaFromPixels(
                    fullPixels, farFboWidth, farFboHeight, lyrCenterFrac, halfBandFrac = 0.10f
                )
                val dimFactor = (1f - (userCoverDim + computeNightDimmerFraction()).coerceIn(0f, 0.75f))
                val adjMetaLuma = (rawMetaLuma * dimFactor).coerceIn(0f, 1f)
                val adjLyrLuma = (rawLyrLuma * dimFactor).coerceIn(0f, 1f)
                hasSampledBgLumaForCurrentTrack = true
                if (abs(adjMetaLuma - currentMetadataBgLuma) >= 0.07f) {
                    currentMetadataBgLuma = adjMetaLuma
                    metadataTextureDirty = true
                }
                if (abs(adjLyrLuma - currentLyricsBgLuma) >= 0.07f) {
                    currentLyricsBgLuma = adjLyrLuma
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
                    clearLyricsGlowCache()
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

            val (typefaces, fontLetterSpacing, useUppercase) = resolveFontSpec(userMetadataFontStyle)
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
                val titleLayout = if (title.isNotEmpty()) buildMetadataStaticLayout(title, titlePaint, boxWidthPx, alignment, titleMaxLines) else null
                val artistLayout = if (artist.isNotEmpty()) buildMetadataStaticLayout(artist, artistPaint, boxWidthPx, alignment, artistMaxLines) else null
                val albumLayout = if (album.isNotEmpty()) buildMetadataStaticLayout(album, albumPaint, boxWidthPx, alignment, 1) else null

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
                    val outerLayout = buildMetadataStaticLayout(textStr, glowPaint, boxWidthPx, alignment, maxLines)
                    canvas.save()
                    canvas.translate(boxLeftPx.toFloat(), yPos)
                    // 1. Halo externo suave (sem empilhamento opaco)
                    outerLayout.draw(canvas)
                    // 2. Núcleo interno macio
                    glowPaint.color = Color.argb(coreAlpha, haloR, haloG, haloB)
                    glowPaint.maskFilter = BlurMaskFilter(coreRadius, BlurMaskFilter.Blur.NORMAL)
                    val coreLayout = buildMetadataStaticLayout(textStr, glowPaint, boxWidthPx, alignment, maxLines)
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
            clearLyricsGlowCache()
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
            clearLyricsGlowCache()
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
                                clearLyricsGlowCache()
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

        private fun clearLyricsGlowCache() {
            for (entry in lyricsGlowCache.values) {
                try {
                    if (!entry.bitmap.isRecycled) entry.bitmap.recycle()
                } catch (_: Throwable) {}
            }
            lyricsGlowCache.clear()
            lyricsWaveLayoutCache.clear()
        }

        private fun getOrBuildLyricGlowEntry(
            displayText: String,
            boxWidthPx: Int,
            alignment: Layout.Alignment,
            maxLines: Int,
            textSizePx: Float,
            typeface: Typeface,
            letterSpacing: Float,
            haloColor: Int,
            glowMode: Int,
            density: Float,
            isBgVocal: Boolean
        ): LyricGlowCacheEntry? {
            if (glowMode == 0 || displayText.isEmpty() || boxWidthPx <= 0) return null
            val isMonoCover = isHaloColorMonochrome(haloColor)
            val monoAtten = if (isMonoCover) 0.50f else 1.0f
            val resolvedHalo = clampVibrantHaloColor(haloColor, glowMode)
            val cacheKey = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${textSizePx.toInt()}|$userLyricsFontStyle|$resolvedHalo|$glowMode|$isMonoCover|$isBgVocal"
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

                val glowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    textSize = textSizePx
                    this.typeface = typeface
                    this.letterSpacing = letterSpacing
                    color = Color.argb(outerAlpha, hr, hg, hb)
                    maskFilter = BlurMaskFilter(outerRadius, BlurMaskFilter.Blur.NORMAL)
                }
                val outerLayout = buildMetadataStaticLayout(displayText, glowPaint, boxWidthPx, alignment, maxLines)
                val bmpW = (boxWidthPx + padX * 2).coerceIn(16, 2048)
                val bmpH = (outerLayout.height + padY * 2).coerceIn(16, 1280)
                val glowBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                val glowCanvas = Canvas(glowBmp)

                glowCanvas.save()
                glowCanvas.translate(padX.toFloat(), padY.toFloat())
                // 1. Halo externo suave (degradê orgânico sem platô opaco)
                outerLayout.draw(glowCanvas)
                // 2. Núcleo interno macio
                glowPaint.color = Color.argb(coreAlpha, hr, hg, hb)
                glowPaint.maskFilter = BlurMaskFilter(coreRadius, BlurMaskFilter.Blur.NORMAL)
                val coreLayout = buildMetadataStaticLayout(displayText, glowPaint, boxWidthPx, alignment, maxLines)
                coreLayout.draw(glowCanvas)
                glowCanvas.restore()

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
            locale: Locale,
            isBgVocal: Boolean
        ): LyricWaveLayoutEntry {
            val firstStart = words.firstOrNull()?.startMs ?: 0L
            val lastEnd = words.lastOrNull()?.endMs ?: 0L
            val cacheKey = "$displayText|$boxWidthPx|${alignment.ordinal}|$maxLines|${measurePaint.textSize.toInt()}|$userLyricsFontStyle|$firstStart|$lastEnd|$isBgVocal"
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
            val glyphPaint = TextPaint(basePaint).apply {
                shader = null
                color = Color.argb(baseFullAlpha, baseR, baseG, baseB)
            }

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
            val sungPaint = TextPaint(basePaint).apply {
                color = fullColor
                if (glowEntry != null) {
                    clearShadowLayer()
                } else {
                    setShadowLayer(shadowRadius, 0f, shadowDy, Color.argb(shadowAlpha, 0, 0, 0))
                }
            }

            for (row in 0 until baseLayout.lineCount) {
                val rowStart = baseLayout.getLineStart(row)
                val rowEnd = baseLayout.getLineEnd(row)
                if (clampedSung <= rowStart.toFloat()) break

                val rowTop = baseLayout.getLineTop(row).toFloat() - 4f
                val rowBot = baseLayout.getLineBottom(row).toFloat() + 4f

                if (clampedSung >= rowEnd.toFloat()) {
                    sungPaint.shader = null
                    val fullRowLayout = buildMetadataStaticLayout(displayText, sungPaint, boxWidthPx, alignment, maxLines)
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
                    val sweepLayout = buildMetadataStaticLayout(displayText, sungPaint, boxWidthPx, alignment, maxLines)
                    canvas.save()
                    canvas.clipRect((-boxLeftPx).toFloat(), rowTop, (boxWidthPx + sideMarginPx).toFloat(), rowBot)
                    sweepLayout.draw(canvas)
                    canvas.restore()
                    break
                }
            }
        }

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

            try {
                val (typefaces, fontLetterSpacing, useUppercase) = resolveFontSpec(userLyricsFontStyle)
                val (activeTypeface, secondaryTypeface) = typefaces
                val locale = Locale.getDefault()

                val texScale = targetW.toFloat() / surfaceWidth.coerceAtLeast(1).toFloat()
                val dm = resources.displayMetrics
                val density = dm.density * texScale
                val scale = userLyricsTextSizePercent / 100f
                val activeSp = 18.5f * scale
                val secondarySp = activeSp * 0.82f
                val bgSp = activeSp * 0.78f
                val minLyrMarginDp = when (userLyricsGlowMode) {
                    3 -> 32f
                    2 -> 28f
                    else -> 24f
                }
                val sideMarginPx = (minLyrMarginDp * density).toInt().coerceAtLeast(8)
                val availWidthPx = (targetW - sideMarginPx * 2).coerceAtLeast(64)
                val boxWidthPx = (availWidthPx * (userLyricsWidthPercent / 100f)).toInt().coerceAtLeast(64)
                val padVPx = (10f * density).toInt().coerceAtLeast(4)
                val lineGapPx = (6f * density).toInt().coerceAtLeast(3)
                val bgGapPx = (3f * density).toInt().coerceAtLeast(2)

                // Se houver 2 linhas ativas simultâneas, não duplica o verso anterior
                val hasDualActive = activeIndices.size == 2
                val firstActiveIdx = activeIndices.firstOrNull() ?: effectiveIdx
                val lastActiveIdx = activeIndices.lastOrNull() ?: effectiveIdx
                val prevLine = if (!hasDualActive && userLyricsLayoutLines == 3 && firstActiveIdx - 1 in lines.indices) {
                    lines[firstActiveIdx - 1]
                } else null
                val nextLine = if (userLyricsLayoutLines >= 2) {
                    val nextIdx = if (effectiveIdx < 0) 0 else lastActiveIdx + 1
                    if (nextIdx in lines.indices) lines[nextIdx] else null
                } else null

                // Inversão de dueto (isOppositeVoice): só inverte de lado quando largura >= 85%
                val allowOppositeFlip = (userLyricsWidthPercent >= 85)
                fun resolveAlignmentForVoice(isOppositeVoice: Boolean): Layout.Alignment {
                    return when {
                        allowOppositeFlip && isOppositeVoice && userLyricsAlignment == 0 -> Layout.Alignment.ALIGN_OPPOSITE
                        allowOppositeFlip && isOppositeVoice && userLyricsAlignment == 2 -> Layout.Alignment.ALIGN_NORMAL
                        userLyricsAlignment == 0 -> Layout.Alignment.ALIGN_NORMAL
                        userLyricsAlignment == 2 -> Layout.Alignment.ALIGN_OPPOSITE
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

                val activeMaxLines = if (userLyricsWidthPercent <= 70) 3 else 2
                val secondaryMaxLines = if (userLyricsWidthPercent <= 70 && userLyricsLayoutLines <= 2) 2 else 1

                // Cor do texto nas letras: branco padrão ou branco puro para o gradiente animado no shader GPU
                val baseAccentColor = Color.WHITE
                val baseR = Color.red(baseAccentColor)
                val baseG = Color.green(baseAccentColor)
                val baseB = Color.blue(baseAccentColor)

                val bgLuma = currentLyricsBgLuma.coerceIn(0f, 1f)
                val brightBoost = ((bgLuma - 0.42f) / 0.34f).coerceIn(0f, 1f)
                val useExtraHalo = brightBoost > 0.25f

                val activeAlpha = if (!isTransitioning) {
                    255
                } else if (isAnyKaraokeFrame) {
                    (210f + 45f * transEase).toInt().coerceIn(0, 255)
                } else {
                    (120f + 135f * transEase).toInt().coerceIn(0, 255)
                }
                val karaokeUnsungAlpha = if (!isTransitioning) {
                    90
                } else {
                    (74f + 16f * transEase).toInt().coerceIn(0, 255)
                }
                val prevAlpha = if (!isTransitioning) {
                    90
                } else if (lyricsSlideDirection >= 0f) {
                    (210f - 120f * transEase).toInt().coerceIn(0, 255)
                } else {
                    (90f * transEase).toInt().coerceIn(0, 255)
                }
                val nextAlpha = if (!isTransitioning) {
                    115
                } else if (lyricsSlideDirection >= 0f) {
                    (115f * transEase).toInt().coerceIn(0, 255)
                } else {
                    (210f - 95f * transEase).toInt().coerceIn(0, 255)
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

                val hasLyricsColorGlow = (userLyricsGlowMode != 0)
                // Micro-sombra escura super justa (1.2-2.0 px) quando o halo colorido está ativo
                val activeShadowRadius = if (hasLyricsColorGlow) (1.4f + 0.6f * brightBoost) else (5.0f + 4.5f * brightBoost) * density
                val activeShadowDy = if (hasLyricsColorGlow) 0.9f else (1.6f + 0.6f * brightBoost) * density
                val secShadowRadius = (3.5f + 3.5f * brightBoost) * density
                val secShadowDy = (1.2f + 0.5f * brightBoost) * density
                val bgShadowRadius = if (hasLyricsColorGlow) (1.2f + 0.5f * brightBoost) else (3.8f + 3.5f * brightBoost) * density
                val bgShadowDy = if (hasLyricsColorGlow) 0.8f else (1.2f + 0.5f * brightBoost) * density

                val prevPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = prevColor
                    textSize = secondarySizePx
                    typeface = secondaryTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(secShadowRadius, 0f, secShadowDy, Color.argb(prevShadowAlpha, 0, 0, 0))
                }
                val nextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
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
                    buildMetadataStaticLayout(fmtText(it), prevPaint, boxWidthPx, prevAlignment, secondaryMaxLines)
                }
                val nextLayout = nextLine?.text?.takeIf { it.isNotBlank() }?.let {
                    buildMetadataStaticLayout(fmtText(it), nextPaint, boxWidthPx, nextAlignment, secondaryMaxLines)
                }

                // Pré-monta layouts das 1 ou 2 linhas ativas + seus backing vocals (x-bg)
                val preparedActiveLines = ArrayList<Triple<LyricLine, StaticLayout, Pair<TextPaint, Layout.Alignment>>>(2)
                val preparedActiveTexts = ArrayList<String>(2)
                val preparedActiveKaraoke = ArrayList<Boolean>(2)
                val preparedBgsPerLine = ArrayList<List<Pair<LyricBackgroundVocal, Triple<String, StaticLayout, TextPaint>>>>(2)

                val karaokeTailMs = getKaraokeTailWindowMs()
                for (aIdx in activeIndices) {
                    val line = lines[aIdx]
                    val dispText = fmtText(line.text).takeIf { it.isNotBlank() } ?: continue
                    val lineKaraoke = allowKaraoke && line.isWordSynced && posMs in line.timeMs..(line.endMs + karaokeTailMs)
                    val lineAlignment = resolveAlignmentForVoice(line.isOppositeVoice)
                    val linePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                        color = if (lineKaraoke) karaokeUnsungColor else fullColor
                        textSize = activeSizePx
                        typeface = activeTypeface
                        letterSpacing = fontLetterSpacing
                        setShadowLayer(activeShadowRadius, 0f, activeShadowDy, Color.argb(activeShadowAlpha, 0, 0, 0))
                    }
                    val lineLayout = buildMetadataStaticLayout(dispText, linePaint, boxWidthPx, lineAlignment, activeMaxLines)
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
                        val bgKaraoke = allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + karaokeTailMs)
                        val bgPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                            color = if (bgKaraoke) bgUnsungColor else bgFullColor
                            textSize = bgSizePx
                            typeface = secondaryTypeface
                            letterSpacing = fontLetterSpacing
                            setShadowLayer(bgShadowRadius, 0f, bgShadowDy, Color.argb(bgShadowAlpha, 0, 0, 0))
                        }
                        val bgLayout = buildMetadataStaticLayout(bgDisp, bgPaint, boxWidthPx, lineAlignment, 2)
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
                    hasLyricsTexture = false
                    return
                }

                val lineStepPx = (secondarySizePx * 1.25f + lineGapPx).coerceAtLeast(14f * density)
                val glowPadExtraV = when (userLyricsGlowMode) {
                    3 -> (32f * density).toInt()
                    2 -> (24f * density).toInt()
                    1 -> (16f * density).toInt()
                    else -> 0
                }
                val extraSlidePadPx = max((lineStepPx * 0.55f).toInt().coerceAtLeast((10f * density).toInt()), glowPadExtraV)
                val slideOffsetPx = if (isTransitioning) {
                    (1f - transEase) * (lineStepPx * 0.48f) * lyricsSlideDirection
                } else {
                    0f
                }

                val texH = (contentH + padVPx * 2 + extraSlidePadPx * 2).coerceIn(16, 1280)
                val bmp = Bitmap.createBitmap(targetW, texH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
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
                            haloColor = currentVibrantHaloColor,
                            glowMode = userLyricsGlowMode,
                            density = density,
                            isBgVocal = false
                        )
                    } else null

                    canvas.save()
                    canvas.translate(aLeft.toFloat(), drawY)
                    if (lineKaraoke && userLyricsSyllableAnim == 1 && line.words.isNotEmpty()) {
                        val waveEntry = getOrBuildLyricWaveLayout(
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
                        val bgKaraoke = allowKaraoke && bg.isWordSynced && posMs in bg.startMs..(bg.endMs + karaokeTailMs)
                        val bgGlowEntry = if (hasLyricsColorGlow) {
                            getOrBuildLyricGlowEntry(
                                displayText = bgDisp,
                                boxWidthPx = boxWidthPx,
                                alignment = lineAlign,
                                maxLines = 2,
                                textSizePx = bgSizePx,
                                typeface = secondaryTypeface,
                                letterSpacing = fontLetterSpacing,
                                haloColor = currentVibrantHaloColor,
                                glowMode = userLyricsGlowMode,
                                density = density,
                                isBgVocal = true
                            )
                        } else null
                        canvas.save()
                        canvas.translate(aLeft.toFloat(), drawY)
                        if (bgKaraoke && userLyricsSyllableAnim == 1 && bg.words.isNotEmpty()) {
                            val bgWaveEntry = getOrBuildLyricWaveLayout(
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

                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lyricsTextureId)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()

                lyricsTexWidth = targetW
                lyricsTexHeight = texH
                lyricsRenderedHeightPx = texH.toFloat() / texScale
                hasLyricsTexture = true
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao renderizar textura de letras", e)
                hasLyricsTexture = false
            }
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
            clearLyricsGlowCache()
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
        const val DEFAULT_VIBRANT_HALO_COLOR = 0xFFE6ECF7.toInt()
        const val DEFAULT_CUSTOM_TEXT_COLOR_1 = 0xFFFF6B9D.toInt()
        const val DEFAULT_CUSTOM_TEXT_COLOR_2 = 0xFFA66CFF.toInt()
        const val DEFAULT_CUSTOM_TEXT_COLOR_3 = 0xFF5CE1E6.toInt()

        fun defaultText3ColorsCopy(): IntArray = intArrayOf(
            0xFFFFFFFF.toInt(),
            0xFFDCE7F9.toInt(),
            0xFFB9CBE6.toInt()
        )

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
