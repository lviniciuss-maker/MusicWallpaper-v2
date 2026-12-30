package com.lucasvinicius.musicwallpaper2

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal object SpotifyTokenManager {

    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private const val HARVEST_TIMEOUT_MS = 18_000L
    private const val EXPIRY_MARGIN_MS = 30_000L
    private const val FAILURE_COOLDOWN_MS = 60_000L
    private const val CLIENT_TOKEN_TIMEOUT_MS = 5_000
    private const val BOOTSTRAP_TIMEOUT_MS = 5_000
    private const val FALLBACK_CLIENT_VERSION = "1.2.52.442.g01540328"

    // Chaves persistidas exclusivamente em spotify_auth_prefs (fora do backup JSON de wallpaper_prefs)
    private const val KEY_ACCESS_TOKEN = "tm_access_token"
    private const val KEY_ACCESS_TOKEN_EXP_MS = "tm_access_token_exp_ms"
    private const val KEY_CLIENT_ID = "tm_client_id"
    private const val KEY_CLIENT_TOKEN = "tm_client_token"
    private const val KEY_CLIENT_TOKEN_EXP_MS = "tm_client_token_exp_ms"
    private const val KEY_CLIENT_VERSION = "tm_client_version"
    private const val KEY_DEVICE_ID = "tm_device_id"
    private const val KEY_SPDC_SIG = "tm_spdc_sig"

    private val BLOCKED_EXTENSIONS = listOf(
        ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".ico", ".bmp", ".avif",
        ".woff", ".woff2", ".ttf", ".otf", ".eot",
        ".css",
        ".mp4", ".m4s", ".m4a", ".webm", ".mp3", ".ogg", ".wav", ".flac", ".m3u8"
    )

    private val BLOCKED_SPOTIFY_ASSET_HOSTS = setOf(
        "i.scdn.co",
        "mosaic.scdn.co",
        "encore.scdn.co",
        "t.scdn.co",
        "lineup-images.scdn.co",
        "seeded-session-images.scdn.co",
        "daily-mix.scdn.co",
        "charts-images.scdn.co",
        "thisis-images.spotifycdn.com",
        "image-cdn-ak.spotifycdn.com",
        "image-cdn-fa.spotifycdn.com"
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val accessTokenLock = Any()
    private val clientTokenLock = Any()
    private val bootstrapLock = Any()
    private val diskHydrateLock = Any()

    @Volatile private var lastAppContext: Context? = null
    @Volatile private var hydratedForSpDcSig: Int = 0

    @Volatile private var cachedAccessToken: String? = null
    @Volatile private var cachedAccessTokenExpiresAtMs: Long = 0L
    @Volatile private var cachedClientId: String? = null

    @Volatile private var cachedClientToken: String? = null
    @Volatile private var cachedClientTokenExpiresAtMs: Long = 0L

    @Volatile private var cachedDeviceId: String? = null
    @Volatile private var cachedClientVersion: String? = null

    @Volatile private var accessTokenCooldownUntilMs: Long = 0L
    @Volatile private var clientTokenCooldownUntilMs: Long = 0L

    private data class HarvestedAccessToken(
        val accessToken: String,
        val expiresAtMs: Long,
        val clientId: String?,
        val clientVersion: String?,
        val deviceId: String?
    )

    fun preloadFromDisk(context: Context) {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        val spDcSig = SpotifyPreferences.getSpDcSignature(appCtx)
        if (spDcSig == 0) return
        hydrateFromDiskIfNeeded(appCtx, spDcSig)
    }

    private fun hydrateFromDiskIfNeeded(appCtx: Context, spDcSig: Int) {
        if (spDcSig == 0) return
        if (hydratedForSpDcSig == spDcSig) return
        synchronized(diskHydrateLock) {
            if (hydratedForSpDcSig == spDcSig) return
            try {
                val p = SpotifyPreferences.authPrefs(appCtx)
                val savedSig = p.getInt(KEY_SPDC_SIG, 0)
                if (savedSig == spDcSig) {
                    val now = System.currentTimeMillis()
                    val at = p.getString(KEY_ACCESS_TOKEN, "")?.trim().orEmpty()
                    val atExp = p.getLong(KEY_ACCESS_TOKEN_EXP_MS, 0L)
                    if (at.isNotEmpty() && now < (atExp - EXPIRY_MARGIN_MS)) {
                        cachedAccessToken = at
                        cachedAccessTokenExpiresAtMs = atExp
                    }
                    val cid = p.getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
                    if (cid.isNotEmpty()) {
                        cachedClientId = cid
                    }
                    val ct = p.getString(KEY_CLIENT_TOKEN, "")?.trim().orEmpty()
                    val ctExp = p.getLong(KEY_CLIENT_TOKEN_EXP_MS, 0L)
                    if (ct.isNotEmpty() && now < (ctExp - EXPIRY_MARGIN_MS)) {
                        cachedClientToken = ct
                        cachedClientTokenExpiresAtMs = ctExp
                    }
                    val ver = p.getString(KEY_CLIENT_VERSION, "")?.trim().orEmpty()
                    if (ver.isNotEmpty()) {
                        cachedClientVersion = ver
                    }
                    val dev = p.getString(KEY_DEVICE_ID, "")?.trim().orEmpty()
                    if (dev.isNotEmpty()) {
                        cachedDeviceId = dev
                    }
                } else if (savedSig != 0) {
                    clearPersistedTokensLocked(appCtx)
                }
                hydratedForSpDcSig = spDcSig
            } catch (_: Throwable) {}
        }
    }

    private fun persistTokens(appCtx: Context, spDcSig: Int) {
        if (spDcSig == 0) return
        try {
            val ed = SpotifyPreferences.authPrefs(appCtx).edit()
                .putInt(KEY_SPDC_SIG, spDcSig)
            cachedAccessToken?.let { ed.putString(KEY_ACCESS_TOKEN, it) }
            if (cachedAccessTokenExpiresAtMs > 0L) ed.putLong(KEY_ACCESS_TOKEN_EXP_MS, cachedAccessTokenExpiresAtMs)
            cachedClientId?.let { ed.putString(KEY_CLIENT_ID, it) }
            cachedClientToken?.let { ed.putString(KEY_CLIENT_TOKEN, it) }
            if (cachedClientTokenExpiresAtMs > 0L) ed.putLong(KEY_CLIENT_TOKEN_EXP_MS, cachedClientTokenExpiresAtMs)
            cachedClientVersion?.let { ed.putString(KEY_CLIENT_VERSION, it) }
            cachedDeviceId?.let { ed.putString(KEY_DEVICE_ID, it) }
            ed.apply()
        } catch (_: Throwable) {}
    }

    private fun clearPersistedTokensLocked(appCtx: Context) {
        try {
            SpotifyPreferences.authPrefs(appCtx).edit()
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_ACCESS_TOKEN_EXP_MS)
                .remove(KEY_CLIENT_ID)
                .remove(KEY_CLIENT_TOKEN)
                .remove(KEY_CLIENT_TOKEN_EXP_MS)
                .remove(KEY_CLIENT_VERSION)
                .remove(KEY_DEVICE_ID)
                .remove(KEY_SPDC_SIG)
                .apply()
        } catch (_: Throwable) {}
    }

    fun invalidate(context: Context? = null) {
        val targetCtx = context?.applicationContext ?: lastAppContext
        if (targetCtx != null) {
            lastAppContext = targetCtx
        }
        synchronized(accessTokenLock) {
            cachedAccessToken = null
            cachedAccessTokenExpiresAtMs = 0L
            cachedClientId = null
            accessTokenCooldownUntilMs = 0L
        }
        synchronized(clientTokenLock) {
            cachedClientToken = null
            cachedClientTokenExpiresAtMs = 0L
            clientTokenCooldownUntilMs = 0L
        }
        synchronized(bootstrapLock) {
            cachedDeviceId = null
            cachedClientVersion = null
        }
        synchronized(diskHydrateLock) {
            hydratedForSpDcSig = 0
            if (targetCtx != null) {
                clearPersistedTokensLocked(targetCtx)
            }
        }
    }

    fun accessToken(context: Context): String? {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        if (!SpotifyPreferences.isCanvasEnabled(appCtx)) return null
        val spDc = SpotifyPreferences.getSpDcCookie(appCtx)
        if (spDc.isEmpty()) return null
        val spDcSig = spDc.hashCode()
        hydrateFromDiskIfNeeded(appCtx, spDcSig)

        val now = System.currentTimeMillis()
        val quick = cachedAccessToken
        if (!quick.isNullOrEmpty() && now < (cachedAccessTokenExpiresAtMs - EXPIRY_MARGIN_MS)) {
            return quick
        }

        // Circuit breaker: evita abrir WebView repetidamente se houve falha recente
        val nowMono = SystemClock.elapsedRealtime()
        if (nowMono < accessTokenCooldownUntilMs) {
            return null
        }

        // Nunca bloquear a thread principal aguardando o WebView offscreen
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return quick
        }

        synchronized(accessTokenLock) {
            if (!SpotifyPreferences.isCanvasEnabled(appCtx)) return null
            val freshSpDc = SpotifyPreferences.getSpDcCookie(appCtx)
            if (freshSpDc.isEmpty()) return null
            val freshSig = freshSpDc.hashCode()
            hydrateFromDiskIfNeeded(appCtx, freshSig)

            val nowLocked = System.currentTimeMillis()
            val cached = cachedAccessToken
            if (!cached.isNullOrEmpty() && nowLocked < (cachedAccessTokenExpiresAtMs - EXPIRY_MARGIN_MS)) {
                return cached
            }

            if (SystemClock.elapsedRealtime() < accessTokenCooldownUntilMs) {
                return null
            }

            val harvested = harvestAccessTokenViaWebView(appCtx, freshSpDc)
            if (harvested == null) {
                accessTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                return null
            }

            accessTokenCooldownUntilMs = 0L
            cachedAccessToken = harvested.accessToken
            cachedAccessTokenExpiresAtMs = harvested.expiresAtMs
            if (!harvested.clientId.isNullOrBlank()) {
                cachedClientId = harvested.clientId
            }
            if (!harvested.clientVersion.isNullOrBlank()) {
                cachedClientVersion = harvested.clientVersion
            }
            if (!harvested.deviceId.isNullOrBlank()) {
                cachedDeviceId = harvested.deviceId
            }
            hydratedForSpDcSig = freshSig
            persistTokens(appCtx, freshSig)
            return harvested.accessToken
        }
    }

    fun clientToken(context: Context): String? {
        val appCtx = context.applicationContext
        lastAppContext = appCtx
        if (!SpotifyPreferences.isCanvasEnabled(appCtx)) return null
        val spDc = SpotifyPreferences.getSpDcCookie(appCtx)
        if (spDc.isEmpty()) return null
        val spDcSig = spDc.hashCode()
        hydrateFromDiskIfNeeded(appCtx, spDcSig)

        val now = System.currentTimeMillis()
        val quick = cachedClientToken
        if (!quick.isNullOrEmpty() && now < (cachedClientTokenExpiresAtMs - EXPIRY_MARGIN_MS)) {
            return quick
        }

        if (SystemClock.elapsedRealtime() < clientTokenCooldownUntilMs) {
            return null
        }

        if (cachedClientId.isNullOrBlank()) {
            accessToken(appCtx)
        }
        val clientId = cachedClientId
        if (clientId.isNullOrBlank()) return null

        synchronized(clientTokenLock) {
            val nowLocked = System.currentTimeMillis()
            val cached = cachedClientToken
            if (!cached.isNullOrEmpty() && nowLocked < (cachedClientTokenExpiresAtMs - EXPIRY_MARGIN_MS)) {
                return cached
            }

            if (SystemClock.elapsedRealtime() < clientTokenCooldownUntilMs) {
                return null
            }

            val resolvedClientId = cachedClientId ?: return null
            val (deviceId, clientVersion) = ensureWebPlayerBootstrap(appCtx, spDcSig)

            var conn: HttpURLConnection? = null
            try {
                val payload = JSONObject().apply {
                    put("client_data", JSONObject().apply {
                        put("client_version", clientVersion)
                        put("client_id", resolvedClientId)
                        put("js_sdk_data", JSONObject().apply {
                            put("device_brand", "unknown")
                            put("device_model", "unknown")
                            put("os", "android")
                            put("os_version", Build.VERSION.RELEASE ?: "14")
                            put("device_id", deviceId)
                            put("device_type", "smartphone")
                        })
                    })
                }
                val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
                conn = (URL("https://clienttoken.spotify.com/v1/clienttoken").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = CLIENT_TOKEN_TIMEOUT_MS
                    readTimeout = CLIENT_TOKEN_TIMEOUT_MS
                    // Crítico: enviar exatamente "application/json" (sem charset) para evitar HTTP 400
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", DESKTOP_CHROME_UA)
                    setFixedLengthStreamingMode(bodyBytes.size)
                }
                conn.outputStream.use { out ->
                    out.write(bodyBytes)
                    out.flush()
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    clientTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                    return null
                }
                val respText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(respText)
                if (root.optString("response_type", "") != "RESPONSE_GRANTED_TOKEN_RESPONSE") {
                    clientTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                    return null
                }
                val granted = root.optJSONObject("granted_token") ?: run {
                    clientTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                    return null
                }
                val token = granted.optString("token", "").trim()
                if (token.isEmpty()) {
                    clientTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                    return null
                }
                val expiresSec = granted.optLong("expires_after_seconds", 3600L).coerceAtLeast(120L)
                clientTokenCooldownUntilMs = 0L
                cachedClientToken = token
                cachedClientTokenExpiresAtMs = System.currentTimeMillis() + expiresSec * 1000L
                persistTokens(appCtx, spDcSig)
                return token
            } catch (_: Throwable) {
                clientTokenCooldownUntilMs = SystemClock.elapsedRealtime() + FAILURE_COOLDOWN_MS
                return null
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {}
            }
        }
    }

    private fun parseClientVersionFromBase64Config(b64: String?): String? {
        val trimmed = b64?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            val decoded = String(Base64.decode(trimmed, Base64.DEFAULT), Charsets.UTF_8)
            val cfgJson = JSONObject(decoded)
            cfgJson.optString("clientVersion", "").trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractSpTCookieFromCookieManager(): String? {
        return try {
            val cm = CookieManager.getInstance()
            val raw = cm.getCookie("https://open.spotify.com/") ?: return null
            Regex("""\bsp_t=([^;\s]+)""").find(raw)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureWebPlayerBootstrap(appCtx: Context, spDcSig: Int): Pair<String, String> {
        val existingDev = cachedDeviceId
        val existingVer = cachedClientVersion
        if (!existingDev.isNullOrEmpty() && !existingVer.isNullOrEmpty()) {
            return Pair(existingDev, existingVer)
        }
        synchronized(bootstrapLock) {
            val lockedDev = cachedDeviceId
            val lockedVer = cachedClientVersion
            if (!lockedDev.isNullOrEmpty() && !lockedVer.isNullOrEmpty()) {
                return Pair(lockedDev, lockedVer)
            }

            // Se já temos clientVersion capturado pelo WebView offscreen, evita o 2º GET em open.spotify.com!
            val cookieDev = lockedDev?.takeIf { it.isNotEmpty() } ?: extractSpTCookieFromCookieManager()
            if (!lockedVer.isNullOrEmpty()) {
                val finalDev = cookieDev ?: UUID.randomUUID().toString().replace("-", "")
                cachedDeviceId = finalDev
                persistTokens(appCtx, spDcSig)
                return Pair(finalDev, lockedVer)
            }

            var discoveredDeviceId: String? = cookieDev
            var discoveredVersion: String? = null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("https://open.spotify.com").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = BOOTSTRAP_TIMEOUT_MS
                    readTimeout = BOOTSTRAP_TIMEOUT_MS
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", DESKTOP_CHROME_UA)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                }
                val code = conn.responseCode
                if (discoveredDeviceId.isNullOrEmpty()) {
                    val headers = conn.headerFields
                    if (headers != null) {
                        for ((k, vals) in headers) {
                            if (k != null && k.equals("Set-Cookie", ignoreCase = true) && vals != null) {
                                for (cookieHeader in vals) {
                                    val m = Regex("""\bsp_t=([^;\s]+)""").find(cookieHeader)
                                    if (m != null) {
                                        discoveredDeviceId = m.groupValues[1].trim()
                                        break
                                    }
                                }
                            }
                            if (!discoveredDeviceId.isNullOrEmpty()) break
                        }
                    }
                }
                if (code in 200..299) {
                    val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val cfgMatch = Regex(
                        """<script[^>]*id\s*=\s*["']appServerConfig["'][^>]*>(.*?)</script>""",
                        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                    ).find(html)
                    discoveredVersion = parseClientVersionFromBase64Config(cfgMatch?.groupValues?.get(1))
                }
            } catch (_: Throwable) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {}
            }

            val finalDev = discoveredDeviceId?.takeIf { it.isNotEmpty() }
                ?: UUID.randomUUID().toString().replace("-", "")
            val finalVer = discoveredVersion?.takeIf { it.isNotEmpty() }
                ?: FALLBACK_CLIENT_VERSION
            cachedDeviceId = finalDev
            cachedClientVersion = finalVer
            persistTokens(appCtx, spDcSig)
            return Pair(finalDev, finalVer)
        }
    }

    private fun isSpotifyDomainHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.US)?.trim() ?: return false
        return h == "spotify.com" || h.endsWith(".spotify.com")
    }

    private fun isEssentialWebPlayerHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.US)?.trim() ?: return false
        if (h in BLOCKED_SPOTIFY_ASSET_HOSTS) return false
        if (h.startsWith("image-cdn-")) return false
        return h == "spotify.com" ||
                h.endsWith(".spotify.com") ||
                h == "open.spotifycdn.com" ||
                h.endsWith(".spotifycdn.com")
    }

    private fun isSpotifyDomainUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val uri = Uri.parse(url)
            uri.scheme.equals("https", ignoreCase = true) && isSpotifyDomainHost(uri.host)
        } catch (_: Throwable) {
            false
        }
    }

    private fun shouldBlockOffscreenSubresource(uri: Uri?): Boolean {
        if (uri == null) return true
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return true
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase(Locale.US) ?: return true
        val path = uri.path?.lowercase(Locale.US).orEmpty()

        // Nunca bloquear a página principal ou o endpoint de token
        if (host == "open.spotify.com" && (path.isEmpty() || path == "/" || path.contains("/api/token"))) {
            return false
        }
        if (path.contains("/api/token")) {
            return false
        }

        // Bloquear domínios de terceiros (analytics, telemetria, ads, onetrust, etc.) e CDNs de imagem/fonte
        if (!isEssentialWebPlayerHost(host)) {
            return true
        }

        // Bloquear telemetria interna do Spotify
        if (path.contains("/v1/events") ||
            path.contains("/melody/") ||
            path.contains("/event-sender") ||
            path.contains("/analytics") ||
            path.contains("/telemetry")
        ) {
            return true
        }

        // Bloquear imagens, fontes, CSS e mídia pesada
        for (ext in BLOCKED_EXTENSIONS) {
            if (path.endsWith(ext)) return true
        }

        return false
    }

    private fun createEmpty204Response(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            204,
            "No Content",
            emptyMap(),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private const val TOKEN_INTERCEPT_JS = """
        (function() {
            function reportAppServerConfig() {
                try {
                    if (window.__mwAppConfigSent || !window.__mwSpotifyTokenBridge) return;
                    var el = document.getElementById('appServerConfig');
                    if (el && el.textContent) {
                        var txt = String(el.textContent).trim();
                        if (txt.length > 0) {
                            window.__mwAppConfigSent = true;
                            window.__mwSpotifyTokenBridge.onAppServerConfig(txt);
                        }
                    }
                } catch (e) {}
            }
            reportAppServerConfig();
            if (!window.__mwAppConfigDomHooked) {
                window.__mwAppConfigDomHooked = true;
                try {
                    document.addEventListener('DOMContentLoaded', reportAppServerConfig);
                } catch (e) {}
            }
            if (window.__mwSpotifyTokenHooked) return;
            window.__mwSpotifyTokenHooked = true;
            function reportIfToken(url, text) {
                try {
                    reportAppServerConfig();
                    if (url && String(url).indexOf('/api/token') !== -1 && text && window.__mwSpotifyTokenBridge) {
                        window.__mwSpotifyTokenBridge.onTokenResponse(String(text));
                    }
                } catch (e) {}
            }
            if (window.fetch) {
                var origFetch = window.fetch;
                window.fetch = function(input, init) {
                    var reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                    return origFetch.apply(this, arguments).then(function(resp) {
                        try {
                            var finalUrl = (resp && resp.url) ? resp.url : reqUrl;
                            if (finalUrl && String(finalUrl).indexOf('/api/token') !== -1) {
                                resp.clone().text().then(function(txt) {
                                    reportIfToken(finalUrl, txt);
                                }).catch(function() {});
                            }
                        } catch (e) {}
                        return resp;
                    });
                };
            }
            if (window.XMLHttpRequest) {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__mwReqUrl = url ? String(url) : '';
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    var xhr = this;
                    xhr.addEventListener('load', function() {
                        try {
                            var u = xhr.responseURL || xhr.__mwReqUrl || '';
                            if (u.indexOf('/api/token') !== -1) {
                                reportIfToken(u, xhr.responseText);
                            }
                        } catch (e) {}
                    });
                    return origSend.apply(this, arguments);
                };
            }
        })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    private fun harvestAccessTokenViaWebView(appCtx: Context, spDc: String): HarvestedAccessToken? {
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<HarvestedAccessToken?>(null)
        val currentUrlRef = AtomicReference<String>("")
        val capturedVersionRef = AtomicReference<String?>(null)
        val webViewRef = AtomicReference<WebView?>(null)
        val finished = AtomicBoolean(false)

        val bridge = object {
            @JavascriptInterface
            fun onAppServerConfig(rawB64: String?) {
                if (!isSpotifyDomainUrl(currentUrlRef.get())) return
                val parsed = parseClientVersionFromBase64Config(rawB64)
                if (!parsed.isNullOrEmpty()) {
                    capturedVersionRef.set(parsed)
                }
            }

            @JavascriptInterface
            fun onTokenResponse(rawJson: String?) {
                if (finished.get()) return
                if (!isSpotifyDomainUrl(currentUrlRef.get())) return
                if (rawJson.isNullOrBlank()) return
                try {
                    val obj = JSONObject(rawJson)
                    // Ignorar tokens anônimos e aguardar o token autenticado pelo cookie sp_dc
                    if (obj.optBoolean("isAnonymous", false)) {
                        return
                    }
                    val token = obj.optString("accessToken", "").trim()
                    if (token.isEmpty()) return
                    val expMs = obj.optLong("accessTokenExpirationTimestampMs", 0L)
                        .takeIf { it > System.currentTimeMillis() + 60_000L }
                        ?: (System.currentTimeMillis() + 3_600_000L)
                    val cid = obj.optString("clientId", "").trim().takeIf { it.isNotEmpty() }
                    val capturedVer = capturedVersionRef.get()
                    val capturedDev = extractSpTCookieFromCookieManager()
                    if (finished.compareAndSet(false, true)) {
                        resultRef.set(
                            HarvestedAccessToken(
                                accessToken = token,
                                expiresAtMs = expMs,
                                clientId = cid,
                                clientVersion = capturedVer,
                                deviceId = capturedDev
                            )
                        )
                        latch.countDown()
                    }
                } catch (_: Throwable) {}
            }
        }

        try {
            mainHandler.post {
                try {
                    // Limpa apenas o WebStorage do Spotify para forçar emissão fresca de /api/token
                    try {
                        val storage = WebStorage.getInstance()
                        storage.deleteOrigin("https://open.spotify.com")
                        storage.deleteOrigin("https://accounts.spotify.com")
                    } catch (_: Throwable) {}

                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    val cookieVal = "sp_dc=$spDc; Domain=.spotify.com; Path=/; Secure"
                    cm.setCookie("https://open.spotify.com/", cookieVal)
                    cm.setCookie("https://accounts.spotify.com/", cookieVal)
                    cm.flush()

                    val wv = WebView(appCtx)
                    webViewRef.set(wv)
                    cm.setAcceptThirdPartyCookies(wv, true)
                    wv.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        userAgentString = DESKTOP_CHROME_UA
                        cacheMode = WebSettings.LOAD_DEFAULT
                        loadsImagesAutomatically = false
                        blockNetworkImage = true
                    }

                    wv.addJavascriptInterface(bridge, "__mwSpotifyTokenBridge")
                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request != null && !request.isForMainFrame && shouldBlockOffscreenSubresource(request.url)) {
                                return createEmpty204Response()
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val u = request?.url ?: return true
                            val scheme = u.scheme?.lowercase(Locale.US) ?: ""
                            if (scheme != "https") return true
                            return !isSpotifyDomainHost(u.host)
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            val safeUrl = url.orEmpty()
                            currentUrlRef.set(safeUrl)
                            if (isSpotifyDomainUrl(safeUrl)) {
                                view?.evaluateJavascript(TOKEN_INTERCEPT_JS, null)
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            val safeUrl = url.orEmpty()
                            currentUrlRef.set(safeUrl)
                            if (isSpotifyDomainUrl(safeUrl)) {
                                view?.evaluateJavascript(TOKEN_INTERCEPT_JS, null)
                            }
                        }
                    }

                    currentUrlRef.set("https://open.spotify.com/")
                    wv.loadUrl("https://open.spotify.com/")
                } catch (_: Throwable) {
                    if (finished.compareAndSet(false, true)) {
                        latch.countDown()
                    }
                }
            }

            latch.await(HARVEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        } finally {
            finished.set(true)
            val destroyLatch = CountDownLatch(1)
            mainHandler.post {
                try {
                    webViewRef.getAndSet(null)?.apply {
                        removeJavascriptInterface("__mwSpotifyTokenBridge")
                        stopLoading()
                        webViewClient = WebViewClient()
                        loadUrl("about:blank")
                        destroy()
                    }
                } catch (_: Throwable) {
                } finally {
                    destroyLatch.countDown()
                }
            }
            try {
                destroyLatch.await(1_500L, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {}
        }

        return resultRef.get()
    }
}
