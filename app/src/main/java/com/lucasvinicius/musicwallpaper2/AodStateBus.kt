package com.lucasvinicius.musicwallpaper2

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

internal data class AodNowPlayingState(
    val trackKey: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val positionTimestampElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val lyricsOffsetMs: Int = 0,
    val lines: List<LyricLine> = emptyList(),
    val isWordSynced: Boolean = false,
    val vibrantHaloColor: Int = BlurVideoWallpaperService.DEFAULT_VIBRANT_HALO_COLOR,
    val text3Colors: IntArray = BlurVideoWallpaperService.defaultText3ColorsCopy(),
    val updatedAtElapsedMs: Long = 0L
) {
    fun estimatedPositionMs(
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        overrideOffsetMs: Int? = null
    ): Long {
        val offset = overrideOffsetMs ?: lyricsOffsetMs
        val base = if (isPlaying && positionTimestampElapsedMs > 0L && nowElapsedMs >= positionTimestampElapsedMs) {
            val dt = (nowElapsedMs - positionTimestampElapsedMs).coerceIn(0L, 600_000L)
            positionMs + (dt * playbackSpeed).toLong()
        } else {
            positionMs
        }
        return (base + offset.toLong()).coerceAtLeast(0L)
    }
}

internal object AodStateBus {

    private val listeners = CopyOnWriteArraySet<(AodNowPlayingState) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentState: AodNowPlayingState = AodNowPlayingState()

    @Volatile
    private var wallpaperEngineActive: Boolean = false

    @Volatile
    private var fallbackGen: Int = 0

    @Volatile
    private var fallbackRomanizeGen: Int = 0

    private val fallbackCacheLock = Any()
    private var fallbackLyricsEngine: LyricsEngine? = null
    private var fallbackRomanizer: LyricsRomanizer? = null

    private var fallbackSessionManager: MediaSessionManager? = null
    private var fallbackAppContext: Context? = null
    private val fallbackCallbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var fallbackSessionListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var isFallbackSessionAttached: Boolean = false

    fun setWallpaperEngineActive(active: Boolean) {
        wallpaperEngineActive = active
        if (active) {
            detachFallbackMediaMonitor()
        }
    }

    fun isWallpaperEngineActive(): Boolean = wallpaperEngineActive

    fun hasActiveObservers(): Boolean = listeners.isNotEmpty()

    fun getSnapshot(): AodNowPlayingState = currentState

