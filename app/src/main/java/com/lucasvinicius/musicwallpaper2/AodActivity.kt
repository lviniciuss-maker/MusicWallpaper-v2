package com.lucasvinicius.musicwallpaper2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs

class AodActivity : AppCompatActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var stageView: AodStageView? = null
    private var aodConfig: AodConfig = AodConfig()
    private var isPreviewTest: Boolean = false
    private var dismissReason: AodTriggerController.DismissReason = AodTriggerController.DismissReason.SYSTEM
    private var hasReportedDismiss: Boolean = false

    private var receiversRegistered: Boolean = false
    private var sensorManager: SensorManager? = null
    private var proximitySensor: Sensor? = null
    private var proximityRegistered: Boolean = false
    private var isProximityNear: Boolean = false

    private lateinit var gestureDetector: GestureDetector

    private val proximityDismissRunnable = Runnable {
        if (isProximityNear && !isPreviewTest && !isFinishing && !isDestroyed) {
            dismissAod(AodTriggerController.DismissReason.POCKET_MODE)
        }
    }

    private val pauseTimeoutRunnable = Runnable {
        if (!isPreviewTest && !isFinishing && !isDestroyed) {
            dismissAod(AodTriggerController.DismissReason.PAUSE_TIMEOUT)
        }
    }

    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (isPreviewTest || !aodConfig.pocketMode) return
            val maxRange = proximitySensor?.maximumRange ?: 5f
            val dist = event.values.firstOrNull() ?: maxRange
            val nearNow = dist < maxRange && dist < 5f
            if (nearNow && !isProximityNear) {
                isProximityNear = true
                mainHandler.removeCallbacks(proximityDismissRunnable)
                mainHandler.postDelayed(proximityDismissRunnable, PROXIMITY_DEBOUNCE_MS)
            } else if (!nearNow) {
                isProximityNear = false
                mainHandler.removeCallbacks(proximityDismissRunnable)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val stateListener: (AodNowPlayingState) -> Unit = { snapshot ->
        stageView?.updateNowPlayingState(snapshot)
        updatePauseTimeout(snapshot.isPlaying)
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
                    handleBatteryUpdate(pct, charging)
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val (pct, charging) = AodPreferences.getBatteryStatus(this@AodActivity)
                    handleBatteryUpdate(pct, charging)
                }
                AodPreferences.ACTION_SETTINGS_UPDATED -> {
                    applyConfigAndBrightness()
                    syncProximitySensor()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isActive = true
        isPreviewTest = intent?.getBooleanExtra(EXTRA_PREVIEW_TEST, false) == true

        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        proximitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)

        val swipeThresholdPx = 110f * resources.displayMetrics.density
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                dismissAod(AodTriggerController.DismissReason.USER_GESTURE)
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val dy = e2.y - e1.y
                val dx = abs(e2.x - e1.x)
                if (dy < -swipeThresholdPx && abs(velocityY) > 500f && abs(dy) > dx * 1.3f) {
                    dismissAod(AodTriggerController.DismissReason.USER_GESTURE)
                    return true
                }
                return false
            }
        })

        val view = AodStageView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
                true
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setSafeInsets(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        stageView = view
        setContentView(view)

        applyConfigAndBrightness()

        if (isPreviewTest) {
            view.showTemporaryTestHint(getString(R.string.aod_test_double_tap_hint), 3_000L)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newTestFlag = intent.getBooleanExtra(EXTRA_PREVIEW_TEST, false)
        if (newTestFlag && !isPreviewTest) {
            isPreviewTest = true
            mainHandler.removeCallbacks(pauseTimeoutRunnable)
            mainHandler.removeCallbacks(proximityDismissRunnable)
            unregisterProximitySensor()
            stageView?.showTemporaryTestHint(getString(R.string.aod_test_double_tap_hint), 3_000L)
        }
    }

    override fun onResume() {
        super.onResume()
        isActive = true
        hideSystemBars()
        applyConfigAndBrightness()

        val (pct, charging) = AodPreferences.getBatteryStatus(this)
        if (!handleBatteryUpdate(pct, charging)) {
            return
        }

        registerAodReceivers()
        syncProximitySensor()
        AodStateBus.addListener(stateListener, emitImmediately = true)
        AodStateBus.syncFromActiveMediaSessionIfNeeded(this, force = false)
        stageView?.setActive(true)
        updatePauseTimeout(AodStateBus.getSnapshot().isPlaying)
    }

    override fun onPause() {
        stageView?.setActive(false)
        AodStateBus.removeListener(stateListener)
        mainHandler.removeCallbacks(pauseTimeoutRunnable)
        mainHandler.removeCallbacks(proximityDismissRunnable)
        unregisterProximitySensor()
        unregisterAodReceivers()
        super.onPause()
    }

    override fun onDestroy() {
        isActive = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stageView?.setActive(false)
        AodStateBus.removeListener(stateListener)
        mainHandler.removeCallbacks(pauseTimeoutRunnable)
        mainHandler.removeCallbacks(proximityDismissRunnable)
        unregisterProximitySensor()
        unregisterAodReceivers()
        reportDismissIfNeeded()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyConfigAndBrightness() {
        val cfg = AodPreferences.loadConfig(this)
        val lyricsCfg = AodPreferences.loadLyricsVisualConfig(this)
        aodConfig = cfg

        window.attributes = window.attributes.apply {
            screenBrightness = AodPreferences.brightnessPercentToWindowBrightness(cfg.brightnessPercent)
        }

        stageView?.apply {
            setPixelShiftEnabled(cfg.pixelShiftEnabled)
            setContentDimFactor(AodPreferences.brightnessPercentToContentDimFactor(cfg.brightnessPercent))
            setLyricsVisualConfig(lyricsCfg)
        }
    }

    private fun handleBatteryUpdate(percent: Int, charging: Boolean): Boolean {
        stageView?.setBatteryStatus(percent, charging)
        stageView?.setRichAnimationsEnabled(charging)

        if (!isPreviewTest) {
            if (AodPreferences.isLowBatteryBlocked(this, aodConfig, percent, charging)) {
                dismissAod(AodTriggerController.DismissReason.LOW_BATTERY)
                return false
            }
            if (aodConfig.triggerMode == AodPreferences.TRIGGER_CHARGING_ONLY && !charging) {
                dismissAod(AodTriggerController.DismissReason.SYSTEM)
                return false
            }
        }
        return true
    }

    private fun updatePauseTimeout(isPlaying: Boolean) {
        mainHandler.removeCallbacks(pauseTimeoutRunnable)
        if (isPreviewTest) return
        if (!isPlaying) {
            val delayMs = aodConfig.pauseTimeoutSec.coerceAtLeast(15) * 1000L
            mainHandler.postDelayed(pauseTimeoutRunnable, delayMs)
        }
    }

    private fun syncProximitySensor() {
        val shouldMonitor = !isPreviewTest && aodConfig.pocketMode && proximitySensor != null
        if (shouldMonitor && !proximityRegistered) {
            isProximityNear = false
            try {
                sensorManager?.registerListener(
                    proximityListener,
                    proximitySensor,
                    SensorManager.SENSOR_DELAY_NORMAL
                )
                proximityRegistered = true
            } catch (_: Throwable) {
                proximityRegistered = false
            }
        } else if (!shouldMonitor) {
            unregisterProximitySensor()
        }
    }

    private fun unregisterProximitySensor() {
        if (proximityRegistered) {
            try {
                sensorManager?.unregisterListener(proximityListener)
            } catch (_: Throwable) {}
            proximityRegistered = false
        }
        isProximityNear = false
        mainHandler.removeCallbacks(proximityDismissRunnable)
    }

    private fun registerAodReceivers() {
        if (receiversRegistered) return
        try {
            val sysFilter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(this, systemReceiver, sysFilter, ContextCompat.RECEIVER_EXPORTED)

            val appFilter = IntentFilter(AodPreferences.ACTION_SETTINGS_UPDATED)
            ContextCompat.registerReceiver(this, systemReceiver, appFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiversRegistered = true
        } catch (_: Throwable) {
            receiversRegistered = false
        }
    }

    private fun unregisterAodReceivers() {
        if (!receiversRegistered) return
        try {
            unregisterReceiver(systemReceiver)
        } catch (_: Throwable) {}
        receiversRegistered = false
    }

    private fun dismissAod(reason: AodTriggerController.DismissReason) {
        dismissReason = reason
        reportDismissIfNeeded()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun reportDismissIfNeeded() {
        if (hasReportedDismiss) return
        hasReportedDismiss = true
        if (!isPreviewTest) {
            AodTriggerController.onAodDismissed(dismissReason)
        }
    }

    companion object {
        const val EXTRA_PREVIEW_TEST = "extra_preview_test"
        private const val PROXIMITY_DEBOUNCE_MS = 300L

        @Volatile
        var isActive: Boolean = false
            private set

        fun createLaunchIntent(context: Context, previewTest: Boolean): Intent {
            return Intent(context, AodActivity::class.java).apply {
                putExtra(EXTRA_PREVIEW_TEST, previewTest)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
        }
    }
}
