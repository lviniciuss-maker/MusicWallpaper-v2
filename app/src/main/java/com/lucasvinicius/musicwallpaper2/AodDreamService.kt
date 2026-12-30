package com.lucasvinicius.musicwallpaper2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.service.dreams.DreamService
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class AodDreamService : DreamService() {

    private var stageView: AodStageView? = null
    private var receiversRegistered: Boolean = false

    private val stateListener: (AodNowPlayingState) -> Unit = { snapshot ->
        stageView?.updateNowPlayingState(snapshot)
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val view = stageView ?: return
            when (intent?.action) {
                Intent.ACTION_TIME_TICK,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED -> {
                    view.refreshClock()
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    val (pct, charging) = AodPreferences.parseBatteryIntent(intent)
                    view.setBatteryStatus(pct, charging)
                    view.setRichAnimationsEnabled(charging)
                }
                AodPreferences.ACTION_SETTINGS_UPDATED -> {
                    applyPreferencesToStage()
                }
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false

        window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            win.attributes = win.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            WindowCompat.setDecorFitsSystemWindows(win, false)
            val controller = WindowInsetsControllerCompat(win, win.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }

        val view = AodStageView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setSafeInsets(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        stageView = view
        setContentView(view)
        applyPreferencesToStage()
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        applyPreferencesToStage()

        val (pct, charging) = AodPreferences.getBatteryStatus(this)
        stageView?.setBatteryStatus(pct, charging)
        stageView?.setRichAnimationsEnabled(charging)

        registerDreamReceivers()
        AodStateBus.addListener(stateListener, emitImmediately = true)
        AodStateBus.syncFromActiveMediaSessionIfNeeded(this, force = false)
        stageView?.setActive(true)
    }

    override fun onDreamingStopped() {
        stageView?.setActive(false)
        AodStateBus.removeListener(stateListener)
        unregisterDreamReceivers()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        stageView?.setActive(false)
        AodStateBus.removeListener(stateListener)
        unregisterDreamReceivers()
        stageView = null
        super.onDetachedFromWindow()
    }

    private fun applyPreferencesToStage() {
        val view = stageView ?: return
        val cfg = AodPreferences.loadConfig(this)
        val lyricsCfg = AodPreferences.loadLyricsVisualConfig(this)
        view.setPixelShiftEnabled(cfg.pixelShiftEnabled)
        view.setContentDimFactor(AodPreferences.brightnessPercentToContentDimFactor(cfg.brightnessPercent))
        view.setLyricsVisualConfig(lyricsCfg)
        window?.let { win ->
            win.attributes = win.attributes.apply {
                screenBrightness = AodPreferences.brightnessPercentToWindowBrightness(cfg.brightnessPercent)
            }
        }
    }

    private fun registerDreamReceivers() {
        if (receiversRegistered) return
        try {
            val sysFilter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            ContextCompat.registerReceiver(this, systemReceiver, sysFilter, ContextCompat.RECEIVER_EXPORTED)

            val appFilter = IntentFilter(AodPreferences.ACTION_SETTINGS_UPDATED)
            ContextCompat.registerReceiver(this, systemReceiver, appFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiversRegistered = true
        } catch (_: Throwable) {
            receiversRegistered = false
        }
    }

    private fun unregisterDreamReceivers() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(systemReceiver)
        } catch (_: Throwable) {}
        receiversRegistered = false
    }
}
