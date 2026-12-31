package com.lucasvinicius.musicwallpaper2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.max

internal data class ArtworkCacheQuota(
    val totalLimitMb: Int,
    val videoBytes: Long,
    val coverBytes: Long,
    val m3u8Entries: Int
)

internal data class ArtworkResolveRequest(
    val trackKey: String,
    val artist: String,
    val album: String,
    val title: String,
    val artUri: String,
    val generation: Int,
    val retryStage: Int,
    val preResolveOnly: Boolean,
    val blockAnimated: Boolean,
    val autoSlowOfflineStart: Boolean,
    val canUseSpotifyForFetch: Boolean,
    val prioritizeSpotifyForFetch: Boolean,
    val shouldPreferSquareArtwork: Boolean,
    val animatedCoversMode: Int,
    val searchMode: Int
)

internal sealed class ArtworkResolveOutcome {
    data class DiskStaticHit(
        val bitmap: Bitmap,
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String,
        val status: String
    ) : ArtworkResolveOutcome()

    data class AutoSlowOffline(
        val uriBitmap: Bitmap?,
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String,
        val status: String
    ) : ArtworkResolveOutcome()

    data class SpotifyCanvasFound(
        val canvasUrl: String,
        val modeLabel: String,
        val fromSpotifyCache: Boolean,
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String
    ) : ArtworkResolveOutcome()

    data class AppleAnimatedFound(
        val variants: M3u8Variants,
        val sourceLabel: String,
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String
    ) : ArtworkResolveOutcome()

    data class OnlineStaticFound(
        val bitmap: Bitmap,
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String,
        val status: String
    ) : ArtworkResolveOutcome()

    data class FallbackOnly(
        val primaryArtist: String,
        val cleanAlbum: String,
        val cleanTitle: String,
        val status: String,
        val retryStage: Int
    ) : ArtworkResolveOutcome()

    data class Failed(val error: Throwable) : ArtworkResolveOutcome()
}

