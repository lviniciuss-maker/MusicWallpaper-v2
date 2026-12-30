package com.lucasvinicius.musicwallpaper2

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.min
import kotlin.math.roundToInt

internal object WhatsNewUi {

    private const val PATH_ICON_AOD =
        "M19.2,14.6 A7.6,7.6 0 1,1 9.4,4.8 A6.1,6.1 0 0,0 19.2,14.6 Z M16.5,5.5 V8.5 M15,7 H18"
    private const val PATH_ICON_MUSIC =
        "M9.5,17.5 V6.2 L19.5,4.2 V15.5 M9.5,17.5 A2.5,2.5 0 1,1 4.5,17.5 A2.5,2.5 0 1,1 9.5,17.5 M19.5,15.5 A2.5,2.5 0 1,1 14.5,15.5 A2.5,2.5 0 1,1 19.5,15.5"
    private const val PATH_ICON_SPARKLE =
        "M12,3 L14.2,9.8 L21,12 L14.2,14.2 L12,21 L9.8,14.2 L3,12 L9.8,9.8 Z"
    private const val PATH_ICON_CHEVRON_RIGHT =
        "M9.5,6.5 L15,12 L9.5,17.5"

    private fun dp(context: Context, value: Float): Int {
        return (value * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    }

    fun createDotBadgeView(
        context: Context,
        palette: AppPalette,
        strokeColor: Int = if (palette.isLiquidGlass) palette.bg else palette.cardBg
    ): View {
        val sizePx = dp(context, 7.5f)
        val strokePx = dp(context, 1.3f)
        return View(context).apply {
            isClickable = false
            isFocusable = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                marginStart = dp(context, 7f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.accent)
                setStroke(strokePx, strokeColor)
            }
        }
    }

