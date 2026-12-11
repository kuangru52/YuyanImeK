package com.yuyan.imemodule.adapter

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.emoji2.widget.EmojiTextView
import androidx.recyclerview.widget.RecyclerView
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.callback.OnRecyclerItemClickListener
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.manager.AutoUserWordManager
import com.yuyan.imemodule.manager.UserWordManager
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.service.UserDictCandidateDeleter
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.inputmethod.CustomEngine
import com.yuyan.inputmethod.RimeEngine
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
        // 长按删除候选栏词条：按原版语燕的逻辑走——只允许删用户词典里的词
        view.setOnLongClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition == RecyclerView.NO_POSITION || DictDecoder.isAssociate) return@setOnLongClickListener false
            val word = DictDecoder.getCandidate(currentPosition)?.text.orEmpty().trim()
            if (word.isBlank()) return@setOnLongClickListener false

            val source = resolveDeletableSource(currentPosition, word)
            if (source == null) {
                // 系统词库 / 导入词库里的词，原版就是一句提示，不给删
                Toast.makeText(view.context, R.string.user_dict_candidate_not_deletable, Toast.LENGTH_SHORT).show()
                return@setOnLongClickListener true
            }

            // 确认框和位置都照原版：非聚焦 PopupWindow，以键盘视图为中心弹出
            UserDictCandidateDeleter.confirmDelete(findKeyboardAnchor(view), word) {
                performDeleteCandidate(word, source)
            }
            true
        }
    }

    /** 可删除词的来源 */
    private enum class DeletableSource {
        /** Rime 用户词典里的词（自造词 / 自动学习词），走引擎精确删除 */
        RIME_USER_DICT,

        /** 我们自己词库里的词（个性化短语、学习词），直接删这行记录 */
        OWN_WORD_BANK
    }

    /**
     * 判定这条候选能不能删、该从哪儿删。
     *
     * 原版做法：问引擎"这条候选是不是用户词典里的词"，是才允许删，否则提示不可删。
     * 我们额外还有一份自己的词库（个性化短语 / 学习词），同样的词也都算"用户自造"，允许真删。
     */
    private fun resolveDeletableSource(position: Int, word: String): DeletableSource? {
        val rimeIndex = DictDecoder.indexInRimeCandidates(position)
        if (rimeIndex >= 0 && RimeEngine.isRimeUserDictCandidate(rimeIndex)) {
            return DeletableSource.RIME_USER_DICT
        }
        if (existsInOwnWordBank(word)) {
            return DeletableSource.OWN_WORD_BANK
        }
        return null
    }

    private fun existsInOwnWordBank(word: String): Boolean = try {
        val hasUserWord = DataBaseKT.instance.userWordDao().queryByWord(word) != null
        val hasPhrase = runCatching { DataBaseKT.instance.phraseDao().queryByContent(word) != null }.getOrDefault(false)
        hasUserWord || hasPhrase
    } catch (e: Throwable) {
        e.printStackTrace()
        false
    }

    /**
     * 找键盘视图（InputView）作为弹窗锚点：原版就是把确认框以键盘为中心弹出的。
     */
    private fun findKeyboardAnchor(from: View): View {
        var current: View? = from
        while (current != null) {
            if (current is com.yuyan.imemodule.keyboard.InputView) return current
            current = current.parent as? View
        }
        return from.rootView
    }


    /**
     * 真正的删除（原版逻辑）：把词从用户词典里真正抹掉，而不是拉黑屏蔽，删完之后还能重新造出来。
     */
    private fun performDeleteCandidate(rawWord: String, source: DeletableSource) {
        val appContext = try {
            Launcher.instance.context
        } catch (e: Throwable) {
            null
        }
        runCatching {
            val cleanWord = rawWord.trim()
            if (cleanWord.isEmpty()) return

            // 0. 先把还在防抖队列里的待落盘自造词确认掉，否则它会在几秒后又被写回数据库
            AutoUserWordManager.confirmPendingUserWordSync()

            // 1. 原版路径：让引擎精确删掉这一条用户词典记录（只删这一条，系统词库和其它学习词不动）
            if (source == DeletableSource.RIME_USER_DICT) {
                val rimeIndex = RimeEngine.showCandidates.indexOfFirst { it.text == cleanWord }
                if (rimeIndex >= 0) {
                    RimeEngine.deleteRimeUserDictCandidate(rimeIndex)
                }
            }

            // 2. 我们自己的词库：同样直接删行，不写任何屏蔽名单
            DataBaseKT.instance.userWordDao().deleteByWord(cleanWord)
            runCatching { DataBaseKT.instance.phraseDao().deleteByContent(cleanWord) }

            // 3. 清缓存并原地刷新候选栏（不新建窗口、不重载 Schema，键盘保持展开）
            CustomEngine.clearCache()
            UserWordManager.syncCustomPhraseFile(reloadSchema = false)
            DictDecoder.updateDecodingCandidate()

            appContext?.let {
                Toast.makeText(
                    it,
                    it.getString(R.string.user_dict_candidate_deleted_toast, cleanWord),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.onFailure { e ->
            e.printStackTrace()
            appContext?.let {
                Toast.makeText(it, R.string.user_dict_candidate_delete_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun getItemCount(): Int {
        return DictDecoder.candidateSize
    }

    fun activeCandidates(activeCandNo:Int) {
        mActiveCandNo = activeCandNo
    }

    fun notifyChanged() {
        // 候选栏重绘（继续打字、翻页、上屏）时顺手收起确认框，避免它挂在一个已经不存在的候选上
        UserDictCandidateDeleter.dismiss()
        notifyDataSetChanged()
    }

    inner class SymbolHolder(view: View) : RecyclerView.ViewHolder(view) {
        var textView: EmojiTextView = view.findViewById(R.id.gv_candidates_bar_item)
        init {
            textView.setTextColor(activeTheme.candidateTextColor)
        }
    }
}
