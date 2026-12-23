package com.yuyan.imemodule.service

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.yuyan.imemodule.data.theme.ThemeManager

/**
 * 双拼方案选择弹窗。
 *
 * 外观与弹出位置完全沿用 [UserDictCandidateDeleter]（即长按候选弹出的「删除自造词」确认框）：
 * 非聚焦 PopupWindow + 圆角卡片 + showAtLocation(anchor = 键盘视图, Gravity.CENTER)，
 * 弹出时不抢输入法窗口焦点，键盘不会折叠；点外部区域即收起。
 */
object SchemePickerPopup {

    private var popup: PopupWindow? = null
    /** 磨砂底要挂在键盘视图上，弱引用避免弹窗对象把键盘生命周期拉住 */
    private var anchorRef: java.lang.ref.WeakReference<com.yuyan.imemodule.keyboard.InputView>? = null

    /**
     * 弹出方案选择框。
     * @param anchor 键盘视图（InputView），弹窗以它为中心，与「删除自造词」位置一致
     * @param title 弹窗标题，如「全键双拼方案」
     * @param options 各方案的显示名
     * @param selectedIndex 当前方案在 options 里的下标，-1 表示都不选中
     * @param onPick 用户选中某一项后的回调（下标）
     */
    fun show(
        anchor: View,
        title: String,
        options: List<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit
    ) {
        dismiss()
        val context = anchor.context
        val theme = ThemeManager.activeTheme
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()

        val textColor = theme.keyTextColor
        val accentColor = theme.accentKeyBackgroundColor
        // 背景模糊开启时：卡片用半透明遮罩 + 高光描边，下面再垫一层真实模糊（见 updatePopupGlassBlur）
        val glass = com.yuyan.imemodule.utils.GlassPanel.spec(context)

        val titleView = TextView(context).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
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
            addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // 方案按两列排布，每个方案是一个胶囊按键；选中项直接整颗胶囊高亮（不再在末尾加 ✓）
        fun pillBackground(selected: Boolean) = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            if (selected) {
                setColor(accentColor)
                setStroke(dp(1), accentColor)
            } else {
                // 磨砂底上不能用不透明按键色，否则会把模糊整块盖住
                setColor(
                    if (glass.active) (textColor and 0x00FFFFFF) or 0x1F000000
                    else theme.keyBackgroundColor
                )
                setStroke(dp(1), (textColor and 0x00FFFFFF) or 0x26000000)
            }
        }

        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        options.forEachIndexed { index, label ->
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
            val selected = index == selectedIndex
            val pill = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                isSingleLine = true
                setTextColor(if (selected) theme.accentKeyTextColor else textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                if (selected) typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8), dp(12), dp(8), dp(12))
                background = pillBackground(selected)
                setOnClickListener {
                    dismiss()
                    onPick(index)
                }
            }
            val lp = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            row?.addView(pill, lp)
        }
        // 方案数为奇数时补一个等宽占位，避免最后一项被拉成整行宽
        if (options.size % 2 == 1) {
            row?.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        card.addView(
            grid,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // 不再提供「取消」：选哪一项就直接按那套方案进键盘，点卡片外部即可收起
        val popupWidth = dp(320)
        popup = PopupWindow(card, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
            // 点外部收起时也要把下面的磨砂底一起收掉
            setOnDismissListener { clearGlassBackdrop() }
        }

        // 摆到键盘上沿之上，不压键盘：先量出卡片高度，再按屏幕坐标定位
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
        // 子窗口位置是相对输入法窗口的，换算一次
        val origin = IntArray(2)
        anchor.rootView.getLocationOnScreen(origin)
        val popupX = screenLeft - origin[0]
        val popupY = screenTop - origin[1]
        popup?.showAtLocation(anchor, Gravity.NO_GRAVITY, popupX, popupY)
        lastPopupRect = android.graphics.Rect(
            screenLeft - origin[0],
            screenTop - origin[1],
            screenLeft - origin[0] + popupWidth,
            screenTop - origin[1] + cardHeight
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

    private var lastPopupRect: android.graphics.Rect? = null

    private fun clearGlassBackdrop() {
        anchorRef?.get()?.updatePopupGlassBlur(null)
        anchorRef = null
        lastPopupRect = null
    }

    /** 收起弹窗（切换面板重建、键盘收起时调用） */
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
