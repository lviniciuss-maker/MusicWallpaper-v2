package com.lucasvinicius.musicwallpaper2

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.os.BatteryManager
import android.os.PowerManager

internal data class AodConfig(
    val lockscreenEnabled: Boolean = false,
    val triggerMode: Int = AodPreferences.TRIGGER_CHARGING_ONLY,
    val brightnessPercent: Int = AodPreferences.DEFAULT_BRIGHTNESS_PERCENT,
    val pauseTimeoutSec: Int = AodPreferences.DEFAULT_PAUSE_TIMEOUT_SEC,
    val pocketMode: Boolean = true,
    val pixelShiftEnabled: Boolean = true,
    val disableLowBattery: Boolean = true
)

internal data class AodLyricsVisualConfig(
    val layoutLines: Int = 2,
    val syncMode: Int = 0,
    val syllableAnim: Int = 0,
    val offsetMs: Int = 0,
    val romanizeEnabled: Boolean = false,
    val alignment: Int = 1,
    val textSizePercent: Int = 100,
    val widthPercent: Int = 100,
    val fontStyle: Int = 0,
    val glowMode: Int = 0,
    val textColorMode: Int = 0,
    val textColorSpeed: Int = 1,
    val customColors: IntArray = intArrayOf(
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2,
        BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
    ),
    val animationFpsCap: Int = 1
)

internal object AodPreferences {
    const val PREFS_NAME = "wallpaper_prefs"
    const val ACTION_SETTINGS_UPDATED = "com.lucasvinicius.musicwallpaper2.ACTION_SETTINGS_UPDATED"

    const val KEY_AOD_LOCKSCREEN_ENABLED = "aod_lockscreen_enabled"
    const val KEY_AOD_TRIGGER_MODE = "aod_trigger_mode"
    const val KEY_AOD_BRIGHTNESS_PERCENT = "aod_brightness_percent"
    const val KEY_AOD_PAUSE_TIMEOUT_SEC = "aod_pause_timeout_sec"
    const val KEY_AOD_POCKET_MODE = "aod_pocket_mode"
    const val KEY_AOD_PIXEL_SHIFT_ENABLED = "aod_pixel_shift_enabled"
    const val KEY_AOD_DISABLE_LOW_BATTERY = "aod_disable_low_battery"

    const val TRIGGER_CHARGING_ONLY = 0
    const val TRIGGER_ALWAYS_PLAYING = 1

    const val DEFAULT_BRIGHTNESS_PERCENT = 35
    const val DEFAULT_PAUSE_TIMEOUT_SEC = 15
    const val LOW_BATTERY_THRESHOLD_PERCENT = 15

    fun sanitizeTriggerMode(raw: Int): Int = raw.coerceIn(TRIGGER_CHARGING_ONLY, TRIGGER_ALWAYS_PLAYING)

    fun sanitizeBrightnessPercent(raw: Int): Int = raw.coerceIn(10, 100)

    fun sanitizePauseTimeoutSec(raw: Int): Int {
        return when (raw) {
            30 -> 30
            60 -> 60
            else -> 15
        }
    }

    fun loadConfig(prefs: SharedPreferences): AodConfig {
        return AodConfig(
            lockscreenEnabled = prefs.getBoolean(KEY_AOD_LOCKSCREEN_ENABLED, false),
            triggerMode = sanitizeTriggerMode(prefs.getInt(KEY_AOD_TRIGGER_MODE, TRIGGER_CHARGING_ONLY)),
            brightnessPercent = sanitizeBrightnessPercent(prefs.getInt(KEY_AOD_BRIGHTNESS_PERCENT, DEFAULT_BRIGHTNESS_PERCENT)),
            pauseTimeoutSec = sanitizePauseTimeoutSec(prefs.getInt(KEY_AOD_PAUSE_TIMEOUT_SEC, DEFAULT_PAUSE_TIMEOUT_SEC)),
            pocketMode = prefs.getBoolean(KEY_AOD_POCKET_MODE, true),
            pixelShiftEnabled = prefs.getBoolean(KEY_AOD_PIXEL_SHIFT_ENABLED, true),
            disableLowBattery = prefs.getBoolean(KEY_AOD_DISABLE_LOW_BATTERY, true)
        )
    }

