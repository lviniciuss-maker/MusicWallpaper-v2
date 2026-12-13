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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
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

@OptIn(UnstableApi::class)
class BlurVideoWallpaperService : WallpaperService() {

    private data class ItunesCandidate(
        val albumName: String,
        val collectionViewUrl: String,
        val artworkUrl: String,
        val score: Int
    )

    private data class M3u8Variants(
        val tallUrl: String?,
        val squareUrl: String?
    ) {
        fun isValid(): Boolean = !tallUrl.isNullOrEmpty() || !squareUrl.isNullOrEmpty()
    }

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

    private val activeEngines = CopyOnWriteArraySet<BlurVideoEngine>()
    private val m3u8Cache = ConcurrentHashMap<String, M3u8Variants>()
    private val m3u8Timestamps = ConcurrentHashMap<String, Long>()
    private val staticCoverCache = ConcurrentHashMap<String, Bitmap>()
    private val diskCacheLock = Any()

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
        thread { loadM3u8DiskIndex() }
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

    private fun hashTrackKey(trackKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(trackKey.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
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

    private fun isCompleteImageBytes(bytes: ByteArray): Boolean {
        val len = bytes.size
        if (len < 16) return false

        // JPEG: SOI (FF D8) ... EOI (FF D9) perto do final (tolerando padding 0x00)
        if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            var end = len - 1
            while (end > 2 && bytes[end].toInt() == 0) end--
            val scanStart = max(2, end - 16)
            for (i in end downTo scanStart) {
                if ((bytes[i - 1].toInt() and 0xFF) == 0xFF && (bytes[i].toInt() and 0xFF) == 0xD9) {
                    return true
                }
            }
            return false
        }

        // PNG: assinatura 89 50 4E 47 ... chunk final IEND + CRC (49 45 4E 44 AE 42 60 82)
        if ((bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1].toInt() == 0x50 &&
            bytes[2].toInt() == 0x4E &&
            bytes[3].toInt() == 0x47
        ) {
            val scanStart = max(8, len - 24)
            for (i in (len - 8) downTo scanStart) {
                if (bytes[i].toInt() == 0x49 &&
                    bytes[i + 1].toInt() == 0x45 &&
                    bytes[i + 2].toInt() == 0x4E &&
                    bytes[i + 3].toInt() == 0x44 &&
                    (bytes[i + 4].toInt() and 0xFF) == 0xAE &&
                    (bytes[i + 5].toInt() and 0xFF) == 0x42 &&
                    (bytes[i + 6].toInt() and 0xFF) == 0x60 &&
                    (bytes[i + 7].toInt() and 0xFF) == 0x82
                ) {
                    return true
                }
            }
            return false
        }

        // WebP: RIFF + tamanho little-endian + WEBP
        if (bytes[0].toInt() == 'R'.code &&
            bytes[1].toInt() == 'I'.code &&
            bytes[2].toInt() == 'F'.code &&
            bytes[3].toInt() == 'F'.code &&
            bytes[8].toInt() == 'W'.code &&
            bytes[9].toInt() == 'E'.code &&
            bytes[10].toInt() == 'B'.code &&
            bytes[11].toInt() == 'P'.code
        ) {
            val riffPayload = (bytes[4].toLong() and 0xFFL) or
                    ((bytes[5].toLong() and 0xFFL) shl 8) or
                    ((bytes[6].toLong() and 0xFFL) shl 16) or
                    ((bytes[7].toLong() and 0xFFL) shl 24)
            return len.toLong() >= (8L + riffPayload)
        }

        return true
    }

    private fun saveStaticCoverToDisk(trackKey: String, bitmap: Bitmap, verifiedStatic: Boolean) {
        putStaticCoverInRam(trackKey, bitmap)
        thread {
            synchronized(diskCacheLock) {
                var tmpFile: File? = null
                try {
                    val dir = getCoversCacheDir()
                    val hash = hashTrackKey(trackKey)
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
                val hash = hashTrackKey(trackKey)
                val verifiedFile = File(dir, "s_$hash.jpg")
                val cellularFile = File(dir, "c_$hash.jpg")
                val file = when {
                    verifiedFile.exists() -> verifiedFile
                    allowCellularTemporary && cellularFile.exists() -> cellularFile
                    else -> null
                } ?: return null

                val bytes = file.readBytes()
                if (!isCompleteImageBytes(bytes)) {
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
                    val hash = hashTrackKey(trackKey)
                    File(coversDir, "s_$hash.jpg").delete()
                    File(coversDir, "c_$hash.jpg").delete()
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
        private var currentTrackTitle: String = ""
        private var currentTrackArtist: String = ""
        private var currentTrackAlbum: String = ""
        private var pendingMetaTitle: String = ""
        private var pendingMetaArtist: String = ""
        private var pendingMetaAlbum: String = ""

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
        private var wasUnlockedForOffset = false
        private var offsetSlideAnimator: ValueAnimator? = null

        private var userLandscapeHorizontal = 0.50f
        private var userBlurColorTint = 0.00f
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
        // 0 = Lento (0.6x) | 1 = Médio (1.0x) | 2 = Dinâmico (1.5x)
        private var userHomeBlurFluidSpeed = 1
        private var userHomeBlurFluidFrosted = false
        private var userLockStaticFluidBg = false
        private var userLockStaticFluidFrosted = false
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
        private var userMetadataVerticalPercent = 78
        private var userMetadataAlignment = 1
        private var userMetadataTextSize = 1
        private var userMetadataFontStyle = 0
        private var userMetadataAnimation = 0
        private var pauseDelayMs = 5000L
        private var staticCoverZoomEnabled = false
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
        private val slowNetworkCooldownMs = 30_000L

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
        private var staticZoomStartMs = 0L
        private var fluidPhaseSec = 0f
        private var lastFluidTickMs = 0L
        private var isAnimationLoopRunning = false
        private val fluidPhaseWrapRad = 628.3185f

        private val animationLoopRunnable = object : Runnable {
            override fun run() {
                val runZoom = shouldRunStaticZoom()
                val runFluid = shouldRunAnyFluid()
                if (!runZoom && !runFluid) {
                    isAnimationLoopRunning = false
                    lastFluidTickMs = 0L
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (runZoom) {
                    if (staticZoomStartMs == 0L) staticZoomStartMs = now
                    val cycle = staticCoverZoomCycleMs.coerceAtLeast(4000L)
                    val phase = ((now - staticZoomStartMs) % cycle).toDouble() / cycle.toDouble()
                    val wave = (1.0 - cos(phase * 2.0 * PI)) * 0.5
                    currentStaticZoom = 1.0f + (staticZoomMaxDelta * wave.toFloat())
                }
                if (runFluid) {
                    if (lastFluidTickMs == 0L) {
                        lastFluidTickMs = now
                    } else {
                        val dtSec = ((now - lastFluidTickMs) / 1000f).coerceIn(0f, 0.1f)
                        lastFluidTickMs = now
                        fluidPhaseSec = (fluidPhaseSec + dtSec * getActiveFluidSpeedMultiplier()) % fluidPhaseWrapRad
                    }
                } else {
                    lastFluidTickMs = 0L
                }

                if (trackFadeAnimator?.isRunning != true &&
                    homeFadeAnimator?.isRunning != true &&
                    offsetSlideAnimator?.isRunning != true
                ) {
                    drawFrame(updateTex = false, forceBlurPass = false)
                }
                mainHandler.postDelayed(this, getAnimationFrameIntervalMs())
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
        private var isEngineVisible = false
        private var currentPlayingM3u8Url: String? = null

        // Controle de economia de dados com a tela apagada (adiamento seguro de vídeo e buscas online)
        private var pendingM3u8Url: String? = null
        private var pendingVideoAllowCrossfade: Boolean = true
        private var pendingOnlineFetchTrackKey: String = ""
        private var pendingOnlineFetchArtist: String = ""
        private var pendingOnlineFetchAlbum: String = ""
        private var pendingOnlineFetchTitle: String = ""
        private var pendingOnlineFetchArtUri: String = ""
        private var forceOnlineReloadWhileAppOpen: Boolean = false

        private var currentTrackKey: String = ""
        private var searchGeneration = 0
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
                            clearPendingDeferredPlayback()
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            currentPlayingM3u8Url = null
                            clearAllArtworkCaches {
                                mainHandler.post {
                                    if (decoderSurface != null) {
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
                            val prevWifiOnly = wifiOnlyAnimatedMode
                            val prevForceSquare = userForceSquareCover
                            val prevCacheLimitMb = artworkCacheLimitMb
                            loadUserPreferences()
                            loadHomeWallpaperToOpenGL()
                            val cacheLimitChanged = (prevCacheLimitMb != artworkCacheLimitMb)
                            if (prevSearchMode != searchMode || prevWifiOnly != wifiOnlyAnimatedMode) {
                                slowNetworkCircuitUntilMs = 0L
                                clearPendingDeferredPlayback()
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
                            if (!staticCoverZoomEnabled) {
                                currentStaticZoom = 1.0f
                            }
                            if (userShowTrackMetadata &&
                                (displayMode == 1 || displayMode == 2) &&
                                currentTrackTitle.isEmpty() &&
                                (pendingMetaTitle.isNotEmpty() || pendingMetaArtist.isNotEmpty())
                            ) {
                                commitPendingTrackMetadata()
                            }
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
            mainHandler.post {
                try {
                    keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                    gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
                    loadUserPreferences()
                    initOpenGL(holder.surface)
                    initPlayer()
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
                    loadUserPreferences()
                    checkForBackgroundUpdateIfNeeded()
                    checkCurrentMusic()
                    resumeDeferredPlaybackIfNeeded()
                    syncLockAndHomeState()
                    updateGyroRegistration()
                    mainHandler.postDelayed(activePollRunnable, 1000L)
                    val needFarOnResume = (homeUseAlbumBlur && !hasReadyHomeBlur()) ||
                            (userLockStaticFluidBg && displayMode == 1 && !hasValidFarBlurTexture)
                    drawFrame(updateTex = false, forceBlurPass = !hasValidBlurTexture || needFarOnResume)
                    updateAnimationLoopState()
                } else {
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
                        activeTopOffset = userTopOffset
                        activeCoverExpansion = userCoverExpansion
                        if (abs(activeBlurScale - userBlurScale) > 0.0005f) {
                            activeBlurScale = userBlurScale
                            hasValidBlurTexture = false
                            hasValidFarBlurTexture = false
                        }
                        if (activeVideoRole == VIDEO_ROLE_HOME) {
                            stopActiveVideoPlayback(clearHomeFrame = true)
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
            isEngineVisible = false
            mainHandler.post {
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
            stopActiveVideoPlayback(clearHomeFrame = true)
            currentPlayingM3u8Url = null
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
                    if (decoderSurface != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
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

        private fun clearPendingDeferredPlayback() {
            pendingM3u8Url = null
            pendingOnlineFetchTrackKey = ""
            pendingOnlineFetchArtist = ""
            pendingOnlineFetchAlbum = ""
            pendingOnlineFetchTitle = ""
            pendingOnlineFetchArtUri = ""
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

            // Se estamos na Tela Inicial em "Apenas Tela de Bloqueio", mantém o stream .m3u8 adiado até voltar ao Bloqueio
            if (lockscreenOnlyMode && onHomeStatic) return

            val deferredUrl = pendingM3u8Url
            if (!deferredUrl.isNullOrEmpty()) {
                if (!shouldBlockAnimatedForNetwork() && !isAutoSlowOfflineActive()) {
                    pendingM3u8Url = null
                    isUsingOnlineCover = true
                    val cachedV = m3u8Cache[currentTrackKey]
                    val aspectLabel = if (deferredUrl == cachedV?.squareUrl) "1:1" else "3:4"
                    saveAndBroadcastDebugMetadata(status = "⚡ Animated $aspectLabel .m3u8 (Resumed)")
                    startVideoPlayback(deferredUrl, allowCrossfade = pendingVideoAllowCrossfade)
                    return
                } else {
                    pendingM3u8Url = null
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
            if (userHomeBlurFluidEnabled && !hasValidFarBlurTexture) return false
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

        private fun shouldRunStaticZoom(): Boolean {
            return staticCoverZoomEnabled &&
                    displayMode == 1 &&
                    hasStaticTexture &&
                    isEngineVisible &&
                    homeTransitionAlpha < 0.999f &&
                    !isBatterySaverActive()
        }

        private fun getHomeFluidSpeedMultiplier(): Float = when (userHomeBlurFluidSpeed) {
            0 -> 0.6f
            2 -> 1.5f
            else -> 1.0f
        }

        private fun shouldRunHomeFluid(): Boolean {
            return isEngineVisible &&
                    homeUseAlbumBlur &&
                    userHomeBlurFluidEnabled &&
                    (displayMode == 1 || displayMode == 2) &&
                    homeTransitionAlpha > 0.001f &&
                    !isBatterySaverActive() &&
                    hasReadyHomeBlur()
        }

        private fun shouldRunLockStaticFluid(): Boolean {
            return isEngineVisible &&
                    userLockStaticFluidBg &&
                    displayMode == 1 &&
                    hasStaticTexture &&
                    hasValidFarBlurTexture &&
                    homeTransitionAlpha < 0.999f &&
                    !isBatterySaverActive()
        }

        private fun shouldRunAnyFluid(): Boolean {
            return shouldRunHomeFluid() || shouldRunLockStaticFluid()
        }

        private fun getActiveFluidSpeedMultiplier(): Float {
            return if (shouldRunHomeFluid()) getHomeFluidSpeedMultiplier() else 1.0f
        }

        private fun updateAnimationLoopState(
            resetZoomPhase: Boolean = false,
            forceReschedule: Boolean = false
        ) {
            if (resetZoomPhase) {
                staticZoomStartMs = SystemClock.elapsedRealtime()
                currentStaticZoom = 1.0f
            }
            val runZoom = shouldRunStaticZoom()
            val runFluid = shouldRunAnyFluid()
            if (!runZoom && (!staticCoverZoomEnabled || displayMode != 1)) {
                currentStaticZoom = 1.0f
            }
            if (!runFluid) {
                lastFluidTickMs = 0L
            }
            if (runZoom || runFluid) {
                val now = SystemClock.elapsedRealtime()
                if (runZoom && staticZoomStartMs == 0L) {
                    staticZoomStartMs = now
                }
                if (runFluid && lastFluidTickMs == 0L) {
                    lastFluidTickMs = now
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
            return wifiOnlyAnimatedMode && !isOnWifiNetwork()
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

        private fun stopActiveVideoPlayback(clearHomeFrame: Boolean = true) {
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

        private fun hasCustomHomeBlurWallpaper(): Boolean {
            return hasCachedHomeBlurPhoto || getValidHomeBlurVideo() != null
        }

        private fun isStandbyVideoConfigured(): Boolean = getValidStandbyVideo() != null

        private fun resolveActiveHomeVideo(): CachedLocalVideo? {
            if (isPreview || isBatterySaverActive()) return null
            if (lockscreenOnlyMode) {
                return getValidHomeLockscreenVideo()
            }
            if (homeUseAlbumBlur) {
                // No modo Difusão, o vídeo de espera da Home só toca quando não há música tocando
                val musicActive = currentTrackKey.isNotEmpty() || displayMode == 1 || displayMode == 2
                if (musicActive) return null
                return getValidHomeBlurVideo()
            }
            return null
        }

        private fun shouldShowHomeStaticOverride(): Boolean {
            if ((!lockscreenOnlyMode && !homeUseAlbumBlur) || isPreview) return false
            val locked = keyguardManager?.isKeyguardLocked ?: false
            if (locked) return false
            // No modo Difusão da Tela Inicial, quando não há música tocando e não há foto/vídeo exclusivo da Home,
            // mantém o papel de parede principal de espera (inclusive vídeo) ativo também na Tela Inicial.
            if (homeUseAlbumBlur && currentTrackKey.isEmpty() && (displayMode == 0 || displayMode == 3) && !hasCustomHomeBlurWallpaper()) {
                return false
            }
            return true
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

            if (immediate || !isEngineVisible || !useHomeParamsNow) {
                offsetSlideAnimator?.cancel()
                val blurChanged = abs(activeBlurScale - targetBlur) > 0.0005f
                val changed = abs(activeTopOffset - targetOffset) > 0.0005f ||
                        abs(activeCoverExpansion - targetExpansion) > 0.0005f ||
                        blurChanged
                wasUnlockedForOffset = useHomeParamsNow
                activeTopOffset = targetOffset
                activeCoverExpansion = targetExpansion
                activeBlurScale = targetBlur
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
                val blurWillAnimate = abs(startBlur - targetBlur) > 0.0005f
                if (abs(startOffset - targetOffset) > 0.0005f ||
                    abs(startExpansion - targetExpansion) > 0.0005f ||
                    blurWillAnimate
                ) {
                    var lastOffsetDrawMs = 0L
                    offsetSlideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 260L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            val t = anim.animatedValue as Float
                            val isBoundary = t >= 0.999f || t <= 0.001f
                            activeTopOffset = startOffset + (targetOffset - startOffset) * t
                            activeCoverExpansion = startExpansion + (targetExpansion - startExpansion) * t
                            activeBlurScale = startBlur + (targetBlur - startBlur) * t
                            val now = SystemClock.elapsedRealtime()
                            if (isBoundary || (now - lastOffsetDrawMs) >= getAnimationFrameIntervalMs()) {
                                lastOffsetDrawMs = now
                                val allowBlurPass = blurWillAnimate && (displayMode != 1 || t >= 0.999f)
                                drawFrame(updateTex = false, forceBlurPass = allowBlurPass)
                            }
                        }
                        start()
                    }
                } else {
                    activeTopOffset = targetOffset
                    activeCoverExpansion = targetExpansion
                    activeBlurScale = targetBlur
                }
            } else if (offsetSlideAnimator?.isRunning != true) {
                val blurChanged = abs(activeBlurScale - targetBlur) > 0.0005f
                val changed = abs(activeTopOffset - targetOffset) > 0.0005f ||
                        abs(activeCoverExpansion - targetExpansion) > 0.0005f ||
                        blurChanged
                activeTopOffset = targetOffset
                activeCoverExpansion = targetExpansion
                activeBlurScale = targetBlur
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
                            (!onHomeNow && userLockStaticFluidBg && displayMode == 1 && !hasValidFarBlurTexture)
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
                                updateAnimationLoopState()
                                updateGyroRegistration()
                            } else if (homeTransitionAlpha <= 0.001f) {
                                homeTransitionAlpha = 0f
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

            val blurColorTintPercent = prefs.getInt("blur_color_tint_percent", 0).coerceIn(0, 100)
            userBlurColorTint = blurColorTintPercent / 100f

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
            val zoomCycleSec = prefs.getInt("static_cover_zoom_cycle_sec", 12).coerceIn(6, 30)
            staticCoverZoomCycleMs = zoomCycleSec * 1000L

            val zoomIntensityPct = prefs.getInt("static_cover_zoom_intensity_percent", 6).let {
                if (it in listOf(6, 8, 10)) it else 6
            }
            staticZoomMaxDelta = zoomIntensityPct / 100f

            val homeBrightPercent = prefs.getInt("home_blur_brightness_percent", 82).coerceIn(40, 100)
            userHomeBlurBrightness = homeBrightPercent / 100f

            userHomeBlurFluidEnabled = prefs.getBoolean(KEY_HOME_BLUR_FLUID_ENABLED, false)
            userHomeBlurFluidSpeed = prefs.getInt(KEY_HOME_BLUR_FLUID_SPEED, 1).coerceIn(0, 2)
            userHomeBlurFluidFrosted = prefs.getBoolean(KEY_HOME_BLUR_FLUID_FROSTED, false)
            userLockStaticFluidBg = prefs.getBoolean(KEY_LOCK_STATIC_FLUID_BG, false)
            userLockStaticFluidFrosted = prefs.getBoolean(KEY_LOCK_STATIC_FLUID_FROSTED, false)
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
            val prevMetadataAlignment = userMetadataAlignment
            val prevMetadataTextSize = userMetadataTextSize
            val prevMetadataFontStyle = userMetadataFontStyle
            userShowTrackMetadata = prefs.getBoolean(KEY_SHOW_TRACK_METADATA, false)
            userMetadataVerticalPercent = prefs.getInt(KEY_METADATA_VERTICAL_PERCENT, 78).coerceIn(0, 100)
            userMetadataAlignment = prefs.getInt(KEY_METADATA_ALIGNMENT, 1).coerceIn(0, 2)
            userMetadataTextSize = prefs.getInt(KEY_METADATA_TEXT_SIZE, 1).coerceIn(0, 2)
            userMetadataFontStyle = prefs.getInt(KEY_METADATA_FONT_STYLE, 0).coerceIn(0, 6)
            userMetadataAnimation = prefs.getInt(KEY_METADATA_ANIMATION, 0).coerceIn(0, 2)
            if (prevShowMetadata != userShowTrackMetadata ||
                prevMetadataAlignment != userMetadataAlignment ||
                prevMetadataTextSize != userMetadataTextSize ||
                prevMetadataFontStyle != userMetadataFontStyle
            ) {
                metadataTextureDirty = true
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
            wifiOnlyAnimatedMode = prefs.getBoolean("wifi_only_animated", false)
            pauseOnBatterySaver = prefs.getBoolean("pause_on_battery_saver", true)
            lockscreenOnlyMode = prefs.getBoolean("lockscreen_only_mode", false)
            keepLastCoverOnPause = prefs.getBoolean("keep_last_cover_on_pause", false)
            pauseCoverOnMusicPause = prefs.getBoolean(KEY_PAUSE_COVER_ON_MUSIC_PAUSE, false)
            homeUseAlbumBlur = prefs.getBoolean("home_use_album_blur", false)
            pixelDynamicColorsEnabled = prefs.getBoolean("pixel_dynamic_colors", false)
            updateNotificationsEnabled = prefs.getBoolean("update_notifications_enabled", false)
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
            status: String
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
                editor.putString("debug_result_status", status)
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
                            downloadBitmapFromUrl(upgraded) ?: downloadBitmapFromUrl(artUri)
                        } else {
                            downloadBitmapFromUrl(artUri)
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

                val rawBitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                val safeFallbackBitmap = makeGlSafeBitmap(rawBitmap)
                val currentBmpSignature = computeBitmapSignature(safeFallbackBitmap)

                val newKey = "$artist|$album|$title"
                if (newKey != currentTrackKey) {
                    val previousTrackKey = currentTrackKey
                    currentTrackKey = newKey
                    pendingMetaTitle = title
                    pendingMetaArtist = artist
                    pendingMetaAlbum = album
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
                            !isEngineVisible && !explicitForegroundReload -> "💤 Deferred (Screen Off - Zero Data)"
                            autoSlowOffline -> "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                            blockAnimated -> "Wi-Fi Only Mode (Searching Static Cover)"
                            isAutoMode -> "⚡ Auto Mode (Local Cover -> Searching online...)"
                            else -> "Searching online..."
                        }
                    )

                    currentPlayingM3u8Url = null

                    if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                        updateCoverColorsForPixelLockscreen(safeFallbackBitmap)
                    }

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

                    // Economia de dados com a tela apagada: aplica capa local/cache imediatamente (0 KB)
                    // e adia vídeo/busca online até o usuário acender a tela
                    if (!isEngineVisible && !explicitForegroundReload) {
                        exoPlayer?.pause()

                        val cachedOnlineBitmap = staticCoverCache[newKey]
                        if (cachedOnlineBitmap != null) {
                            hasUpdatedCoverForCurrentTrack = true
                            updateCoverColorsForPixelLockscreen(cachedOnlineBitmap)
                            uploadStaticBitmapToOpenGL(cachedOnlineBitmap, isDefaultFullWallpaper = false)
                        } else if (isFreshNotificationBitmap && safeFallbackBitmap != null) {
                            hasUpdatedCoverForCurrentTrack = true
                            uploadStaticBitmapToOpenGL(safeFallbackBitmap, isDefaultFullWallpaper = false)
                        } else if (isLocalArtUri(rawArtUri)) {
                            lastAttemptedArtUriForTrack = rawArtUri
                            loadArtUriFallbackAsync(newKey, rawArtUri, currentGen, allowNetwork = false)
                        } else {
                            loadDiskStaticWhileHidden(newKey, currentGen)
                        }

                        if (!blockAnimated && !autoSlowOffline) {
                            val cachedVariants = m3u8Cache[newKey]
                            val needsMissingSquareLookup = shouldPreferSquareArtwork() &&
                                    cachedVariants != null &&
                                    cachedVariants.squareUrl.isNullOrEmpty()
                            val preferredCachedUrl = cachedVariants?.let { resolvePreferredM3u8Url(it) }
                            if (!preferredCachedUrl.isNullOrEmpty() && !needsMissingSquareLookup) {
                                m3u8Timestamps[newKey] = System.currentTimeMillis()
                                pendingM3u8Url = preferredCachedUrl
                                pendingVideoAllowCrossfade = true
                                return
                            }
                        }

                        if (cachedOnlineBitmap != null) {
                            isUsingOnlineCover = true
                            return
                        }

                        pendingOnlineFetchTrackKey = newKey
                        pendingOnlineFetchArtist = artist
                        pendingOnlineFetchAlbum = album
                        pendingOnlineFetchTitle = title
                        pendingOnlineFetchArtUri = rawArtUri
                        return
                    }

                    if (!blockAnimated && !autoSlowOffline) {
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
                            saveAndBroadcastDebugMetadata(status = "⚡ Animated $aspectLabel .m3u8 (Disk/RAM Cache)")
                            startVideoPlayback(preferredCachedUrl)
                            return
                        }
                    }

                    val cachedOnlineBitmap = staticCoverCache[newKey]
                    if (cachedOnlineBitmap != null) {
                        isUsingOnlineCover = true
                        hasUpdatedCoverForCurrentTrack = true
                        saveAndBroadcastDebugMetadata(
                            status = when {
                                autoSlowOffline -> "⚡ Static (RAM Cache - Auto Offline)"
                                blockAnimated -> "⚡ Static (RAM Cache - Wi-Fi Only)"
                                else -> "⚡ Static (RAM Cache)"
                            }
                        )
                        updateCoverColorsForPixelLockscreen(cachedOnlineBitmap)
                        uploadStaticBitmapToOpenGL(cachedOnlineBitmap, isDefaultFullWallpaper = false)
                        return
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
                    pendingMetaTitle = title
                    pendingMetaArtist = artist
                    pendingMetaAlbum = album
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
                    if (!offlineOnlyMode && !isBatterySaverActive() && activeVideoRole == VIDEO_ROLE_MUSIC && displayMode == 2 && !awaitingFirstVideoFrame && !shouldFreezeMusicVideoForPause() && isEngineVisible && homeTransitionAlpha < 1f && exoPlayer?.isPlaying == false) {
                        exoPlayer?.play()
                    }
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao checar música", e)
            }
        }

        private fun startVideoPlayback(m3u8Url: String, allowCrossfade: Boolean = true) {
            if (!isEngineVisible) {
                pendingM3u8Url = m3u8Url
                pendingVideoAllowCrossfade = allowCrossfade
                exoPlayer?.pause()
                return
            }
            // Se o usuário está na Tela Inicial em "Apenas Tela de Bloqueio", adia o vídeo da música
            // para não interromper o vídeo/foto da Tela Inicial nem gastar decodificador à toa.
            if (lockscreenOnlyMode && shouldShowHomeStaticOverride() && homeTransitionAlpha >= 0.999f) {
                pendingM3u8Url = m3u8Url
                pendingVideoAllowCrossfade = false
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
            stopAnimationLoop()
            currentStaticZoom = 1.0f
            activeVideoRole = VIDEO_ROLE_MUSIC
            awaitingFirstVideoFrame = true
            hasHomeVideoFrame = false
            pendingStandbyVideo = false
            currentLocalVideoPath = ""
            currentLocalVideoModifiedMs = 0L
            pendingM3u8Url = null
            currentPlayingM3u8Url = m3u8Url
            hasVideoFrame = false
            exoPlayer?.apply {
                stop()
                setMediaItem(MediaItem.fromUri(m3u8Url))
                prepare()
                playWhenReady = isEngineVisible && ((homeTransitionAlpha < 1f) || homeUseAlbumBlur) && !shouldFreezeMusicVideoForPause()
            }
        }

        private fun scheduleNoMusicFallback() {
            val hasActiveMusicCover = (displayMode == 1 || displayMode == 2)
            if (hasActiveMusicCover || currentTrackKey.isNotEmpty()) {
                val wasAlreadyPaused = isMusicPlaybackPaused
                isMusicPlaybackPaused = true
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
                currentTrackKey = ""
                currentTrackTitle = ""
                currentTrackArtist = ""
                currentTrackAlbum = ""
                pendingMetaTitle = ""
                pendingMetaArtist = ""
                pendingMetaAlbum = ""
                metadataTextureDirty = true
                currentPlayingM3u8Url = null
                isUsingOnlineCover = false
                isSearchInProgress = false
                hasUpdatedCoverForCurrentTrack = false
                hasTransitionedForCurrentTrack = false
                lastNotificationBitmapSignature = 0
                stalePreviousTrackSignature = 0
                lastAttemptedArtUriForTrack = ""
                searchGeneration++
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
            val keepHomeVideoRunning = (activeVideoRole == VIDEO_ROLE_HOME && shouldShowHomeStaticOverride() && resolveActiveHomeVideo() != null)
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
            syncLockAndHomeState()
            if (!keepHomeVideoRunning) {
                drawInitialBackground()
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

            // Se estamos na Tela Inicial com override ativo (ex.: vídeo/foto exclusivo da Home),
            // prepara apenas o thumbnail de fallback do Bloqueio e deixa o syncLockAndHomeState controlar a Home
            if (shouldShowHomeStaticOverride()) {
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
                pendingStandbyVideo = true
                syncLockAndHomeState()
                drawFrame(updateTex = false)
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
                    commitPendingTrackMetadata()
                }
                if (isDefaultFullWallpaper || preserveHomeVideo) {
                    hasValidBlurTexture = false
                    hasValidHomeBlurTexture = false
                    hasValidFarBlurTexture = false
                }

                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, staticTextureId)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)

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

            // Back-buffer de 30s na RAM mantém o loop inteiro na memória sem rebaixar segmentos
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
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
                    addListener(object : Player.Listener {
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
                                commitPendingTrackMetadata()
                            }
                            stopAnimationLoop()
                            currentStaticZoom = 1.0f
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
                            if (!isEngineVisible || homeTransitionAlpha >= 1f || isBatterySaverActive() || (!standbyMode && shouldFreezeMusicVideoForPause())) {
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
                            stopActiveVideoPlayback(clearHomeFrame = true)
                            currentPlayingM3u8Url = null
                            isUsingOnlineCover = false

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

        private fun normalizeFull(text: String): String {
            return text.lowercase().replace(Regex("[^a-z0-9가-힣一-龯ぁ-んァ-ン]"), "")
        }

        private fun normalizeBase(text: String): String {
            return text.replace(Regex("""\s*[(\[].*?[)\]]"""), "")
                .lowercase()
                .replace(Regex("[^a-z0-9가-힣一-龯ぁ-んァ-ン]"), "")
        }

        private fun isArtistMatch(expectedArtist: String, returnedArtist: String): Boolean {
            val exp = normalizeFull(expectedArtist)
            val ret = normalizeFull(returnedArtist)
            if (exp.isEmpty() || ret.isEmpty()) return true
            if (ret.contains(exp) || exp.contains(ret)) return true
            if ((exp.contains("kanyewest") || exp == "ye") && (ret.contains("kanyewest") || ret == "ye")) return true
            return false
        }

        private fun isTextMatch(expected: String, returned: String): Boolean {
            val cleanExp = normalizeBase(expected)
            val cleanRet = normalizeBase(returned)
            if (cleanExp.isEmpty() || cleanRet.isEmpty()) return false
            return cleanRet.contains(cleanExp) || cleanExp.contains(cleanRet)
        }

        private fun extractSecondaryArtists(rawArtist: String): List<String> {
            val parts = rawArtist.split(Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bwith\b|/)\s*""", RegexOption.IGNORE_CASE))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (parts.size <= 1) return emptyList()
            return parts.drop(1).map { normalizeFull(it) }.filter { it.length >= 2 }
        }

        private fun extractEditionQualifiers(album: String, title: String): List<String> {
            val qualifiers = linkedSetOf<String>()
            val ignoredTokens = setOf(
                "explicit", "clean", "single", "ep", "album", "explicitversion", "cleanversion",
                "remaster", "remastered", "audio", "officialaudio", "officialvideo", "lyrics"
            )

            fun addIfMeaningful(raw: String) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return
                val lower = trimmed.lowercase()
                if (lower.startsWith("feat") || lower.startsWith("ft.") || lower.startsWith("ft ") || lower.startsWith("with ")) {
                    return
                }
                val norm = normalizeFull(trimmed)
                if (norm.length >= 3 && norm !in ignoredTokens && !norm.matches(Regex("""^(19|20)\d{2}$"""))) {
                    qualifiers.add(norm)
                }
            }

            if (album.contains(":")) {
                addIfMeaningful(album.substringAfter(":"))
            }
            if (album.contains(" - ")) {
                addIfMeaningful(album.substringAfter(" - "))
            }

            val parenRegex = Regex("""[(\[]([^)\]]+)[)\]]""")
            for (src in listOf(album, title)) {
                for (match in parenRegex.findAll(src)) {
                    addIfMeaningful(match.groupValues[1])
                }
            }

            return qualifiers.toList()
        }

        private fun hasStrongVariantMarker(text: String): Boolean {
            val lower = text.lowercase()
            val markers = listOf(
                "remix", "acoustic", "slowed", "sped up", "instrumental",
                "karaoke", "nightcore", "8d", "mashup", "tribute",
                "dub mix", "club mix", "extended mix", "radio mix"
            )
            if (markers.any { lower.contains(it) }) return true
            return Regex("""\b(live|mix|cover)\b""").containsMatchIn(lower)
        }

        private fun matchesEditionQualifier(normalizedCandidate: String, normalizedQualifier: String): Boolean {
            if (normalizedQualifier == "bonusedition" ||
                normalizedQualifier == "bonustrackversion" ||
                normalizedQualifier == "bonustracks"
            ) {
                val bonusAliases = listOf(
                    "bonusedition",
                    "bonustrackversion",
                    "deluxeedition",
                    "deluxeversion",
                    "deluxe",
                    "expandededition"
                )
                return bonusAliases.any { normalizedCandidate.contains(it) }
            }
            return normalizedCandidate.contains(normalizedQualifier)
        }

        private fun isStrongVariantQualifier(normalizedQualifier: String): Boolean {
            val normMarkers = listOf(
                "remix", "acoustic", "slowed", "spedup", "instrumental",
                "karaoke", "nightcore", "8d", "mashup", "tribute",
                "dubmix", "clubmix", "extendedmix", "radiomix", "mix"
            )
            if (normMarkers.any { normalizedQualifier.contains(it) }) return true
            return normalizedQualifier == "live" ||
                    normalizedQualifier.startsWith("liveat") ||
                    normalizedQualifier.startsWith("livein") ||
                    normalizedQualifier.startsWith("livefrom") ||
                    normalizedQualifier.endsWith("live")
        }

        private fun buildCleanItunesQuery(primaryArtist: String, text: String): String {
            var cleaned = text
                .replace(Regex("""\s*-\s*(Single|EP|Album)\b""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*[(\[]\s*(?:feat\.?|ft\.?|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""[()\[\]:]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()

            if (cleaned.isEmpty()) cleaned = text.trim()
            return "$primaryArtist $cleaned".replace(Regex("""\s+"""), " ").trim()
        }

        private fun getItunesCountryOrder(): List<String> {
            val deviceCountry = Locale.getDefault().country.lowercase(Locale.US)
            val order = linkedSetOf<String>()
            if (deviceCountry.length == 2 && deviceCountry.all { it in 'a'..'z' }) {
                order.add(deviceCountry)
            }
            order.add("us")
            order.add("jp")
            return order.toList()
        }

        private fun mergeVariants(primary: M3u8Variants?, secondary: M3u8Variants?): M3u8Variants? {
            val tall = primary?.tallUrl ?: secondary?.tallUrl
            val square = primary?.squareUrl ?: secondary?.squareUrl
            val merged = M3u8Variants(tallUrl = tall, squareUrl = square)
            return if (merged.isValid()) merged else null
        }

        private fun fetchCoverForTrack(
            trackKey: String,
            artist: String,
            album: String,
            title: String,
            artUri: String,
            generation: Int,
            retryStage: Int = 0
        ) {
            isSearchInProgress = true
            thread {
                val fetchStartMs = SystemClock.elapsedRealtime()
                try {
                    val primaryArtist = artist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: artist
                    val cleanTitle = title.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                    val cleanAlbum = album.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                    val editionQualifiers = extractEditionQualifiers(album, title)

                    val blockAnimated = shouldBlockAnimatedForNetwork()
                    val autoSlowOfflineStart = isAutoSlowOfflineActive()

                    val diskStatic = loadStaticCoverFromDisk(
                        trackKey,
                        allowCellularTemporary = blockAnimated || autoSlowOfflineStart
                    )
                    if (diskStatic != null) {
                        putStaticCoverInRam(trackKey, diskStatic)
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            isUsingOnlineCover = true
                            hasUpdatedCoverForCurrentTrack = true
                            cancelDelayedVerifications()
                            saveAndBroadcastDebugMetadata(
                                parsedArtist = primaryArtist,
                                parsedAlbum = album.ifEmpty { cleanAlbum },
                                parsedTitle = title.ifEmpty { cleanTitle },
                                status = when {
                                    autoSlowOfflineStart -> "💾 Static (Disk Cache - Auto Offline)"
                                    blockAnimated -> "💾 Static (Disk Cache - Wi-Fi Only)"
                                    else -> "💾 Static (Disk Cache)"
                                }
                            )
                            updateCoverColorsForPixelLockscreen(diskStatic)
                            uploadStaticBitmapToOpenGL(diskStatic, isDefaultFullWallpaper = false)
                        }
                        return@thread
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
                        else -> "Plan A (API)"
                    }
                    var itunesMatch: ItunesCandidate? = null

                    if (!blockAnimated && !isDeviceOffline()) {
                        if (m3u8Found == null && cleanAlbum.isNotEmpty()) {
                            val encAlbum = URLEncoder.encode(cleanAlbum, "UTF-8")
                            m3u8Found = requestM3u8FromEndpoint(
                                "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encAlbum",
                                primaryArtist,
                                album.ifEmpty { cleanAlbum },
                                editionQualifiers
                            )
                        }

                        if (m3u8Found == null && !isDeviceOffline() && cleanTitle.isNotEmpty() && !cleanTitle.equals(cleanAlbum, ignoreCase = true)) {
                            val queryTitleForApi = if (editionQualifiers.isNotEmpty()) title else cleanTitle
                            val encTitle = URLEncoder.encode(queryTitleForApi, "UTF-8")
                            m3u8Found = requestM3u8FromEndpoint(
                                "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encTitle",
                                primaryArtist,
                                title.ifEmpty { cleanTitle },
                                editionQualifiers
                            )
                        }

                        if (m3u8Found == null && !isDeviceOffline()) {
                            itunesMatch = queryItunesCatalog(artist, primaryArtist, album, title)
                            val officialAlbumName = itunesMatch?.albumName ?: ""
                            if (officialAlbumName.isNotEmpty() && !officialAlbumName.equals(cleanAlbum, ignoreCase = true) && !isDeviceOffline()) {
                                val encItunesAlbum = URLEncoder.encode(officialAlbumName, "UTF-8")
                                m3u8Found = requestM3u8FromEndpoint(
                                    "https://artwork.m8tec.top/api/v1/artwork/search?artist=$encArtist&album=$encItunesAlbum",
                                    primaryArtist,
                                    officialAlbumName,
                                    extractEditionQualifiers(officialAlbumName, title)
                                )
                            }
                        }

                        // Se ainda não achou, OU se o modo 1:1 / paisagem está ativo e falta o vídeo 1:1, complementa pelo Plano B (Apple Direct)
                        val needsSquareUpgrade = shouldPreferSquareArtwork() && (m3u8Found?.squareUrl.isNullOrEmpty())
                        if ((m3u8Found == null || needsSquareUpgrade) && !isDeviceOffline()) {
                            if (itunesMatch == null) {
                                itunesMatch = queryItunesCatalog(artist, primaryArtist, album, title)
                            }
                            val collectionViewUrl = itunesMatch?.collectionViewUrl ?: ""
                            if (collectionViewUrl.isNotEmpty() && !isDeviceOffline()) {
                                val appleVariants = extractM3u8FromAppleMusicPage(collectionViewUrl)
                                if (appleVariants != null) {
                                    val hadNoneBefore = (m3u8Found == null)
                                    m3u8Found = mergeVariants(m3u8Found, appleVariants)
                                    if (hadNoneBefore || !appleVariants.squareUrl.isNullOrEmpty()) {
                                        m3u8SourceLabel = when (retryStage) {
                                            1 -> "Plan B (Retry 2s)"
                                            2 -> "Plan B (Retry 4s)"
                                            else -> "Plan B (Apple Direct .m3u8)"
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (generation != searchGeneration || offlineOnlyMode) return@thread

                    if (m3u8Found != null && m3u8Found.isValid()) {
                        saveM3u8ToDiskCache(trackKey, m3u8Found)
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
                        if (itunesMatch == null && !isDeviceOffline()) {
                            itunesMatch = queryItunesCatalog(artist, primaryArtist, album, title)
                        }
                        val highResArtUrl = itunesMatch?.artworkUrl ?: ""
                        val downloadedStatic = if (highResArtUrl.isNotEmpty() && !isDeviceOffline()) {
                            downloadBitmapFromUrl(highResArtUrl)
                        } else {
                            null
                        }
                        var safeOnlineStatic = makeGlSafeBitmap(downloadedStatic)
                        var fromDeezer = false
                        var fromPlayerArtUri = false

                        // Plano C (Deezer Public API): executa somente quando iTunes não encontrou ou falhou no download
                        if (safeOnlineStatic == null && !isDeviceOffline()) {
                            val deezerCoverUrl = queryDeezerCoverUrl(primaryArtist, album, title)
                            if (deezerCoverUrl.isNotEmpty() && !isDeviceOffline()) {
                                val deezerBmp = downloadBitmapFromUrl(deezerCoverUrl)
                                safeOnlineStatic = makeGlSafeBitmap(deezerBmp)
                                if (safeOnlineStatic != null) {
                                    fromDeezer = true
                                }
                            }
                        }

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

                        if (safeOnlineStatic != null) {
                            saveStaticCoverToDisk(trackKey, safeOnlineStatic, verifiedStatic = !blockAnimated && !fromPlayerArtUri)
                        }

                        val finalStatic = safeOnlineStatic
                        val finalFromDeezer = fromDeezer
                        val finalFromUri = fromPlayerArtUri
                        val trippedAutoOffline = isAutoSlowOfflineActive()
                        mainHandler.post {
                            isSearchInProgress = false
                            if (generation != searchGeneration || offlineOnlyMode) return@post
                            if (finalStatic != null) {
                                isUsingOnlineCover = true
                                hasUpdatedCoverForCurrentTrack = true
                                cancelDelayedVerifications()
                                val staticStatus = when {
                                    finalFromUri -> "🖼️ Static (Player Art URI)"
                                    finalFromDeezer -> "🖼️ Static (Deezer 1000x1000)"
                                    blockAnimated -> "📶 Static (iTunes 1000x1000 - Wi-Fi Only)"
                                    retryStage == 1 -> "🖼️ Static (iTunes 1000x1000 - Retry 2s)"
                                    retryStage == 2 -> "🖼️ Static (iTunes 1000x1000 - Retry 4s)"
                                    else -> "🖼️ Static (iTunes 1000x1000)"
                                }
                                saveAndBroadcastDebugMetadata(
                                    parsedArtist = primaryArtist,
                                    parsedAlbum = album.ifEmpty { cleanAlbum },
                                    parsedTitle = title.ifEmpty { cleanTitle },
                                    status = staticStatus
                                )
                                updateCoverColorsForPixelLockscreen(finalStatic)
                                uploadStaticBitmapToOpenGL(finalStatic, isDefaultFullWallpaper = false)
                            } else {
                                isUsingOnlineCover = false
                                val fallbackStatus = when {
                                    trippedAutoOffline -> "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                                    retryStage == 1 -> "📱 Static (Notification Fallback - Verified 2s)"
                                    retryStage == 2 -> "📱 Static (Notification Fallback - Verified 4s)"
                                    else -> "📱 Static (Notification Fallback - Waiting 2s/4s check)"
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

        private fun queryDeezerCoverUrl(
            primaryArtist: String,
            album: String,
            title: String
        ): String {
            if (isDeviceOffline()) return ""
            val cleanTitle = title.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
            val cleanAlbum = album.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()

            // 1ª tentativa: busca estruturada artist:"..." track:"..."
            if (primaryArtist.isNotBlank() && cleanTitle.isNotBlank()) {
                val safeArt = primaryArtist.replace("\"", "")
                val safeTrk = cleanTitle.replace("\"", "")
                val structuredQuery = "artist:\"$safeArt\" track:\"$safeTrk\""
                val firstCover = fetchBestDeezerCoverFromQuery(structuredQuery, primaryArtist, album, title)
                if (firstCover.isNotEmpty()) return firstCover
            }

            if (isDeviceOffline()) return ""

            // 2ª tentativa (fallback): busca ampla por artista + álbum/faixa
            val cleanAlbumOrTitle = cleanAlbum.ifEmpty { cleanTitle }
            val fallbackQuery = "$primaryArtist $cleanAlbumOrTitle".replace(Regex("""\s+"""), " ").trim()
            if (fallbackQuery.isNotBlank()) {
                return fetchBestDeezerCoverFromQuery(fallbackQuery, primaryArtist, album, title)
            }
            return ""
        }

        private fun fetchBestDeezerCoverFromQuery(
            queryText: String,
            primaryArtist: String,
            album: String,
            title: String
        ): String {
            return try {
                val encodedQ = URLEncoder.encode(queryText, "UTF-8")
                val url = URL("https://api.deezer.com/search?q=$encodedQ&limit=8")
                val timeoutMs = getNetworkTimeoutMs(5000)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
                if (code !in 200..299) return ""

                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                val data = json.optJSONArray("data") ?: return ""

                val expectedHasVariant = hasStrongVariantMarker("$album $title")
                var bestUrl = ""
                var bestScore = Int.MIN_VALUE

                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val foundArtist = item.optJSONObject("artist")?.optString("name", "")?.trim() ?: ""
                    val foundTrack = item.optString("title", "").trim()
                    val albumObj = item.optJSONObject("album")
                    val foundAlbum = albumObj?.optString("title", "")?.trim() ?: ""

                    val artistOk = isArtistMatch(primaryArtist, foundArtist)
                    val contentOk = (album.isNotEmpty() && isTextMatch(album, foundAlbum)) ||
                            (title.isNotEmpty() && isTextMatch(title, foundTrack)) ||
                            (title.isNotEmpty() && isTextMatch(title, foundAlbum))

                    if (!artistOk || !contentOk) continue

                    val coverXl = albumObj?.optString("cover_xl", "")?.trim() ?: ""
                    val coverBig = albumObj?.optString("cover_big", "")?.trim() ?: ""
                    val coverUrl = coverXl.ifEmpty { coverBig }
                    if (coverUrl.isEmpty()) continue

                    var score = 0
                    if (coverXl.isNotEmpty()) score += 20
                    if (album.isNotEmpty() && isTextMatch(album, foundAlbum)) score += 60
                    if (title.isNotEmpty() && isTextMatch(title, foundTrack)) score += 50
                    if (!expectedHasVariant && hasStrongVariantMarker("$foundAlbum $foundTrack")) score -= 45

                    if (score > bestScore) {
                        bestScore = score
                        bestUrl = coverUrl
                    }
                }
                bestUrl
            } catch (_: Throwable) {
                ""
            }
        }

        private fun queryItunesCatalog(
            rawArtist: String,
            primaryArtist: String,
            album: String,
            title: String
        ): ItunesCandidate? {
            if (isDeviceOffline()) return null

            val secondaryArtists = extractSecondaryArtists(rawArtist)
            val editionQualifiers = extractEditionQualifiers(album, title)

            val firstQuery = buildCleanItunesQuery(primaryArtist, if (album.isNotEmpty()) album else title)
            var bestCandidate = fetchBestItunesCandidate(
                queryText = firstQuery,
                primaryArtist = primaryArtist,
                secondaryArtists = secondaryArtists,
                album = album,
                title = title,
                editionQualifiers = editionQualifiers
            )

            val confidenceThreshold = if (editionQualifiers.isNotEmpty()) 130 else 80
            if (bestCandidate != null && bestCandidate.score >= confidenceThreshold) {
                return bestCandidate
            }

            if (isDeviceOffline()) return bestCandidate

            if (album.isNotEmpty() && title.isNotEmpty() && !album.equals(title, ignoreCase = true)) {
                val secondQuery = buildCleanItunesQuery(primaryArtist, title)
                if (secondQuery != firstQuery && secondQuery.isNotBlank()) {
                    val secondCandidate = fetchBestItunesCandidate(
                        queryText = secondQuery,
                        primaryArtist = primaryArtist,
                        secondaryArtists = secondaryArtists,
                        album = album,
                        title = title,
                        editionQualifiers = editionQualifiers
                    )
                    if (secondCandidate != null && (bestCandidate == null || secondCandidate.score > bestCandidate.score)) {
                        bestCandidate = secondCandidate
                    }
                }
            }

            if (bestCandidate == null && !isDeviceOffline()) {
                val cleanAlbum = album.replace(Regex("""\s*[(\[].*?[)\]]"""), "").substringBefore(":").trim()
                val cleanTitle = title.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                val fallbackQuery = buildCleanItunesQuery(primaryArtist, if (cleanAlbum.isNotEmpty()) cleanAlbum else cleanTitle)
                if (fallbackQuery != firstQuery && fallbackQuery.isNotBlank()) {
                    bestCandidate = fetchBestItunesCandidate(
                        queryText = fallbackQuery,
                        primaryArtist = primaryArtist,
                        secondaryArtists = secondaryArtists,
                        album = album,
                        title = title,
                        editionQualifiers = editionQualifiers
                    )
                }
            }

            return bestCandidate
        }

        private fun fetchBestItunesCandidate(
            queryText: String,
            primaryArtist: String,
            secondaryArtists: List<String>,
            album: String,
            title: String,
            editionQualifiers: List<String>
        ): ItunesCandidate? {
            if (queryText.isBlank()) return null
            val countries = getItunesCountryOrder()
            val goodEnoughThreshold = if (editionQualifiers.isNotEmpty()) 130 else 80
            var overallBest: ItunesCandidate? = null

            for (country in countries) {
                if (isDeviceOffline()) break
                val candidate = fetchBestItunesCandidateForCountry(
                    queryText = queryText,
                    countryCode = country,
                    primaryArtist = primaryArtist,
                    secondaryArtists = secondaryArtists,
                    album = album,
                    title = title,
                    editionQualifiers = editionQualifiers
                )
                if (candidate != null && (overallBest == null || candidate.score > overallBest.score)) {
                    overallBest = candidate
                }
                if (overallBest != null && overallBest.score >= goodEnoughThreshold) {
                    return overallBest
                }
            }

            return overallBest
        }

        private fun fetchBestItunesCandidateForCountry(
            queryText: String,
            countryCode: String,
            primaryArtist: String,
            secondaryArtists: List<String>,
            album: String,
            title: String,
            editionQualifiers: List<String>
        ): ItunesCandidate? {
            return try {
                val term = URLEncoder.encode(queryText, "UTF-8")
                val url = URL("https://itunes.apple.com/search?term=$term&country=$countryCode&entity=song&limit=15")
                val timeoutMs = getNetworkTimeoutMs(5000)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
                if (code !in 200..299) return null

                val body = conn.inputStream.bufferedReader().readText()
                val json = JSONObject(body)
                val results = json.optJSONArray("results") ?: return null

                val expAlbumFull = normalizeFull(album)
                val expTitleFull = normalizeFull(title)
                val expAlbumBase = normalizeBase(album)
                val expTitleBase = normalizeBase(title)
                val expectedHasVariant = hasStrongVariantMarker("$album $title")
                val strongVariantQualifiers = editionQualifiers.filter { isStrongVariantQualifier(it) }

                var best: ItunesCandidate? = null

                for (i in 0 until results.length()) {
                    val item = results.getJSONObject(i)
                    val foundArtist = item.optString("artistName", "")
                    val foundTrack = item.optString("trackName", "")
                    val foundAlbum = item.optString("collectionName", "")

                    val artistOk = isArtistMatch(primaryArtist, foundArtist)
                    val contentOk = (album.isNotEmpty() && isTextMatch(album, foundAlbum)) ||
                            (title.isNotEmpty() && isTextMatch(title, foundTrack)) ||
                            (title.isNotEmpty() && isTextMatch(title, foundAlbum))

                    if (!artistOk || !contentOk) continue

                    val foundAlbumFull = normalizeFull(foundAlbum)
                    val foundTrackFull = normalizeFull(foundTrack)
                    val foundAlbumBase = normalizeBase(foundAlbum)
                    val foundTrackBase = normalizeBase(foundTrack)
                    val foundCombinedFull = "$foundAlbumFull $foundTrackFull"
                    val foundArtistAndTrackFull = "${normalizeFull(foundArtist)} $foundTrackFull"

                    if (strongVariantQualifiers.isNotEmpty()) {
                        val candidateHasVariant = hasStrongVariantMarker("$foundAlbum $foundTrack")
                        val matchesSpecificVariant = strongVariantQualifiers.any { foundCombinedFull.contains(it) }
                        if (!candidateHasVariant && !matchesSpecificVariant) {
                            continue
                        }
                    }

                    var score = 0

                    if (expAlbumFull.isNotEmpty()) {
                        when {
                            foundAlbumFull == expAlbumFull -> score += 120
                            foundAlbumFull.contains(expAlbumFull) -> score += 85
                            expAlbumBase.isNotEmpty() && foundAlbumBase == expAlbumBase -> score += 45
                            isTextMatch(album, foundAlbum) -> score += 25
                        }
                    }

                    if (expTitleFull.isNotEmpty()) {
                        when {
                            foundTrackFull == expTitleFull -> score += 90
                            foundTrackFull.contains(expTitleFull) -> score += 65
                            expTitleBase.isNotEmpty() && foundTrackBase == expTitleBase -> score += 35
                            isTextMatch(title, foundTrack) -> score += 20
                        }
                    }

                    if (editionQualifiers.isNotEmpty()) {
                        for (qual in editionQualifiers) {
                            if (matchesEditionQualifier(foundCombinedFull, qual)) {
                                score += 75
                            } else {
                                score -= 70
                            }
                        }
                    } else if (!expectedHasVariant && hasStrongVariantMarker("$foundAlbum $foundTrack")) {
                        score -= 55
                    }

                    if (editionQualifiers.none { it.contains("anniversary") } &&
                        foundCombinedFull.contains("anniversary")
                    ) {
                        score -= 25
                    }

                    if (secondaryArtists.isNotEmpty()) {
                        for (secArtist in secondaryArtists) {
                            if (foundArtistAndTrackFull.contains(secArtist)) {
                                score += 35
                            } else {
                                score -= 12
                            }
                        }
                    }

                    val lowerFoundAll = "$foundArtist $foundAlbum $foundTrack".lowercase()
                    if (!expectedHasVariant && (lowerFoundAll.contains("karaoke") || lowerFoundAll.contains("tribute"))) {
                        score -= 100
                    }

                    val rawCollectionUrl = item.optString("collectionViewUrl", "")
                    val cleanCollectionUrl = rawCollectionUrl.substringBefore("?")
                    val art100 = item.optString("artworkUrl100", "")
                    val highResArt = if (art100.isNotEmpty()) art100.replace("100x100bb", "1000x1000bb") else ""

                    if (foundAlbum.isNotEmpty() || cleanCollectionUrl.isNotEmpty() || highResArt.isNotEmpty()) {
                        val candidate = ItunesCandidate(
                            albumName = foundAlbum,
                            collectionViewUrl = cleanCollectionUrl,
                            artworkUrl = highResArt,
                            score = score
                        )
                        if (best == null || candidate.score > best.score) {
                            best = candidate
                        }
                    }
                }

                if (best != null && editionQualifiers.isNotEmpty() && best.score < 20) {
                    return null
                }

                best
            } catch (_: Throwable) {
                null
            }
        }

        private fun isTallM3u8Url(url: String): Boolean {
            return url.contains("1080x1440") ||
                    url.contains("768x1024") ||
                    url.contains("2160x2880") ||
                    url.contains("1440x1920") ||
                    url.contains("tall", ignoreCase = true) ||
                    url.contains("3x4", ignoreCase = true)
        }

        private fun isSquareM3u8Url(url: String): Boolean {
            return url.contains("1080x1080") ||
                    url.contains("2160x2160") ||
                    url.contains("1440x1440") ||
                    url.contains("768x768") ||
                    url.contains("960x960") ||
                    url.contains("square", ignoreCase = true) ||
                    url.contains("1x1", ignoreCase = true)
        }

        private fun extractM3u8VariantsFromBody(rawBody: String): M3u8Variants? {
            val normalized = rawBody
                .replace("\\/", "/")
                .replace("\\u002F", "/")
                .replace("&amp;", "&")

            // 1. Busca direta ou aninhada em JSON por chaves explícitas de 1:1 (square) e 3:4 (tall)
            val squareContextRegex = Regex(
                """"(?:url_square|square_url|squareUrl|editorialVideoSquare|motionDetailSquare|motionSquareVideo1x1|video_square|square|1x1)"\s*:\s*(?:\{[^{}]{0,400}?)?"(https://[^\s"'<>\\]+\.m3u8)"""" ,
                RegexOption.IGNORE_CASE
            )
            val tallContextRegex = Regex(
                """"(?:url_tall|tall_url|tallUrl|editorialVideoTall|motionDetailTall|motionTallVideo3x4|video_tall|tall|3x4)"\s*:\s*(?:\{[^{}]{0,400}?)?"(https://[^\s"'<>\\]+\.m3u8)"""" ,
                RegexOption.IGNORE_CASE
            )

            var squareUrl = squareContextRegex.find(normalized)?.groupValues?.get(1)
            var tallUrl = tallContextRegex.find(normalized)?.groupValues?.get(1)

            // 2. Fallback por padrão na URL + dedução de par distinto (quando existem 2 streams .m3u8)
            val allMatches = Regex("""https://[^\s"'<>\\]+\.m3u8""")
                .findAll(normalized)
                .map { it.value }
                .distinct()
                .toList()

            if (tallUrl.isNullOrEmpty()) {
                tallUrl = allMatches.firstOrNull { isTallM3u8Url(it) }
            }
            if (squareUrl.isNullOrEmpty()) {
                squareUrl = allMatches.firstOrNull { isSquareM3u8Url(it) && it != tallUrl }
            }

            if (!tallUrl.isNullOrEmpty() && squareUrl.isNullOrEmpty()) {
                squareUrl = allMatches.firstOrNull { it != tallUrl && !isTallM3u8Url(it) }
            } else if (!squareUrl.isNullOrEmpty() && tallUrl.isNullOrEmpty()) {
                tallUrl = allMatches.firstOrNull { it != squareUrl && !isSquareM3u8Url(it) }
            } else if (tallUrl.isNullOrEmpty() && squareUrl.isNullOrEmpty()) {
                tallUrl = allMatches.lastOrNull()
                if (allMatches.size >= 2) {
                    squareUrl = allMatches.firstOrNull { it != tallUrl }
                }
            }

            val variants = M3u8Variants(tallUrl = tallUrl, squareUrl = squareUrl)
            return if (variants.isValid()) variants else null
        }

        private fun requestM3u8FromEndpoint(
            urlString: String,
            expectedArtist: String,
            expectedAlbumOrTitle: String,
            expectedEditionQualifiers: List<String> = emptyList()
        ): M3u8Variants? {
            return try {
                val timeoutMs = getNetworkTimeoutMs(4500)
                val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
                if (code !in 200..299) return null

                val body = conn.inputStream.bufferedReader().readText()

                val artistRegex = Regex(""""(?:artist|artistName|artist_name)"\s*:\s*"([^"]+)"""")
                val returnedArtist = artistRegex.find(body)?.groupValues?.get(1)?.trim()
                if (!returnedArtist.isNullOrEmpty() && !isArtistMatch(expectedArtist, returnedArtist)) return null

                val albumRegex = Regex(""""(?:album|albumName|album_name|collectionName|title)"\s*:\s*"([^"]+)"""")
                val returnedAlbum = albumRegex.find(body)?.groupValues?.get(1)?.trim()
                if (!returnedAlbum.isNullOrEmpty()) {
                    if (expectedAlbumOrTitle.isNotEmpty() && !isTextMatch(expectedAlbumOrTitle, returnedAlbum)) return null
                    if (expectedEditionQualifiers.isNotEmpty()) {
                        val normRetAlbum = normalizeFull(returnedAlbum)
                        val editionMatched = expectedEditionQualifiers.any { matchesEditionQualifier(normRetAlbum, it) }
                        if (!editionMatched) return null
                    }
                }

                extractM3u8VariantsFromBody(body)
            } catch (_: Throwable) {
                null
            }
        }

        private fun extractM3u8FromAppleMusicPage(collectionViewUrl: String): M3u8Variants? {
            return try {
                val appleMusicUrl = collectionViewUrl.replace("itunes.apple.com", "music.apple.com").trim()
                val timeoutMs = getNetworkTimeoutMs(5500)
                val conn = (URL(appleMusicUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                    )
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                }

                val code = conn.responseCode
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
                if (code !in 200..299) return null

                val html = conn.inputStream.bufferedReader().readText()
                extractM3u8VariantsFromBody(html)
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro no fallback da página da Apple", e)
                null
            }
        }

        private fun downloadBitmapFromUrl(imageUrl: String): Bitmap? {
            var imgConn: HttpURLConnection? = null
            return try {
                val timeoutMs = getNetworkTimeoutMs(5500)
                imgConn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val code = imgConn.responseCode
                lastAnyHttpResponseRealtimeMs = SystemClock.elapsedRealtime()
                if (code !in 200..299) return null

                val expectedLength = imgConn.contentLengthLong
                val maxAllowedBytes = 12 * 1024 * 1024
                if (expectedLength > maxAllowedBytes) return null

                val bytes = imgConn.inputStream.use { input ->
                    val out = ByteArrayOutputStream(
                        if (expectedLength in 1024L..maxAllowedBytes) expectedLength.toInt() else 65_536
                    )
                    val buffer = ByteArray(16_384)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxAllowedBytes) return null
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }

                // Descarta imagens truncadas por oscilação de rede antes de decodificar ou gravar em cache
                if (expectedLength > 0L && bytes.size.toLong() < expectedLength) {
                    Log.w("BlurWallpaper", "Download de capa incompleto (${bytes.size}/$expectedLength bytes), descartado.")
                    return null
                }
                if (!isCompleteImageBytes(bytes)) {
                    Log.w("BlurWallpaper", "Capa sem marcador final válido (EOF JPEG/PNG/WebP), descartada.")
                    return null
                }

                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                if (bmp != null && bmp.width > 0 && bmp.height > 0) bmp else null
            } catch (_: Throwable) {
                null
            } finally {
                try {
                    imgConn?.disconnect()
                } catch (_: Throwable) {}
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
        }

        override fun onFrameAvailable(surfaceTexture: SurfaceTexture?) {
            if (!isEngineVisible) {
                exoPlayer?.pause()
                return
            }
            val role = activeVideoRole
            // Descarta qualquer frame residual do SurfaceTexture quando o player já foi parado
            // ou enquanto aguarda o primeiro frame real de um novo vídeo (evita congelar vídeo de espera como capa).
            if (role == VIDEO_ROLE_NONE || awaitingFirstVideoFrame) {
                return
            }

            if (role == VIDEO_ROLE_HOME) {
                if (homeTransitionAlpha < 0.999f || isBatterySaverActive()) {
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
            if (homeTransitionAlpha >= 1f) {
                if (!standbyMode && homeUseAlbumBlur) {
                    drawFrame(updateTex = true, forceBlurPass = true)
                    if (triggerFade) startTrackCrossfade()
                    updateAnimationLoopState()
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

            val textures = IntArray(11)
            GLES20.glGenTextures(11, textures, 0)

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

            pass1Program = createShaderProgram(VERTEX_SHADER, PASS1_HORIZONTAL_BLUR_SHADER)
            pass2Program = createShaderProgram(VERTEX_SHADER, PASS2_VERTICAL_BLUR_SHADER)
            compositeProgram = createShaderProgram(VERTEX_SHADER, COMPOSITE_FRAGMENT_SHADER)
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

            val effectiveHomeAlpha = if ((lockscreenOnlyMode || homeUseAlbumBlur) && !isPreview) homeTransitionAlpha else 0f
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

        private fun commitPendingTrackMetadata() {
            val changed = currentTrackTitle != pendingMetaTitle ||
                    currentTrackArtist != pendingMetaArtist ||
                    currentTrackAlbum != pendingMetaAlbum
            currentTrackTitle = pendingMetaTitle
            currentTrackArtist = pendingMetaArtist
            currentTrackAlbum = pendingMetaAlbum
            if (changed || (userShowTrackMetadata && !hasMetadataTexture && (currentTrackTitle.isNotBlank() || currentTrackArtist.isNotBlank()))) {
                metadataTextureDirty = true
            }
        }

        private fun resolveMetadataFontSpec(): Triple<Pair<Typeface, Typeface>, Float, Boolean> {
            return when (userMetadataFontStyle) {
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

            val (typefaces, fontLetterSpacing, useUppercase) = resolveMetadataFontSpec()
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
                val (titleSp, artistSp, albumSp) = when (userMetadataTextSize) {
                    0 -> Triple(15f, 12f, 10.5f)
                    2 -> Triple(20f, 15.5f, 13.5f)
                    else -> Triple(17.5f, 13.5f, 12f)
                }
                val gapScale = titleSp / 17.5f
                val sideMarginPx = (24f * density).toInt().coerceAtLeast(8)
                val textWidthPx = (targetW - sideMarginPx * 2).coerceAtLeast(64)
                val padVPx = (8f * density).toInt().coerceAtLeast(4)
                val gapTitleArtistPx = (3f * density * gapScale).toInt().coerceAtLeast(2)
                val gapArtistAlbumPx = (2f * density * gapScale).toInt().coerceAtLeast(1)

                val alignment = when (userMetadataAlignment) {
                    0 -> Layout.Alignment.ALIGN_NORMAL
                    2 -> Layout.Alignment.ALIGN_OPPOSITE
                    else -> Layout.Alignment.ALIGN_CENTER
                }

                val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = Color.WHITE
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, titleSp, dm) * texScale
                    typeface = titleTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(4.5f * density, 0f, 1.5f * density, Color.argb(190, 0, 0, 0))
                }
                val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = Color.argb(217, 255, 255, 255)
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, artistSp, dm) * texScale
                    typeface = bodyTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(4f * density, 0f, 1.2f * density, Color.argb(180, 0, 0, 0))
                }
                val albumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    color = Color.argb(166, 255, 255, 255)
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, albumSp, dm) * texScale
                    typeface = bodyTypeface
                    letterSpacing = fontLetterSpacing
                    setShadowLayer(3.5f * density, 0f, 1f * density, Color.argb(165, 0, 0, 0))
                }

                val titleLayout = if (title.isNotEmpty()) buildMetadataStaticLayout(title, titlePaint, textWidthPx, alignment, 2) else null
                val artistLayout = if (artist.isNotEmpty()) buildMetadataStaticLayout(artist, artistPaint, textWidthPx, alignment, 1) else null
                val albumLayout = if (album.isNotEmpty()) buildMetadataStaticLayout(album, albumPaint, textWidthPx, alignment, 1) else null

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

                val texH = (contentH + padVPx * 2).coerceIn(16, 1024)
                val bmp = Bitmap.createBitmap(targetW, texH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                var drawY = padVPx.toFloat()

                if (titleLayout != null) {
                    canvas.save()
                    canvas.translate(sideMarginPx.toFloat(), drawY)
                    titleLayout.draw(canvas)
                    canvas.restore()
                    drawY += titleLayout.height + gapTitleArtistPx
                }
                if (artistLayout != null) {
                    canvas.save()
                    canvas.translate(sideMarginPx.toFloat(), drawY)
                    artistLayout.draw(canvas)
                    canvas.restore()
                    drawY += artistLayout.height + gapArtistAlbumPx
                }
                if (albumLayout != null) {
                    canvas.save()
                    canvas.translate(sideMarginPx.toFloat(), drawY)
                    albumLayout.draw(canvas)
                    canvas.restore()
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

            val activeStaticZoom = if (displayMode == 1 && staticCoverZoomEnabled) currentStaticZoom else 1.0f
            val effectiveFarBlur = if (userProgressiveFarBlur && hasValidFarBlurTexture) 1 else 0
            val effectiveTintedGradients = if (userTintedGradients && hasValidFarBlurTexture) 1 else 0
            val effectiveBlurColorTint = if (hasValidBlurTexture) userBlurColorTint else 0.0f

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
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uBlurColorTint"), effectiveBlurColorTint)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uProgressiveFarBlur"), effectiveFarBlur)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uForceSquare"), if (userForceSquareCover) 1 else 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uCoverExpansion"), activeCoverExpansion)
            val nightDim = computeNightDimmerFraction()
            lastAppliedNightDimmerFraction = nightDim
            val effectiveCoverDim = (userCoverDim + nightDim).coerceIn(0f, 0.75f)
            val effectiveHomeBrightness = (userHomeBlurBrightness * (1f - nightDim)).coerceIn(0.25f, 1f)
            val effectiveLockStaticFluid = if (userLockStaticFluidBg && effectiveMode == 1 && hasValidFarBlurTexture) 1 else 0
            val effectiveLockStaticFluidFrosted = if (effectiveLockStaticFluid == 1 && userLockStaticFluidFrosted) 1 else 0

            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uCoverDim"), effectiveCoverDim)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uClockGradient"), if (userClockGradient) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uBottomGradient"), if (userBottomGradient) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uTintedGradients"), effectiveTintedGradients)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uStaticZoom"), activeStaticZoom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeBlurBrightness"), effectiveHomeBrightness)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uHomeAlpha"), effectiveHomeAlpha)
            val effectiveHomeFluidMode = if (canUseAlbumBlurOnHome && userHomeBlurFluidEnabled && hasValidFarBlurTexture) 1 else 0
            val effectiveHomeFluidFrosted = if (canUseAlbumBlurOnHome && userHomeBlurFluidFrosted) 1 else 0
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeUseBlur"), if (canUseAlbumBlurOnHome) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeFluidMode"), effectiveHomeFluidMode)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeFluidFrosted"), effectiveHomeFluidFrosted)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uLockStaticFluid"), effectiveLockStaticFluid)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uLockStaticFluidFrosted"), effectiveLockStaticFluidFrosted)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uFluidTime"), fluidPhaseSec)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uHomeUseVideo"), if (useHomeVideoOnHome) 1 else 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uTrackFadeAlpha"), fadeAlpha)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uTrackTransitionStyle"), activeTrackTransitionStyle)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uFilmGrainEnabled"), if (userFilmGrainEnabled) 1 else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uGyroParallax"), if (userGyroParallaxEnabled && isEngineVisible) 1 else 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uParallaxOffset"), parallaxCurrentX, parallaxCurrentY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uParallaxStrength"), getParallaxShaderStrength())

            val effectiveShowMetadata = if (userShowTrackMetadata && hasMetadataTexture && (effectiveMode == 1 || effectiveMode == 2)) 1 else 0
            val metaHeightFrac = (metadataRenderedHeightPx / surfaceHeight.coerceAtLeast(1).toFloat()).coerceIn(0.01f, 0.88f)
            val metaMinTop = 0.06f
            val metaMaxTop = (0.94f - metaHeightFrac).coerceAtLeast(metaMinTop)
            val metaYTop = metaMinTop + (metaMaxTop - metaMinTop) * (userMetadataVerticalPercent.coerceIn(0, 100) / 100f)
            val metaYBottom = (metaYTop + metaHeightFrac).coerceAtMost(0.94f)
            var metaAlpha = 1.0f
            var metaOffsetY = 0.0f
            if (bindPrevSnapshotTex && fadeAlpha < 0.999f) {
                val ft = fadeAlpha.coerceIn(0f, 1f)
                when (userMetadataAnimation) {
                    1 -> {
                        val inv = 1f - ft
                        val easeOut = 1f - inv * inv * inv
                        metaOffsetY = (1f - easeOut) * 0.045f
                        val aLin = ((ft - 0.05f) / 0.80f).coerceIn(0f, 1f)
                        metaAlpha = aLin * aLin * (3f - 2f * aLin)
                    }
                    2 -> {
                        val aLin = ((ft - 0.15f) / 0.80f).coerceIn(0f, 1f)
                        metaAlpha = aLin * aLin * (3f - 2f * aLin)
                    }
                }
            }
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "uShowMetadata"), effectiveShowMetadata)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataUvBounds"), metaYTop, metaYBottom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataAlpha"), metaAlpha)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compositeProgram, "uMetadataOffsetY"), metaOffsetY)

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

            GLES20.glActiveTexture(GLES20.GL_TEXTURE8)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (effectiveShowMetadata == 1) metadataTextureId else 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compositeProgram, "sMetadataTexture"), 8)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun drawFrame(updateTex: Boolean, forceBlurPass: Boolean = false) {
            if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return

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
                    lastVideoFrameDrawMs = SystemClock.elapsedRealtime()
                }
            } catch (_: Throwable) {
                return
            }

            val effectiveHomeAlpha = if ((lockscreenOnlyMode || homeUseAlbumBlur) && !isPreview) homeTransitionAlpha else 0f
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
            val needsFarBlur = userProgressiveFarBlur ||
                    (userTintedGradients && (userClockGradient || userBottomGradient)) ||
                    (homeUseAlbumBlur && userHomeBlurFluidEnabled) ||
                    (userLockStaticFluidBg && displayMode == 1)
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

            stepParallaxForFrame()
            refreshMetadataTextureIfDirty()
            val effectiveFadeAlpha = if (hasPrevFrameSnapshot) trackTransitionAlpha else 1f
            renderCompositePass(
                effectiveHomeAlpha = effectiveHomeAlpha,
                canUseAlbumBlurOnHome = canUseAlbumBlurOnHome,
                fadeAlpha = effectiveFadeAlpha,
                bindPrevSnapshotTex = hasPrevFrameSnapshot && effectiveFadeAlpha < 0.999f
            )

            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            hasRenderedAtLeastOneFrame = true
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
            hasPrevFrameSnapshot = false
            hasRenderedAtLeastOneFrame = false
            snapshotWidth = 0
            snapshotHeight = 0
        }

        private fun createShaderProgram(vertexSource: String, fragmentSource: String): Int {
            val vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource)
            val fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vertexShader)
            GLES20.glAttachShader(program, fragmentShader)
            GLES20.glLinkProgram(program)
            return program
        }

        private fun loadShader(type: Int, shaderCode: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, shaderCode)
            GLES20.glCompileShader(shader)
            return shader
        }
    }

    companion object {
        const val ACTION_RELOAD_CURRENT_TRACK = "com.lucasvinicius.musicwallpaper2.ACTION_RELOAD_CURRENT_TRACK"
        const val KEY_FILM_GRAIN_ENABLED = "film_grain_enabled"
        const val KEY_GYRO_PARALLAX_ENABLED = "gyro_parallax_enabled"
        const val KEY_GYRO_PARALLAX_INTENSITY = "gyro_parallax_intensity"
        const val KEY_HOME_BLUR_FLUID_ENABLED = "home_blur_fluid_enabled"
        const val KEY_HOME_BLUR_FLUID_SPEED = "home_blur_fluid_speed"
        const val KEY_HOME_BLUR_FLUID_FROSTED = "home_blur_fluid_frosted"
        const val KEY_ARTWORK_CACHE_LIMIT_MB = "artwork_cache_limit_mb"
        const val KEY_PAUSE_COVER_ON_MUSIC_PAUSE = "pause_cover_on_music_pause"
        const val KEY_LOCK_STATIC_FLUID_BG = "lock_static_fluid_bg"
        const val KEY_LOCK_STATIC_FLUID_FROSTED = "lock_static_fluid_frosted"
        const val KEY_TRACK_TRANSITION_STYLE = "track_transition_style"
        const val KEY_TRACK_TRANSITION_RANDOM = "track_transition_random"
        const val KEY_TRACK_TRANSITION_SPEED = "track_transition_speed"
        const val KEY_NIGHT_DIMMER_MODE = "night_dimmer_mode"
        const val KEY_NIGHT_DIMMER_EXTRA = "night_dimmer_extra_percent"
        const val KEY_NIGHT_DIMMER_START_MIN = "night_dimmer_start_min"
        const val KEY_NIGHT_DIMMER_END_MIN = "night_dimmer_end_min"
        const val KEY_ANIMATION_FPS_CAP = "animation_fps_cap"
        const val KEY_SHOW_TRACK_METADATA = "show_track_metadata"
        const val KEY_METADATA_VERTICAL_PERCENT = "metadata_vertical_percent"
        const val KEY_METADATA_ALIGNMENT = "metadata_alignment"
        const val KEY_METADATA_TEXT_SIZE = "metadata_text_size"
        const val KEY_METADATA_FONT_STYLE = "metadata_font_style"
        const val KEY_METADATA_ANIMATION = "metadata_animation"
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

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        private const val PASS1_HORIZONTAL_BLUR_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sOesTexture;
            uniform sampler2D sStaticTexture;
            uniform mat4 uSTMatrix;
            uniform int uMode;
            uniform float uSpread;

            vec2 mirrorCoords(vec2 uv) {
                vec2 m = mod(uv, 2.0);
                if (m.x < 0.0) m.x += 2.0;
                if (m.y < 0.0) m.y += 2.0;
                if (m.x > 1.0) m.x = 2.0 - m.x;
                if (m.y > 1.0) m.y = 2.0 - m.y;
                return clamp(m, vec2(0.005), vec2(0.995));
            }

            vec4 readSource(vec2 uv) {
                vec2 c = mirrorCoords(uv);
                if (uMode == 2) {
                    vec2 glUv = vec2(c.x, 1.0 - c.y);
                    vec2 tr = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
                    return texture2D(sOesTexture, tr);
                } else {
                    return texture2D(sStaticTexture, c);
                }
            }

            void main() {
                vec2 d = vec2(uSpread, 0.0);
                vec4 sum = vec4(0.0);
                sum += readSource(vTexCoord - 6.0 * d) * 0.015;
                sum += readSource(vTexCoord - 5.0 * d) * 0.030;
                sum += readSource(vTexCoord - 4.0 * d) * 0.055;
                sum += readSource(vTexCoord - 3.0 * d) * 0.085;
                sum += readSource(vTexCoord - 2.0 * d) * 0.115;
                sum += readSource(vTexCoord - 1.0 * d) * 0.135;
                sum += readSource(vTexCoord)           * 0.130;
                sum += readSource(vTexCoord + 1.0 * d) * 0.135;
                sum += readSource(vTexCoord + 2.0 * d) * 0.115;
                sum += readSource(vTexCoord + 3.0 * d) * 0.085;
                sum += readSource(vTexCoord + 4.0 * d) * 0.055;
                sum += readSource(vTexCoord + 5.0 * d) * 0.030;
                sum += readSource(vTexCoord + 6.0 * d) * 0.015;
                gl_FragColor = sum;
            }
        """

        private const val PASS2_VERTICAL_BLUR_SHADER = """
            precision highp float;
            varying vec2 vTexCoord;
            uniform sampler2D sInputTexture;
            uniform vec2 uDir;

            vec2 mirrorCoords(vec2 uv) {
                vec2 m = mod(uv, 2.0);
                if (m.x < 0.0) m.x += 2.0;
                if (m.y < 0.0) m.y += 2.0;
                if (m.x > 1.0) m.x = 2.0 - m.x;
                if (m.y > 1.0) m.y = 2.0 - m.y;
                return clamp(m, vec2(0.005), vec2(0.995));
            }

            void main() {
                vec4 sum = vec4(0.0);
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 6.0 * uDir)) * 0.015;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 5.0 * uDir)) * 0.030;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 4.0 * uDir)) * 0.055;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 3.0 * uDir)) * 0.085;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 2.0 * uDir)) * 0.115;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord - 1.0 * uDir)) * 0.135;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord))              * 0.130;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 1.0 * uDir)) * 0.135;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 2.0 * uDir)) * 0.115;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 3.0 * uDir)) * 0.085;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 4.0 * uDir)) * 0.055;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 5.0 * uDir)) * 0.030;
                sum += texture2D(sInputTexture, mirrorCoords(vTexCoord + 6.0 * uDir)) * 0.015;
                gl_FragColor = sum;
            }
        """

        private const val COMPOSITE_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sOesTexture;
            uniform sampler2D sStaticTexture;
            uniform sampler2D sBlurTexture;
            uniform sampler2D sSoftBlurTexture;
            uniform sampler2D sFarBlurTexture;
            uniform sampler2D sHomeTexture;
            uniform sampler2D sPrevFrameTexture;
            uniform sampler2D sHomeBlurTexture;
            uniform sampler2D sMetadataTexture;
            uniform vec2 uResolution;
            uniform vec2 uVideoSize;
            uniform vec2 uHomeSize;
            uniform mat4 uSTMatrix;
            uniform int uMode;
            uniform float uTopOffset;
            uniform float uLandscapeHorizontal;
            uniform float uBlurScale;
            uniform float uHomeBlurScale;
            uniform float uBlurColorTint;
            uniform int uProgressiveFarBlur;
            uniform int uForceSquare;
            uniform float uCoverExpansion;
            uniform float uCoverDim;
            uniform int uClockGradient;
            uniform int uBottomGradient;
            uniform int uTintedGradients;
            uniform float uStaticZoom;
            uniform float uHomeBlurBrightness;
            uniform float uHomeAlpha;
            uniform int uHomeUseBlur;
            uniform int uHomeFluidMode;
            uniform int uHomeFluidFrosted;
            uniform int uLockStaticFluid;
            uniform int uLockStaticFluidFrosted;
            uniform float uFluidTime;
            uniform int uHomeUseVideo;
            uniform float uTrackFadeAlpha;
            uniform int uTrackTransitionStyle;
            uniform int uFilmGrainEnabled;
            uniform int uGyroParallax;
            uniform vec2 uParallaxOffset;
            uniform float uParallaxStrength;
            uniform int uShowMetadata;
            uniform vec2 uMetadataUvBounds;
            uniform float uMetadataAlpha;
            uniform float uMetadataOffsetY;

            const bool STRETCH_1X1_VERTICALLY = false;

            float interleavedGradientNoise(vec2 fragCoord) {
                vec3 magic = vec3(0.06711056, 0.00583715, 52.9829189);
                return fract(magic.z * fract(dot(fragCoord, magic.xy)));
            }

            float frostHash(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + vec3(33.33));
                return fract((p3.x + p3.y) * p3.z);
            }

            float frostValueNoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                vec2 u = f * f * (vec2(3.0) - 2.0 * f);
                float a = frostHash(i);
                float b = frostHash(i + vec2(1.0, 0.0));
                float c = frostHash(i + vec2(0.0, 1.0));
                float d = frostHash(i + vec2(1.0, 1.0));
                return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
            }

            float smootherCurve(float t) {
                float c = clamp(t, 0.0, 1.0);
                return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
            }

            float edgeBlurMaskStart(float coord, float startEdge, float bandSize) {
                float t = clamp((coord - startEdge) / max(bandSize, 0.0001), 0.0, 1.0);
                return 1.0 - smootherCurve(t);
            }

            float edgeBlurMaskEnd(float coord, float endEdge, float bandSize) {
                float t = clamp((endEdge - coord) / max(bandSize, 0.0001), 0.0, 1.0);
                return 1.0 - smootherCurve(t);
            }

            float stretchMirroredVertical(float rawV) {
                if (rawV < 0.0) {
                    float d = -rawV;
                    return -(0.62 * d + 0.38 * (d / (1.0 + 1.8 * d)));
                } else if (rawV > 1.0) {
                    float d = rawV - 1.0;
                    return 1.0 + (0.62 * d + 0.38 * (d / (1.0 + 1.8 * d)));
                }
                return rawV;
            }

            vec2 mirrorCoords(vec2 uv) {
                vec2 m = mod(uv, 2.0);
                if (m.x < 0.0) m.x += 2.0;
                if (m.y < 0.0) m.y += 2.0;
                if (m.x > 1.0) m.x = 2.0 - m.x;
                if (m.y > 1.0) m.y = 2.0 - m.y;
                return clamp(m, vec2(0.004), vec2(0.996));
            }

            vec3 applySaturationBoost(vec3 rgb, float boost) {
                if (boost <= 0.001) return rgb;
                float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                return clamp(mix(vec3(luma), rgb, 1.0 + boost), 0.0, 1.0);
            }

            float colorChroma(vec3 c) {
                float mx = max(c.r, max(c.g, c.b));
                float mn = min(c.r, min(c.g, c.b));
                return mx - mn;
            }

            vec3 sampleHorizontalEdgeTone(float yNear, float yInner) {
                vec3 nearAvg = (
                    texture2D(sBlurTexture, vec2(0.12, yNear)).rgb +
                    texture2D(sBlurTexture, vec2(0.31, yNear)).rgb +
                    texture2D(sBlurTexture, vec2(0.50, yNear)).rgb +
                    texture2D(sBlurTexture, vec2(0.69, yNear)).rgb +
                    texture2D(sBlurTexture, vec2(0.88, yNear)).rgb
                ) / 5.0;
                vec3 innerAvg = (
                    texture2D(sBlurTexture, vec2(0.22, yInner)).rgb +
                    texture2D(sBlurTexture, vec2(0.50, yInner)).rgb +
                    texture2D(sBlurTexture, vec2(0.78, yInner)).rgb
                ) / 3.0;
                return mix(nearAvg, innerAvg, 0.35);
            }

            vec3 sampleVerticalEdgeTone(float xNear, float xInner) {
                vec3 nearAvg = (
                    texture2D(sBlurTexture, vec2(xNear, 0.12)).rgb +
                    texture2D(sBlurTexture, vec2(xNear, 0.31)).rgb +
                    texture2D(sBlurTexture, vec2(xNear, 0.50)).rgb +
                    texture2D(sBlurTexture, vec2(xNear, 0.69)).rgb +
                    texture2D(sBlurTexture, vec2(xNear, 0.88)).rgb
                ) / 5.0;
                vec3 innerAvg = (
                    texture2D(sBlurTexture, vec2(xInner, 0.22)).rgb +
                    texture2D(sBlurTexture, vec2(xInner, 0.50)).rgb +
                    texture2D(sBlurTexture, vec2(xInner, 0.78)).rgb
                ) / 3.0;
                return mix(nearAvg, innerAvg, 0.35);
            }

            vec3 toAppleMusicMatteTone(vec3 rgb) {
                float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
                float ch = colorChroma(rgb);
                float highChromaMask = smoothstep(0.16, 0.55, ch);
                float satScale = mix(0.92, 0.74, highChromaMask);
                vec3 matte = clamp(mix(vec3(luma), rgb, satScale), 0.0, 1.0);

                float mLuma = dot(matte, vec3(0.2126, 0.7152, 0.0722));
                float targetLuma = mLuma;
                if (mLuma > 0.22) {
                    float excess = mLuma - 0.22;
                    targetLuma = 0.22 + 0.24 * (excess / (excess + 0.26));
                }
                float lumaScale = (mLuma > 0.002) ? (targetLuma / mLuma) : 1.0;
                return clamp(matte * lumaScale, 0.0, 1.0);
            }

            vec3 blendLivingColorTint(vec3 blurRgb, vec3 tintColor, float strength) {
                if (strength <= 0.001) return blurRgb;
                float blurLuma = dot(blurRgb, vec3(0.2126, 0.7152, 0.0722));
                float motionMod = clamp(0.84 + blurLuma * 0.34, 0.84, 1.18);
                vec3 livingTint = clamp(tintColor * motionMod, 0.0, 1.0);
                float blendWeight = clamp(strength, 0.0, 1.0) * 0.80;
                return mix(blurRgb, livingTint, blendWeight);
            }

            vec3 sampleTrueHorizontalEdgeAvg(float edgeV) {
                return (
                    texture2D(sSoftBlurTexture, vec2(0.08, edgeV)).rgb +
                    texture2D(sSoftBlurTexture, vec2(0.28, edgeV)).rgb +
                    texture2D(sSoftBlurTexture, vec2(0.50, edgeV)).rgb +
                    texture2D(sSoftBlurTexture, vec2(0.72, edgeV)).rgb +
                    texture2D(sSoftBlurTexture, vec2(0.92, edgeV)).rgb
                ) / 5.0;
            }

            vec3 sampleTrueVerticalEdgeAvg(float edgeU) {
                return (
                    texture2D(sSoftBlurTexture, vec2(edgeU, 0.08)).rgb +
                    texture2D(sSoftBlurTexture, vec2(edgeU, 0.28)).rgb +
                    texture2D(sSoftBlurTexture, vec2(edgeU, 0.50)).rgb +
                    texture2D(sSoftBlurTexture, vec2(edgeU, 0.72)).rgb +
                    texture2D(sSoftBlurTexture, vec2(edgeU, 0.92)).rgb
                ) / 5.0;
            }

            vec3 sampleDominantAlbumColor() {
                vec3 c0 = texture2D(sFarBlurTexture, vec2(0.50, 0.50)).rgb;
                vec3 c1 = texture2D(sFarBlurTexture, vec2(0.25, 0.35)).rgb;
                vec3 c2 = texture2D(sFarBlurTexture, vec2(0.75, 0.35)).rgb;
                vec3 c3 = texture2D(sFarBlurTexture, vec2(0.25, 0.65)).rgb;
                vec3 c4 = texture2D(sFarBlurTexture, vec2(0.75, 0.65)).rgb;

                vec3 best = c0;
                float bestC = colorChroma(c0);

                float ch1 = colorChroma(c1);
                if (ch1 > bestC) { best = c1; bestC = ch1; }

                float ch2 = colorChroma(c2);
                if (ch2 > bestC) { best = c2; bestC = ch2; }

                float ch3 = colorChroma(c3);
                if (ch3 > bestC) { best = c3; bestC = ch3; }

                float ch4 = colorChroma(c4);
                if (ch4 > bestC) { best = c4; }

                return best;
            }

            vec3 sampleEdgeMatteTint(float edgeY) {
                float trueEdgeV = (edgeY < 0.5) ? 0.025 : 0.975;
                vec3 trueEdgeAvg = sampleTrueHorizontalEdgeAvg(trueEdgeV);
                float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
                float brightEdgeWeight = smoothstep(0.04, 0.20, trueEdgeLuma);

                vec3 farEdgeAvg = (
                    texture2D(sFarBlurTexture, vec2(0.20, edgeY)).rgb +
                    texture2D(sFarBlurTexture, vec2(0.50, edgeY)).rgb +
                    texture2D(sFarBlurTexture, vec2(0.80, edgeY)).rgb
                ) / 3.0;

                vec3 edgeRef = mix(trueEdgeAvg, farEdgeAvg, brightEdgeWeight);
                vec3 dominant = sampleDominantAlbumColor();
                float domMix = mix(0.08, 0.35, brightEdgeWeight);
                vec3 baseTint = mix(edgeRef, dominant, domMix);

                vec3 boosted = applySaturationBoost(baseTint, mix(0.14, 0.32, brightEdgeWeight));
                float luma = dot(boosted, vec3(0.2126, 0.7152, 0.0722));
                float darkCap = max(trueEdgeLuma * 1.15, 0.045);
                float targetLuma = min(luma, mix(darkCap, 0.34, brightEdgeWeight));
                float scale = (luma > 0.001) ? (targetLuma / luma) * mix(0.75, 0.84, brightEdgeWeight) : 0.0;
                return clamp(boosted * scale, 0.0, 1.0);
            }

            vec3 applyEdgeGradients(vec3 rgb, float screenY) {
                vec3 outRgb = rgb;
                if (uClockGradient == 1) {
                    if (uTintedGradients == 1) {
                        float topWash = (1.0 - smoothstep(0.0, 0.40, screenY)) * 0.78;
                        outRgb = mix(outRgb, sampleEdgeMatteTint(0.10), topWash);
                    } else {
                        float clockShadow = (1.0 - smoothstep(0.0, 0.34, screenY)) * 0.42;
                        outRgb *= (1.0 - clockShadow);
                    }
                }
                if (uBottomGradient == 1) {
                    if (uTintedGradients == 1) {
                        float bottomWash = smoothstep(0.78, 1.0, screenY) * 0.78;
                        outRgb = mix(outRgb, sampleEdgeMatteTint(0.90), bottomWash);
                    } else {
                        float bottomShadow = smoothstep(0.85, 1.0, screenY) * 0.42;
                        outRgb *= (1.0 - bottomShadow);
                    }
                }
                return outRgb;
            }

            vec4 sampleSharpMedia(vec2 uv) {
                vec2 mUv = mirrorCoords(uv);
                if (uMode == 2) {
                    vec2 glUv = vec2(mUv.x, 1.0 - mUv.y);
                    vec2 transformed = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
                    return texture2D(sOesTexture, transformed);
                } else {
                    return texture2D(sStaticTexture, mUv);
                }
            }

            vec4 blendCoverToBlur(vec4 sharpColor, vec4 softBlur, vec4 silkyBlur, float blurFactor) {
                if (blurFactor <= 0.001) return sharpColor;
                if (blurFactor >= 0.999) return silkyBlur;
                vec4 ab = mix(sharpColor, softBlur, blurFactor);
                vec4 bc = mix(softBlur, silkyBlur, blurFactor);
                return mix(ab, bc, blurFactor);
            }

            vec4 sampleSilkyBlur(vec2 uv) {
                vec2 s = vec2(0.018, 0.014) * uBlurScale;
                vec4 sum = texture2D(sBlurTexture, mirrorCoords(uv)) * 0.28;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x,  0.0))) * 0.11;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x,  0.0))) * 0.11;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( 0.0,  s.y))) * 0.11;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( 0.0, -s.y))) * 0.11;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x,  s.y))) * 0.07;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x,  s.y))) * 0.07;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2( s.x, -s.y))) * 0.07;
                sum += texture2D(sBlurTexture, mirrorCoords(uv + vec2(-s.x, -s.y))) * 0.07;
                return sum;
            }

            vec4 sampleHomeSilkyBlur(vec2 uv) {
                vec2 s = vec2(0.018, 0.014) * uHomeBlurScale;
                vec4 sum = texture2D(sHomeBlurTexture, mirrorCoords(uv)) * 0.28;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x,  0.0))) * 0.11;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x,  0.0))) * 0.11;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( 0.0,  s.y))) * 0.11;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( 0.0, -s.y))) * 0.11;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x,  s.y))) * 0.07;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x,  s.y))) * 0.07;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2( s.x, -s.y))) * 0.07;
                sum += texture2D(sHomeBlurTexture, mirrorCoords(uv + vec2(-s.x, -s.y))) * 0.07;
                return sum;
            }

            vec4 sampleHomeDiffusion(vec2 uv, float screenY) {
                float frostBevel = 0.0;
                float frostFine = 0.0;
                vec2 sampleUv = uv;
                if (uHomeFluidFrosted == 1) {
                    vec2 frostCoord = gl_FragCoord.xy * 0.40;
                    float h0 = frostValueNoise(frostCoord);
                    float hx = frostValueNoise(frostCoord + vec2(0.85, 0.0));
                    float hy = frostValueNoise(frostCoord + vec2(0.0, 0.85));
                    vec2 frostNormal = vec2(hx - h0, hy - h0);
                    frostBevel = (h0 - hx) * 0.707 + (h0 - hy) * 0.707;
                    frostFine = frostValueNoise(gl_FragCoord.xy * 0.76 + vec2(19.3, 41.7)) - 0.5;
                    sampleUv = uv + frostNormal * 0.045;
                }
                vec2 s1 = vec2(0.045, 0.035) * uHomeBlurScale;
                vec2 s2 = vec2(0.095, 0.075) * uHomeBlurScale;
                vec4 sum = sampleHomeSilkyBlur(sampleUv) * 0.24;
                sum += sampleHomeSilkyBlur(sampleUv + vec2( s1.x,  0.0)) * 0.10;
                sum += sampleHomeSilkyBlur(sampleUv + vec2(-s1.x,  0.0)) * 0.10;
                sum += sampleHomeSilkyBlur(sampleUv + vec2( 0.0,  s1.y)) * 0.10;
                sum += sampleHomeSilkyBlur(sampleUv + vec2( 0.0, -s1.y)) * 0.10;
                sum += sampleHomeSilkyBlur(sampleUv + vec2( s2.x,  s2.y)) * 0.09;
                sum += sampleHomeSilkyBlur(sampleUv + vec2(-s2.x,  s2.y)) * 0.09;
                sum += sampleHomeSilkyBlur(sampleUv + vec2( s2.x, -s2.y)) * 0.09;
                sum += sampleHomeSilkyBlur(sampleUv + vec2(-s2.x, -s2.y)) * 0.09;
                vec3 outRgb = sum.rgb;
                if (uBlurColorTint > 0.001) {
                    vec3 topTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.09, 0.17));
                    vec3 botTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.91, 0.83));
                    vec3 gradTint = mix(topTint, botTint, smoothstep(0.15, 0.85, screenY));
                    outRgb = blendLivingColorTint(outRgb, gradTint, uBlurColorTint);
                }
                vec3 litRgb = outRgb * uHomeBlurBrightness;
                if (uHomeFluidFrosted == 1) {
                    // Mesmo vidro fosco acetinado puro do modo Fluido (média 0.0: zero película branca)
                    float finePx = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
                    float facetRelief = frostBevel * 0.85 + frostFine * 0.35;
                    litRgb = litRgb * (1.0 + facetRelief * 0.24)
                           + vec3(frostBevel * 0.052 + frostFine * 0.034 + finePx * 0.020);
                }
                return vec4(clamp(litRgb, 0.0, 1.0), 1.0);
            }

            vec3 sampleFluidRgbCore(
                vec2 uv,
                float screenY,
                sampler2D detailBlurTex,
                float blurScale,
                vec2 frostRefract,
                float frostSpreadBoost
            ) {
                float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                vec2 p = uv - vec2(0.5);
                vec2 aspectScale = (screenAspect < 1.0)
                    ? vec2(screenAspect, 1.0)
                    : vec2(1.0, 1.0 / max(screenAspect, 0.001));
                vec2 pIso = p * aspectScale;

                float t = uFluidTime;
                // Distorção orgânica assíncrona (harmônicos defasados, sem repetição mecânica)
                vec2 warp = vec2(
                    sin(pIso.y * 3.1 + t * 0.42) * 0.075 + cos(pIso.x * 2.4 - t * 0.29) * 0.050,
                    cos(pIso.x * 3.3 - t * 0.37) * 0.075 + sin(pIso.y * 2.6 + t * 0.25) * 0.050
                );

                vec2 paraA = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.022, 0.022) * uParallaxStrength) : vec2(0.0);
                vec2 paraB = (uGyroParallax == 1) ? (uParallaxOffset * vec2(0.044, 0.044) * uParallaxStrength) : vec2(0.0);

                // Camada A (base atmosférica 64x85, rotação horária lenta)
                float angleA = t * 0.14;
                float cA = cos(angleA);
                float sA = sin(angleA);
                vec2 rotA = mat2(cA, -sA, sA, cA) * (pIso + warp);
                vec2 uvA = mirrorCoords(rotA * 0.92 + vec2(0.5) + paraA + frostRefract * 0.55);
                vec3 colA = texture2D(sFarBlurTexture, uvA).rgb;

                // Camada B (manchas vivas 256x340, rotação anti-horária + zoom suave 0.82 + órbita circular)
                float angleB = -t * 0.21;
                float cB = cos(angleB);
                float sB = sin(angleB);
                vec2 orbitB = vec2(cos(t * 0.19), sin(t * 0.17)) * 0.09;
                vec2 rotB = mat2(cB, -sB, sB, cB) * (pIso - warp * 0.75);
                vec2 uvB = mirrorCoords(rotB * 0.82 + vec2(0.5) + orbitB + paraB + frostRefract);
                vec2 bSpread = vec2(0.032, 0.026) * blurScale * frostSpreadBoost;
                vec3 colB = (
                    texture2D(detailBlurTex, uvB).rgb * 0.50 +
                    texture2D(detailBlurTex, mirrorCoords(uvB + vec2( bSpread.x,  bSpread.y))).rgb * 0.25 +
                    texture2D(detailBlurTex, mirrorCoords(uvB + vec2(-bSpread.x, -bSpread.y))).rgb * 0.25
                );

                // Máscara espacial ondulante para fundir e revelar cores secundárias da capa
                float waveField = sin(pIso.x * 3.8 + t * 0.34 + warp.y * 5.0)
                                * cos(pIso.y * 3.4 - t * 0.28 + warp.x * 5.0);
                float mixWeight = smoothstep(-0.65, 0.65, waveField);
                vec3 fluidRgb = mix(colA, colB, 0.28 + 0.54 * mixWeight);

                // 5ª amostra leve (mancha secundária atmosférica em contra-órbita para riqueza tonal)
                vec2 uvC = mirrorCoords(rotA * 0.72 + vec2(0.5) - orbitB * 1.15 + paraA + frostRefract * 0.55);
                vec3 colC = texture2D(sFarBlurTexture, uvC).rgb;
                float accentWave = smoothstep(-0.25, 0.75, sin(pIso.y * 2.9 - t * 0.23 + pIso.x * 2.1));
                fluidRgb = mix(fluidRgb, colC, accentWave * 0.22);

                if (uBlurColorTint > 0.001) {
                    vec3 topTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.09, 0.17));
                    vec3 botTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.91, 0.83));
                    vec3 gradTint = mix(topTint, botTint, smoothstep(0.15, 0.85, screenY));
                    fluidRgb = blendLivingColorTint(fluidRgb, gradTint, uBlurColorTint);
                }

                // Boost controlado de saturação (+30%) e curva suave de contraste estilo Apple Music
                fluidRgb = applySaturationBoost(fluidRgb, 0.30);
                vec3 contrasted = fluidRgb * fluidRgb * (3.0 - 2.0 * fluidRgb);
                return mix(fluidRgb, contrasted, 0.32);
            }

            vec3 sampleFluidRgb(
                vec2 uv,
                float screenY,
                sampler2D detailBlurTex,
                float blurScale,
                int frosted,
                float frostMask
            ) {
                float frostBevel = 0.0;
                float frostFine = 0.0;
                vec2 frostRefract = vec2(0.0);
                float frostSpreadBoost = 1.0;
                float fm = clamp(frostMask, 0.0, 1.0);
                if (frosted == 1 && fm > 0.001) {
                    vec2 frostCoord = gl_FragCoord.xy * 0.40;
                    float h0 = frostValueNoise(frostCoord);
                    float hx = frostValueNoise(frostCoord + vec2(0.85, 0.0));
                    float hy = frostValueNoise(frostCoord + vec2(0.0, 0.85));
                    vec2 frostNormal = vec2(hx - h0, hy - h0);
                    frostBevel = (h0 - hx) * 0.707 + (h0 - hy) * 0.707;
                    frostFine = frostValueNoise(gl_FragCoord.xy * 0.76 + vec2(19.3, 41.7)) - 0.5;
                    frostRefract = frostNormal * (0.045 * fm);
                    frostSpreadBoost = mix(1.0, 1.45, fm);
                }

                vec3 fluidRgb = sampleFluidRgbCore(
                    uv,
                    screenY,
                    detailBlurTex,
                    blurScale,
                    frostRefract,
                    frostSpreadBoost
                );

                if (frosted == 1 && fm > 0.001) {
                    // Mesmo vidro fosco acetinado puro da Tela Inicial (média 0.0: zero película branca), escalado por totalBlurFactor
                    float finePx = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
                    float facetRelief = frostBevel * 0.85 + frostFine * 0.35;
                    fluidRgb = fluidRgb * (1.0 + facetRelief * (0.24 * fm))
                             + vec3((frostBevel * 0.052 + frostFine * 0.034 + finePx * 0.020) * fm);
                }

                return clamp(fluidRgb, 0.0, 1.0);
            }

            vec4 sampleHomeFluid(vec2 uv, float screenY) {
                // Relevo micro-cristalino + refração óptica de vidro jateado puro (sem película branca)
                float frostBevel = 0.0;
                float frostFine = 0.0;
                vec2 frostRefract = vec2(0.0);
                float frostSpreadBoost = 1.0;
                if (uHomeFluidFrosted == 1) {
                    vec2 frostCoord = gl_FragCoord.xy * 0.40;
                    float h0 = frostValueNoise(frostCoord);
                    float hx = frostValueNoise(frostCoord + vec2(0.85, 0.0));
                    float hy = frostValueNoise(frostCoord + vec2(0.0, 0.85));
                    vec2 frostNormal = vec2(hx - h0, hy - h0);
                    frostBevel = (h0 - hx) * 0.707 + (h0 - hy) * 0.707;
                    frostFine = frostValueNoise(gl_FragCoord.xy * 0.76 + vec2(19.3, 41.7)) - 0.5;
                    frostRefract = frostNormal * 0.045;
                    frostSpreadBoost = 1.45;
                }

                vec3 fluidRgb = sampleFluidRgbCore(
                    uv,
                    screenY,
                    sHomeBlurTexture,
                    uHomeBlurScale,
                    frostRefract,
                    frostSpreadBoost
                );

                vec3 litRgb = fluidRgb * uHomeBlurBrightness;
                if (uHomeFluidFrosted == 1) {
                    // Vidro fosco acetinado puro (média 0.0: zero película branca, grão suavizado):
                    // Micro-facetas delicadas na cor da própria capa + textura mineral fina em dupla escala
                    float finePx = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
                    float facetRelief = frostBevel * 0.85 + frostFine * 0.35;
                    litRgb = litRgb * (1.0 + facetRelief * 0.24)
                           + vec3(frostBevel * 0.052 + frostFine * 0.034 + finePx * 0.020);
                }

                return vec4(clamp(litRgb, 0.0, 1.0), 1.0);
            }

            vec4 sampleSharpenedStatic(sampler2D tex, vec2 texSize, float screenY) {
                float imgAspect = texSize.x / max(texSize.y, 1.0);
                float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                vec2 uv = vec2(vTexCoord.x, screenY);

                if (screenAspect > imgAspect) {
                    float scaleY = imgAspect / screenAspect;
                    uv.y = (uv.y - 0.5) * scaleY + 0.5;
                } else {
                    float scaleX = screenAspect / imgAspect;
                    uv.x = (uv.x - 0.5) * scaleX + 0.5;
                }

                vec2 texel = vec2(1.0 / max(uResolution.x, 1080.0), 1.0 / max(uResolution.y, 2400.0));
                vec4 center = texture2D(tex, uv);
                vec4 top    = texture2D(tex, uv + vec2(0.0, -texel.y));
                vec4 bottom = texture2D(tex, uv + vec2(0.0,  texel.y));
                vec4 left   = texture2D(tex, uv + vec2(-texel.x, 0.0));
                vec4 right  = texture2D(tex, uv + vec2( texel.x, 0.0));

                vec4 neighbors = (top + bottom + left + right) * 0.25;
                vec4 sharpened = center + (center - neighbors) * 0.45;
                return clamp(sharpened, 0.0, 1.0);
            }

            vec4 sampleOesCenterCrop(vec2 videoSize, float screenY) {
                float imgAspect = videoSize.x / max(videoSize.y, 1.0);
                float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                vec2 uv = vec2(vTexCoord.x, screenY);

                if (screenAspect > imgAspect) {
                    float scaleY = imgAspect / screenAspect;
                    uv.y = (uv.y - 0.5) * scaleY + 0.5;
                } else {
                    float scaleX = screenAspect / imgAspect;
                    uv.x = (uv.x - 0.5) * scaleX + 0.5;
                }

                vec2 glUv = vec2(clamp(uv.x, 0.0, 1.0), 1.0 - clamp(uv.y, 0.0, 1.0));
                vec2 transformed = (uSTMatrix * vec4(glUv, 0.0, 1.0)).xy;
                return texture2D(sOesTexture, transformed);
            }

            vec4 computeHomeLayerColor(float screenY) {
                if (uHomeUseBlur == 1) {
                    if (uHomeFluidMode == 1) {
                        return sampleHomeFluid(vec2(vTexCoord.x, screenY), screenY);
                    }
                    float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
                    float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                    vec2 homeBlurUv = vec2(vTexCoord.x, screenY);

                    if (screenAspect < mediaAspect) {
                        float scaleX = screenAspect / mediaAspect;
                        homeBlurUv.x = (homeBlurUv.x - 0.5) * scaleX + 0.5;
                    } else {
                        float scaleY = mediaAspect / screenAspect;
                        homeBlurUv.y = (homeBlurUv.y - 0.5) * scaleY + 0.5;
                    }
                    if (uGyroParallax == 1) {
                        homeBlurUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
                    }

                    return sampleHomeDiffusion(homeBlurUv, screenY);
                } else if (uHomeUseVideo == 1) {
                    return sampleOesCenterCrop(uVideoSize, screenY);
                } else {
                    return sampleSharpenedStatic(sHomeTexture, uHomeSize, screenY);
                }
            }

            vec2 getCoverCenterGlUv() {
                if (uHomeAlpha >= 0.999 || uMode == 0 || uMode == 3) {
                    return vec2(0.5, 0.5);
                }
                if (uResolution.x > uResolution.y) {
                    float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                    float coverWidthRatio = clamp(1.0 / max(screenAspect, 0.001), 0.1, 1.0);
                    float leftOffset = clamp((1.0 - coverWidthRatio) * uLandscapeHorizontal, 0.0, max(1.0 - coverWidthRatio, 0.0));
                    return vec2(leftOffset + coverWidthRatio * 0.5, 0.5);
                } else {
                    float baseBoxAspect = (uForceSquare == 1) ? 1.0 : (3.0 / 4.0);
                    float minHeightRatio = (uForceSquare == 1) ? 0.38 : 0.45;
                    float baseHeightRatio = clamp((uResolution.x / baseBoxAspect) / max(uResolution.y, 1.0), minHeightRatio, 0.68);
                    float targetHeightRatio = mix(baseHeightRatio, 0.95, uCoverExpansion);
                    float topOffset = clamp(mix(uTopOffset, 0.025, uCoverExpansion), 0.0, max(1.0 - targetHeightRatio, 0.0));
                    float centerScreenY = topOffset + targetHeightRatio * 0.5;
                    float centerGlY = 1.0 - centerScreenY;
                    return vec2(0.5, centerGlY);
                }
            }

            vec4 applyTrackTransition(vec4 prevColor, vec4 finalColor, vec2 uv, float t) {
                float tc = clamp(t, 0.0, 1.0);
                float e = smoothstep(0.0, 1.0, tc);
                float peak = sin(tc * 3.14159265);
                float aspect = uResolution.x / max(uResolution.y, 1.0);
                vec2 aspectScale = (aspect < 1.0)
                    ? vec2(aspect, 1.0)
                    : vec2(1.0, 1.0 / max(aspect, 0.001));

                if (uTrackTransitionStyle == 1) {
                    // 1 — Blur Dissolve: blur leve de 5 amostras em cruz sobre sPrevFrameTexture
                    float r = peak * 0.016;
                    vec2 d = vec2(r, r * aspect);
                    vec4 blurredPrev = prevColor * 0.36
                        + texture2D(sPrevFrameTexture, clamp(uv + vec2( d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(uv + vec2(-d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(uv + vec2(0.0,  d.y), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(uv + vec2(0.0, -d.y), vec2(0.002), vec2(0.998))) * 0.16;
                    return mix(blurredPrev, finalColor, e);
                } else if (uTrackTransitionStyle == 2) {
                    // 2 — Scale / Slide Suave: recuo de escala (1.0 + 0.035 * e) + deslocamento vertical (+0.014 * e)
                    float prevScale = 1.0 + 0.035 * e;
                    vec2 prevUv = (uv - vec2(0.5)) / prevScale + vec2(0.5) + vec2(0.0, 0.014 * e);
                    vec4 shiftedPrev = texture2D(sPrevFrameTexture, clamp(prevUv, vec2(0.002), vec2(0.998)));
                    return mix(shiftedPrev, finalColor, e);
                } else if (uTrackTransitionStyle == 3) {
                    // 3 — Fusão Orgânica (Apple Music AutoMix): 2 oitavas de frostValueNoise + luminância + micro-refração líquida
                    vec2 pOrg = (uv - vec2(0.5)) * aspectScale;
                    float n1 = frostValueNoise(pOrg * 2.8 + vec2(1.7, 3.1));
                    float n2 = frostValueNoise(pOrg * 5.6 + vec2(7.3, 2.9));
                    float organicField = n1 * 0.65 + n2 * 0.35;

                    float prevLuma = dot(prevColor.rgb, vec3(0.2126, 0.7152, 0.0722));
                    float nextLuma = dot(finalColor.rgb, vec3(0.2126, 0.7152, 0.0722));
                    float dissolveOrder = clamp(organicField * 0.56 + prevLuma * 0.32 + (1.0 - nextLuma) * 0.12, 0.0, 1.0);

                    float edgeSoft = 0.28;
                    float sweep = tc * (1.0 + 2.0 * edgeSoft) - edgeSoft;
                    float mask = smoothstep(dissolveOrder - edgeSoft, dissolveOrder + edgeSoft, sweep);

                    float nx = frostValueNoise(pOrg * 2.8 + vec2(1.95, 3.1));
                    float ny = frostValueNoise(pOrg * 2.8 + vec2(1.7, 3.35));
                    vec2 flowGrad = vec2(nx - n1, ny - n1);
                    float bandPeak = peak * (4.0 * mask * (1.0 - mask) * 0.65 + 0.35);
                    vec2 liquidUv = clamp(uv + flowGrad * (0.042 * bandPeak), vec2(0.002), vec2(0.998));
                    vec4 prevLiquid = texture2D(sPrevFrameTexture, liquidUv);
                    return mix(prevLiquid, finalColor, mask);
                } else if (uTrackTransitionStyle == 4) {
                    // 4 — Expansão Radial (Iris Bloom): círculo corrigido pelo aspect ratio a partir do centro da capa + brilho óptico
                    vec2 center = getCoverCenterGlUv();
                    float dist = length((uv - center) * aspectScale);
                    float feather = 0.22;
                    float radius = mix(-feather, 1.35, e);
                    float mask = 1.0 - smoothstep(radius - feather, radius + feather, dist);
                    float dRing = (dist - radius) / 0.11;
                    float ringGlow = exp(-dRing * dRing) * peak * 0.14;
                    vec3 outRgb = mix(prevColor.rgb, finalColor.rgb, mask) + vec3(ringGlow);
                    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
                } else if (uTrackTransitionStyle == 5) {
                    // 5 — Varredura de Prisma (Light Sweep): faixa diagonal com micro-aberração cromática R/G/B e realce especular
                    float diag = uv.x * 0.65 + (1.0 - uv.y) * 0.35;
                    float sweepPos = mix(-0.22, 1.22, e);
                    float feather = 0.18;
                    float mask = 1.0 - smoothstep(sweepPos - feather, sweepPos + feather, diag);
                    float dSweep = (diag - sweepPos) / 0.10;
                    float band = exp(-dSweep * dSweep) * peak;

                    vec2 chromaShift = vec2(0.65, -0.35) * (0.015 * band);
                    float pr = texture2D(sPrevFrameTexture, clamp(uv + chromaShift, vec2(0.002), vec2(0.998))).r;
                    float pg = prevColor.g;
                    float pb = texture2D(sPrevFrameTexture, clamp(uv - chromaShift, vec2(0.002), vec2(0.998))).b;
                    vec3 prismaPrev = vec3(pr, pg, pb);
                    vec3 specular = vec3(1.0, 0.96, 0.92) * (band * 0.16);
                    vec3 outRgb = mix(prismaPrev, finalColor.rgb, mask) + specular;
                    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
                } else if (uTrackTransitionStyle == 6) {
                    // 6 — Rack Focus (Foco de Lente): quadro anterior avança (1.0 -> 1.055) desfocando progressivamente para finalColor nítido
                    float zoomScale = 1.0 + 0.055 * e;
                    vec2 zUv = clamp((uv - vec2(0.5)) / zoomScale + vec2(0.5), vec2(0.002), vec2(0.998));
                    float blurOut = e * 0.018;
                    vec2 d = vec2(blurOut, blurOut * aspect);
                    vec4 prevBlur = texture2D(sPrevFrameTexture, zUv) * 0.36
                        + texture2D(sPrevFrameTexture, clamp(zUv + vec2( d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(-d.x, 0.0), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(0.0,  d.y), vec2(0.002), vec2(0.998))) * 0.16
                        + texture2D(sPrevFrameTexture, clamp(zUv + vec2(0.0, -d.y), vec2(0.002), vec2(0.998))) * 0.16;
                    return mix(prevBlur, finalColor, e);
                } else if (uTrackTransitionStyle == 7) {
                    // 7 — Ondulação Líquida (Ripple): onda radial concêntrica amortecida a partir do centro da capa
                    vec2 center = getCoverCenterGlUv();
                    vec2 dVec = (uv - center) * aspectScale;
                    float dist = length(dVec);
                    vec2 dir = (dist > 0.0001) ? (dVec / dist) : vec2(0.0);
                    float wave = sin(dist * 26.0 - tc * 14.0) * peak * exp(-dist * 2.4) * 0.024;
                    vec2 rippleOffset = (dir / max(aspectScale, vec2(0.001))) * wave;
                    vec4 prevRippled = texture2D(sPrevFrameTexture, clamp(uv + rippleOffset, vec2(0.002), vec2(0.998)));
                    float reveal = smoothstep(0.0, 1.0, clamp(e * 1.35 - dist * 0.30, 0.0, 1.0));
                    return mix(prevRippled, finalColor, reveal);
                } else {
                    // 0 — Fade Clássico
                    return mix(prevColor, finalColor, e);
                }
            }

            void main() {
                float screenY = 1.0 - vTexCoord.y;
                vec4 finalColor;
                float ditherMask = 0.0;
                float grainMask = 0.0;

                if (uHomeAlpha >= 0.999) {
                    finalColor = computeHomeLayerColor(screenY);
                    ditherMask = (uHomeUseBlur == 1) ? 1.0 : 0.0;
                    grainMask = (uHomeUseBlur == 1 && uHomeFluidFrosted == 0) ? 1.0 : 0.0;
                } else {
                    vec4 lockColor;
                    float lockDither = 0.0;
                    float lockGrain = 0.0;
                    if (uMode == 0) {
                        lockColor = sampleSharpenedStatic(sStaticTexture, uVideoSize, screenY);
                    } else if (uMode == 3) {
                        lockColor = sampleOesCenterCrop(uVideoSize, screenY);
                    } else if (uResolution.x > uResolution.y) {
                        // MODO PAISAGEM / TABLET: altura fixa em 100%, enquadramento SEMPRE 1:1 e blur espelhado nas laterais
                        float screenAspect = uResolution.x / max(uResolution.y, 1.0);
                        float targetBoxAspect = 1.0;
                        float coverWidthRatio = clamp(targetBoxAspect / max(screenAspect, 0.001), 0.1, 1.0);

                        float parallaxBoxX = (uGyroParallax == 1) ? (uParallaxOffset.x * 0.005 * uParallaxStrength) : 0.0;
                        float leftOffset = clamp((1.0 - coverWidthRatio) * uLandscapeHorizontal + parallaxBoxX, 0.0, max(1.0 - coverWidthRatio, 0.0));
                        float rightLimit = leftOffset + coverWidthRatio;

                        float mainU = (vTexCoord.x - leftOffset) / max(coverWidthRatio, 0.001);
                        float mainV = screenY;

                        float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
                        float fitU = mainU;
                        float fitV = mainV;
                        if (mediaAspect > targetBoxAspect) {
                            float scaleX = targetBoxAspect / mediaAspect;
                            fitU = (mainU - 0.5) * scaleX + 0.5;
                        } else if (mediaAspect < targetBoxAspect) {
                            float scaleY = mediaAspect / targetBoxAspect;
                            fitV = (mainV - 0.5) * scaleY + 0.5;
                        }

                        vec2 sharpUv = vec2(clamp(fitU, 0.0, 1.0), clamp(fitV, 0.0, 1.0));
                        if (uMode == 1 && uStaticZoom > 1.0001) {
                            sharpUv = (sharpUv - vec2(0.5)) / uStaticZoom + vec2(0.5);
                        }
                        vec2 mirrorUv = vec2(fitU, fitV);
                        if (uGyroParallax == 1) {
                            float sharpOverscan = 1.0 + 0.028 * uParallaxStrength;
                            sharpUv = clamp((sharpUv - vec2(0.5)) / sharpOverscan + vec2(0.5) - uParallaxOffset * vec2(0.011, 0.011) * uParallaxStrength, vec2(0.0), vec2(1.0));
                            mirrorUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
                        }

                        float sideFadeBand = 0.22;
                        float leftBlurMask = 0.0;
                        if (leftOffset > 0.005) {
                            leftBlurMask = edgeBlurMaskStart(vTexCoord.x, leftOffset, coverWidthRatio * sideFadeBand);
                        }
                        float rightBlurMask = 0.0;
                        if (rightLimit < 0.995) {
                            rightBlurMask = edgeBlurMaskEnd(vTexCoord.x, rightLimit, coverWidthRatio * sideFadeBand);
                        }
                        float totalBlurFactor = clamp(max(leftBlurMask, rightBlurMask), 0.0, 1.0);

                        vec4 sharpColor = sampleSharpMedia(sharpUv);
                        vec4 softBlur = texture2D(sSoftBlurTexture, mirrorCoords(sharpUv));
                        vec4 silkyBlur;

                        if (uLockStaticFluid == 1) {
                            if (totalBlurFactor > 0.001) {
                                silkyBlur = vec4(
                                    sampleFluidRgb(
                                        vec2(vTexCoord.x, screenY),
                                        screenY,
                                        sBlurTexture,
                                        uBlurScale,
                                        uLockStaticFluidFrosted,
                                        totalBlurFactor
                                    ),
                                    1.0
                                );
                            } else {
                                silkyBlur = sharpColor;
                            }
                        } else {
                            silkyBlur = sampleSilkyBlur(mirrorUv);

                            float distLeft = (leftOffset > 0.005) ? max(leftOffset - vTexCoord.x, 0.0) : 0.0;
                            float distRight = (rightLimit < 0.995) ? max(vTexCoord.x - rightLimit, 0.0) : 0.0;
                            float distOutside = max(distLeft, distRight);

                            if (distOutside > 0.0001) {
                                float edgeAnchorU = (distLeft > 0.0) ? 0.025 : 0.975;
                                vec3 trueEdgeAvg = sampleTrueVerticalEdgeAvg(edgeAnchorU);
                                float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
                                float darkBorderMask = 1.0 - smoothstep(0.04, 0.20, trueEdgeLuma);

                                if (uProgressiveFarBlur == 1) {
                                    float farStrength = smoothstep(0.10, 1.0, uBlurScale);
                                    if (farStrength > 0.001) {
                                        float farMix = smoothstep(0.0, 0.13, distOutside) * farStrength;
                                        float edgeU = (distLeft > 0.0)
                                            ? clamp(0.05 + distLeft * 0.35, 0.05, 0.22)
                                            : clamp(0.95 - distRight * 0.35, 0.78, 0.95);
                                        float localY = clamp(fitV, 0.05, 0.95);
                                        vec4 farLocal = texture2D(sFarBlurTexture, vec2(edgeU, localY));
                                        vec4 farAvg = (
                                            texture2D(sFarBlurTexture, vec2(edgeU, 0.20)) +
                                            texture2D(sFarBlurTexture, vec2(edgeU, 0.50)) +
                                            texture2D(sFarBlurTexture, vec2(edgeU, 0.80))
                                        ) / 3.0;
                                        vec4 farBlur = mix(farLocal, farAvg, farMix * 0.55);
                                        if (darkBorderMask > 0.001) {
                                            farBlur.rgb = mix(farBlur.rgb, trueEdgeAvg, darkBorderMask * 0.85);
                                        }
                                        silkyBlur = mix(silkyBlur, farBlur, farMix);
                                    }
                                }

                                if (darkBorderMask > 0.001) {
                                    float localY = clamp(fitV, 0.05, 0.95);
                                    vec3 localEdge = texture2D(sSoftBlurTexture, vec2(edgeAnchorU, localY)).rgb;
                                    vec3 darkAnchor = mix(localEdge, trueEdgeAvg, 0.72);
                                    float dampMix = smoothstep(0.0, 0.16, distOutside) * darkBorderMask * 0.86;
                                    silkyBlur.rgb = mix(silkyBlur.rgb, darkAnchor, dampMix);
                                }
                            }
                        }

                        if (uBlurColorTint > 0.001) {
                            vec3 leftTint = toAppleMusicMatteTone(sampleVerticalEdgeTone(0.09, 0.17));
                            vec3 rightTint = toAppleMusicMatteTone(sampleVerticalEdgeTone(0.91, 0.83));
                            float edgeSplit = smoothstep(
                                leftOffset + coverWidthRatio * 0.35,
                                leftOffset + coverWidthRatio * 0.65,
                                vTexCoord.x
                            );
                            vec3 regionTint = mix(leftTint, rightTint, edgeSplit);
                            softBlur.rgb = blendLivingColorTint(softBlur.rgb, regionTint, uBlurColorTint * 0.42);
                            if (uLockStaticFluid == 0) {
                                silkyBlur.rgb = blendLivingColorTint(silkyBlur.rgb, regionTint, uBlurColorTint);
                            }
                        }

                        lockColor = blendCoverToBlur(sharpColor, softBlur, silkyBlur, totalBlurFactor);
                        lockDither = 1.0;
                        lockGrain = (uLockStaticFluidFrosted == 1) ? 0.0 : totalBlurFactor;

                        lockColor.rgb *= (1.0 - uCoverDim);
                        lockColor.rgb = applyEdgeGradients(lockColor.rgb, screenY);
                    } else {
                        // MODO RETRATO: caixa proporcional centralizada verticalmente com blur espelhado e esticamento vertical progressivo
                        float baseBoxAspect = (uForceSquare == 1) ? 1.0 : (3.0 / 4.0);
                        float minHeightRatio = (uForceSquare == 1) ? 0.38 : 0.45;
                        float baseHeightRatio = (uResolution.x / baseBoxAspect) / max(uResolution.y, 1.0);
                        baseHeightRatio = clamp(baseHeightRatio, minHeightRatio, 0.68);

                        float targetHeightRatio = mix(baseHeightRatio, 0.95, uCoverExpansion);
                        float parallaxBoxY = (uGyroParallax == 1) ? (uParallaxOffset.y * 0.005 * uParallaxStrength) : 0.0;
                        float topOffset = clamp(mix(uTopOffset, 0.025, uCoverExpansion) + parallaxBoxY, 0.0, max(1.0 - targetHeightRatio, 0.0));

                        float currentBoxAspect = uResolution.x / max(uResolution.y * targetHeightRatio, 1.0);

                        float scaleX = 1.0;
                        float scaleY = 1.0;
                        if (!STRETCH_1X1_VERTICALLY) {
                            float mediaAspect = uVideoSize.x / max(uVideoSize.y, 1.0);
                            if (currentBoxAspect < mediaAspect) {
                                scaleX = currentBoxAspect / mediaAspect;
                            } else if (uForceSquare == 1 && currentBoxAspect > mediaAspect) {
                                scaleY = mediaAspect / currentBoxAspect;
                            }
                        }

                        float bottomLimit = topOffset + targetHeightRatio;
                        float centeredX = (vTexCoord.x - 0.5) * scaleX + 0.5;
                        float rawMainV = (screenY - topOffset) / targetHeightRatio;
                        float mainV = (rawMainV - 0.5) * scaleY + 0.5;
                        float mirrorV = (stretchMirroredVertical(rawMainV) - 0.5) * scaleY + 0.5;

                        vec2 sharpUv = vec2(centeredX, clamp(mainV, 0.0, 1.0));
                        if (uMode == 1 && uStaticZoom > 1.0001) {
                            sharpUv = (sharpUv - vec2(0.5)) / uStaticZoom + vec2(0.5);
                        }
                        vec2 mirrorUv = vec2(centeredX, mirrorV);
                        if (uGyroParallax == 1) {
                            float sharpOverscan = 1.0 + 0.028 * uParallaxStrength;
                            sharpUv = clamp((sharpUv - vec2(0.5)) / sharpOverscan + vec2(0.5) - uParallaxOffset * vec2(0.011, 0.011) * uParallaxStrength, vec2(0.0), vec2(1.0));
                            mirrorUv += uParallaxOffset * vec2(0.036, 0.036) * uParallaxStrength;
                        }

                        float fadeBand = mix(0.15, 0.045, uCoverExpansion);
                        float bottomFadeBand = mix(0.18, 0.06, uCoverExpansion);

                        float topBlurMask = 0.0;
                        if (topOffset > 0.005) {
                            topBlurMask = edgeBlurMaskStart(screenY, topOffset, targetHeightRatio * fadeBand);
                        }
                        float bottomBlurMask = 0.0;
                        if (bottomLimit < 0.995) {
                            bottomBlurMask = edgeBlurMaskEnd(screenY, bottomLimit, targetHeightRatio * bottomFadeBand);
                        }
                        float totalBlurFactor = clamp(max(topBlurMask, bottomBlurMask), 0.0, 1.0);

                        vec4 sharpColor = sampleSharpMedia(sharpUv);
                        vec4 softBlur = texture2D(sSoftBlurTexture, mirrorCoords(sharpUv));
                        vec4 silkyBlur;

                        if (uLockStaticFluid == 1) {
                            if (totalBlurFactor > 0.001) {
                                silkyBlur = vec4(
                                    sampleFluidRgb(
                                        vec2(vTexCoord.x, screenY),
                                        screenY,
                                        sBlurTexture,
                                        uBlurScale,
                                        uLockStaticFluidFrosted,
                                        totalBlurFactor
                                    ),
                                    1.0
                                );
                            } else {
                                silkyBlur = sharpColor;
                            }
                        } else {
                            silkyBlur = sampleSilkyBlur(mirrorUv);

                            float distTop = (topOffset > 0.005) ? max(topOffset - screenY, 0.0) : 0.0;
                            float distBot = (bottomLimit < 0.995) ? max(screenY - bottomLimit, 0.0) : 0.0;
                            float distOutside = max(distTop, distBot);

                            if (distOutside > 0.0001) {
                                float edgeAnchorV = (distTop > 0.0) ? 0.025 : 0.975;
                                vec3 trueEdgeAvg = sampleTrueHorizontalEdgeAvg(edgeAnchorV);
                                float trueEdgeLuma = dot(trueEdgeAvg, vec3(0.2126, 0.7152, 0.0722));
                                float darkBorderMask = 1.0 - smoothstep(0.04, 0.20, trueEdgeLuma);

                                if (uProgressiveFarBlur == 1) {
                                    float farStrength = smoothstep(0.10, 1.0, uBlurScale);
                                    if (farStrength > 0.001) {
                                        float farMix = smoothstep(0.0, 0.14, distOutside) * farStrength;
                                        float edgeV = (distTop > 0.0)
                                            ? clamp(0.05 + distTop * 0.35, 0.05, 0.22)
                                            : clamp(0.95 - distBot * 0.35, 0.78, 0.95);
                                        float localX = clamp(centeredX, 0.05, 0.95);
                                        vec4 farLocal = texture2D(sFarBlurTexture, vec2(localX, edgeV));
                                        vec4 farAvg = (
                                            texture2D(sFarBlurTexture, vec2(0.20, edgeV)) +
                                            texture2D(sFarBlurTexture, vec2(0.50, edgeV)) +
                                            texture2D(sFarBlurTexture, vec2(0.80, edgeV))
                                        ) / 3.0;
                                        vec4 farBlur = mix(farLocal, farAvg, farMix * 0.55);
                                        if (darkBorderMask > 0.001) {
                                            farBlur.rgb = mix(farBlur.rgb, trueEdgeAvg, darkBorderMask * 0.85);
                                        }
                                        silkyBlur = mix(silkyBlur, farBlur, farMix);
                                    }
                                }

                                if (darkBorderMask > 0.001) {
                                    float localX = clamp(centeredX, 0.05, 0.95);
                                    vec3 localEdge = texture2D(sSoftBlurTexture, vec2(localX, edgeAnchorV)).rgb;
                                    vec3 darkAnchor = mix(localEdge, trueEdgeAvg, 0.72);
                                    float dampMix = smoothstep(0.0, 0.18, distOutside) * darkBorderMask * 0.86;
                                    silkyBlur.rgb = mix(silkyBlur.rgb, darkAnchor, dampMix);
                                }
                            }
                        }

                        if (uBlurColorTint > 0.001) {
                            vec3 topTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.09, 0.17));
                            vec3 botTint = toAppleMusicMatteTone(sampleHorizontalEdgeTone(0.91, 0.83));
                            float edgeSplit = smoothstep(
                                topOffset + targetHeightRatio * 0.35,
                                topOffset + targetHeightRatio * 0.65,
                                screenY
                            );
                            vec3 regionTint = mix(topTint, botTint, edgeSplit);
                            softBlur.rgb = blendLivingColorTint(softBlur.rgb, regionTint, uBlurColorTint * 0.42);
                            if (uLockStaticFluid == 0) {
                                silkyBlur.rgb = blendLivingColorTint(silkyBlur.rgb, regionTint, uBlurColorTint);
                            }
                        }

                        lockColor = blendCoverToBlur(sharpColor, softBlur, silkyBlur, totalBlurFactor);
                        lockDither = 1.0;
                        lockGrain = (uLockStaticFluidFrosted == 1) ? 0.0 : totalBlurFactor;

                        lockColor.rgb *= (1.0 - uCoverDim);
                        lockColor.rgb = applyEdgeGradients(lockColor.rgb, screenY);
                    }

                    if (uShowMetadata == 1 && (uMode == 1 || uMode == 2) && uMetadataAlpha > 0.001) {
                        float metaTop = uMetadataUvBounds.x + uMetadataOffsetY;
                        float metaBot = uMetadataUvBounds.y + uMetadataOffsetY;
                        if (screenY >= metaTop && screenY <= metaBot) {
                            float metaV = (screenY - metaTop) / max(metaBot - metaTop, 0.0001);
                            vec4 metaColor = texture2D(sMetadataTexture, vec2(vTexCoord.x, clamp(metaV, 0.0, 1.0)));
                            float mAlpha = clamp(metaColor.a * uMetadataAlpha, 0.0, 1.0);
                            lockColor.rgb = clamp(metaColor.rgb * uMetadataAlpha + lockColor.rgb * (1.0 - mAlpha), 0.0, 1.0);
                        }
                    }

                    if (uHomeAlpha > 0.001) {
                        vec4 homeColor = computeHomeLayerColor(screenY);
                        float homeDitherMask = (uHomeUseBlur == 1) ? 1.0 : 0.0;
                        float homeGrainMask = (uHomeUseBlur == 1 && uHomeFluidFrosted == 0) ? 1.0 : 0.0;
                        finalColor = mix(lockColor, homeColor, uHomeAlpha);
                        ditherMask = mix(lockDither, homeDitherMask, uHomeAlpha);
                        grainMask = mix(lockGrain, homeGrainMask, uHomeAlpha);
                    } else {
                        finalColor = lockColor;
                        ditherMask = lockDither;
                        grainMask = lockGrain;
                    }
                }

                if (ditherMask > 0.001) {
                    float ign = interleavedGradientNoise(gl_FragCoord.xy) - 0.5;
                    finalColor.rgb += vec3(ign * (1.25 / 255.0) * ditherMask);
                    if (uFilmGrainEnabled == 1 && grainMask > 0.001) {
                        finalColor.rgb += vec3(ign * 0.028 * grainMask);
                    }
                    finalColor.rgb = clamp(finalColor.rgb, 0.0, 1.0);
                }

                if (uTrackFadeAlpha < 0.999) {
                    vec4 prevColor = texture2D(sPrevFrameTexture, vTexCoord);
                    gl_FragColor = applyTrackTransition(prevColor, finalColor, vTexCoord, uTrackFadeAlpha);
                } else {
                    gl_FragColor = finalColor;
                }
            }
        """
    }
}