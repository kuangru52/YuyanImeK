package com.yuyan.imemodule.service

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.inputmethod.PhraseLayoutKey

/**
 * 常用语「生效方案」多选弹窗。
 *
 * 外观与定位沿用 [SchemePickerPopup]（非聚焦 PopupWindow + 圆角卡片，挂在键盘视图中心，
 * 点外部收起，不抢输入法焦点）。与单选不同：胶囊可反复勾选切换，最后点「完成」统一保存。
 * 勾选高亮表示该方案下生效，取消勾选表示把该方案排除。
 */
object PhraseLayoutPopup {

    private var popup: PopupWindow? = null
    private var anchorRef: java.lang.ref.WeakReference<com.yuyan.imemodule.keyboard.InputView>? = null
    private var lastPopupRect: android.graphics.Rect? = null

    fun show(
        anchor: View,
        title: String,
        content: String,
        options: List<PhraseLayoutKey>,
        excluded: Set<PhraseLayoutKey>,
        onDone: (Set<PhraseLayoutKey>) -> Unit
    ) {
        dismiss()
        val context = anchor.context
        val theme = ThemeManager.activeTheme
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()

        val textColor = theme.keyTextColor
        val accentColor = theme.accentKeyBackgroundColor
        val glass = com.yuyan.imemodule.utils.GlassPanel.spec(context)

        // 内存里的勾选态：true 表示该方案生效（未排除）
        val active = options.associateWith { it !in excluded }.toMutableMap()

        val titleView = TextView(context).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }
        val contentView = TextView(context).apply {
            text = content
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, dp(10))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                if (glass.active) {
                    setColor(glass.maskColor)
                    setStroke(dp(1), glass.highlightColor)
                } else {
                    setColor(theme.keyboardColor)
                    setStroke(dp(1), (textColor and 0x00FFFFFF) or 0x33000000)
                }
            }
            addView(titleView)
            addView(contentView)
        }

        fun pillBackground(selected: Boolean) = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            if (selected) {
                setColor(accentColor)
                setStroke(dp(1), accentColor)
            } else {
                setColor(
                    if (glass.active) (textColor and 0x00FFFFFF) or 0x1F000000
                    else theme.keyBackgroundColor
                )
                setStroke(dp(1), (textColor and 0x00FFFFFF) or 0x26000000)
            }
        }

        val pills = mutableMapOf<PhraseLayoutKey, TextView>()
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        options.forEachIndexed { index, key ->
            if (index % 2 == 0) {
                row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(5), 0, 0)
                }
                grid.addView(
                    row,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            val pill = TextView(context).apply {
                text = key.label
                gravity = Gravity.CENTER
                isSingleLine = true
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(8), dp(12), dp(8), dp(12))
            }
            fun refresh() {
                val on = active[key] ?: true
                pill.background = pillBackground(on)
                pill.setTextColor(if (on) theme.accentKeyTextColor else textColor)
                pill.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            pill.setOnClickListener {
                active[key] = !(active[key] ?: true)
                refresh()
            }
            refresh()
            pills[key] = pill
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            row?.addView(pill, lp)
        }
        if (options.size % 2 == 1) {
            row?.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        card.addView(grid)

        val done = TextView(context).apply {
            text = "完成"
            gravity = Gravity.CENTER
            setTextColor(theme.accentKeyTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(12), 0, dp(2))
            setOnClickListener {
                val excludedSet = options.filterNot { active[it] ?: true }.toSet()
                dismiss()
                onDone(excludedSet)
            }
        }
        card.addView(done)

        val popupWidth = dp(320)
        popup = PopupWindow(card, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
            setOnDismissListener { clearGlassBackdrop() }
        }

        val metrics = anchor.resources.displayMetrics
        card.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(popupWidth, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, android.view.View.MeasureSpec.AT_MOST)
        )
        val cardHeight = card.measuredHeight.coerceAtLeast(dp(80))
        val gap = dp(10)
        val inputView = anchor as? com.yuyan.imemodule.keyboard.InputView
        val keyboardTopOnScreen = inputView?.keyboardTopOnScreen() ?: (metrics.heightPixels - popupWidth)
        var screenTop = keyboardTopOnScreen - cardHeight - gap
        if (screenTop < dp(24)) screenTop = dp(24)
        val screenLeft = ((metrics.widthPixels - popupWidth) / 2).coerceAtLeast(0)
        val origin = IntArray(2)
        anchor.rootView.getLocationOnScreen(origin)
        val popupX = screenLeft - origin[0]
        val popupY = screenTop - origin[1]
        popup?.showAtLocation(anchor, Gravity.NO_GRAVITY, popupX, popupY)
        lastPopupRect = android.graphics.Rect(
            popupX, popupY, popupX + popupWidth, popupY + cardHeight
        )

        if (glass.active) {
            anchorRef = java.lang.ref.WeakReference(inputView)
            lastPopupRect?.let { rect ->
                val corner = (14 * anchor.resources.displayMetrics.density + 0.5f)
                inputView?.updatePopupGlassBlur(rect, corner)
            }
        } else {
            anchorRef = null
            lastPopupRect = null
        }
    }

    private fun clearGlassBackdrop() {
        anchorRef?.get()?.updatePopupGlassBlur(null)
        anchorRef = null
        lastPopupRect = null
    }

    fun dismiss() {
        try {
            popup?.dismiss()
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        popup = null
        clearGlassBackdrop()
    }
}
