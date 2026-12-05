package com.yuyan.imemodule.adapter

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import com.yuyan.imemodule.R
import com.yuyan.imemodule.callback.OnRecyclerItemClickListener
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.inputmethod.core.CandidateListItem
import splitties.dimensions.dp

/**
 * 候选词界面适配器（性能优化版）
 * 1. 采用 DiffUtil 差量比对，消除全盘重绘
 * 2. 预计算 Padding / Margin 像素值，避免每次 bind 重复计算 dp
 * 3. 消除 onBindViewHolder 内部闭包创建，复用全局单一点击分发器
 */
class CandidatesAdapter(context: Context?) :
    RecyclerView.Adapter<CandidatesAdapter.SymbolHolder>() {
    private val inflater: LayoutInflater = LayoutInflater.from(context)
    private var overrideTheme: Theme? = null
    var activeTheme: Theme
        get() = overrideTheme ?: ThemeManager.activeTheme
        set(value) {
            overrideTheme = value
            cachedKeyBgColor = 0
            notifyItemRangeChanged(0, itemCount, PAYLOAD_THEME_CHANGED)
        }
    private val textColor: Int get() = activeTheme.keyTextColor
    private var mOnItemClickListener: OnRecyclerItemClickListener? = null
    fun setOnItemClickLitener(mOnItemClickLitener: OnRecyclerItemClickListener?) {
        mOnItemClickListener = mOnItemClickLitener
    }

    private val currentList = ArrayList<CandidateListItem>()

    private val padFirstHorizontalPx = (context?.dp(12f) ?: 0f).toInt()
    private val padFirstVerticalPx = (context?.dp(6f) ?: 0f).toInt()
    private val marginFirstPx = (context?.dp(3f) ?: 0f).toInt()
    private val padNormalPx = (context?.dp(10f) ?: 0f).toInt()
    private val cornerRadiusPx = context?.dp(6f) ?: 0f

    private var cachedKeyBgColor: Int = 0
    private var activeBgDrawable: GradientDrawable? = null

    companion object {
        private const val VIEW_TYPE_FIRST = 0
        private const val VIEW_TYPE_NORMAL = 1
        private const val PAYLOAD_THEME_CHANGED = 1
    }

    private val internalClickListener = View.OnClickListener { v ->
        val holder = v.tag as? SymbolHolder ?: return@OnClickListener
        val pos = holder.bindingAdapterPosition
        if (pos != RecyclerView.NO_POSITION) {
            mOnItemClickListener?.onItemClick(this@CandidatesAdapter, v, pos)
        }
    }

    private fun getActiveBgDrawable(color: Int): GradientDrawable {
        if (activeBgDrawable == null || cachedKeyBgColor != color) {
            cachedKeyBgColor = color
            activeBgDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(color)
            }
        }
        return activeBgDrawable!!
    }

    fun submitCandidates(newList: List<CandidateListItem> = DictDecoder.candidates) {
        val diffCallback = CandidateDiffCallback(currentList, newList)
        val diffResult = DiffUtil.calculateDiff(diffCallback)
        currentList.clear()
        currentList.addAll(newList)
        diffResult.dispatchUpdatesTo(this)
    }

    override fun getItemViewType(position: Int): Int {
        return if (position == 0) VIEW_TYPE_FIRST else VIEW_TYPE_NORMAL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SymbolHolder {
        val view = inflater.inflate(R.layout.sdk_item_recyclerview_candidates, parent, false)
        val holder = SymbolHolder(view)

        holder.textView.tag = holder
        holder.textView.setOnClickListener(internalClickListener)

        val lp = holder.textView.layoutParams as? FlexboxLayoutManager.LayoutParams
            ?: FlexboxLayoutManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.flexBasisPercent = -1f

        if (viewType == VIEW_TYPE_FIRST) {
            holder.textView.setPadding(padFirstHorizontalPx, padFirstVerticalPx, padFirstHorizontalPx, padFirstVerticalPx)
            lp.setMargins(marginFirstPx, marginFirstPx, marginFirstPx, marginFirstPx)
        } else {
            holder.textView.setPadding(padNormalPx, padNormalPx, padNormalPx, padNormalPx)
            lp.setMargins(0, 0, 0, 0)
        }
        holder.textView.layoutParams = lp

        return holder
    }

    override fun onBindViewHolder(holder: SymbolHolder, position: Int) {
        val candidate = currentList.getOrNull(position) ?: DictDecoder.candidates.getOrNull(position) ?: return
        val view = holder.textView

        view.text = candidate.text
        view.setTextColor(textColor)

        if (position == 0) {
            view.background = getActiveBgDrawable(activeTheme.keyBackgroundColor)
        } else {
            view.background = null
        }
    }

    override fun onBindViewHolder(holder: SymbolHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_THEME_CHANGED)) {
            val view = holder.textView
            view.setTextColor(textColor)
            if (position == 0) {
                view.background = getActiveBgDrawable(activeTheme.keyBackgroundColor)
            }
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun getItemCount(): Int {
        return if (currentList.isNotEmpty()) currentList.size else DictDecoder.candidateSize
    }

    inner class SymbolHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textView: EmojiTextView = view.findViewById(R.id.gv_candidates_item)

        init {
            textView.setTextColor(textColor)
            textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, instance.candidateTextSize)
        }
    }

    private class CandidateDiffCallback(
        private val oldList: List<CandidateListItem>,
        private val newList: List<CandidateListItem>
    ) : DiffUtil.Callback() {

        override fun getOldListSize(): Int = oldList.size

        override fun getNewListSize(): Int = newList.size

        override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            return oldList[oldItemPosition].text == newList[newItemPosition].text
        }

        override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
            val oldItem = oldList[oldItemPosition]
            val newItem = newList[newItemPosition]
            return oldItem.text == newItem.text && oldItem.comment == newItem.comment
        }
    }
}
