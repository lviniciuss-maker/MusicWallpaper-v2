package com.lucasvinicius.musicwallpaper2

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal data class AodTabUiHooks(
    val createCardLayout: () -> LinearLayout,
    val createSectionLabel: (String) -> TextView,
    val createCardDescription: (String) -> TextView,
    val createSecondaryButton: (String) -> Button,
    val createThinDivider: () -> View,
    val createSpacer: (Int) -> View,
    val createSwitchRow: (title: String, desc: String, initialChecked: Boolean, onToggle: (Boolean) -> Unit) -> SwitchRow,
    val createSliderCard: (
        title: String,
        subtitle: String?,
        min: Int,
        max: Int,
        initialValue: Int,
        useCardBackground: Boolean,
        onTouchStart: (() -> Unit)?,
        step: Int,
        valueFormatter: (Int) -> String,
        onValueChanged: (Int, Boolean) -> Unit
    ) -> SliderCard,
    val styleChipPill: (TextView, Boolean) -> Unit,
    val dp: (Int) -> Int,
    val onBrightnessPreviewChanged: (Int) -> Unit,
    val onFocusAodPreview: () -> Unit,
    val onSettingsChanged: () -> Unit,
    val onSuppressNextAutoUpdateCheck: () -> Unit
)

internal object AodTabBuilder {

