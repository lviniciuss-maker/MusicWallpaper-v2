package com.lucasvinicius.musicwallpaper2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

internal object AodTriggerController {

    enum class DismissReason {
        NONE,
        USER_GESTURE,
        POCKET_MODE,
        PAUSE_TIMEOUT,
        LOW_BATTERY,
        SYSTEM
    }

    private const val TAG = "AodTriggerController"
    private const val REOPEN_COOLDOWN_MS = 1_500L
    private const val SCREEN_ON_REARM_MIN_MS = 2_500L

    private val lock = Any()
    private val activeAnchors = LinkedHashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var receiverRegistered: Boolean = false

    @Volatile
    private var suppressedUntilRearm: Boolean = false

    @Volatile
    private var sawScreenOffSinceDismiss: Boolean = false

    @Volatile
    private var lastDismissElapsedMs: Long = 0L

    @Volatile
    private var lastDismissReason: DismissReason = DismissReason.NONE

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context?.applicationContext ?: appContext ?: return
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    mainHandler.post { handleScreenOff(ctx) }
                }
                Intent.ACTION_SCREEN_ON -> {
                    mainHandler.post { handleScreenOn() }
                }
                Intent.ACTION_USER_PRESENT -> {
                    mainHandler.post { handleUserPresent() }
                }
            }
        }
    }

    fun attach(context: Context, anchorId: String) {
        val ctx = context.applicationContext
        synchronized(lock) {
            appContext = ctx
            activeAnchors.add(anchorId)
            if (!receiverRegistered) {
                try {
                    val filter = IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                        addAction(Intent.ACTION_USER_PRESENT)
                    }
                    ContextCompat.registerReceiver(
                        ctx,
                        screenReceiver,
                        filter,
                        ContextCompat.RECEIVER_EXPORTED
                    )
                    receiverRegistered = true
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to register screen receiver: ${t.message}")
                }
            }
        }
    }

    fun detach(anchorId: String) {
        synchronized(lock) {
            activeAnchors.remove(anchorId)
            if (activeAnchors.isEmpty() && receiverRegistered) {
                try {
                    appContext?.unregisterReceiver(screenReceiver)
                } catch (_: Throwable) {}
                receiverRegistered = false
            }
        }
    }

    fun onAodDismissed(reason: DismissReason) {
        lastDismissElapsedMs = SystemClock.elapsedRealtime()
        lastDismissReason = reason
        suppressedUntilRearm = true
        sawScreenOffSinceDismiss = false
    }

    private fun handleUserPresent() {
        suppressedUntilRearm = false
        sawScreenOffSinceDismiss = false
        lastDismissReason = DismissReason.NONE
    }

    private fun handleScreenOn() {
        if (AodActivity.isActive) return
        if (!suppressedUntilRearm) return
        val elapsed = SystemClock.elapsedRealtime() - lastDismissElapsedMs
        if (sawScreenOffSinceDismiss && elapsed >= SCREEN_ON_REARM_MIN_MS) {
            suppressedUntilRearm = false
            sawScreenOffSinceDismiss = false
            lastDismissReason = DismissReason.NONE
        }
    }

    private fun handleScreenOff(context: Context) {
        val now = SystemClock.elapsedRealtime()

        // Proteção anti-loop: nunca reabrir após fechamento por gesto, bolso, pausa ou bateria baixa
        // até um ciclo legítimo de desbloqueio ou novo SCREEN_ON pós-apagamento.
        if (suppressedUntilRearm) {
            sawScreenOffSinceDismiss = true
            return
        }
        if (AodActivity.isActive) return
        if (lastDismissElapsedMs > 0L && (now - lastDismissElapsedMs) < REOPEN_COOLDOWN_MS) {
            return
        }

        val config = AodPreferences.loadConfig(context)
        if (!config.lockscreenEnabled) return

        val (batteryPct, isCharging) = AodPreferences.getBatteryStatus(context)
        if (config.triggerMode == AodPreferences.TRIGGER_CHARGING_ONLY && !isCharging) {
            return
        }
        if (AodPreferences.isLowBatteryBlocked(context, config, batteryPct, isCharging)) {
            return
        }
        if (!AodStateBus.hasActiveMusicNow(context)) {
            return
        }

        try {
            val launchIntent = AodActivity.createLaunchIntent(context, previewTest = false)
            context.startActivity(launchIntent)
        } catch (t: Throwable) {
            Log.w(TAG, "Blocked from launching AodActivity in background: ${t.message}")
        }
    }
}
