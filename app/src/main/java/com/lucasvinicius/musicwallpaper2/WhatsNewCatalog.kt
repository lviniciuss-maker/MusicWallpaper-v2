package com.lucasvinicius.musicwallpaper2

import android.content.Context
import android.content.SharedPreferences

internal data class WhatsNewBadge(
    val id: String,
    val introducedVersionCode: Int,
    val tabId: String,
    val accordionId: String? = null
)

internal data class WhatsNewHighlight(
    val badgeId: String,
    val introducedVersionCode: Int,
    val titleRes: Int,
    val summaryRes: Int,
    val targetTabId: String,
    val targetSectionTag: String? = null
)

internal object WhatsNewCatalog {

    const val CURRENT_RELEASE_VERSION_CODE = 39

    const val TAB_LOCK = "lock"
    const val TAB_HOME = "home"
    const val TAB_MEDIA = "media"
    const val TAB_SYSTEM = "system"
    const val TAB_AOD = "aod"

    val TAB_ORDER: List<String> = listOf(
        TAB_LOCK,
        TAB_HOME,
        TAB_MEDIA,
        TAB_SYSTEM,
        TAB_AOD
    )

    const val BADGE_V50_AOD = "v50_aod"
    const val BADGE_V50_SPOTIFY_CANVAS = "v50_spotify_canvas"

    const val TARGET_AOD_MAIN_CARD = "aod_main_card"
    const val TARGET_SPOTIFY_CANVAS_CARD = "spotify_canvas_card"

    val badges: List<WhatsNewBadge> = listOf(
        WhatsNewBadge(
            id = BADGE_V50_AOD,
            introducedVersionCode = 39,
            tabId = TAB_AOD,
            accordionId = null
        ),
        WhatsNewBadge(
            id = BADGE_V50_SPOTIFY_CANVAS,
            introducedVersionCode = 39,
            tabId = TAB_MEDIA,
            accordionId = null
        )
    )

    val highlights: List<WhatsNewHighlight> = listOf(
        WhatsNewHighlight(
            badgeId = BADGE_V50_AOD,
            introducedVersionCode = 39,
            titleRes = R.string.whats_new_v50_aod_title,
            summaryRes = R.string.whats_new_v50_aod_summary,
            targetTabId = TAB_AOD,
            targetSectionTag = TARGET_AOD_MAIN_CARD
        ),
        WhatsNewHighlight(
            badgeId = BADGE_V50_SPOTIFY_CANVAS,
            introducedVersionCode = 39,
            titleRes = R.string.whats_new_v50_spotify_canvas_title,
            summaryRes = R.string.whats_new_v50_spotify_canvas_summary,
            targetTabId = TAB_MEDIA,
            targetSectionTag = TARGET_SPOTIFY_CANVAS_CARD
        )
    )

    fun tabIndexForId(tabId: String): Int {
        val idx = TAB_ORDER.indexOf(tabId)
        return if (idx >= 0) idx else 0
    }

    fun badgeById(badgeId: String): WhatsNewBadge? {
        return badges.firstOrNull { it.id == badgeId }
    }

    fun highlightsForDialog(baselineVc: Int, currentVc: Int, isManualReopen: Boolean): List<WhatsNewHighlight> {
        if (!isManualReopen) {
            val delta = highlights.filter { it.introducedVersionCode in (baselineVc + 1)..currentVc }
            if (delta.isNotEmpty()) return delta
        }
        val latestVc = highlights.maxOfOrNull { it.introducedVersionCode } ?: currentVc
        val latestRelease = highlights.filter { it.introducedVersionCode == latestVc }
        return if (latestRelease.isNotEmpty()) latestRelease else highlights
    }
}

internal object WhatsNewStore {

    const val KEY_LAST_SEEN_VC = "whats_new_last_seen_vc"
    const val KEY_BASELINE_VC = "whats_new_baseline_vc"
    const val KEY_SEEN_BADGES = "whats_new_seen_badges"

    private const val LEGACY_V43_VERSION_CODE = 38

    @Volatile
    private var cachedCurrentVersionCode: Int = WhatsNewCatalog.CURRENT_RELEASE_VERSION_CODE

