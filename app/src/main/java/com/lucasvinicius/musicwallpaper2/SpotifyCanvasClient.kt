package com.lucasvinicius.musicwallpaper2

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

internal object SpotifyCanvasClient {

    private const val PATHFINDER_SHA256 =
        "bc1ca2fcd0ba1013a0fc88e6cc4f190af501851e3dafd3e1ef85840297694428"
    private const val CANVAZ_URL = "https://spclient.wg.spotify.com/canvaz-cache/v0/canvases"
    private const val CANVAZ_IOS_UA = "Spotify/9.0.34.593 iOS/18.4 (iPhone15,3)"

    private const val MAX_CACHE_ENTRIES = 200
    private const val NEGATIVE_TTL_MS = 24L * 60L * 60L * 1000L
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val READ_TIMEOUT_MS = 5_000
    private const val CACHE_FILE_NAME = "spotify_canvas_cache.json"

    internal data class CanvasFetchResult(
        val url: String?,
        val cacheHit: Boolean,
        val tokenMs: Long,
        val searchMs: Long,
        val canvazMs: Long
    )

    private data class CanvasCacheEntry(
        val url: String?,
        val timestampMs: Long
    )

    private val cacheLock = Any()
    private val diskWriteLock = Any()

    @Volatile private var lastAppContext: Context? = null
    @Volatile private var diskLoaded: Boolean = false
    @Volatile private var pathfinderPersistedQueryBroken: Boolean = false

