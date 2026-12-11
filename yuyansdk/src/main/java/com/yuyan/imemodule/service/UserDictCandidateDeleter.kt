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
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.ThemeManager

/**
 * 用户词典词删除的确认弹窗。
 *
 * 逻辑、尺寸、配色、弹出位置全部对齐原版语燕的 UserDictCandidateDeleter：
 * 非聚焦 PopupWindow + 圆角卡片 + showAtLocation(anchor = 键盘视图, Gravity.CENTER)，
 * 弹出时不会抢输入法窗口的焦点，所以键盘不会折叠、输入状态不会丢。
 */
object UserDictCandidateDeleter {

    private var popup: PopupWindow? = null

    /**
     * 弹出删除确认框。
     * @param anchor 键盘视图（InputView），弹窗以它为中心，和原版的位置一致
     * @param word 待删除的词
     * @param onConfirmed 用户点了"删除"之后要执行的真正删除动作
     */
    fun confirmDelete(anchor: View, word: String, onConfirmed: () -> Unit) {
        dismiss()
        val context = anchor.context
        val theme = ThemeManager.activeTheme
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()

        val textColor = theme.keyTextColor
        val accentColor = theme.accentKeyBackgroundColor

        val title = TextView(context).apply {
            text = context.getString(R.string.user_dict_candidate_delete_title)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val message = TextView(context).apply {
            text = context.getString(R.string.user_dict_candidate_delete_message, word)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), dp(8), dp(16))
        }
        val cancel = TextView(context).apply {
            text = context.getString(R.string.cancel)
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { dismiss() }
        }
        val confirm = TextView(context).apply {
            text = context.getString(R.string.delete)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                dismiss()
                onConfirmed()
            }
        }
        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(cancel)
            addView(confirm)
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(theme.keyboardColor)
                setStroke(dp(1), (textColor and 0x00FFFFFF) or 0x33000000)
            }
            addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(buttonRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        popup = PopupWindow(card, dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
        }
        popup?.showAtLocation(anchor, Gravity.CENTER, 0, 0)
    }

    /** 收起确认框（候选栏刷新、页面切换、键盘收起时调用） */
    fun dismiss() {
        try {
            popup?.dismiss()
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        popup = null
    }
}