    fun createSectionHeaderWithBadge(
        context: Context,
        sectionLabel: TextView,
        dotView: View
    ): LinearLayout {
        val origLeft = sectionLabel.paddingLeft
        val origTop = sectionLabel.paddingTop
        val origRight = sectionLabel.paddingRight
        val origBottom = sectionLabel.paddingBottom
        val origMargins = sectionLabel.layoutParams as? ViewGroup.MarginLayoutParams
        val headerParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            if (origMargins != null) {
                marginStart = origMargins.marginStart
                marginEnd = origMargins.marginEnd
                topMargin = origMargins.topMargin
                bottomMargin = origMargins.bottomMargin
            }
        }
        sectionLabel.setPadding(0, 0, 0, 0)
        sectionLabel.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = headerParams
            setPadding(origLeft, origTop, origRight, origBottom)
            addView(sectionLabel)
            addView(dotView)
        }
    }

    fun createCreditsFooterView(context: Context, palette: AppPalette): TextView {
        return TextView(context).apply {
            text = context.getString(R.string.system_credits_footer)
            gravity = Gravity.CENTER
            setTextColor(palette.mutedText)
            alpha = 0.60f
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(context, 2f).toFloat(), 1.05f)
            setPadding(dp(context, 14f), dp(context, 18f), dp(context, 14f), dp(context, 8f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    internal class NavBarBadgesOverlayView(
        context: Context,
        private val palette: AppPalette,
        private val tabIds: List<String>
    ) : View(context) {

        private val density = resources.displayMetrics.density
        private val dotRadiusPx = 3.8f * density
        private val strokeWidthPx = 1.5f * density
        private var activeFlags = BooleanArray(tabIds.size)

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = palette.accent
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = if (palette.isLiquidGlass) palette.bg else palette.cardBg
        }

        init {
            isClickable = false
            isFocusable = false
        }

        fun updateFromPrefs(prefs: SharedPreferences) {
            var changed = false
            for (i in tabIds.indices) {
                val visible = WhatsNewStore.hasUnseenInTab(prefs, tabIds[i])
                if (activeFlags[i] != visible) {
                    activeFlags[i] = visible
                    changed = true
                }
            }
            if (changed) {
                invalidate()
            }
        }

        private fun findIconsRow(): LinearLayout? {
            val parentGroup = parent as? ViewGroup ?: return null
            for (i in 0 until parentGroup.childCount) {
                val child = parentGroup.getChildAt(i)
                if (child is LinearLayout) {
                    return child
                }
            }
            return null
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val row = findIconsRow()
            val targetW = row?.measuredWidth?.coerceAtLeast(0) ?: 0
            val targetH = row?.measuredHeight?.coerceAtLeast(0) ?: 0
            setMeasuredDimension(
                resolveSize(targetW, widthMeasureSpec),
                resolveSize(targetH, heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val row = findIconsRow() ?: return
            val dxRow = (row.left - left).toFloat()
            val dyRow = (row.top - top).toFloat()

            val count = min(tabIds.size, row.childCount)
            for (idx in 0 until count) {
                if (!activeFlags[idx]) continue
                val slot = row.getChildAt(idx) ?: continue
                if (slot.width <= 0 || slot.height <= 0) continue
                val cx = dxRow + slot.right - 9.5f * density
                val cy = dyRow + slot.top + 9.5f * density
                canvas.drawCircle(cx, cy, dotRadiusPx, fillPaint)
                canvas.drawCircle(cx, cy, dotRadiusPx, strokePaint)
            }
        }
    }

    private class MiniVectorIconView(
        context: Context,
        private val pathData: String,
        private val iconColor: Int,
        private val strokeWidthDp: Float = 1.8f
    ) : View(context) {
        private val path = PathParser.createPathFromPathData(pathData)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthDp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = path ?: return
            val availW = (width - paddingLeft - paddingRight).toFloat()
            val availH = (height - paddingTop - paddingBottom).toFloat()
            val size = min(availW, availH)
            if (size <= 0f) return
            val scale = size / 24f
            canvas.save()
            canvas.translate(paddingLeft + (availW - size) * 0.5f, paddingTop + (availH - size) * 0.5f)
            canvas.scale(scale, scale)
            canvas.drawPath(p, paint)
            canvas.restore()
        }
    }

    fun showWhatsNewDialog(
        context: Context,
        palette: AppPalette,
        prefs: SharedPreferences,
        versionName: String,
        isManualReopen: Boolean,
        styleDialog: (AlertDialog) -> Unit,
        onHighlightSelected: (WhatsNewHighlight) -> Unit,
        onMarkAllSeen: () -> Unit,
        onDialogClosed: () -> Unit
    ): AlertDialog {
        val currentVc = WhatsNewStore.resolveCurrentVersionCode(context)
        val baselineVc = WhatsNewStore.getBaselineVersionCode(prefs)
        val items = WhatsNewCatalog.highlightsForDialog(baselineVc, currentVc, isManualReopen)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20f), dp(context, 20f), dp(context, 20f), dp(context, 12f))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleTv = TextView(context).apply {
            text = context.getString(R.string.whats_new_dialog_title)
            setTextColor(palette.primaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val versionPill = TextView(context).apply {
            text = "v$versionName"
            setTextColor(palette.accentSoftText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
            background = GradientDrawable().apply {
                setColor(palette.accentSoft)
                cornerRadius = dp(context, 99f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(context, 8f)
            }
        }

        headerRow.addView(titleTv)
        headerRow.addView(versionPill)

        val subtitleTv = TextView(context).apply {
            text = context.getString(R.string.whats_new_dialog_subtitle)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(context, 6f), 0, dp(context, 14f))
        }

        val listScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val dialogHolder = arrayOfNulls<AlertDialog>(1)
        var actionTaken = false

        items.forEachIndexed { idx, highlight ->
            val unseen = WhatsNewStore.isBadgeVisible(prefs, highlight.badgeId)
            val cardBg = createGlassOrTonalBackground(
                context = context,
                palette = palette,
                fillColor = if (palette.isLiquidGlass) palette.glassSubSurfaceBg else palette.subCardBg,
                cornerRadiusPx = dp(context, 18f).toFloat(),
                drawInnerSheen = false
            )
            val rippleBg = RippleDrawable(
                ColorStateList.valueOf(withAlpha(palette.accent, 0.16f)),
                cardBg,
                null
            )

            val itemCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(context, 13f), dp(context, 12f), dp(context, 12f), dp(context, 12f))
                background = rippleBg
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < items.lastIndex) bottomMargin = dp(context, 10f)
                }
                setOnClickListener {
                    actionTaken = true
                    WhatsNewStore.markDialogSeen(context, prefs)
                    dialogHolder[0]?.dismiss()
                    onHighlightSelected(highlight)
                }
            }

            val iconPath = when (highlight.targetTabId) {
                WhatsNewCatalog.TAB_AOD -> PATH_ICON_AOD
                WhatsNewCatalog.TAB_MEDIA -> PATH_ICON_MUSIC
                else -> PATH_ICON_SPARKLE
            }

            val iconCircle = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 38f), dp(context, 38f)).apply {
                    marginEnd = dp(context, 12f)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(palette.accentSoft)
                }
                addView(
                    MiniVectorIconView(context, iconPath, palette.accentSoftText).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                        setPadding(dp(context, 9f), dp(context, 9f), dp(context, 9f), dp(context, 9f))
                    }
                )
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val itemTitleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val itemTitleTv = TextView(context).apply {
                text = context.getString(highlight.titleRes)
                setTextColor(palette.primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            itemTitleRow.addView(itemTitleTv)

            if (unseen) {
                val dot = createDotBadgeView(
                    context = context,
                    palette = palette,
                    strokeColor = if (palette.isLiquidGlass) palette.bg else palette.subCardBg
                ).apply {
                    visibility = View.VISIBLE
                }
                itemTitleRow.addView(dot)
            }

            val itemSummaryTv = TextView(context).apply {
                text = context.getString(highlight.summaryRes)
                setTextColor(palette.secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(dp(context, 1.5f).toFloat(), 1.05f)
                setPadding(0, dp(context, 3f), 0, 0)
            }

            textCol.addView(itemTitleRow)
            textCol.addView(itemSummaryTv)

            val arrowView = MiniVectorIconView(
                context = context,
                pathData = PATH_ICON_CHEVRON_RIGHT,
                iconColor = palette.mutedText,
                strokeWidthDp = 2.0f
            ).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 20f), dp(context, 20f)).apply {
                    marginStart = dp(context, 8f)
                }
                setPadding(dp(context, 2f), dp(context, 2f), dp(context, 2f), dp(context, 2f))
            }

            itemCard.addView(iconCircle)
            itemCard.addView(textCol)
            itemCard.addView(arrowView)
            listContainer.addView(itemCard)
        }

        listScroll.addView(listContainer)

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 14f), 0, dp(context, 2f))
        }

        val btnMarkAllSeen = TextView(context).apply {
            text = context.getString(R.string.whats_new_btn_mark_all_seen)
            setTextColor(palette.secondaryText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(context, 10f), dp(context, 9f), dp(context, 10f), dp(context, 9f))
            background = RippleDrawable(
                ColorStateList.valueOf(withAlpha(palette.accent, 0.14f)),
                null,
                GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(context, 99f).toFloat()
                }
            )
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 8f)
            }
            setOnClickListener {
                actionTaken = true
                WhatsNewStore.markAllSeen(context, prefs)
                onMarkAllSeen()
                dialogHolder[0]?.dismiss()
            }
        }

        val exploreBg = GradientDrawable().apply {
            setColor(palette.accent)
            cornerRadius = dp(context, 99f).toFloat()
        }
        val btnExplore = TextView(context).apply {
            text = context.getString(R.string.whats_new_btn_explore)
            gravity = Gravity.CENTER
            setTextColor(palette.accentOnPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(context, 18f), dp(context, 10f), dp(context, 18f), dp(context, 10f))
            background = RippleDrawable(
                ColorStateList.valueOf(withAlpha(palette.accentOnPrimary, 0.22f)),
                exploreBg,
                null
            )
            setOnClickListener {
                actionTaken = true
                WhatsNewStore.markDialogSeen(context, prefs)
                dialogHolder[0]?.dismiss()
            }
        }

        footerRow.addView(btnMarkAllSeen)
        footerRow.addView(btnExplore)

        root.addView(headerRow)
        root.addView(subtitleTv)
        root.addView(listScroll)
        root.addView(footerRow)

        val dialog = AlertDialog.Builder(context)
            .setView(root)
            .create()
        dialogHolder[0] = dialog
        dialog.setOnDismissListener {
            if (!actionTaken) {
                WhatsNewStore.markDialogSeen(context, prefs)
            }
            onDialogClosed()
        }
        dialog.show()
        styleDialog(dialog)
        return dialog
    }
}