    private val canvasCache = object : LinkedHashMap<String, CanvasCacheEntry>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CanvasCacheEntry>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private fun getCacheFile(appCtx: Context): File {
        val dir = File(appCtx.cacheDir, "artwork_cache")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, CACHE_FILE_NAME)
    }

    fun ensureLoaded(context: Context) {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        if (diskLoaded) return
        synchronized(cacheLock) {
            if (diskLoaded) return
            diskLoaded = true
            try {
                val file = getCacheFile(appCtx)
                if (!file.exists() || file.length() <= 0L) return
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val entriesObj = root.optJSONObject("entries") ?: return
                val now = System.currentTimeMillis()
                val keys = entriesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.isNullOrBlank()) continue
                    val item = entriesObj.optJSONObject(key) ?: continue
                    val ts = item.optLong("ts", 0L)
                    val url = item.optString("url", "").trim().takeIf { it.isNotEmpty() }
                    if (url == null && (now - ts) >= NEGATIVE_TTL_MS) continue
                    canvasCache[key] = CanvasCacheEntry(url, ts)
                }
            } catch (_: Throwable) {}
        }
    }

    private fun persistCacheAsync(appCtx: Context?) {
        val targetCtx = appCtx?.applicationContext ?: lastAppContext ?: return
        val snapshot: List<Pair<String, CanvasCacheEntry>> = synchronized(cacheLock) {
            canvasCache.entries.map { Pair(it.key, it.value) }
        }
        thread {
            synchronized(diskWriteLock) {
                try {
                    val entriesObj = JSONObject()
                    for ((k, v) in snapshot) {
                        entriesObj.put(
                            k,
                            JSONObject().apply {
                                put("url", v.url ?: "")
                                put("ts", v.timestampMs)
                            }
                        )
                    }
                    val root = JSONObject().apply {
                        put("version", 1)
                        put("entries", entriesObj)
                    }
                    val file = getCacheFile(targetCtx)
                    val tmp = File(file.parentFile, "$CACHE_FILE_NAME.tmp")
                    tmp.writeText(root.toString(), Charsets.UTF_8)
                    if (!tmp.renameTo(file)) {
                        file.writeText(root.toString(), Charsets.UTF_8)
                        tmp.delete()
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    fun normalizeCanvasKey(artist: String, title: String): String {
        val cleanTitle = cleanForSpotifyQuery(title)
        val cleanArtist = cleanForSpotifyQuery(artist)
        val primaryArtist = cleanArtist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: cleanArtist
        val normTitle = ArtworkFetcher.normalizeBase(cleanTitle)
        val normArtist = ArtworkFetcher.normalizeBase(primaryArtist)
        return if (normTitle.isNotEmpty() || normArtist.isNotEmpty()) {
            "$normTitle|$normArtist"
        } else {
            "${title.trim().lowercase()}|${artist.trim().lowercase()}"
        }
    }

    fun canonicalKeyFromTrackKey(trackKey: String): String {
        val parts = trackKey.split("|", limit = 3)
        return if (parts.size == 3) {
            normalizeCanvasKey(parts[0], parts[2])
        } else {
            trackKey.trim().lowercase()
        }
    }

    private fun isEntryValid(entry: CanvasCacheEntry, now: Long): Boolean {
        if (!entry.url.isNullOrEmpty()) return true
        return (now - entry.timestampMs) < NEGATIVE_TTL_MS
    }

    fun clearCache(context: Context? = null) {
        val targetCtx = context?.applicationContext ?: lastAppContext
        if (targetCtx != null) {
            lastAppContext = targetCtx
        }
        synchronized(cacheLock) {
            canvasCache.clear()
            diskLoaded = true
        }
        if (targetCtx != null) {
            thread {
                synchronized(diskWriteLock) {
                    try {
                        getCacheFile(targetCtx).delete()
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    fun removeTrackFromCache(trackKey: String, context: Context? = null) {
        val targetCtx = context?.applicationContext ?: lastAppContext
        if (targetCtx != null) {
            ensureLoaded(targetCtx)
        }
        val canonical = canonicalKeyFromTrackKey(trackKey)
        val removed = synchronized(cacheLock) {
            val r1 = canvasCache.remove(canonical) != null
            val r2 = if (canonical != trackKey) canvasCache.remove(trackKey) != null else false
            r1 || r2
        }
        if (removed) {
            persistCacheAsync(targetCtx)
        }
    }

    fun hasCachedEntry(trackKey: String, context: Context? = null): Boolean {
        val targetCtx = context?.applicationContext ?: lastAppContext
        if (targetCtx != null) {
            ensureLoaded(targetCtx)
        }
        val canonical = canonicalKeyFromTrackKey(trackKey)
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val entry = canvasCache[canonical] ?: canvasCache[trackKey] ?: return false
            if (!isEntryValid(entry, now)) {
                canvasCache.remove(canonical)
                canvasCache.remove(trackKey)
                return false
            }
            return true
        }
    }

    fun getCachedCanvasUrl(trackKey: String, context: Context? = null): String? {
        val targetCtx = context?.applicationContext ?: lastAppContext
        if (targetCtx != null) {
            ensureLoaded(targetCtx)
        }
        val canonical = canonicalKeyFromTrackKey(trackKey)
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val entry = canvasCache[canonical] ?: canvasCache[trackKey] ?: return null
            if (!isEntryValid(entry, now)) {
                canvasCache.remove(canonical)
                canvasCache.remove(trackKey)
                return null
            }
            return entry.url
        }
    }

    private fun putCache(appCtx: Context, canonicalKey: String, url: String?) {
        synchronized(cacheLock) {
            canvasCache[canonicalKey] = CanvasCacheEntry(url, System.currentTimeMillis())
        }
        persistCacheAsync(appCtx)
    }

    private fun cleanForSpotifyQuery(raw: String): String {
        val cleaned = ArtworkFetcher.cleanMediaNoise(raw)
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .replace(
                Regex(
                    """\s*[(\[]\s*(?:official\s+(?:music\s+)?video|official\s+audio|official\s+visualizer|lyrical|lyrics|audio|4k|hd)\s*[)\]]""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    private fun extractArtistTokens(rawArtist: String): Set<String> {
        return cleanForSpotifyQuery(rawArtist)
            .split(Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bwith\b|/|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { ArtworkFetcher.normalizeFull(it) }
            .filter { it.length >= 2 }
            .toSet()
    }

    private fun scoreTrackMatch(
        expectedTitle: String,
        expectedArtistTokens: Set<String>,
        expectedAlbum: String,
        candTitle: String,
        candArtists: List<String>,
        candAlbum: String
    ): Int {
        val expTitleBase = ArtworkFetcher.normalizeBase(expectedTitle)
        val candTitleBase = ArtworkFetcher.normalizeBase(candTitle)
        if (expTitleBase.isEmpty() || candTitleBase.isEmpty()) return -1

        val titleExact = (expTitleBase == candTitleBase)
        val titleContains = !titleExact && (candTitleBase.contains(expTitleBase) || expTitleBase.contains(candTitleBase))
        if (!titleExact && !titleContains) return -1

        var artistMatched = expectedArtistTokens.isEmpty()
        val joinedCandArtists = candArtists.joinToString(" ")
        val candArtistNorm = ArtworkFetcher.normalizeFull(joinedCandArtists)
        val candArtistTokens = candArtists.flatMap { extractArtistTokens(it) }.toSet()
        if (!artistMatched) {
            artistMatched = expectedArtistTokens.any { et ->
                candArtistNorm.contains(et) || candArtistTokens.any { ct -> ct == et || ct.contains(et) || et.contains(ct) }
            }
        }
        if (!artistMatched) return -1

        var score = if (titleExact) 100 else 60
        if (expectedAlbum.isNotBlank() && candAlbum.isNotBlank()) {
            val expAlb = ArtworkFetcher.normalizeBase(expectedAlbum)
            val candAlb = ArtworkFetcher.normalizeBase(candAlbum)
            if (expAlb.isNotEmpty() && candAlb.isNotEmpty()) {
                if (expAlb == candAlb) score += 30
                else if (candAlb.contains(expAlb) || expAlb.contains(candAlb)) score += 15
            }
        }
        return score
    }

    fun fetchCanvasUrl(
        context: Context,
        trackKey: String,
        artist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): String? {
        return fetchCanvasResult(context, trackKey, artist, album, title, net).url
    }

    fun fetchCanvasResult(
        context: Context,
        trackKey: String,
        artist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): CanvasFetchResult {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        if (!SpotifyPreferences.isCanvasEnabled(appCtx) || !SpotifyPreferences.hasSpDcCookie(appCtx)) {
            return CanvasFetchResult(null, cacheHit = false, tokenMs = 0L, searchMs = 0L, canvazMs = 0L)
        }

        ensureLoaded(appCtx)
        val canonicalKey = normalizeCanvasKey(artist, title)
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val cached = canvasCache[canonicalKey] ?: canvasCache[trackKey]
            if (cached != null) {
                if (isEntryValid(cached, now)) {
                    return CanvasFetchResult(cached.url, cacheHit = true, tokenMs = 0L, searchMs = 0L, canvazMs = 0L)
                } else {
                    canvasCache.remove(canonicalKey)
                    canvasCache.remove(trackKey)
                }
            }
        }

        if (net.isDeviceOffline()) {
            return CanvasFetchResult(null, cacheHit = false, tokenMs = 0L, searchMs = 0L, canvazMs = 0L)
        }

        val cleanTitle = cleanForSpotifyQuery(title)
        val cleanArtist = cleanForSpotifyQuery(artist)
        val primaryArtist = cleanArtist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: cleanArtist
        val cleanAlbum = cleanForSpotifyQuery(album)
        if (cleanTitle.isBlank() || primaryArtist.isBlank()) {
            return CanvasFetchResult(null, cacheHit = false, tokenMs = 0L, searchMs = 0L, canvazMs = 0L)
        }

        val expectedArtistTokens = extractArtistTokens(cleanArtist)

        val tokenStartMs = SystemClock.elapsedRealtime()
        var token = SpotifyTokenManager.accessToken(appCtx)
        if (token.isNullOrBlank()) {
            val tokenElapsed = SystemClock.elapsedRealtime() - tokenStartMs
            return CanvasFetchResult(null, cacheHit = false, tokenMs = tokenElapsed, searchMs = 0L, canvazMs = 0L)
        }
        var cToken = SpotifyTokenManager.clientToken(appCtx)
        var totalTokenMs = SystemClock.elapsedRealtime() - tokenStartMs

        // Passo 1: Buscar trackUri (Pathfinder GraphQL se saudável -> fallback REST)
        val searchStartMs = SystemClock.elapsedRealtime()
        var trackUri: String? = null
        var authExpired = false

        if (!pathfinderPersistedQueryBroken && !cToken.isNullOrBlank()) {
            val pfOutcome = searchTrackPathfinder(
                cleanTitle = cleanTitle,
                primaryArtist = primaryArtist,
                cleanAlbum = cleanAlbum,
                expectedArtistTokens = expectedArtistTokens,
                accessToken = token,
                clientToken = cToken,
                net = net
            )
            trackUri = pfOutcome.first
            authExpired = pfOutcome.second

            if (authExpired && !net.isDeviceOffline()) {
                val tRetryStart = SystemClock.elapsedRealtime()
                SpotifyTokenManager.invalidate(appCtx)
                token = SpotifyTokenManager.accessToken(appCtx)
                if (token.isNullOrBlank()) {
                    val retryDur = SystemClock.elapsedRealtime() - tRetryStart
                    totalTokenMs += retryDur
                    val searchElapsed = (SystemClock.elapsedRealtime() - searchStartMs - retryDur).coerceAtLeast(0L)
                    return CanvasFetchResult(null, cacheHit = false, tokenMs = totalTokenMs, searchMs = searchElapsed, canvazMs = 0L)
                }
                cToken = SpotifyTokenManager.clientToken(appCtx)
                totalTokenMs += (SystemClock.elapsedRealtime() - tRetryStart)
                if (!pathfinderPersistedQueryBroken && !cToken.isNullOrBlank()) {
                    trackUri = searchTrackPathfinder(
                        cleanTitle = cleanTitle,
                        primaryArtist = primaryArtist,
                        cleanAlbum = cleanAlbum,
                        expectedArtistTokens = expectedArtistTokens,
                        accessToken = token,
                        clientToken = cToken,
                        net = net
                    ).first
                }
            }
        }

        if (trackUri == null && !net.isDeviceOffline()) {
            val restOutcome = searchTrackRestFallback(
                cleanTitle = cleanTitle,
                primaryArtist = primaryArtist,
                cleanAlbum = cleanAlbum,
                expectedArtistTokens = expectedArtistTokens,
                accessToken = token,
                clientToken = cToken,
                net = net
            )
            if (restOutcome.second && !net.isDeviceOffline()) {
                val tRetryStart = SystemClock.elapsedRealtime()
                SpotifyTokenManager.invalidate(appCtx)
                token = SpotifyTokenManager.accessToken(appCtx)
                if (token.isNullOrBlank()) {
                    val retryDur = SystemClock.elapsedRealtime() - tRetryStart
                    totalTokenMs += retryDur
                    val searchElapsed = (SystemClock.elapsedRealtime() - searchStartMs - retryDur).coerceAtLeast(0L)
                    return CanvasFetchResult(null, cacheHit = false, tokenMs = totalTokenMs, searchMs = searchElapsed, canvazMs = 0L)
                }
                cToken = SpotifyTokenManager.clientToken(appCtx)
                totalTokenMs += (SystemClock.elapsedRealtime() - tRetryStart)
                trackUri = searchTrackRestFallback(
                    cleanTitle = cleanTitle,
                    primaryArtist = primaryArtist,
                    cleanAlbum = cleanAlbum,
                    expectedArtistTokens = expectedArtistTokens,
                    accessToken = token,
                    clientToken = cToken,
                    net = net
                ).first
            } else {
                trackUri = restOutcome.first
            }
        }
        val searchMs = SystemClock.elapsedRealtime() - searchStartMs

        if (trackUri.isNullOrBlank()) {
            // Só grava cache negativo se o dispositivo não ficou offline durante a busca
            if (!net.isDeviceOffline()) {
                putCache(appCtx, canonicalKey, null)
            }
            return CanvasFetchResult(null, cacheHit = false, tokenMs = totalTokenMs, searchMs = searchMs, canvazMs = 0L)
        }

        // Passo 2: Consultar canvaz-cache em Protobuf manual
        val canvazStartMs = SystemClock.elapsedRealtime()
        val (canvasUrl, canvazConfirmedOk) = requestCanvasFromCanvaz(
            trackUri = trackUri,
            accessToken = token,
            clientToken = cToken,
            net = net
        )
        val canvazMs = SystemClock.elapsedRealtime() - canvazStartMs

        if (!canvasUrl.isNullOrBlank()) {
            putCache(appCtx, canonicalKey, canvasUrl)
            return CanvasFetchResult(canvasUrl, cacheHit = false, tokenMs = totalTokenMs, searchMs = searchMs, canvazMs = canvazMs)
        }

        // Cache negativo (TTL 24h) somente se a requisição completou com resposta válida
        if (canvazConfirmedOk) {
            putCache(appCtx, canonicalKey, null)
        }
        return CanvasFetchResult(null, cacheHit = false, tokenMs = totalTokenMs, searchMs = searchMs, canvazMs = canvazMs)
    }

    private fun searchTrackPathfinder(
        cleanTitle: String,
        primaryArtist: String,
        cleanAlbum: String,
        expectedArtistTokens: Set<String>,
        accessToken: String,
        clientToken: String?,
        net: ArtworkNetworkPolicy
    ): Pair<String?, Boolean> {
        if (pathfinderPersistedQueryBroken || clientToken.isNullOrBlank() || net.isDeviceOffline()) {
            return Pair(null, false)
        }
        var conn: HttpURLConnection? = null
        return try {
            val searchTerm = buildString {
                append(cleanTitle)
                append(' ')
                append(primaryArtist)
                if (cleanAlbum.isNotBlank() && !cleanAlbum.equals(cleanTitle, ignoreCase = true)) {
                    append(' ')
                    append(cleanAlbum)
                }
            }.trim()

            val variables = JSONObject().apply {
                put("searchTerm", searchTerm)
                put("offset", 0)
                put("limit", 10)
                put("numberOfTopResults", 5)
                put("includeAudiobooks", false)
                put("includePreReleases", false)
            }
            val extensions = JSONObject().apply {
                put("persistedQuery", JSONObject().apply {
                    put("version", 1)
                    put("sha256Hash", PATHFINDER_SHA256)
                })
            }

            val urlStr = "https://api-partner.spotify.com/pathfinder/v1/query" +
                    "?operationName=searchTracks" +
                    "&variables=" + URLEncoder.encode(variables.toString(), "UTF-8") +
                    "&extensions=" + URLEncoder.encode(extensions.toString(), "UTF-8")

            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = net.getNetworkTimeoutMs(CONNECT_TIMEOUT_MS)
                readTimeout = net.getNetworkTimeoutMs(READ_TIMEOUT_MS)
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Client-Token", clientToken)
                setRequestProperty("App-platform", "WebPlayer")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", SpotifyTokenManager.DESKTOP_CHROME_UA)
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code == 401) return Pair(null, true)
            if (code !in 200..299) {
                val errBody = try {
                    conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                if (errBody.contains("PersistedQueryNotFound", ignoreCase = true)) {
                    pathfinderPersistedQueryBroken = true
                }
                return Pair(null, false)
            }

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (body.contains("PersistedQueryNotFound", ignoreCase = true)) {
                pathfinderPersistedQueryBroken = true
                return Pair(null, false)
            }
            val root = JSONObject(body)
            val items = root.optJSONObject("data")
                ?.optJSONObject("searchV2")
                ?.optJSONObject("tracksV2")
                ?.optJSONArray("items") ?: return Pair(null, false)

            var bestUri: String? = null
            var bestScore = -1
            for (i in 0 until items.length()) {
                val trackData = items.optJSONObject(i)
                    ?.optJSONObject("item")
                    ?.optJSONObject("data") ?: continue
                val uri = trackData.optString("uri", "").trim().ifEmpty {
                    val id = trackData.optString("id", "").trim()
                    if (id.isNotEmpty()) "spotify:track:$id" else ""
                }
                if (!uri.startsWith("spotify:track:")) continue
                val candName = trackData.optString("name", "")
                val candAlbum = trackData.optJSONObject("albumOfTrack")?.optString("name", "") ?: ""
                val artistsArr = trackData.optJSONObject("artists")?.optJSONArray("items")
                val candArtists = mutableListOf<String>()
                if (artistsArr != null) {
                    for (a in 0 until artistsArr.length()) {
                        val aName = artistsArr.optJSONObject(a)
                            ?.optJSONObject("profile")
                            ?.optString("name", "")
                            ?.trim()
                        if (!aName.isNullOrEmpty()) candArtists.add(aName)
                    }
                }
                val score = scoreTrackMatch(cleanTitle, expectedArtistTokens, cleanAlbum, candName, candArtists, candAlbum)
                if (score > bestScore) {
                    bestScore = score
                    bestUri = uri
                }
            }
            Pair(bestUri, false)
        } catch (_: Throwable) {
            Pair(null, false)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    private fun searchTrackRestFallback(
        cleanTitle: String,
        primaryArtist: String,
        cleanAlbum: String,
        expectedArtistTokens: Set<String>,
        accessToken: String,
        clientToken: String?,
        net: ArtworkNetworkPolicy
    ): Pair<String?, Boolean> {
        if (net.isDeviceOffline()) return Pair(null, false)
        var conn: HttpURLConnection? = null
        return try {
            val q = URLEncoder.encode("$cleanTitle $primaryArtist", "UTF-8")
            val urlStr = "https://api.spotify.com/v1/search?q=$q&type=track&limit=10"
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = net.getNetworkTimeoutMs(CONNECT_TIMEOUT_MS)
                readTimeout = net.getNetworkTimeoutMs(READ_TIMEOUT_MS)
                setRequestProperty("Authorization", "Bearer $accessToken")
                if (!clientToken.isNullOrBlank()) {
                    setRequestProperty("Client-Token", clientToken)
                }
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", SpotifyTokenManager.DESKTOP_CHROME_UA)
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code == 401) return Pair(null, true)
            if (code !in 200..299) return Pair(null, false)

            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val items: JSONArray = JSONObject(body)
                .optJSONObject("tracks")
                ?.optJSONArray("items") ?: return Pair(null, false)

            var bestUri: String? = null
            var bestScore = -1
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val uri = item.optString("uri", "").trim().ifEmpty {
                    val id = item.optString("id", "").trim()
                    if (id.isNotEmpty()) "spotify:track:$id" else ""
                }
                if (!uri.startsWith("spotify:track:")) continue
                val candName = item.optString("name", "")
                val candAlbum = item.optJSONObject("album")?.optString("name", "") ?: ""
                val artistsArr = item.optJSONArray("artists")
                val candArtists = mutableListOf<String>()
                if (artistsArr != null) {
                    for (a in 0 until artistsArr.length()) {
                        val aName = artistsArr.optJSONObject(a)?.optString("name", "")?.trim()
                        if (!aName.isNullOrEmpty()) candArtists.add(aName)
                    }
                }
                val score = scoreTrackMatch(cleanTitle, expectedArtistTokens, cleanAlbum, candName, candArtists, candAlbum)
                if (score > bestScore) {
                    bestScore = score
                    bestUri = uri
                }
            }
            Pair(bestUri, false)
        } catch (_: Throwable) {
            Pair(null, false)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    private fun requestCanvasFromCanvaz(
        trackUri: String,
        accessToken: String,
        clientToken: String?,
        net: ArtworkNetworkPolicy
    ): Pair<String?, Boolean> {
        if (net.isDeviceOffline()) return Pair(null, false)
        var conn: HttpURLConnection? = null
        return try {
            val reqBytes = encodeCanvasRequest(trackUri)
            conn = (URL(CANVAZ_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = net.getNetworkTimeoutMs(CONNECT_TIMEOUT_MS)
                readTimeout = net.getNetworkTimeoutMs(READ_TIMEOUT_MS)
                setRequestProperty("Authorization", "Bearer $accessToken")
                if (!clientToken.isNullOrBlank()) {
                    setRequestProperty("Client-Token", clientToken)
                }
                setRequestProperty("Content-Type", "application/protobuf")
                setRequestProperty("Accept", "application/protobuf")
                setRequestProperty("Accept-Language", "en")
                setRequestProperty("User-Agent", CANVAZ_IOS_UA)
                setFixedLengthStreamingMode(reqBytes.size)
            }
            conn.outputStream.use { out ->
                out.write(reqBytes)
                out.flush()
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) {
                return Pair(null, code == 404)
            }
            val respBytes = conn.inputStream.use { it.readBytes() }
            val decodedUrl = decodeCanvasResponse(respBytes, trackUri)
            Pair(decodedUrl, true)
        } catch (_: Throwable) {
            Pair(null, false)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    // --- Encoder / Decoder Protobuf Manual em Kotlin Puro ---

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }

    private fun encodeCanvasRequest(trackUri: String): ByteArray {
        val uriBytes = trackUri.toByteArray(Charsets.UTF_8)
        // Track { string track_uri = 1; } -> tag = (1 << 3) | 2 = 0x0A
        val trackMsg = ByteArrayOutputStream().apply {
            write(0x0A)
            writeVarint(this, uriBytes.size)
            write(uriBytes)
        }.toByteArray()
        // CanvasRequest { repeated Track tracks = 1; } -> tag = (1 << 3) | 2 = 0x0A
        return ByteArrayOutputStream().apply {
            write(0x0A)
            writeVarint(this, trackMsg.size)
            write(trackMsg)
        }.toByteArray()
    }

    private class ProtoReader(
        private val data: ByteArray,
        private var pos: Int = 0,
        private val end: Int = data.size
    ) {
        fun hasRemaining(): Boolean = pos < end

        fun readVarintLong(): Long {
            var shift = 0
            var result = 0L
            while (pos < end && shift < 64) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return result
        }

        fun readBytesSlice(): Pair<Int, Int>? {
            val len = readVarintLong().toInt()
            if (len < 0 || pos + len > end) {
                pos = end
                return null
            }
            val start = pos
            pos += len
            return Pair(start, pos)
        }

        fun readString(): String {
            val slice = readBytesSlice() ?: return ""
            return String(data, slice.first, slice.second - slice.first, Charsets.UTF_8)
        }

        fun skipField(wireType: Int): Boolean {
            return when (wireType) {
                0 -> {
                    readVarintLong()
                    true
                }
                1 -> {
                    pos = (pos + 8).coerceAtMost(end)
                    true
                }
                2 -> {
                    readBytesSlice() != null
                }
                5 -> {
                    pos = (pos + 4).coerceAtMost(end)
                    true
                }
                else -> {
                    pos = end
                    false
                }
            }
        }
    }

    private fun decodeCanvasResponse(bytes: ByteArray, targetTrackUri: String): String? {
        if (bytes.isEmpty()) return null
        var firstValidUrl: String? = null
        var exactMatchedUrl: String? = null

        try {
            val reader = ProtoReader(bytes)
            while (reader.hasRemaining()) {
                val tag = reader.readVarintLong().toInt()
                if (tag <= 0) break
                val fieldNumber = tag ushr 3
                val wireType = tag and 0x07
                if (fieldNumber == 1 && wireType == 2) {
                    val slice = reader.readBytesSlice() ?: break
                    val canvasReader = ProtoReader(bytes, slice.first, slice.second)
                    var canvasUrl = ""
                    var itemTrackUri = ""
                    while (canvasReader.hasRemaining()) {
                        val cTag = canvasReader.readVarintLong().toInt()
                        if (cTag <= 0) break
                        val cField = cTag ushr 3
                        val cWire = cTag and 0x07
                        when {
                            cField == 1 && cWire == 2 -> canvasReader.readString() // id
                            cField == 2 && cWire == 2 -> canvasUrl = canvasReader.readString().trim()
                            cField == 5 && cWire == 2 -> itemTrackUri = canvasReader.readString().trim()
                            else -> if (!canvasReader.skipField(cWire)) break
                        }
                    }
                    if (canvasUrl.startsWith("https://", ignoreCase = true)) {
                        if (firstValidUrl == null) firstValidUrl = canvasUrl
                        if (itemTrackUri.equals(targetTrackUri, ignoreCase = true)) {
                            exactMatchedUrl = canvasUrl
                            break
                        }
                    }
                } else {
                    if (!reader.skipField(wireType)) break
                }
            }
        } catch (_: Throwable) {}

        val structured = exactMatchedUrl ?: firstValidUrl
        if (!structured.isNullOrBlank()) return structured

        // Fallback de emergência via regex nos bytes ISO-8859-1 caso o esquema mude
        return try {
            val latin1 = String(bytes, Charsets.ISO_8859_1)
            Regex("""https://[^"'\s\x00-\x1F]+\.cnvs\.mp4""", RegexOption.IGNORE_CASE)
                .find(latin1)
                ?.value
                ?.trim()
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
        } catch (_: Throwable) {
            null
        }
    }
}
