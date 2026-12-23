package com.yuyan.imemodule.adapter

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.view.animation.LinearInterpolator
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.callback.OnRecyclerItemClickListener
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.data.flower.FlowerTypefaceMode
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.entity.SkbFunItem
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.prefs.behavior.SymbolMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.keyboard.container.ClipBoardContainer
import com.yuyan.imemodule.keyboard.container.SymbolContainer
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import splitties.views.padding

/**
 * 候选词界面适配器
 */
class CandidatesMenuAdapter(context: Context?) : RecyclerView.Adapter<CandidatesMenuAdapter.SymbolHolder>() {
    companion object {
        /** 语音聆听中麦克风图标的红色 */
        private val VOICE_LISTENING_COLOR = android.graphics.Color.parseColor("#FF3B30")
    }

    private val inflater: LayoutInflater = LayoutInflater.from(context)
    private var mOnItemClickListener: OnRecyclerItemClickListener? = null
    private var itemHeight: Int = (instance.heightForCandidatesArea * 0.88f).toInt().coerceAtLeast(28)
    private var mMenuPadding: Int = (instance.heightForCandidatesArea * 0.06f).toInt().coerceAtLeast(2)
    private var overrideTheme: Theme? = null
    var activeTheme: Theme
        get() = overrideTheme ?: ThemeManager.activeTheme
        set(value) {
            overrideTheme = value
        }
    var items: List<SkbFunItem> = emptyList()
        set(value) {
            val diffResult = DiffUtil.calculateDiff(MyDiffCallback(field, value))
            field = value
            diffResult.dispatchUpdatesTo(this)
        }
    fun swapItems(fromPosition: Int, toPosition: Int) {
        if (fromPosition in items.indices && toPosition in items.indices) {
            val mutableList = items.toMutableList()
            java.util.Collections.swap(mutableList, fromPosition, toPosition)
            items = mutableList
            notifyItemMoved(fromPosition, toPosition)
        }
    }

    fun interface OnRecyclerItemLongClickListener {
        fun onItemLongClick(parent: RecyclerView.Adapter<*>?, view: View?, position: Int): Boolean
    }

    private var mOnItemLongClickListener: OnRecyclerItemLongClickListener? = null

    fun setOnItemClickLitener(mOnItemClickLitener: OnRecyclerItemClickListener?) {
        mOnItemClickListener = mOnItemClickLitener
    }

    fun setOnItemLongClickListener(listener: OnRecyclerItemLongClickListener?) {
        mOnItemLongClickListener = listener
    }

    /** 候选栏自身的“编辑态”：显示删除角标，点条目即从功能栏移除 */
    var barEditMode: Boolean = false

    class SymbolHolder(view: View) : RecyclerView.ViewHolder(view) {
        var entranceIconImageView: ImageView? = null
        var deleteBadge: ImageView? = null
        init {
            entranceIconImageView = itemView.findViewById(R.id.candidates_menu_item)
            deleteBadge = itemView.findViewById(R.id.candidates_menu_delete_badge)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SymbolHolder {
        return SymbolHolder(inflater.inflate(R.layout.sdk_item_recyclerview_candidates_menu, parent, false))
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: SymbolHolder, position: Int) {
        val item = items[position]
        holder.entranceIconImageView?.scaleType = ImageView.ScaleType.FIT_CENTER
        holder.entranceIconImageView?.setPadding(mMenuPadding, mMenuPadding, mMenuPadding, mMenuPadding)
        val layoutParams = holder.entranceIconImageView?.layoutParams
        if (layoutParams != null && (layoutParams.width != itemHeight || layoutParams.height != itemHeight)) {
            layoutParams.width = itemHeight
            layoutParams.height = itemHeight
            holder.entranceIconImageView?.layoutParams = layoutParams
        }
        holder.entranceIconImageView?.setImageResource(item.funImgResource)
        // 语音输入聆听中：麦克风图标变红 + 呼吸式放大缩小，作为“正在听”的提示
        val isVoiceListening = isVoiceListening(item)
        val color = when {
            isVoiceListening -> VOICE_LISTENING_COLOR
            isSettingsMenuSelect(item) -> activeTheme.toolbarActiveIconColor
            else -> activeTheme.toolbarTextColor
        }
        holder.entranceIconImageView?.drawable?.mutate()?.setTint(color)
        holder.entranceIconImageView?.background = null
        applyVoiceListeningAnimation(holder.entranceIconImageView, isVoiceListening)

        val settingsContainer = KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.SettingsContainer
        val isCustomToolbarMode = settingsContainer != null && settingsContainer.isDragEnabled
        val showEditBadge = isCustomToolbarMode || barEditMode

        if (showEditBadge) {
            holder.deleteBadge?.visibility = View.VISIBLE
            val badgeBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(android.graphics.Color.parseColor("#FF3B30")) // Red circle
            }
            holder.deleteBadge?.background = badgeBg
            holder.deleteBadge?.drawable?.mutate()?.setTint(android.graphics.Color.WHITE) // White horizontal bar
            val dp3 = (3 * holder.itemView.context.resources.displayMetrics.density).toInt()
            holder.deleteBadge?.setPadding(dp3, dp3, dp3, dp3)

            holder.itemView.setOnClickListener {
                com.yuyan.imemodule.manager.SkbMenuOrderManager.removeBarMenu(item.skbMenuMode)
                KeyboardManager.instance.currentContainer?.inputView?.updateCandidateBar()
                settingsContainer?.adapter?.notifyDataSetChanged()
                if (barEditMode) notifyDataSetChanged()
            }
        } else {
            holder.deleteBadge?.visibility = View.GONE
            if (mOnItemClickListener != null) {
                holder.itemView.setOnClickListener { v: View? ->
                    mOnItemClickListener!!.onItemClick(this@CandidatesMenuAdapter, v, position)
                }
            } else {
                holder.itemView.setOnClickListener(null)
            }
        }

        if (mOnItemLongClickListener != null) {
            holder.itemView.setOnLongClickListener { v: View? ->
                mOnItemLongClickListener!!.onItemLongClick(this, v, position)
            }
        }
    }