    fun resolveCurrentVersionCode(context: Context): Int {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.longVersionCode.toInt().coerceAtLeast(1)
        } catch (_: Throwable) {
            WhatsNewCatalog.CURRENT_RELEASE_VERSION_CODE
        }
    }

    /**
     * Deve ser chamado no início de MainActivity.onCreate(), ANTES de qualquer migração gravar
     * preferências, para diferenciar com segurança instalação limpa vs. atualização real.
     * Retorna true se o diálogo "Novidades da versão" deve abrir automaticamente nesta entrada.
     */
    fun initialize(context: Context, prefs: SharedPreferences): Boolean {
        val currentVc = resolveCurrentVersionCode(context)
        cachedCurrentVersionCode = currentVc

        if (!prefs.contains(KEY_LAST_SEEN_VC)) {
            val hasPriorAppPrefs = prefs.all.keys.any { !it.startsWith("whats_new_") }
            if (!hasPriorAppPrefs) {
                // Instalação limpa: marca versão atual e todos os badges como vistos (sem diálogo nem pontinhos)
                val allCurrentIds = WhatsNewCatalog.badges
                    .filter { it.introducedVersionCode <= currentVc }
                    .map { it.id }
                    .toSet()
                prefs.edit()
                    .putInt(KEY_LAST_SEEN_VC, currentVc)
                    .putInt(KEY_BASELINE_VC, currentVc)
                    .putStringSet(KEY_SEEN_BADGES, allCurrentIds)
                    .apply()
                return false
            }

            // Atualização vindo de versão anterior (ex.: v4.3, versionCode = 38) sem whats_new_last_seen_vc
            val assumedPrevVc = LEGACY_V43_VERSION_CODE.coerceAtMost((currentVc - 1).coerceAtLeast(0))
            val baseline = if (prefs.contains(KEY_BASELINE_VC)) {
                prefs.getInt(KEY_BASELINE_VC, assumedPrevVc)
            } else {
                prefs.edit().putInt(KEY_BASELINE_VC, assumedPrevVc).apply()
                assumedPrevVc
            }
            return baseline < currentVc && hasHighlightsAfter(baseline, currentVc)
        }

        val lastSeenVc = prefs.getInt(KEY_LAST_SEEN_VC, currentVc)
        if (lastSeenVc < currentVc) {
            prefs.edit().putInt(KEY_BASELINE_VC, lastSeenVc).apply()
            return hasHighlightsAfter(lastSeenVc, currentVc)
        }

        if (!prefs.contains(KEY_BASELINE_VC)) {
            prefs.edit().putInt(KEY_BASELINE_VC, currentVc).apply()
        }
        return false
    }

    private fun hasHighlightsAfter(previousVc: Int, currentVc: Int): Boolean {
        return WhatsNewCatalog.highlights.any {
            it.introducedVersionCode > previousVc && it.introducedVersionCode <= currentVc
        }
    }

    fun getBaselineVersionCode(prefs: SharedPreferences): Int {
        return prefs.getInt(KEY_BASELINE_VC, cachedCurrentVersionCode)
    }

    fun markDialogSeen(context: Context, prefs: SharedPreferences) {
        val currentVc = resolveCurrentVersionCode(context)
        cachedCurrentVersionCode = currentVc
        prefs.edit().putInt(KEY_LAST_SEEN_VC, currentVc).apply()
    }

    fun isBadgeVisible(prefs: SharedPreferences, badgeId: String): Boolean {
        val badge = WhatsNewCatalog.badgeById(badgeId) ?: return false
        val currentVc = cachedCurrentVersionCode
        val baselineVc = prefs.getInt(KEY_BASELINE_VC, currentVc)
        if (badge.introducedVersionCode <= baselineVc || badge.introducedVersionCode > currentVc) {
            return false
        }
        val seen = prefs.getStringSet(KEY_SEEN_BADGES, emptySet()) ?: emptySet()
        return badge.id !in seen
    }

    fun hasUnseenInTab(prefs: SharedPreferences, tabId: String): Boolean {
        return WhatsNewCatalog.badges.any { it.tabId == tabId && isBadgeVisible(prefs, it.id) }
    }

    fun hasUnseenInAccordion(prefs: SharedPreferences, accordionId: String): Boolean {
        return WhatsNewCatalog.badges.any { it.accordionId == accordionId && isBadgeVisible(prefs, it.id) }
    }

    fun markBadgeSeen(prefs: SharedPreferences, badgeId: String): Boolean {
        val existing = prefs.getStringSet(KEY_SEEN_BADGES, emptySet()) ?: emptySet()
        if (badgeId in existing) return false
        val updated = HashSet<String>(existing.size + 1).apply {
            addAll(existing)
            add(badgeId)
        }
        prefs.edit().putStringSet(KEY_SEEN_BADGES, updated).apply()
        return true
    }

    fun markAllSeen(context: Context, prefs: SharedPreferences) {
        val currentVc = resolveCurrentVersionCode(context)
        cachedCurrentVersionCode = currentVc
        val existing = prefs.getStringSet(KEY_SEEN_BADGES, emptySet()) ?: emptySet()
        val updated = HashSet<String>(existing.size + WhatsNewCatalog.badges.size).apply {
            addAll(existing)
            WhatsNewCatalog.badges
                .filter { it.introducedVersionCode <= currentVc }
                .forEach { add(it.id) }
        }
        prefs.edit()
            .putInt(KEY_LAST_SEEN_VC, currentVc)
            .putStringSet(KEY_SEEN_BADGES, updated)
            .apply()
    }
}
