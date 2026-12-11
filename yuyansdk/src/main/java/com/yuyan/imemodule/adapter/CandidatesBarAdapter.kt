package com.yuyan.imemodule.adapter

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.callback.OnRecyclerItemClickListener
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.manager.UserWordManager
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.imemodule.utils.DialogStyleUtils
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils
import com.yuyan.inputmethod.RimeEngine
import com.yuyan.inputmethod.core.Rime
import splitties.dimensions.dp

/**
 * 候选词界面适配器
 */
class CandidatesBarAdapter(context: Context?) :
    RecyclerView.Adapter<CandidatesBarAdapter.SymbolHolder>() {
    private val inflater: LayoutInflater
    private var mOnItemClickListener: OnRecyclerItemClickListener? = null
    private var mActiveCandNo:Int = 0
    private var overrideTheme: Theme? = null
    var activeTheme: Theme
        get() = overrideTheme ?: ThemeManager.activeTheme
        set(value) {
            overrideTheme = value
        }
    fun setOnItemClickLitener(mOnItemClickLitener: OnRecyclerItemClickListener?) {
        mOnItemClickListener = mOnItemClickLitener
    }

    init {
        mActiveCandNo = 0
        inflater = LayoutInflater.from(context)
    }

    companion object {
        private const val VIEW_TYPE_FIRST = 0
        private const val VIEW_TYPE_NORMAL = 1
    }

    override fun getItemViewType(position: Int): Int {
        return if (position == 0) VIEW_TYPE_FIRST else VIEW_TYPE_NORMAL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SymbolHolder {
        val view = inflater.inflate(R.layout.sdk_item_recyclerview_candidates_bar, parent, false)
        return SymbolHolder(view)
    }

    private var activeBgDrawable: GradientDrawable? = null
    private var activeBgColor: Int = 0

    private fun getActiveBgDrawable(color: Int, radiusPx: Float): GradientDrawable {
        if (activeBgDrawable == null || activeBgColor != color) {
            activeBgColor = color
            activeBgDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(color)
            }
        }
        return activeBgDrawable!!
    }

    override fun onBindViewHolder(holder: SymbolHolder, position: Int) {
        if (DictDecoder.isCandidatesEmpty || (position !in DictDecoder.candidates.indices)) return
        holder.textView.text = DictDecoder.candidates[position].text
        holder.textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, instance.candidateTextSize)
        val customTypeface = com.yuyan.imemodule.data.theme.CustomFontManager.getTypeface(holder.textView.context)
        holder.textView.typeface = customTypeface ?: android.graphics.Typeface.DEFAULT

        val view = holder.textView
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams

        val activePosition = if (mActiveCandNo > 0) mActiveCandNo - 1 else 0

        if (position == activePosition) {
            view.background = getActiveBgDrawable(activeTheme.keyBackgroundColor, view.dp(6f))
            view.setPadding(view.dp(12f).toInt(), 0, view.dp(12f).toInt(), 0)
            lp?.let {
                val verticalMargin = view.dp(5f).toInt()
                val sideMargin = view.dp(4f).toInt()
                it.setMargins(sideMargin, verticalMargin, sideMargin, verticalMargin)
                view.layoutParams = it
            }
        } else {
            view.background = null
            view.setPadding(view.dp(10f).toInt(), 0, view.dp(10f).toInt(), 0)
            lp?.let {
                it.setMargins(0, 0, 0, 0)
                view.layoutParams = it
            }
        }

        view.setTextColor(activeTheme.candidateTextColor)
        if (mOnItemClickListener != null) {
            view.setOnClickListener { v: View? ->
                mOnItemClickListener!!.onItemClick(this@CandidatesBarAdapter, v, position)
            }
        }
        // 长按删除自造词/候选词：只要词存在于 user_word 数据库表中即允许长按删除（涵盖历史自造词/未命名词库及自动学习词）
        view.setOnLongClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition == RecyclerView.NO_POSITION || DictDecoder.isAssociate) return@setOnLongClickListener false
            val word = DictDecoder.getCandidate(currentPosition)?.text.orEmpty().trim()
            if (word.isBlank()) return@setOnLongClickListener false

            // 1. 同步确认刚打完、尚未触发防抖落盘的待落盘自造词
            com.yuyan.imemodule.manager.AutoUserWordManager.confirmPendingUserWordSync()

            // 2. 查询数据库该词是否在用户词库中
            val userWord = runCatching { DataBaseKT.instance.userWordDao().queryByWord(word) }.getOrNull()

            // 如果该词不在用户词库表中（属于系统内置词），提示无法删除
            if (userWord == null) {
                Toast.makeText(view.context, R.string.user_dict_candidate_not_deletable, Toast.LENGTH_SHORT).show()
                return@setOnLongClickListener true
            }

            // 3. 确实存在于用户词库中，弹出确认删除卡片对话框
            showDeleteConfirmPopup(view, word, userWord.id, currentPosition)
            true
        }
    }

    private fun showDeleteConfirmPopup(anchorView: View, word: String, userWordId: Long, position: Int) {
        val context = anchorView.context
        val isDark = DialogStyleUtils.isDarkUiMode(context)

        val cardBgColor = if (isDark) Color.parseColor("#2C2C2E") else Color.parseColor("#FFFFFF")
        val titleTextColor = if (isDark) Color.parseColor("#FFFFFF") else Color.parseColor("#000000")
        val msgTextColor = if (isDark) Color.parseColor("#EBEBF5") else Color.parseColor("#3C3C43")
        val btnDeleteColor = if (isDark) Color.parseColor("#34C759") else Color.parseColor("#059669")
        val btnCancelColor = if (isDark) Color.parseColor("#8E8E93") else Color.parseColor("#666666")

        val density = context.resources.displayMetrics.density
        val cardPadding = (18 * density).toInt()
        val parentW = anchorView.rootView?.width ?: (360 * density).toInt()
        val cardWidth = (parentW * 0.82f).toInt().coerceIn((260 * density).toInt(), (340 * density).toInt())

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(cardPadding, cardPadding, cardPadding, cardPadding)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(cardBgColor)
            }
            elevation = 12 * density
        }

        // Title: 删除用户词
        val tvTitle = TextView(context).apply {
            text = context.getString(R.string.user_dict_candidate_delete_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(titleTextColor)
            typeface = Typeface.DEFAULT_BOLD
        }
        rootLayout.addView(tvTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Message: 确定删除“刺陵”吗？删除后该词将不再被自动联想。
        val tvMessage = TextView(context).apply {
            text = context.getString(R.string.user_dict_candidate_delete_message, word)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(msgTextColor)
            setPadding(0, (12 * density).toInt(), 0, (18 * density).toInt())
        }
        rootLayout.addView(tvMessage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Buttons: 取消 | 删除
        val btnLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        var popupWindow: PopupWindow? = null

        val btnCancel = TextView(context).apply {
            text = context.getString(android.R.string.cancel)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(btnCancelColor)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            setOnClickListener {
                popupWindow?.dismiss()
            }
        }

        val btnDelete = TextView(context).apply {
            text = context.getString(R.string.user_dict_candidate_delete)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(btnDeleteColor)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((16 * density).toInt(), (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            setOnClickListener {
                popupWindow?.dismiss()
                performDeleteCandidate(word, userWordId, position)
            }
        }

        btnLayout.addView(btnCancel)
        btnLayout.addView(btnDelete)
        rootLayout.addView(btnLayout, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        popupWindow = PopupWindow(rootLayout, cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            isOutsideTouchable = true
            isFocusable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val parentView = anchorView.rootView ?: anchorView
        popupWindow.showAtLocation(parentView, Gravity.CENTER, 0, 0)
    }

    private fun performDeleteCandidate(word: String, userWordId: Long, position: Int) {
        runCatching {
            val cleanWord = word.trim()
            // 1. 从 SQLite 数据库删除 (user_word 及 phrase 表)
            DataBaseKT.instance.userWordDao().deleteById(userWordId)
            DataBaseKT.instance.userWordDao().deleteByWord(cleanWord)

            val phrase = runCatching { DataBaseKT.instance.phraseDao().queryByContent(cleanWord) }.getOrNull()
            if (phrase != null) {
                DataBaseKT.instance.phraseDao().deleteByContent(cleanWord)
            }

            // 2. 尝试从 Rime 引擎调起 Shift+Delete 清理 Rime 内存中的用户词条
            val showCandidates = RimeEngine.showCandidates
            val realRimeIndex = position - RimeEngine.customPhraseSize
            if (realRimeIndex >= 0 && realRimeIndex < showCandidates.size) {
                runCatching {
                    val delKey = Rime.getRimeKeycodeByName("Delete")
                    if (delKey > 0) {
                        Rime.selectCandidate(realRimeIndex)
                        Rime.processKey(delKey, 1) // 1 = Shift
                    }
                }
            }

            // 3. 立即清空 CustomEngine 内存缓存
            com.yuyan.inputmethod.CustomEngine.clearCache()

            // 4. 同步落盘 custom_phrase.txt（不重载 Schema，避免输入法键盘发生折叠收起）
            UserWordManager.syncCustomPhraseFile(reloadSchema = false)

            Toast.makeText(Launcher.instance.context, R.string.user_dict_candidate_deleted, Toast.LENGTH_SHORT).show()
            DictDecoder.updateDecodingCandidate()
        }.onFailure { e ->
            e.printStackTrace()
            Toast.makeText(Launcher.instance.context, R.string.user_dict_candidate_delete_failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun getItemCount(): Int {
        return DictDecoder.candidateSize
    }

    fun activeCandidates(activeCandNo:Int) {
        mActiveCandNo = activeCandNo
    }

    fun notifyChanged() {
        notifyDataSetChanged()
    }

    inner class SymbolHolder(view: View) : RecyclerView.ViewHolder(view) {
        var textView: EmojiTextView = view.findViewById(R.id.gv_candidates_bar_item)
        init {
            textView.setTextColor(activeTheme.candidateTextColor)
        }
    }
}
