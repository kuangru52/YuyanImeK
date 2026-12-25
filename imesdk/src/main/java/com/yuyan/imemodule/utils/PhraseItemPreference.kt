package com.yuyan.imemodule.utils

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.preference.PreferenceViewHolder
import com.yuyan.imemodule.R
import com.yuyan.inputmethod.PhraseStore
import splitties.dimensions.dp

/**
 * 设置页「用户词库-常用语」列表条目。
 *
 * 行内右侧为三点菜单，点击弹出胶囊形操作条：左笔=编辑、右垃圾桶=删除。
 */
class PhraseItemPreference(context: Context) : CardPreference(context) {

    lateinit var phrase: PhraseStore.Entry
    var onEdit: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        bindCardViewHolder(holder, this)

        val arrow = holder.findViewById(R.id.arrow_right) as? ImageView
        arrow?.isVisible = false

        val widget = holder.findViewById(android.R.id.widget_frame) as? LinearLayout
        widget?.isVisible = true
        widget?.removeAllViews()
        widget?.addView(buildMoreButton())
    }

    private fun buildMoreButton(): ImageView = ImageView(context).apply {
        setImageResource(R.drawable.ic_menu_more_vert)
        contentDescription = "更多操作"
        setColorFilter(ContextCompat.getColor(context, R.color.settings_summary_text))
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { showActionPill(it) }
    }

    private fun showActionPill(anchor: View) {
        val ctx = anchor.context
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = ctx.dp(22).toFloat()
                setColor(ContextCompat.getColor(ctx, R.color.settings_card_bg))
                setStroke(ctx.dp(1), ContextCompat.getColor(ctx, R.color.settings_divider))
            }
            addView(actionIconButton(R.drawable.ic_menu_edit, "编辑") { onEdit?.invoke() })
            addView(verticalDivider(ctx))
            addView(actionIconButton(R.drawable.ic_menu_delete, "删除") { onDelete?.invoke() })
        }

        val popup = PopupWindow(pill, LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, true)
        popup.elevation = ctx.dp(8).toFloat()
        popup.showAsDropDown(anchor, -ctx.dp(40), ctx.dp(6))
    }

    private fun actionIconButton(
        @Suppress("SameParameterValue") iconRes: Int,
        contentDesc: String,
        onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        contentDescription = contentDesc
        setColorFilter(ContextCompat.getColor(context, R.color.settings_title_text))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onClick() }
    }

    private fun verticalDivider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(ContextCompat.getColor(ctx, R.color.settings_divider))
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(20))
    }
}