internal class ArtworkResolver(
    context: Context,
    private val mainHandler: Handler
) {
    private val appContext: Context = context.applicationContext

    val diskCacheLock = Any()

    private val m3u8Cache = ConcurrentHashMap<String, M3u8Variants>()
    private val m3u8Timestamps = ConcurrentHashMap<String, Long>()
    private val staticCoverCache = ConcurrentHashMap<String, Bitmap>()

    @Volatile var artworkCacheLimitMb: Int = 200
        private set
    @Volatile var maxDiskM3u8Entries: Int = 200
        private set
    @Volatile var maxDiskCoverBytes: Long = 25L * 1024L * 1024L
        private set
    @Volatile var maxDiskVideoBytes: Long = 175L * 1024L * 1024L
        private set

    private val maxRamStaticCovers = 20

    @Volatile private var inFlightHdStaticTrackKey: String = ""

    fun sanitizeCacheLimitMb(rawMb: Int): Int {
        return when (rawMb) {
            1024 -> 1024
            5120 -> 5120
            else -> 200
        }
    }

    fun resolveCacheQuota(limitMb: Int): ArtworkCacheQuota {
        return when (sanitizeCacheLimitMb(limitMb)) {
            1024 -> ArtworkCacheQuota(
                totalLimitMb = 1024,
                videoBytes = 924L * 1024L * 1024L,
                coverBytes = 100L * 1024L * 1024L,
                m3u8Entries = 800
            )
            5120 -> ArtworkCacheQuota(
                totalLimitMb = 5120,
                videoBytes = 4820L * 1024L * 1024L,
                coverBytes = 300L * 1024L * 1024L,
                m3u8Entries = 2500
            )
            else -> ArtworkCacheQuota(
                totalLimitMb = 200,
                videoBytes = 175L * 1024L * 1024L,
                coverBytes = 25L * 1024L * 1024L,
                m3u8Entries = 200
            )
        }
    }

    fun applyCacheQuotaFromLimitMb(limitMb: Int) {
        val quota = resolveCacheQuota(limitMb)
        artworkCacheLimitMb = quota.totalLimitMb
        maxDiskVideoBytes = quota.videoBytes
        maxDiskCoverBytes = quota.coverBytes
        maxDiskM3u8Entries = quota.m3u8Entries
    }

    fun getArtworkCacheDir(): File {
        val dir = File(appContext.cacheDir, "artwork_cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCoversCacheDir(): File {
        val dir = File(getArtworkCacheDir(), "covers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getVideosCacheDir(): File {
        val dir = File(getArtworkCacheDir(), "videos")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun preloadDiskCachesAsync() {
        thread {
            loadM3u8DiskIndex()
            SpotifyTokenManager.preloadFromDisk(appContext)
            SpotifyCanvasClient.ensureLoaded(appContext)
        }
    }

    fun getCachedVariants(trackKey: String): M3u8Variants? = m3u8Cache[trackKey]

    fun touchM3u8Timestamp(trackKey: String) {
        m3u8Timestamps[trackKey] = System.currentTimeMillis()
    }

    fun getCachedStaticCover(trackKey: String): Bitmap? = staticCoverCache[trackKey]

    fun resetInFlightHdStatic() {
        inFlightHdStaticTrackKey = ""
    }

    fun loadM3u8DiskIndex() {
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

    fun trimAndPersistM3u8IndexLocked(now: Long = System.currentTimeMillis()) {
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

    fun trimDiskCachesForUpdatedLimit() {
        synchronized(diskCacheLock) {
            trimDiskCoversCache(getCoversCacheDir())
            if (m3u8Cache.size > maxDiskM3u8Entries) {
                trimAndPersistM3u8IndexLocked()
            }
        }
    }

    fun saveM3u8ToDiskCache(trackKey: String, variants: M3u8Variants) {
        val now = System.currentTimeMillis()
        m3u8Cache[trackKey] = variants
        m3u8Timestamps[trackKey] = now
        thread {
            synchronized(diskCacheLock) {
                trimAndPersistM3u8IndexLocked(now)
            }
        }
    }

    fun putStaticCoverInRam(trackKey: String, bitmap: Bitmap) {
        if (staticCoverCache.size >= maxRamStaticCovers && !staticCoverCache.containsKey(trackKey)) {
            val firstKey = staticCoverCache.keys().nextElement()
            if (firstKey != null) staticCoverCache.remove(firstKey)
        }
        staticCoverCache[trackKey] = bitmap
    }

    fun saveStaticCoverToDisk(
        trackKey: String,
        bitmap: Bitmap,
        verifiedStatic: Boolean,
        onSaved: (() -> Unit)? = null
    ) {
        putStaticCoverInRam(trackKey, bitmap)
        thread {
            var savedOk = false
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
                        savedOk = true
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
            if (savedOk) {
                onSaved?.invoke()
            }
        }
    }

    fun loadStaticCoverFromDisk(trackKey: String, allowCellularTemporary: Boolean): Bitmap? {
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

    fun trimDiskCoversCache(dir: File) {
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

    fun clearAllArtworkCaches(
        onReleaseVideoCache: () -> Unit,
        onClearLyricsRam: () -> Unit,
        onComplete: (() -> Unit)? = null
    ) {
        m3u8Cache.clear()
        m3u8Timestamps.clear()
        staticCoverCache.clear()
        inFlightHdStaticTrackKey = ""
        SpotifyCanvasClient.clearCache(appContext)
        onClearLyricsRam()
        thread {
            synchronized(diskCacheLock) {
                try {
                    onReleaseVideoCache()
                    getArtworkCacheDir().deleteRecursively()
                } catch (_: Throwable) {}
            }
            onComplete?.invoke()
        }
    }

    fun clearSingleTrackArtworkCache(
        trackKey: String,
        cachedVariants: M3u8Variants?,
        activeM3u8Url: String?,
        onRemoveLyricsRam: (String) -> Unit,
        onDeleteLyricsDiskLocked: (String) -> Unit,
        onPurgeVideoCacheUrls: (Set<String>) -> Unit,
        onComplete: (() -> Unit)? = null
    ) {
        val removedVariants = m3u8Cache.remove(trackKey) ?: cachedVariants
        m3u8Timestamps.remove(trackKey)
        staticCoverCache.remove(trackKey)
        if (inFlightHdStaticTrackKey == trackKey) {
            inFlightHdStaticTrackKey = ""
        }
        SpotifyCanvasClient.removeTrackFromCache(trackKey, appContext)
        onRemoveLyricsRam(trackKey)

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
                    onDeleteLyricsDiskLocked(trackKey)
                } catch (_: Throwable) {}
            }

            // Remove apenas os segmentos de vídeo vinculados a esta faixa (preserva o resto do cache)
            val urlsToPurge = linkedSetOf<String>()
            removedVariants?.tallUrl?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }
            removedVariants?.squareUrl?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }
            activeM3u8Url?.takeIf { it.isNotBlank() }?.let { urlsToPurge.add(it) }

            if (urlsToPurge.isNotEmpty()) {
                onPurgeVideoCacheUrls(urlsToPurge)
            }

            onComplete?.invoke()
        }
    }

    fun loadBitmapFromArtUri(
        artUri: String,
        allowNetwork: Boolean,
        networkPolicy: ArtworkNetworkPolicy
    ): Bitmap? {
        if (artUri.isBlank()) return null
        return try {
            when {
                isLocalArtUri(artUri) -> {
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    appContext.contentResolver.openInputStream(Uri.parse(artUri))?.use { input ->
                        BitmapFactory.decodeStream(input, null, opts)
                    }
                }
                (artUri.startsWith("http://", ignoreCase = true) ||
                        artUri.startsWith("https://", ignoreCase = true)) && allowNetwork -> {
                    val upgraded = upgradeArtUriResolution(artUri)
                    if (upgraded != artUri) {
                        ArtworkFetcher.downloadBitmapFromUrl(upgraded, networkPolicy)
                            ?: ArtworkFetcher.downloadBitmapFromUrl(artUri, networkPolicy)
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

    fun loadArtUriFallbackAsync(
        trackKey: String,
        artUri: String,
        allowNetwork: Boolean,
        networkPolicy: ArtworkNetworkPolicy,
        onLoaded: (Bitmap?) -> Unit
    ) {
        if (artUri.isBlank()) return
        thread {
            val bmp = makeGlSafeBitmap(loadBitmapFromArtUri(artUri, allowNetwork, networkPolicy))
            mainHandler.post {
                onLoaded(bmp)
            }
        }
    }

    fun loadDiskStaticAsync(
        trackKey: String,
        onLoaded: (Bitmap) -> Unit
    ) {
        thread {
            val diskBmp = loadStaticCoverFromDisk(trackKey, allowCellularTemporary = true) ?: return@thread
            putStaticCoverInRam(trackKey, diskBmp)
            mainHandler.post {
                onLoaded(diskBmp)
            }
        }
    }

    fun ensureHdStaticCoverCachedAsync(
        trackKey: String,
        artist: String,
        album: String,
        title: String,
        ampStaticHint: String = "",
        itunesHint: ItunesCandidate? = null,
        networkPolicy: ArtworkNetworkPolicy,
        isStillCurrent: () -> Boolean,
        onSavedToDisk: () -> Unit,
        onBitmapReady: (Bitmap) -> Unit
    ) {
        if (trackKey.isEmpty()) return
        if (staticCoverCache[trackKey] != null) return
        if (inFlightHdStaticTrackKey == trackKey) return
        inFlightHdStaticTrackKey = trackKey

        val primaryArtist = artist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: artist
        thread {
            try {
                if (!isStillCurrent()) return@thread

                val diskBmp = loadStaticCoverFromDisk(trackKey, allowCellularTemporary = true)
                if (diskBmp != null) {
                    putStaticCoverInRam(trackKey, diskBmp)
                    mainHandler.post {
                        if (inFlightHdStaticTrackKey == trackKey) inFlightHdStaticTrackKey = ""
                        if (!isStillCurrent()) return@post
                        onSavedToDisk()
                        onBitmapReady(diskBmp)
                    }
                    return@thread
                }

                if (networkPolicy.isDeviceOffline()) return@thread

                var bgBmp: Bitmap? = null
                if (ampStaticHint.isNotEmpty()) {
                    bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(ampStaticHint, networkPolicy))
                }
                if (bgBmp == null && !networkPolicy.isDeviceOffline()) {
                    val itMatch = itunesHint ?: ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                    val artUrl = itMatch?.artworkUrl ?: ""
                    if (artUrl.isNotEmpty()) {
                        bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(artUrl, networkPolicy))
                    }
                }
                if (bgBmp == null && !networkPolicy.isDeviceOffline()) {
                    val dzUrl = ArtworkFetcher.queryDeezerCoverUrl(primaryArtist, album, title, networkPolicy)
                    if (dzUrl.isNotEmpty()) {
                        bgBmp = makeGlSafeBitmap(ArtworkFetcher.downloadBitmapFromUrl(dzUrl, networkPolicy))
                    }
                }
                if (!isStillCurrent()) return@thread

                if (bgBmp != null) {
                    val finalBmp = bgBmp
                    saveStaticCoverToDisk(trackKey, finalBmp, verifiedStatic = false) {
                        mainHandler.post {
                            if (isStillCurrent()) {
                                onSavedToDisk()
                            }
                        }
                    }
                    mainHandler.post {
                        if (!isStillCurrent()) return@post
                        onBitmapReady(finalBmp)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                mainHandler.post {
                    if (inFlightHdStaticTrackKey == trackKey) {
                        inFlightHdStaticTrackKey = ""
                    }
                }
            }
        }
    }

    fun fetchCoverForTrackAsync(
        request: ArtworkResolveRequest,
        networkPolicy: ArtworkNetworkPolicy,
        isStillCurrent: () -> Boolean,
        isEngineVisibleNow: () -> Boolean,
        isAutoSlowOfflineNow: () -> Boolean,
        getLastAnyHttpResponseMs: () -> Long,
        onTripSlowNetworkCircuit: () -> Unit,
        onDiskStaticFallbackImmediate: (Bitmap) -> Unit,
        onEnsureHdStatic: (ampStaticHint: String, itunesHint: ItunesCandidate?) -> Unit,
        onStaticCoverSavedToDisk: () -> Unit,
        onOutcome: (ArtworkResolveOutcome) -> Unit
    ) {
        thread {
            val fetchStartMs = SystemClock.elapsedRealtime()
            var perfAppleMs = 0L
            var perfTokenMs = 0L
            var perfSearchMs = 0L
            var perfCanvazMs = 0L
            var perfCacheHit = false
            try {
                val trackKey = request.trackKey
                val artist = request.artist
                val album = request.album
                val title = request.title
                val artUri = request.artUri
                val retryStage = request.retryStage
                val blockAnimated = request.blockAnimated
                val autoSlowOfflineStart = request.autoSlowOfflineStart
                val canUseSpotifyForFetch = request.canUseSpotifyForFetch
                val prioritizeSpotifyForFetch = request.prioritizeSpotifyForFetch

                val primaryArtist = artist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: artist
                val noiseCleanedTitle = ArtworkFetcher.cleanMediaNoise(title)
                val noiseCleanedAlbum = ArtworkFetcher.cleanMediaNoise(album)
                val cleanTitle = noiseCleanedTitle.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                val cleanAlbum = noiseCleanedAlbum.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
                val editionQualifiers = ArtworkFetcher.extractEditionQualifiers(noiseCleanedAlbum, noiseCleanedTitle)

                val diskStatic = loadStaticCoverFromDisk(
                    trackKey,
                    allowCellularTemporary = blockAnimated || autoSlowOfflineStart
                )
                if (diskStatic != null) {
                    putStaticCoverInRam(trackKey, diskStatic)
                    val shouldCheckSpotifyDespiteDiskStatic = canUseSpotifyForFetch &&
                            !SpotifyCanvasClient.hasCachedEntry(trackKey, appContext)
                    if (!shouldCheckSpotifyDespiteDiskStatic) {
                        logCanvasPerf(isEngineVisibleNow(), "static_disk_cache", 0L, 0L, 0L, 0L, true)
                        val status = when {
                            autoSlowOfflineStart -> "💾 Static (Disk Cache - Auto Offline)"
                            request.animatedCoversMode == 2 -> "💾 Static HD (Disk Cache - Animated Off)"
                            blockAnimated -> "💾 Static (Disk Cache - Wi-Fi Only)"
                            else -> "💾 Static (Disk Cache)"
                        }
                        mainHandler.post {
                            onOutcome(
                                ArtworkResolveOutcome.DiskStaticHit(
                                    bitmap = diskStatic,
                                    primaryArtist = primaryArtist,
                                    cleanAlbum = cleanAlbum,
                                    cleanTitle = cleanTitle,
                                    status = status
                                )
                            )
                        }
                        return@thread
                    } else if (!request.preResolveOnly) {
                        // Aplica a capa estática em disco como fallback imediato enquanto verifica o Spotify Canvas
                        mainHandler.post {
                            onDiskStaticFallbackImmediate(diskStatic)
                        }
                    }
                }

                if (autoSlowOfflineStart) {
                    val uriBmp = if (artUri.isNotEmpty() && (isLocalArtUri(artUri) || !networkPolicy.isDeviceOffline())) {
                        makeGlSafeBitmap(loadBitmapFromArtUri(artUri, allowNetwork = !networkPolicy.isDeviceOffline(), networkPolicy = networkPolicy))
                    } else {
                        null
                    }
                    val status = if (uriBmp != null) {
                        "📶 Auto Mode (Offline/Cooldown -> Player Art URI)"
                    } else {
                        "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                    }
                    mainHandler.post {
                        onOutcome(
                            ArtworkResolveOutcome.AutoSlowOffline(
                                uriBitmap = uriBmp,
                                primaryArtist = primaryArtist,
                                cleanAlbum = cleanAlbum,
                                cleanTitle = cleanTitle,
                                status = status
                            )
                        )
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
                    // Preserva hotfix v5.0.1: garante capa estática HD em cache independentemente de visibilidade/prioridade
                    onEnsureHdStatic(ampResult?.staticArtworkUrl ?: "", itunesMatch)
                    mainHandler.post {
                        onOutcome(
                            ArtworkResolveOutcome.SpotifyCanvasFound(
                                canvasUrl = canvasUrl,
                                modeLabel = modeLabel,
                                fromSpotifyCache = fromSpotifyCache,
                                primaryArtist = primaryArtist,
                                cleanAlbum = cleanAlbum,
                                cleanTitle = cleanTitle
                            )
                        )
                    }
                }

                // Modo Priorizar Spotify Canvas: tenta Spotify antes da Apple Music
                if (prioritizeSpotifyForFetch) {
                    val spotifyRes = SpotifyCanvasClient.fetchCanvasResult(
                        context = appContext,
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
                    if (!isStillCurrent()) return@thread
                    if (!spotifyRes.url.isNullOrBlank()) {
                        logCanvasPerf(isEngineVisibleNow(), "spotify_priority", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, spotifyRes.cacheHit)
                        deliverSpotifyCanvas(spotifyRes.url, "Priority", spotifyRes.cacheHit)
                        return@thread
                    }
                }

                val appleLookupStartMs = SystemClock.elapsedRealtime()
                if (!blockAnimated && !networkPolicy.isDeviceOffline()) {
                    // Novo Plano A: Busca direta na Apple Music AMP API (com extend=editorialVideo)
                    val needsAmpLookup = (m3u8Found == null) ||
                            (request.shouldPreferSquareArtwork && m3u8Found.squareUrl.isNullOrEmpty())
                    if (needsAmpLookup && !networkPolicy.isDeviceOffline()) {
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
                    if (m3u8Found == null && ampResult == null && !ampConfirmedStatic && !networkPolicy.isDeviceOffline()) {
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

                        val allowTitleAsAlbumQuery = cleanAlbum.isEmpty() ||
                                ArtworkFetcher.normalizeBase(noiseCleanedAlbum) == ArtworkFetcher.normalizeBase(noiseCleanedTitle)
                        if (m3u8Found == null && !networkPolicy.isDeviceOffline() && cleanTitle.isNotEmpty() && allowTitleAsAlbumQuery) {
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

                        if (m3u8Found == null && !networkPolicy.isDeviceOffline()) {
                            itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                            val officialAlbumName = itunesMatch?.albumName ?: ""
                            if (officialAlbumName.isNotEmpty() && !officialAlbumName.equals(cleanAlbum, ignoreCase = true) && !networkPolicy.isDeviceOffline()) {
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
                    val needsSquareUpgrade = request.shouldPreferSquareArtwork && m3u8Found != null && m3u8Found.squareUrl.isNullOrEmpty()
                    if (((m3u8Found == null && !ampConfirmedStatic) || needsSquareUpgrade) && !networkPolicy.isDeviceOffline()) {
                        if (itunesMatch == null) {
                            itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                        }
                        val collectionViewUrl = itunesMatch?.collectionViewUrl ?: ""
                        if (collectionViewUrl.isNotEmpty() && !networkPolicy.isDeviceOffline()) {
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

                if (!blockAnimated && !networkPolicy.isDeviceOffline()) {
                    perfAppleMs = SystemClock.elapsedRealtime() - appleLookupStartMs
                }
                if (!isStillCurrent()) return@thread

                // Modo Fallback Spotify Canvas: tenta Spotify somente se a Apple Music não encontrou capa animada
                if ((m3u8Found == null || !m3u8Found.isValid()) &&
                    canUseSpotifyForFetch &&
                    !prioritizeSpotifyForFetch
                ) {
                    val spotifyFallbackRes = SpotifyCanvasClient.fetchCanvasResult(
                        context = appContext,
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
                    if (!isStillCurrent()) return@thread
                    if (!spotifyFallbackRes.url.isNullOrBlank()) {
                        logCanvasPerf(isEngineVisibleNow(), "spotify_fallback", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, spotifyFallbackRes.cacheHit)
                        deliverSpotifyCanvas(spotifyFallbackRes.url, "Fallback", spotifyFallbackRes.cacheHit)
                        return@thread
                    }
                }

                if (m3u8Found != null && m3u8Found.isValid()) {
                    saveM3u8ToDiskCache(trackKey, m3u8Found)
                    onEnsureHdStatic(ampResult?.staticArtworkUrl ?: "", itunesMatch)
                    logCanvasPerf(isEngineVisibleNow(), "apple_animated", perfAppleMs, perfTokenMs, perfSearchMs, perfCanvazMs, false)
                    val finalVariants = m3u8Found
                    val finalSourceLabel = m3u8SourceLabel
                    mainHandler.post {
                        onOutcome(
                            ArtworkResolveOutcome.AppleAnimatedFound(
                                variants = finalVariants,
                                sourceLabel = finalSourceLabel,
                                primaryArtist = primaryArtist,
                                cleanAlbum = cleanAlbum,
                                cleanTitle = cleanTitle
                            )
                        )
                    }
                } else {
                    var safeOnlineStatic: Bitmap? = null
                    var fromAppleAmpStatic = false
                    var fromDeezer = false
                    var fromPlayerArtUri = false

                    // 1. Capa estática 1000x1000 direta da Apple AMP API (quando álbum exato confirmado estático)
                    val ampStaticUrl = ampResult?.staticArtworkUrl ?: ""
                    if (ampStaticUrl.isNotEmpty() && !networkPolicy.isDeviceOffline()) {
                        val ampStaticBmp = ArtworkFetcher.downloadBitmapFromUrl(ampStaticUrl, networkPolicy)
                        safeOnlineStatic = makeGlSafeBitmap(ampStaticBmp)
                        if (safeOnlineStatic != null) {
                            fromAppleAmpStatic = true
                        }
                    }

                    // 2. Fallback estático iTunes 1000x1000
                    if (safeOnlineStatic == null && !networkPolicy.isDeviceOffline()) {
                        if (itunesMatch == null) {
                            itunesMatch = ArtworkFetcher.queryItunesCatalog(artist, primaryArtist, album, title, networkPolicy)
                        }
                        val highResArtUrl = itunesMatch?.artworkUrl ?: ""
                        if (highResArtUrl.isNotEmpty() && !networkPolicy.isDeviceOffline()) {
                            val downloadedStatic = ArtworkFetcher.downloadBitmapFromUrl(highResArtUrl, networkPolicy)
                            safeOnlineStatic = makeGlSafeBitmap(downloadedStatic)
                        }
                    }

                    // 3. Fallback estático Deezer 1000x1000
                    if (safeOnlineStatic == null && !networkPolicy.isDeviceOffline()) {
                        val deezerCoverUrl = ArtworkFetcher.queryDeezerCoverUrl(primaryArtist, album, title, networkPolicy)
                        if (deezerCoverUrl.isNotEmpty() && !networkPolicy.isDeviceOffline()) {
                            val deezerBmp = ArtworkFetcher.downloadBitmapFromUrl(deezerCoverUrl, networkPolicy)
                            safeOnlineStatic = makeGlSafeBitmap(deezerBmp)
                            if (safeOnlineStatic != null) {
                                fromDeezer = true
                            }
                        }
                    }

                    // 4. Fallback artUri do player
                    if (safeOnlineStatic == null && artUri.isNotEmpty()) {
                        val allowNetForUri = !networkPolicy.isDeviceOffline()
                        val uriBmp = loadBitmapFromArtUri(artUri, allowNetwork = allowNetForUri, networkPolicy = networkPolicy)
                        safeOnlineStatic = makeGlSafeBitmap(uriBmp)
                        if (safeOnlineStatic != null) {
                            fromPlayerArtUri = true
                        }
                    }

                    val noServerResponded = (getLastAnyHttpResponseMs() < fetchStartMs)
                    if (safeOnlineStatic == null && request.searchMode == 1 && noServerResponded) {
                        onTripSlowNetworkCircuit()
                    }

                    if (!isStillCurrent()) return@thread

                    if (safeOnlineStatic != null) {
                        saveStaticCoverToDisk(
                            trackKey,
                            safeOnlineStatic,
                            verifiedStatic = !blockAnimated && !fromPlayerArtUri
                        ) {
                            mainHandler.post {
                                if (isStillCurrent()) {
                                    onStaticCoverSavedToDisk()
                                }
                            }
                        }
                    }

                    val finalStatic = safeOnlineStatic
                    val finalAmpSfSuffix = if (!ampStorefront.isNullOrEmpty()) " [$ampStorefront]" else ""
                    val finalAmpFailSuffix = if (!ampFailTag.isNullOrEmpty()) " • AMP: $ampFailTag" else ""
                    val trippedAutoOffline = isAutoSlowOfflineNow()
                    logCanvasPerf(
                        isEngineVisibleNow(),
                        if (finalStatic != null) "static_online" else "none",
                        perfAppleMs,
                        perfTokenMs,
                        perfSearchMs,
                        perfCanvazMs,
                        perfCacheHit
                    )

                    if (finalStatic != null) {
                        val staticStatus = when {
                            fromPlayerArtUri -> "🖼️ Static (Player Art URI$finalAmpFailSuffix)"
                            fromDeezer -> "🖼️ Static (Deezer 1000x1000$finalAmpFailSuffix)"
                            fromAppleAmpStatic && retryStage == 1 -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix - Retry 2s)"
                            fromAppleAmpStatic && retryStage == 2 -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix - Retry 4s)"
                            fromAppleAmpStatic -> "🖼️ Static (Apple AMP 1000x1000$finalAmpSfSuffix)"
                            request.animatedCoversMode == 2 -> "🖼️ Static HD (iTunes 1000x1000 - Animated Off)"
                            blockAnimated -> "📶 Static (iTunes 1000x1000 - Wi-Fi Only)"
                            retryStage == 1 -> "🖼️ Static (iTunes 1000x1000 - Retry 2s$finalAmpFailSuffix)"
                            retryStage == 2 -> "🖼️ Static (iTunes 1000x1000 - Retry 4s$finalAmpFailSuffix)"
                            else -> "🖼️ Static (iTunes 1000x1000$finalAmpFailSuffix)"
                        }
                        mainHandler.post {
                            onOutcome(
                                ArtworkResolveOutcome.OnlineStaticFound(
                                    bitmap = finalStatic,
                                    primaryArtist = primaryArtist,
                                    cleanAlbum = cleanAlbum,
                                    cleanTitle = cleanTitle,
                                    status = staticStatus
                                )
                            )
                        }
                    } else {
                        val fallbackStatus = when {
                            trippedAutoOffline -> "📶 Auto Mode (Offline/Cooldown -> Local Cover)"
                            retryStage == 1 -> "📱 Static (Notification Fallback - Verified 2s$finalAmpFailSuffix)"
                            retryStage == 2 -> "📱 Static (Notification Fallback - Verified 4s$finalAmpFailSuffix)"
                            else -> "📱 Static (Notification Fallback - Waiting 2s/4s check$finalAmpFailSuffix)"
                        }
                        mainHandler.post {
                            onOutcome(
                                ArtworkResolveOutcome.FallbackOnly(
                                    primaryArtist = primaryArtist,
                                    cleanAlbum = cleanAlbum,
                                    cleanTitle = cleanTitle,
                                    status = fallbackStatus,
                                    retryStage = retryStage
                                )
                            )
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao buscar capa", e)
                mainHandler.post {
                    onOutcome(ArtworkResolveOutcome.Failed(e))
                }
            }
        }
    }

    companion object {

        fun logCanvasPerf(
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

        fun computeBitmapSignature(bmp: Bitmap?): Int {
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

        fun isLocalArtUri(artUri: String): Boolean {
            return artUri.startsWith("content://", ignoreCase = true) ||
                    artUri.startsWith("file://", ignoreCase = true)
        }

        fun upgradeArtUriResolution(artUri: String): String {
            if (!artUri.contains("mzstatic.com", ignoreCase = true)) return artUri
            var result = artUri.replace("{w}x{h}", "1000x1000")
            result = Regex("""/(\d{2,4})x(\d{2,4})(bb|cc|sr)?\.(jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)
                .replace(result) { match ->
                    val ext = match.groupValues[4]
                    "/1000x1000bb.$ext"
                }
            return result
        }

        fun makeGlSafeBitmap(src: Bitmap?, maxAllowedDim: Int = 1400): Bitmap? {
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
    }
}
