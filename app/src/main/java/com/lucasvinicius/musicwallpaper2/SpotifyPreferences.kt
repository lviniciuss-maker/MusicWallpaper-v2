package com.lucasvinicius.musicwallpaper2

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage

internal object SpotifyPreferences {
    const val PREFS_WALLPAPER = "wallpaper_prefs"
    const val PREFS_SPOTIFY_AUTH = "spotify_auth_prefs"

    const val KEY_SPOTIFY_CANVAS_ENABLED = "spotify_canvas_enabled"
    const val KEY_SPOTIFY_CANVAS_PRIORITY = "spotify_canvas_priority"
    private const val KEY_SPOTIFY_SP_DC = "spotify_sp_dc"

    const val PRIORITY_FALLBACK = 0
    const val PRIORITY_PRIORITIZE_SPOTIFY = 1

    private val SPOTIFY_COOKIE_URLS = listOf(
        "https://open.spotify.com",
        "https://accounts.spotify.com",
        "https://www.spotify.com",
        "https://spotify.com"
    )

    private val KNOWN_SPOTIFY_COOKIE_NAMES = listOf(
        "sp_dc",
        "sp_key",
        "sp_t",
        "sp_landing",
        "sp_m",
        "sp_ab",
        "sp_new",
        "__Host-sp_csrf_sid",
        "__Host-device_id",
        "remember"
    )

    fun sanitizePriority(raw: Int): Int = raw.coerceIn(PRIORITY_FALLBACK, PRIORITY_PRIORITIZE_SPOTIFY)

    fun sanitizeSpDcCookie(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw
            .replace("\r", "")
            .replace("\n", "")
            .trim()
        // Caso o usuário cole o header inteiro "Cookie: ... sp_dc=VALOR; ..."
        val spDcMatch = Regex("""(?i)\bsp_dc\s*=\s*([^;\s"']+)""").find(cleaned)
        if (spDcMatch != null) {
            cleaned = spDcMatch.groupValues[1].trim()
        } else {
            if (cleaned.contains(";")) {
                cleaned = cleaned.substringBefore(";").trim()
            }
            cleaned = cleaned.trim('"', '\'', ' ')
        }
        if (cleaned.length < 16 || cleaned.any { it.isWhitespace() || it.code < 0x21 || it.code > 0x7E }) {
            return ""
        }
        return cleaned
    }

    internal fun authPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_SPOTIFY_AUTH, Context.MODE_PRIVATE)
    }

    private fun wallpaperPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_WALLPAPER, Context.MODE_PRIVATE)
    }

    fun isCanvasEnabled(context: Context): Boolean {
        return wallpaperPrefs(context).getBoolean(KEY_SPOTIFY_CANVAS_ENABLED, false)
    }

    fun isCanvasEnabled(prefs: SharedPreferences): Boolean {
        return prefs.getBoolean(KEY_SPOTIFY_CANVAS_ENABLED, false)
    }

    fun getCanvasPriority(context: Context): Int {
        return sanitizePriority(wallpaperPrefs(context).getInt(KEY_SPOTIFY_CANVAS_PRIORITY, PRIORITY_FALLBACK))
    }

    fun getCanvasPriority(prefs: SharedPreferences): Int {
        return sanitizePriority(prefs.getInt(KEY_SPOTIFY_CANVAS_PRIORITY, PRIORITY_FALLBACK))
    }

    fun getSpDcCookie(context: Context): String {
        return authPrefs(context).getString(KEY_SPOTIFY_SP_DC, "")?.trim().orEmpty()
    }

    fun hasSpDcCookie(context: Context): Boolean {
        return getSpDcCookie(context).isNotEmpty()
    }

    fun getSpDcSignature(context: Context): Int {
        val v = getSpDcCookie(context)
        return if (v.isEmpty()) 0 else v.hashCode()
    }

    fun saveSpDcCookie(context: Context, rawValue: String?): Boolean {
        val sanitized = sanitizeSpDcCookie(rawValue)
        if (sanitized.isEmpty()) return false
        val appCtx = context.applicationContext
        authPrefs(appCtx).edit().putString(KEY_SPOTIFY_SP_DC, sanitized).apply()
        SpotifyTokenManager.invalidate(appCtx)
        SpotifyCanvasClient.clearCache(appCtx)
        return true
    }

    fun clearSpDcCookie(context: Context) {
        authPrefs(context).edit().remove(KEY_SPOTIFY_SP_DC).apply()
    }

    fun clearSpotifyWebSession(context: Context) {
        val appCtx = context.applicationContext
        clearSpDcCookie(appCtx)
        SpotifyTokenManager.invalidate(appCtx)
        SpotifyCanvasClient.clearCache(appCtx)

        val cleanupTask = Runnable {
            try {
                val cm = CookieManager.getInstance()
                val cookieNames = LinkedHashSet<String>(KNOWN_SPOTIFY_COOKIE_NAMES)
                for (url in SPOTIFY_COOKIE_URLS) {
                    val existing = cm.getCookie(url)
                    if (!existing.isNullOrBlank()) {
                        existing.split(";").forEach { part ->
                            val name = part.substringBefore("=").trim()
                            if (name.isNotEmpty()) cookieNames.add(name)
                        }
                    }
                }
                val expiredSuffixHost = "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure"
                val expiredSuffixDomain = "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Domain=.spotify.com; Path=/; Secure"
                for (url in SPOTIFY_COOKIE_URLS) {
                    for (name in cookieNames) {
                        cm.setCookie(url, "$name$expiredSuffixHost")
                        cm.setCookie(url, "$name$expiredSuffixDomain")
                    }
                }
                cm.flush()
            } catch (_: Throwable) {}

            try {
                val storage = WebStorage.getInstance()
                for (origin in SPOTIFY_COOKIE_URLS) {
                    storage.deleteOrigin(origin)
                }
            } catch (_: Throwable) {}
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanupTask.run()
        } else {
            Handler(Looper.getMainLooper()).post(cleanupTask)
        }
    }
}
