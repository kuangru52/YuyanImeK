package com.yuyan.imemodule.adapter

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.callback.OnRecyclerItemClickListener
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.manager.UserWordManager
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.inputmethod.RimeEngine
import com.yuyan.inputmethod.core.Rime
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import splitties.dimensions.dp
import android.widget.Toast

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
        // 长按删除自造词/候选词：直接弹窗询问用户确认删除
        view.setOnLongClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition == RecyclerView.NO_POSITION || DictDecoder.isAssociate) return@setOnLongClickListener false
            val word = DictDecoder.getCandidate(currentPosition)?.text.orEmpty()
            if (word.isBlank()) return@setOnLongClickListener false

            // 确保当前刚打完、尚未触发防抖落盘的自造词立即写入数据库
            com.yuyan.imemodule.manager.AutoUserWordManager.confirmPendingUserWord()

            val context = view.context
            val dialog = AlertDialog.Builder(context)
                .setTitle(R.string.user_dict_candidate_delete_title)
                .setMessage(context.getString(R.string.user_dict_candidate_delete_message, word))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.user_dict_candidate_delete) { _, _ ->
                    runCatching {
                        // 1. 从 SQLite 数据库删除 (user_word 及 phrase 表)
                        val userWord = runCatching { DataBaseKT.instance.userWordDao().queryByWord(word) }.getOrNull()
                        if (userWord != null) {
                            DataBaseKT.instance.userWordDao().deleteById(userWord.id)
                        }
                        DataBaseKT.instance.userWordDao().deleteByWord(word)

                        val phrase = runCatching { DataBaseKT.instance.phraseDao().queryByContent(word) }.getOrNull()
                        if (phrase != null) {
                            DataBaseKT.instance.phraseDao().deleteByContent(word)
                        }

                        // 2. 尝试从 Rime 引擎调起 Shift+Delete 清理 Rime 内存中的用户词条
                        val showCandidates = RimeEngine.showCandidates
                        val realRimeIndex = currentPosition - RimeEngine.customPhraseSize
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

                        // 4. 异步落盘 custom_phrase.txt 并重载 Schema
                        ThreadPoolUtils.executeSingleton {
                            UserWordManager.syncCustomPhraseFile(reloadSchema = true)
                        }

                        Toast.makeText(Launcher.instance.context, R.string.user_dict_candidate_deleted, Toast.LENGTH_SHORT).show()
                        DictDecoder.updateDecodingCandidate()
                    }.onFailure { e ->
                        e.printStackTrace()
                        Toast.makeText(Launcher.instance.context, R.string.user_dict_candidate_delete_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                .create()

            val window = dialog.window
            if (window != null) {
                if (context !is android.app.Activity) {
                    window.setType(WindowManager.LayoutParams.TYPE_INPUT_METHOD)
                    val token = view.windowToken
                        ?: view.rootView?.windowToken
                        ?: KeyboardManager.instance.currentContainer?.windowToken
                        ?: KeyboardManager.instance.currentContainer?.rootView?.windowToken
                    token?.let {
                        val lp = window.attributes
                        lp.token = it
                        window.attributes = lp
                    }
                }
            }
            try {
                dialog.show()
            } catch (e: Exception) {
                e.printStackTrace()
            }
            true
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