    fun populate(
        context: Context,
        container: LinearLayout,
        palette: AppPalette,
        prefs: SharedPreferences,
        hooks: AodTabUiHooks
    ) {
        val initialCfg = AodPreferences.loadConfig(prefs)
        var currentLockscreenEnabled = initialCfg.lockscreenEnabled
        var currentTriggerMode = initialCfg.triggerMode
        var currentBrightness = initialCfg.brightnessPercent
        var currentPauseTimeout = initialCfg.pauseTimeoutSec
        var currentPocketMode = initialCfg.pocketMode
        var currentPixelShift = initialCfg.pixelShiftEnabled
        var currentLowBattery = initialCfg.disableLowBattery

        // =========================================================================
        // CARD 1 — AOD SOBRE A TELA DE BLOQUEIO + TESTE + GATILHO + BRILHO + PAUSA
        // =========================================================================
        val mainCard = hooks.createCardLayout()
        mainCard.addView(hooks.createSectionLabel(context.getString(R.string.aod_card_main_title)))

        val mainSwitchRow = hooks.createSwitchRow(
            context.getString(R.string.chk_aod_lockscreen_title),
            context.getString(R.string.chk_aod_lockscreen_desc),
            currentLockscreenEnabled
        ) { newState ->
            currentLockscreenEnabled = newState
            prefs.edit()
                .putBoolean(AodPreferences.KEY_AOD_LOCKSCREEN_ENABLED, newState)
                .apply()
            hooks.onFocusAodPreview()
            hooks.onSettingsChanged()
        }

        val btnTestAod = hooks.createSecondaryButton(context.getString(R.string.btn_aod_test_now)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = hooks.dp(8)
                bottomMargin = hooks.dp(6)
            }
            setOnClickListener {
                hooks.onSuppressNextAutoUpdateCheck()
                try {
                    val intent = AodActivity.createLaunchIntent(context, previewTest = true)
                    context.startActivity(intent)
                } catch (_: Throwable) {
                    Toast.makeText(context, context.getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Gatilho de ativação (2 pílulas)
        val triggerTitleTv = TextView(context).apply {
            text = context.getString(R.string.aod_trigger_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(hooks.dp(2), hooks.dp(8), hooks.dp(2), hooks.dp(6))
        }

        val triggerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val triggerDescTv = TextView(context).apply {
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(hooks.dp(2), hooks.dp(6), hooks.dp(2), hooks.dp(6))
        }

        val triggerOptions = listOf(
            Pair(AodPreferences.TRIGGER_CHARGING_ONLY, context.getString(R.string.aod_trigger_charging)),
            Pair(AodPreferences.TRIGGER_ALWAYS_PLAYING, context.getString(R.string.aod_trigger_always))
        )
        val triggerButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleTriggerButtons(selected: Int) {
            for ((modeId, tv) in triggerButtons) {
                hooks.styleChipPill(tv, modeId == selected)
            }
            triggerDescTv.text = if (selected == AodPreferences.TRIGGER_ALWAYS_PLAYING) {
                context.getString(R.string.aod_trigger_desc_always)
            } else {
                context.getString(R.string.aod_trigger_desc_charging)
            }
        }

        triggerOptions.forEachIndexed { idx, (modeId, label) ->
            val pill = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(hooks.dp(8), hooks.dp(9), hooks.dp(8), hooks.dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < triggerOptions.lastIndex) marginEnd = hooks.dp(8)
                }
                setOnClickListener {
                    hooks.onFocusAodPreview()
                    if (currentTriggerMode != modeId) {
                        currentTriggerMode = modeId
                        prefs.edit()
                            .putInt(AodPreferences.KEY_AOD_TRIGGER_MODE, modeId)
                            .apply()
                        styleTriggerButtons(modeId)
                        hooks.onSettingsChanged()
                    }
                }
            }
            triggerButtons.add(Pair(modeId, pill))
            triggerRow.addView(pill)
        }
        styleTriggerButtons(currentTriggerMode)

        // Slider de brilho do AOD (10% a 100%, padrão 35%)
        val brightnessSlider = hooks.createSliderCard(
            context.getString(R.string.slider_aod_brightness_title),
            context.getString(R.string.slider_aod_brightness_sub),
            10,
            100,
            currentBrightness,
            false,
            { hooks.onFocusAodPreview() },
            1,
            { v -> "${v}%" },
            { value, fromUser ->
                currentBrightness = AodPreferences.sanitizeBrightnessPercent(value)
                hooks.onBrightnessPreviewChanged(currentBrightness)
                if (fromUser) {
                    prefs.edit()
                        .putInt(AodPreferences.KEY_AOD_BRIGHTNESS_PERCENT, currentBrightness)
                        .apply()
                    hooks.onSettingsChanged()
                }
            }
        )

        // Desligar após pausar (3 pílulas: 15s · 30s · 60s)
        val timeoutTitleTv = TextView(context).apply {
            text = context.getString(R.string.aod_pause_timeout_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(hooks.dp(2), hooks.dp(8), hooks.dp(2), hooks.dp(2))
        }

        val timeoutSubTv = TextView(context).apply {
            text = context.getString(R.string.aod_pause_timeout_sub)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(hooks.dp(2), 0, hooks.dp(2), hooks.dp(8))
        }

        val timeoutRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val timeoutOptions = listOf(Pair(15, "15s"), Pair(30, "30s"), Pair(60, "60s"))
        val timeoutButtons = mutableListOf<Pair<Int, TextView>>()

        fun styleTimeoutButtons(selectedSec: Int) {
            for ((sec, tv) in timeoutButtons) {
                hooks.styleChipPill(tv, sec == selectedSec)
            }
        }

        timeoutOptions.forEachIndexed { idx, (sec, label) ->
            val pill = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(hooks.dp(8), hooks.dp(8), hooks.dp(8), hooks.dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < timeoutOptions.lastIndex) marginEnd = hooks.dp(8)
                }
                setOnClickListener {
                    if (currentPauseTimeout != sec) {
                        currentPauseTimeout = sec
                        prefs.edit()
                            .putInt(AodPreferences.KEY_AOD_PAUSE_TIMEOUT_SEC, sec)
                            .apply()
                        styleTimeoutButtons(sec)
                        hooks.onSettingsChanged()
                    }
                }
            }
            timeoutButtons.add(Pair(sec, pill))
            timeoutRow.addView(pill)
        }
        styleTimeoutButtons(currentPauseTimeout)

        mainCard.addView(mainSwitchRow.container)
        mainCard.addView(btnTestAod)
        mainCard.addView(hooks.createThinDivider())
        mainCard.addView(triggerTitleTv)
        mainCard.addView(triggerRow)
        mainCard.addView(triggerDescTv)
        mainCard.addView(hooks.createThinDivider())
        mainCard.addView(brightnessSlider.container)
        mainCard.addView(hooks.createThinDivider())
        mainCard.addView(timeoutTitleTv)
        mainCard.addView(timeoutSubTv)
        mainCard.addView(timeoutRow)

        // =========================================================================
        // CARD 2 — PROTEÇÕES (MODO BOLSO, PIXEL SHIFT, BATERIA BAIXA)
        // =========================================================================
        val protectionsCard = hooks.createCardLayout()
        protectionsCard.addView(hooks.createSectionLabel(context.getString(R.string.aod_card_protections_title)))

        val pocketRow = hooks.createSwitchRow(
            context.getString(R.string.chk_aod_pocket_title),
            context.getString(R.string.chk_aod_pocket_desc),
            currentPocketMode
        ) { newState ->
            currentPocketMode = newState
            prefs.edit()
                .putBoolean(AodPreferences.KEY_AOD_POCKET_MODE, newState)
                .apply()
            hooks.onSettingsChanged()
        }

        val pixelShiftRow = hooks.createSwitchRow(
            context.getString(R.string.chk_aod_pixel_shift_title),
            context.getString(R.string.chk_aod_pixel_shift_desc),
            currentPixelShift
        ) { newState ->
            currentPixelShift = newState
            prefs.edit()
                .putBoolean(AodPreferences.KEY_AOD_PIXEL_SHIFT_ENABLED, newState)
                .apply()
            hooks.onSettingsChanged()
        }

        val lowBatteryRow = hooks.createSwitchRow(
            context.getString(R.string.chk_aod_low_battery_title),
            context.getString(R.string.chk_aod_low_battery_desc),
            currentLowBattery
        ) { newState ->
            currentLowBattery = newState
            prefs.edit()
                .putBoolean(AodPreferences.KEY_AOD_DISABLE_LOW_BATTERY, newState)
                .apply()
            hooks.onSettingsChanged()
        }

        protectionsCard.addView(pocketRow.container)
        protectionsCard.addView(hooks.createThinDivider())
        protectionsCard.addView(pixelShiftRow.container)
        protectionsCard.addView(hooks.createThinDivider())
        protectionsCard.addView(lowBatteryRow.container)

        // =========================================================================
        // CARD 3 — MODO STANDBY / PROTETOR DE TELA NATIVO (DreamService)
        // =========================================================================
        val dreamCard = hooks.createCardLayout()
        dreamCard.addView(hooks.createSectionLabel(context.getString(R.string.aod_card_dream_title)))
        dreamCard.addView(hooks.createCardDescription(context.getString(R.string.aod_card_dream_desc)))

        val btnOpenDreamSettings = hooks.createSecondaryButton(context.getString(R.string.btn_aod_open_dream_settings)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = hooks.dp(10)
            }
            setOnClickListener {
                hooks.onSuppressNextAutoUpdateCheck()
                openDreamSettingsWithFallback(context)
            }
        }
        dreamCard.addView(btnOpenDreamSettings)

        // =========================================================================
        // CARD 4 — PERMISSÕES (HyperOS / MIUI / OneUI / Android)
        // =========================================================================
        val permCard = hooks.createCardLayout()
        permCard.addView(hooks.createSectionLabel(context.getString(R.string.aod_card_permissions_title)))
        permCard.addView(hooks.createCardDescription(context.getString(R.string.aod_card_permissions_desc)))

        val btnOpenPermissions = hooks.createSecondaryButton(context.getString(R.string.btn_aod_open_permissions)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = hooks.dp(10)
            }
            setOnClickListener {
                hooks.onSuppressNextAutoUpdateCheck()
                openRomPermissionsWithFallback(context)
            }
        }
        permCard.addView(btnOpenPermissions)

        container.addView(mainCard)
        container.addView(hooks.createSpacer(10))
        container.addView(protectionsCard)
        container.addView(hooks.createSpacer(10))
        container.addView(dreamCard)
        container.addView(hooks.createSpacer(10))
        container.addView(permCard)
    }

    private fun openDreamSettingsWithFallback(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (_: Throwable) {
            try {
                context.startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Throwable) {
                Toast.makeText(context, context.getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openRomPermissionsWithFallback(context: Context) {
        val pkg = context.packageName
        val miuiAttempts = listOf(
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
                putExtra("extra_pkgname", pkg)
            },
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setComponent(
                    ComponentName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.permissions.AppPermissionsEditorActivity"
                    )
                )
                putExtra("extra_pkgname", pkg)
            },
            Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", pkg)
            }
        )

        for (intent in miuiAttempts) {
            try {
                context.startActivity(intent)
                return
            } catch (_: Throwable) {}
        }

        try {
            val details = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", pkg, null)
            )
            context.startActivity(details)
        } catch (_: Throwable) {
            Toast.makeText(context, context.getString(R.string.toast_error_generic), Toast.LENGTH_SHORT).show()
        }
    }
}
