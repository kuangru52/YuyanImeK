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

        val titleView = TextView(context).apply {
            text = title
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(theme.keyboardColor)
                setStroke(dp(1), (textColor and 0x00FFFFFF) or 0x33000000)
            }
            addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val row = TextView(context).apply {
                // 选中项用主题强调色 + 加粗 + 勾，和设置页里的「已选项」观感一致
                text = if (selected) "$label  ✓" else label
                setTextColor(if (selected) accentColor else textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                if (selected) typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(11), 0, dp(11))
                setOnClickListener {
                    dismiss()
                    onPick(index)
                }
            }
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // 不再提供「取消」：选哪一项就直接按那套方案进键盘，点卡片外部即可收起
        popup = PopupWindow(card, dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
        }
        popup?.showAtLocation(anchor, Gravity.CENTER, 0, 0)
    }

    /** 收起弹窗（切换面板重建、键盘收起时调用） */
    fun dismiss() {
        try {
            popup?.dismiss()
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        popup = null
    }
}