    /**
     * 当前条目是否为“语音输入且正在聆听”
     */    private fun isVoiceListening(item: SkbFunItem): Boolean =
        item.skbMenuMode == SkbMenuMode.VoiceInput &&
            (KeyboardManager.instance.currentContainer?.inputView?.imeService?.isSpaceVoiceActive == true)

    /**
     * 语音聆听动画：图标做呼吸式缩放 + 轻微透明变化，停止时恢复原样。
     * 动画器挂在 view.tag 上，避免同一个 view 重复创建。
     */
    private fun applyVoiceListeningAnimation(view: ImageView?, active: Boolean) {
        if (view == null) return
        val running = view.tag as? ValueAnimator
        if (active) {
            if (running?.isRunning == true) return
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val wave = (0.5f - 0.5f * kotlin.math.cos(2 * Math.PI * anim.animatedFraction)).toFloat()
                    val scale = 1f + 0.18f * wave
                    view.scaleX = scale
                    view.scaleY = scale
                    view.alpha = 1f - 0.3f * wave
                }
                start()
            }
            view.tag = animator
        } else {
            running?.cancel()
            view.tag = null
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
        }
    }

    override fun onViewAttachedToWindow(holder: SymbolHolder) {
        super.onViewAttachedToWindow(holder)
        val item = items.getOrNull(holder.bindingAdapterPosition) ?: return
        applyVoiceListeningAnimation(holder.entranceIconImageView, isVoiceListening(item))
    }

    override fun onViewDetachedFromWindow(holder: SymbolHolder) {
        super.onViewDetachedFromWindow(holder)
        applyVoiceListeningAnimation(holder.entranceIconImageView, false)
    }

    fun updateDimensions(height: Int, padding: Int) {
        if (itemHeight != height || mMenuPadding != padding) {
            itemHeight = height
            mMenuPadding = padding
            notifyDataSetChanged()
        }
    }

    fun getMenuMode(position: Int): SkbMenuMode? = if(items.size > position)items[position].skbMenuMode else null

    private fun isSettingsMenuSelect(data: SkbFunItem): Boolean {
        val rimeValue = AppPrefs.getInstance().internal.pinyinModeRime.getValue()
        val result: Boolean = when (data.skbMenuMode) {
            // Setting Menu
            SkbMenuMode.DarkTheme -> activeTheme.isDark
            SkbMenuMode.NumberRow -> AppPrefs.getInstance().keyboardSetting.abcNumberLine.getValue()
            SkbMenuMode.JianFan -> AppPrefs.getInstance().input.chineseFanTi.getValue()
            SkbMenuMode.LockEnglish -> AppPrefs.getInstance().input.keyboardLockEnglish.getValue()
            SkbMenuMode.SymbolShow -> AppPrefs.getInstance().keyboardSetting.keyboardSymbol.getValue()
            SkbMenuMode.Mnemonic ->  AppPrefs.getInstance().keyboardSetting.keyboardMnemonic.getValue()
            SkbMenuMode.EmojiInput -> AppPrefs.getInstance().input.emojiInput.getValue()
            SkbMenuMode.OneHanded -> AppPrefs.getInstance().keyboardSetting.oneHandedModSwitch.getValue()
            SkbMenuMode.FlowerTypeface -> CustomConstant.flowerTypeface != FlowerTypefaceMode.Disabled
            SkbMenuMode.FloatKeyboard -> EnvironmentSingleton.instance.keyboardModeFloat
            SkbMenuMode.Feedback -> com.yuyan.imemodule.prefs.InputFeedbacks.isTemporaryMuteActive()
            SkbMenuMode.ClipBoard -> (KeyboardManager.instance.currentContainer as? ClipBoardContainer)?.getMenuMode() == SkbMenuMode.ClipBoard
            SkbMenuMode.Phrases -> (KeyboardManager.instance.currentContainer as? ClipBoardContainer)?.getMenuMode() == SkbMenuMode.Phrases
            SkbMenuMode.Emojicon -> (KeyboardManager.instance.currentContainer as? SymbolContainer)?.getMenuMode() == SymbolMode.Emojicon
            SkbMenuMode.Emoticon -> (KeyboardManager.instance.currentContainer as? SymbolContainer)?.getMenuMode() == SymbolMode.Emoticon
            SkbMenuMode.SwitchKeyboard -> {
                val settingsContainer = KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.SettingsContainer
                settingsContainer != null && settingsContainer.isSelectModeView
            }
            SkbMenuMode.SettingsMenu -> {
                val settingsContainer = KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.SettingsContainer
                settingsContainer != null && !settingsContainer.isSelectModeView
            }
            // Keyboard Menu
            SkbMenuMode.PinyinT9 -> !InputModeSwitcher.isTextEditSkb && rimeValue == CustomConstant.SCHEMA_ZH_T9
            SkbMenuMode.Pinyin26Jian -> !InputModeSwitcher.isTextEditSkb && rimeValue == CustomConstant.SCHEMA_ZH_QWERTY
            SkbMenuMode.PinyinLx17 -> !InputModeSwitcher.isTextEditSkb && CustomConstant.isLx17Schema(rimeValue)
            SkbMenuMode.Pinyin26Double -> !InputModeSwitcher.isTextEditSkb && rimeValue.startsWith(CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY) && !CustomConstant.isLx17Schema(rimeValue)
            SkbMenuMode.PinyinStroke -> !InputModeSwitcher.isTextEditSkb && rimeValue == CustomConstant.SCHEMA_ZH_STROKE
            SkbMenuMode.LockClipBoard -> CustomConstant.lockClipBoardEnable
            SkbMenuMode.TextEdit -> InputModeSwitcher.isTextEditSkb
            SkbMenuMode.VoiceInput -> KeyboardManager.instance.currentContainer is com.yuyan.imemodule.keyboard.container.VoiceKeyboardContainer || InputModeSwitcher.skbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_VOICE || KeyboardManager.instance.currentContainer?.inputView?.imeService?.isSpaceVoiceActive == true
            else -> false
        }
        return result
    }

    class MyDiffCallback(private val oldList: List<SkbFunItem>, private val newList: List<SkbFunItem>) : DiffUtil.Callback() {
        override fun getOldListSize(): Int = oldList.size
        override fun getNewListSize(): Int = newList.size
        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val oldItem = oldList.getOrNull(oldItemPosition)
            val newItem = newList.getOrNull(newItemPosition)
            return oldItem?.skbMenuMode == newItem?.skbMenuMode
        }
        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val oldItem = oldList.getOrNull(oldItemPosition)
            val newItem = newList.getOrNull(newItemPosition)
            return oldItem?.funName == newItem?.funName && oldItem?.skbMenuMode == newItem?.skbMenuMode
        }
    }

    fun notifyChanged() {
        val h = (instance.heightForCandidatesArea * 0.8f).toInt()
        val p = (instance.heightForCandidatesArea * 0.05f).toInt()
        if (h == itemHeight && p == mMenuPadding) return
        itemHeight = h
        mMenuPadding = p
        notifyDataSetChanged()
    }

    /**
     * 语音聆听态切换后单独刷新语音条目：DiffUtil 按条目内容相等会跳过该 ViewHolder 的重新绑定，
     * 而“变红 + 呼吸动画”是由 [isVoiceListening] 的实时状态决定的，不走条目数据差异，
     * 这里显式通知一次，保证聆听态/结束态都能重新套用颜色与动画。
     */
    fun notifyVoiceItemChanged() {
        val pos = items.indexOfFirst { it.skbMenuMode == SkbMenuMode.VoiceInput }
        if (pos >= 0) notifyItemChanged(pos)
    }
}