    fun publish(state: AodNowPlayingState) {
        val safeColors = if (state.text3Colors.size >= 3) {
            intArrayOf(state.text3Colors[0], state.text3Colors[1], state.text3Colors[2])
        } else {
            BlurVideoWallpaperService.defaultText3ColorsCopy()
        }
        val normalized = state.copy(
            text3Colors = safeColors,
            updatedAtElapsedMs = if (state.updatedAtElapsedMs > 0L) {
                state.updatedAtElapsedMs
            } else {
                SystemClock.elapsedRealtime()
            }
        )
        currentState = normalized
        if (listeners.isEmpty()) return

        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatchToListeners(normalized)
        } else {
            mainHandler.post {
                if (listeners.isNotEmpty()) {
                    dispatchToListeners(currentState)
                }
            }
        }
    }

    private fun dispatchToListeners(snapshot: AodNowPlayingState) {
        for (listener in listeners) {
            try {
                listener(snapshot)
            } catch (_: Throwable) {}
        }
    }

    fun addListener(listener: (AodNowPlayingState) -> Unit, emitImmediately: Boolean = true) {
        listeners.add(listener)
        if (emitImmediately) {
            val snap = currentState
            if (Looper.myLooper() == Looper.getMainLooper()) {
                try {
                    listener(snap)
                } catch (_: Throwable) {}
            } else {
                mainHandler.post {
                    if (listener in listeners) {
                        try {
                            listener(currentState)
                        } catch (_: Throwable) {}
                    }
                }
            }
        }
    }

    fun removeListener(listener: (AodNowPlayingState) -> Unit) {
        listeners.remove(listener)
        if (listeners.isEmpty()) {
            detachFallbackMediaMonitor()
        }
    }

    fun hasActiveMusicNow(context: Context): Boolean {
        val snap = currentState
        if (wallpaperEngineActive && snap.isPlaying && snap.trackKey.isNotEmpty()) {
            return true
        }
        val activeController = findActivePlayingController(context)
        if (activeController != null) return true
        return snap.isPlaying && snap.trackKey.isNotEmpty() &&
                (SystemClock.elapsedRealtime() - snap.updatedAtElapsedMs) < 3_000L
    }

    fun syncFromActiveMediaSessionIfNeeded(context: Context, force: Boolean = false) {
        val appCtx = context.applicationContext
        val snap = currentState
        val isStale = (SystemClock.elapsedRealtime() - snap.updatedAtElapsedMs) > 2_500L
        if (!force && wallpaperEngineActive && snap.trackKey.isNotEmpty() && !isStale) {
            return
        }
        if (!wallpaperEngineActive) {
            attachFallbackMediaMonitor(appCtx)
        }
        refreshFromMediaSession(appCtx)
    }

    private fun attachFallbackMediaMonitor(appCtx: Context) {
        if (isFallbackSessionAttached || wallpaperEngineActive) return
        mainHandler.post {
            if (isFallbackSessionAttached || wallpaperEngineActive || listeners.isEmpty()) return@post
            try {
                val componentName = ComponentName(appCtx, MusicNotificationListener::class.java)
                val mgr = appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return@post
                fallbackAppContext = appCtx
                fallbackSessionManager = mgr
                val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
                    registerFallbackControllerCallbacks(appCtx, controllers)
                    refreshFromMediaSession(appCtx)
                }
                fallbackSessionListener = listener
                mgr.addOnActiveSessionsChangedListener(listener, componentName, mainHandler)
                val controllers = mgr.getActiveSessions(componentName)
                registerFallbackControllerCallbacks(appCtx, controllers)
                isFallbackSessionAttached = true
            } catch (_: Throwable) {
                isFallbackSessionAttached = false
            }
        }
    }

    private fun registerFallbackControllerCallbacks(appCtx: Context, controllers: List<MediaController>?) {
        clearFallbackControllerCallbacks()
        if (controllers.isNullOrEmpty()) return
        for (controller in controllers) {
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    refreshFromMediaSession(appCtx)
                }
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    refreshFromMediaSession(appCtx)
                }
            }
            try {
                controller.registerCallback(cb, mainHandler)
                fallbackCallbacks[controller] = cb
            } catch (_: Throwable) {}
        }
    }

    private fun clearFallbackControllerCallbacks() {
        for ((controller, cb) in fallbackCallbacks) {
            try {
                controller.unregisterCallback(cb)
            } catch (_: Throwable) {}
        }
        fallbackCallbacks.clear()
    }

    private fun detachFallbackMediaMonitor() {
        mainHandler.post {
            try {
                fallbackSessionListener?.let { fallbackSessionManager?.removeOnActiveSessionsChangedListener(it) }
            } catch (_: Throwable) {}
            fallbackSessionListener = null
            clearFallbackControllerCallbacks()
            fallbackSessionManager = null
            isFallbackSessionAttached = false
        }
    }

    private fun isActivePlaybackState(state: Int?): Boolean {
        return state == PlaybackState.STATE_PLAYING ||
                state == PlaybackState.STATE_BUFFERING ||
                state == PlaybackState.STATE_FAST_FORWARDING ||
                state == PlaybackState.STATE_SKIPPING_TO_NEXT ||
                state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
                state == PlaybackState.STATE_CONNECTING
    }

    private fun findActivePlayingController(context: Context): MediaController? {
        return try {
            val prefs = context.getSharedPreferences(AodPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            val excluded = prefs.getStringSet("excluded_packages", emptySet()) ?: emptySet()
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
            val componentName = ComponentName(context, MusicNotificationListener::class.java)
            val controllers = mgr.getActiveSessions(componentName)
            controllers.firstOrNull {
                it.packageName !in excluded && isActivePlaybackState(it.playbackState?.state)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureFallbackEngines(appCtx: Context): Pair<LyricsEngine, LyricsRomanizer> {
        synchronized(fallbackCacheLock) {
            val dirProvider = {
                val dir = File(appCtx.cacheDir, "artwork_cache")
                if (!dir.exists()) dir.mkdirs()
                dir
            }
            val le = fallbackLyricsEngine ?: LyricsEngine(dirProvider, fallbackCacheLock).also {
                fallbackLyricsEngine = it
            }
            val lr = fallbackRomanizer ?: LyricsRomanizer(dirProvider, fallbackCacheLock).also {
                fallbackRomanizer = it
            }
            return Pair(le, lr)
        }
    }

    private fun isDeviceOffline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val network = cm.activeNetwork ?: return true
            val caps = cm.getNetworkCapabilities(network) ?: return true
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshFromMediaSession(appCtx: Context) {
        val prefs = appCtx.getSharedPreferences(AodPreferences.PREFS_NAME, Context.MODE_PRIVATE)
        val lyricsCfg = AodPreferences.loadLyricsVisualConfig(prefs)
        val controller = findActivePlayingController(appCtx)
        val prev = currentState

        if (controller == null) {
            if (prev.isPlaying) {
                val now = SystemClock.elapsedRealtime()
                publish(
                    prev.copy(
                        isPlaying = false,
                        positionMs = prev.estimatedPositionMs(now, overrideOffsetMs = 0),
                        positionTimestampElapsedMs = now,
                        updatedAtElapsedMs = now
                    )
                )
            }
            return
        }

        val metadata = controller.metadata ?: return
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
        if (artist.isEmpty() && title.isEmpty()) return

        val trackKey = "$artist|$album|$title"
        val durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val pb = controller.playbackState
        val now = SystemClock.elapsedRealtime()
        val isPlaying = pb?.state == PlaybackState.STATE_PLAYING
        val speed = pb?.playbackSpeed?.takeIf { it > 0.05f && it <= 4.0f } ?: 1.0f
        val rawPos = pb?.position?.coerceAtLeast(0L) ?: 0L
        val lastUpdate = pb?.lastPositionUpdateTime ?: 0L
        val posMs = if (isPlaying && lastUpdate > 0L && now >= lastUpdate) {
            rawPos + ((now - lastUpdate).coerceIn(0L, 120_000L) * speed).toLong()
        } else {
            rawPos
        }.coerceAtLeast(0L)

        val sameTrack = (trackKey == prev.trackKey)
        val bmp = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val haloColor = if (!sameTrack && bmp != null) {
            BlurVideoWallpaperService.extractVibrantHaloColorFromBitmap(bmp)
        } else if (sameTrack) {
            prev.vibrantHaloColor
        } else {
            BlurVideoWallpaperService.DEFAULT_VIBRANT_HALO_COLOR
        }
        val text3 = if (!sameTrack && bmp != null) {
            BlurVideoWallpaperService.extractText3ColorPaletteFromBitmap(bmp)
        } else if (sameTrack) {
            prev.text3Colors
        } else {
            BlurVideoWallpaperService.defaultText3ColorsCopy()
        }

        val keepLines = if (sameTrack) prev.lines else emptyList()
        val keepWordSynced = if (sameTrack) prev.isWordSynced else false

        publish(
            AodNowPlayingState(
                trackKey = trackKey,
                title = title,
                artist = artist,
                album = album,
                packageName = controller.packageName ?: "",
                isPlaying = isPlaying,
                positionMs = posMs,
                positionTimestampElapsedMs = now,
                playbackSpeed = speed,
                lyricsOffsetMs = lyricsCfg.offsetMs,
                lines = keepLines,
                isWordSynced = keepWordSynced,
                vibrantHaloColor = haloColor,
                text3Colors = text3,
                updatedAtElapsedMs = now
            )
        )

        val searchMode = if (prefs.contains("search_mode")) {
            prefs.getInt("search_mode", 0).coerceIn(0, 2)
        } else if (prefs.getBoolean("offline_only_mode", false)) {
            2
        } else {
            0
        }
        val offlineOnly = (searchMode == 2)

        if (!sameTrack || (keepLines.isEmpty() && !wallpaperEngineActive)) {
            if (offlineOnly || isDeviceOffline(appCtx)) return
            val (le, lr) = ensureFallbackEngines(appCtx)
            val net = object : ArtworkNetworkPolicy {
                override fun isDeviceOffline(): Boolean = isDeviceOffline(appCtx)
                override fun getNetworkTimeoutMs(defaultMs: Int): Int = defaultMs.coerceAtMost(5000)
                override fun onHttpResponse() = Unit
            }
            val gen = ++fallbackGen
            val ramEntry = le.getFromRam(trackKey)
            if (ramEntry != null) {
                applyFallbackLyrics(appCtx, trackKey, ramEntry, lr, lyricsCfg.romanizeEnabled, net)
                return
            }
            le.fetchLyricsAsync(
                trackKey = trackKey,
                artist = artist,
                album = album,
                title = title,
                durationMs = durationMs,
                net = net,
                isStillCurrent = { gen == fallbackGen && currentState.trackKey == trackKey },
                onResult = { entry ->
                    mainHandler.post {
                        if (gen == fallbackGen && currentState.trackKey == trackKey) {
                            applyFallbackLyrics(appCtx, trackKey, entry, lr, lyricsCfg.romanizeEnabled, net)
                        }
                    }
                }
            )
        }
    }

    private fun applyFallbackLyrics(
        appCtx: Context,
        trackKey: String,
        rawEntry: CachedLyricsEntry,
        romanizer: LyricsRomanizer,
        romanizeEnabled: Boolean,
        net: ArtworkNetworkPolicy
    ) {
        val romGen = ++fallbackRomanizeGen
        val immediate = if (romanizeEnabled && rawEntry.hasLyrics && rawEntry.lines.isNotEmpty()) {
            romanizer.romanizeImmediate(trackKey, rawEntry)
        } else {
            RomanizeImmediateResult(rawEntry, needsOnlineKanji = false, appliedRomanization = false)
        }
        val snap = currentState
        if (snap.trackKey != trackKey) return
        publish(
            snap.copy(
                lines = immediate.entry.lines,
                isWordSynced = immediate.entry.isWordSynced
            )
        )
        if (immediate.needsOnlineKanji && !isDeviceOffline(appCtx)) {
            romanizer.fetchJapaneseKanjiRomanizationAsync(
                trackKey = trackKey,
                rawEntry = rawEntry,
                net = net,
                isStillCurrent = { romGen == fallbackRomanizeGen && currentState.trackKey == trackKey },
                onComplete = { updated ->
                    mainHandler.post {
                        val cur = currentState
                        if (romGen == fallbackRomanizeGen && cur.trackKey == trackKey) {
                            publish(
                                cur.copy(
                                    lines = updated.lines,
                                    isWordSynced = updated.isWordSynced
                                )
                            )
                        }
                    }
                }
            )
        }
    }
}