    fun loadConfig(context: Context): AodConfig {
        return loadConfig(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }

    fun loadLyricsVisualConfig(prefs: SharedPreferences): AodLyricsVisualConfig {
        BlurVideoWallpaperService.migrateGlowScaleIfNeeded(prefs)
        val c1 = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_1,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_1
        ) or (0xFF shl 24)
        val c2 = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_2,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_2
        ) or (0xFF shl 24)
        val c3 = prefs.getInt(
            BlurVideoWallpaperService.KEY_LYRICS_CUSTOM_COLOR_3,
            BlurVideoWallpaperService.DEFAULT_CUSTOM_TEXT_COLOR_3
        ) or (0xFF shl 24)
        return AodLyricsVisualConfig(
            layoutLines = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_LAYOUT_LINES, 2).let { if (it in 1..3) it else 2 },
            syncMode = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_SYNC_MODE, 0).coerceIn(0, 1),
            syllableAnim = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_SYLLABLE_ANIM, 0).coerceIn(0, 1),
            offsetMs = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_OFFSET_MS, 0).coerceIn(-1500, 1500),
            romanizeEnabled = prefs.getBoolean(BlurVideoWallpaperService.KEY_LYRICS_ROMANIZE, false),
            alignment = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_ALIGNMENT, 1).coerceIn(0, 2),
            textSizePercent = BlurVideoWallpaperService.normalizeTextSizePercent(
                prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_SIZE, 100)
            ),
            widthPercent = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_WIDTH_PERCENT, 100).coerceIn(40, 100),
            fontStyle = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_FONT_STYLE, 0).coerceIn(0, 6),
            glowMode = BlurVideoWallpaperService.resolveLyricsGlowMode(prefs),
            textColorMode = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_MODE, 0).coerceIn(0, 3),
            textColorSpeed = prefs.getInt(BlurVideoWallpaperService.KEY_LYRICS_TEXT_COLOR_SPEED, 1).coerceIn(0, 3),
            customColors = intArrayOf(c1, c2, c3),
            animationFpsCap = prefs.getInt(BlurVideoWallpaperService.KEY_ANIMATION_FPS_CAP, 1).coerceIn(0, 2)
        )
    }

    fun loadLyricsVisualConfig(context: Context): AodLyricsVisualConfig {
        return loadLyricsVisualConfig(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }

    fun brightnessPercentToWindowBrightness(percent: Int): Float {
        val norm = ((sanitizeBrightnessPercent(percent) - 10f) / 90f).coerceIn(0f, 1f)
        return (0.04f + norm * 0.74f).coerceIn(0.04f, 0.78f)
    }

    fun brightnessPercentToContentDimFactor(percent: Int): Float {
        val norm = ((sanitizeBrightnessPercent(percent) - 10f) / 90f).coerceIn(0f, 1f)
        return (0.42f + norm * 0.58f).coerceIn(0.42f, 1.0f)
    }

    fun parseBatteryIntent(intent: Intent?): Pair<Int, Boolean> {
        if (intent == null) return Pair(-1, false)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val isCharging = plugged != 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        return Pair(pct, isCharging)
    }

    fun getBatteryStatus(context: Context): Pair<Int, Boolean> {
        return try {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            parseBatteryIntent(sticky)
        } catch (_: Throwable) {
            Pair(-1, false)
        }
    }

    fun isPowerSaveMode(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Throwable) {
            false
        }
    }

    fun isLowBatteryBlocked(
        context: Context,
        config: AodConfig,
        batteryPercent: Int,
        isCharging: Boolean
    ): Boolean {
        if (!config.disableLowBattery || isCharging) return false
        if (isPowerSaveMode(context)) return true
        return batteryPercent in 0..LOW_BATTERY_THRESHOLD_PERCENT
    }

    fun defaultNeutralColor(): Int = Color.WHITE
}
