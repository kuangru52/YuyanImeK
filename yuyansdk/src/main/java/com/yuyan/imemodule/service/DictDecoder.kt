package com.yuyan.imemodule.service

import androidx.lifecycle.MutableLiveData
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.ChineseCharFilterMode
import com.yuyan.inputmethod.RimeEngine
import com.yuyan.inputmethod.core.CandidateListItem

/**
 * 词库解码操作对象
 */
object DictDecoder {

    var activeCandidate = 0  //当前显示候选词位置
    var activeCandidateBar = 0  //当前显示候选词位置
    // 候选词列表
    val candidatesLiveData = MutableLiveData<List<CandidateListItem>>()
    // 是否是联想词
    var isAssociate = false
    var justCommittedAssociateWord = false // 记录是否刚提交了联想词
    var sessionCommittedText: String = "" // 记录当前会话中已分步上屏的文本

    val candidates: List<CandidateListItem>
        get() = candidatesLiveData.value ?: emptyList()

    val candidateSize: Int
        get() = candidates.size

    val composingStrForDisplay: String
        get() {
            val comp = RimeEngine.showComposition
            if (activeStrokeFilterSequence.isEmpty()) return comp
            val strokeDisplay = activeStrokeFilterSequence.joinToString("") {
                CharFirstStrokeMap.getLabelByCode(it)
            }
            return if (comp.isBlank()) strokeDisplay else "$comp $strokeDisplay"
        }

    val composingStrForCommit: String
        get() {
            val preCommit = RimeEngine.preCommitText
            if (preCommit.isNotBlank()) return preCommit
            val comp = RimeEngine.showComposition.ifBlank { RimeEngine.uncommittedComposition }
            return comp.replace("'", "").trim()
        }

    val uncommittedComposition: String
        get() = RimeEngine.uncommittedComposition

    val prefixs: Array<String>
        get() = RimeEngine.getPrefixs()

    fun getCandidate(index: Int): CandidateListItem? {
        return candidates.getOrNull(index)
    }

    val nextPageCandidates: Array<CandidateListItem>
        get() = RimeEngine.getNextPageCandidates()

    fun cacheCandidates(list: Array<CandidateListItem> = emptyArray(), associate: Boolean = false): List<CandidateListItem> {
        if (list.isNotEmpty()) {
            isAssociate = associate
            updateCandidatesValue(list.toList())
        }
        return candidates
    }

    fun inputAction() {}
    fun selectPrefix() {}
    fun deleteAction() {}
    fun getAssociateWord() {}

    private fun updateCandidatesValue(list: List<CandidateListItem>) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            candidatesLiveData.value = list
        } else {
            candidatesLiveData.postValue(list)
        }
    }

    /**
     * 候选栏位置 → RimeEngine.showCandidates 里的真实位置。
     *
     * 候选栏展示前可能被笔画筛选、生僻字筛选过滤过，位置不能直接当引擎下标用，
     * 这里按词面文本回查，供"长按删除用户词"定位到正确的引擎候选。
     */
    fun indexInRimeCandidates(position: Int): Int {
        val item = getCandidate(position) ?: return -1
        return RimeEngine.showCandidates.indexOfFirst { it.text == item.text }
    }

    // 连续笔画筛选序列 (手心输入法模式)
    val activeStrokeFilterSequence = ArrayList<Int>()
    val activeStrokeFilter: Int
        get() = activeStrokeFilterSequence.lastOrNull() ?: 0

    /** 邮箱后缀联想：输入 @ 后给出常用邮箱域名，点选直接补齐 */
    var isEmailSuggesting = false
        private set

    private val emailDomains = listOf(
        "qq.com", "163.com", "126.com", "gmail.com", "outlook.com", "foxmail.com",
        "sina.com", "139.com", "189.cn", "aliyun.com", "icloud.com", "hotmail.com",
        "yeah.net", "sohu.com", "yahoo.com", "live.com", "msn.com", "protonmail.com",
        "googlemail.com", "me.com"
    )

    private const val EMAIL_MAX_CANDIDATES = 6

    /** 上屏了 @ 后进入邮箱联想 */
    fun enterEmailSuggest() {
        isEmailSuggesting = true
        updateEmailCandidates("")
    }

    fun exitEmailSuggest() {
        if (!isEmailSuggesting) return
        isEmailSuggesting = false
        updateCandidatesValue(emptyList())
    }

    /** 若该位置是邮箱联想候选，取出域名并结束联想 */
    fun takeEmailCandidate(candId: Int): String? {
        if (!isEmailSuggesting) return null
        val item = candidatesLiveData.value?.getOrNull(candId) ?: return null
        isEmailSuggesting = false
        // 丢掉可能残留的英文 composition，随后由调用方上屏完整域名
        RimeEngine.reset()
        updateCandidatesValue(emptyList())
        return item.text
    }

    private fun updateEmailCandidates(rawPrefix: String) {
        val prefix = rawPrefix.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
        val list = emailDomains.filter { it.startsWith(prefix) }.take(EMAIL_MAX_CANDIDATES)
        isAssociate = false
        activeCandidate = 0
        activeCandidateBar = 0
        updateCandidatesValue(list.map { CandidateListItem("", it) })
    }

    /**
     * 重置候选词
     */
    fun reset() {
        isEmailSuggesting = false
        isAssociate = false
        justCommittedAssociateWord = false
        sessionCommittedText = ""
        activeCandidate = 0
        activeCandidateBar = 0
        activeStrokeFilterSequence.clear()
        RimeEngine.reset()
        updateCandidatesValue(emptyList())
    }

    /**
     * 追加笔画筛选（连续点选）
     */
    fun appendStrokeFilter(strokeCode: Int) {
        activeStrokeFilterSequence.add(strokeCode)
        activeCandidate = 0
        activeCandidateBar = 0
        applyStrokeFilter()
    }

    /**
     * 移除末尾笔画（删除键优先消费笔画）
     * @return 如果成功回退了一笔则返回 true，如果本无笔画筛选则返回 false
     */
    fun popStrokeFilter(): Boolean {
        if (activeStrokeFilterSequence.isNotEmpty()) {
            activeStrokeFilterSequence.removeAt(activeStrokeFilterSequence.size - 1)
            activeCandidate = 0
            activeCandidateBar = 0
            applyStrokeFilter()
            return true
        }
        return false
    }

    fun clearStrokeFilter() {
        if (activeStrokeFilterSequence.isNotEmpty()) {
            activeStrokeFilterSequence.clear()
            activeCandidate = 0
            activeCandidateBar = 0
            applyStrokeFilter()
        }
    }

    private fun applyStrokeFilter() {
        var filtered = filterCandidatesByStrokeSequence(RimeEngine.showCandidates, activeStrokeFilterSequence)
        filtered = filterRareCandidates(filtered)
        updateCandidatesValue(filtered)
    }

    private fun isChineseChar(code: Int): Boolean {
        return (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF) || (code in 0xF900..0xFAFF) || (code in 0x20000..0x323AF)
    }

    /**
     * 根据规范汉字过滤模式 (全部字库 / 一二三级 8105字 / 一二级 6500字 / 一级 3500字) 过滤生僻字
     * 注意：用户自造词 / 导入扩展词库词条 (comment == "📋") 必须 100% 豁免保留，绝不强行裁切！
     */
    fun filterRareCandidates(list: List<CandidateListItem>): List<CandidateListItem> {
        val mode = AppPrefs.getInstance().input.chineseCharFilterMode.getValue()
        if (mode == ChineseCharFilterMode.ALL || list.isEmpty()) return list

        val size = list.size
        val filtered = ArrayList<CandidateListItem>(size)
        for (i in 0 until size) {
            val item = list[i]
            // 用户扩展词库/自造词标志，必须 100% 保留！
            if (item.comment == "📋") {
                filtered.add(item)
                continue
            }
            val text = item.text
            var hasRare = false
            var idx = 0
            val len = text.length
            while (idx < len) {
                val codePoint = text.codePointAt(idx)
                val ch = text[idx]
                val isRare = when (mode) {
                    ChineseCharFilterMode.LEVEL_1 -> !CharFirstStrokeMap.isLevel1Char(ch)
                    ChineseCharFilterMode.LEVEL_1_2 -> !CharFirstStrokeMap.isLevel1And2Char(ch)
                    ChineseCharFilterMode.LEVEL_1_2_3 -> !CharFirstStrokeMap.isLevel123Char(ch)
                    else -> false
                }
                if (isChineseChar(codePoint) && isRare) {
                    hasRare = true
                    break
                }
                idx += Character.charCount(codePoint)
            }
            if (!hasRare) {
                filtered.add(item)
            }
        }
        return filtered
    }

    /**
     * 根据连续笔画序列（对应短语中每个汉字的首笔）对候选词列表过滤
     * 规则：第 i 个笔画(1..5) 对应匹配候选词中第 i 个汉字的首笔；允许单字/短候选词匹配其对应前缀笔画
     */
    private fun filterCandidatesByStrokeSequence(list: List<CandidateListItem>, strokes: List<Int>): List<CandidateListItem> {
        if (strokes.isEmpty() || list.isEmpty()) return list

        val strokeCount = strokes.size
        val filtered = ArrayList<CandidateListItem>(list.size)

        for (item in list) {
            if (item.comment == "📋") {
                filtered.add(item)
                continue
            }
            if (item.comment == "🔤") {
                continue
            }
            val text = item.text
            if (text.isEmpty()) {
                continue
            }
            val checkLen = minOf(text.length, strokeCount)
            var matches = true
            for (i in 0 until checkLen) {
                val strokeCode = strokes[i]
                if (strokeCode <= 0) continue
                // 扩展区汉字是代理对，按 Char 取到的半个字不参与判断
                if (Character.isHighSurrogate(text[i]) || Character.isLowSurrogate(text[i])) continue
                val mask = CharFirstStrokeMap.getFirstStrokeMask(text[i])
                // 两套表都查不到的字放行，不因缺数据误杀
                if (mask != 0 && (mask and (1 shl (strokeCode - 1))) == 0) {
                    matches = false
                    break
                }
            }
            if (matches) {
                filtered.add(item)
            }
        }
        return filtered
    }

    val isCandidatesEmpty: Boolean
        get() = (candidatesLiveData.value?.size ?: 0) == 0

    val candidatesCount: Int
        get() = candidatesLiveData.value?.size ?: 0

    /**
     * 选择候选词并提交到输入框
     */
    fun chooseDecodingCandidate(candId: Int): String {
        var candidate = ""
        val isHandWriting = InputModeSwitcher.skbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_HANDWRITING
        val currentList = candidatesLiveData.value ?: emptyList()
        val wasAssociate = isAssociate

        if (!isHandWriting) {
            val showCandidates = RimeEngine.showCandidates
            val rawRimeIndex = candId

            if (rawRimeIndex >= 0) {
                val chosenItem = if (candId in currentList.indices) currentList[candId] else null

                val realIndexToPass = if (chosenItem != null && showCandidates.isNotEmpty()) {
                    val candidateItem = showCandidates.getOrNull(candId)
                    if (candidateItem != null && candidateItem.text == chosenItem.text) {
                        candId
                    } else {
                        val idxByText = showCandidates.indexOfFirst { it.text == chosenItem.text }
                        if (idxByText != -1) idxByText else candId
                    }
                } else candId

                val safeIndex = realIndexToPass.coerceIn(0, showCandidates.size.coerceAtLeast(1) - 1)
                val englishOffset = if (safeIndex > 0 && showCandidates.isNotEmpty()) {
                    var count = 0
                    for (i in 0 until safeIndex) {
                        if (showCandidates.getOrNull(i)?.comment == "🔤") count++
                    }
                    count
                } else 0
                val realRimeIndex = (realIndexToPass - englishOffset).coerceAtLeast(0)

                val selectedWord = RimeEngine.selectCandidate(realRimeIndex)
                val newCandidates = RimeEngine.showCandidates
                val clickedText = if (candId in currentList.indices) currentList[candId].text else selectedWord.orEmpty()

                // 选择候选词后更新笔画筛选：若拼音输入全部完结上屏则清空；若尚有剩余未上屏拼音，则按已选字数顺延消费对应的笔画数
                if (activeStrokeFilterSequence.isNotEmpty()) {
                    if (RimeEngine.showComposition.isBlank()) {
                        activeStrokeFilterSequence.clear()
                    } else {
                        val consumedCount = clickedText.length.coerceAtMost(activeStrokeFilterSequence.size)
                        repeat(consumedCount) {
                            if (activeStrokeFilterSequence.isNotEmpty()) {
                                activeStrokeFilterSequence.removeAt(0)
                            }
                        }
                    }
                }
                val fullCommit = RimeEngine.preCommitText.ifEmpty { clickedText }
                val incrementalCommit = if (sessionCommittedText.isNotEmpty() && fullCommit.startsWith(sessionCommittedText)) {
                    fullCommit.substring(sessionCommittedText.length)
                } else {
                    fullCommit
                }
                if (incrementalCommit.isNotEmpty() && !wasAssociate) {
                    sessionCommittedText += incrementalCommit
                }
                candidate = incrementalCommit

                if (newCandidates.isNotEmpty()) {
                    updateDecodingCandidate()
                } else {
                    updateCandidatesValue(emptyList())
                }
                justCommittedAssociateWord = wasAssociate
            }
        } else { // 手写
            candidate = if (candId in currentList.indices) currentList[candId].text else ""
            justCommittedAssociateWord = false
            reset()
        }
        return candidate
    }

    /**
     * 对输入的拼音进行查询。
     */
    fun updateDecodingCandidate() {
        // 邮箱联想优先：@ 之后只看引擎里尚未上屏的字母作前缀
        if (isEmailSuggesting) {
            updateEmailCandidates(RimeEngine.showComposition)
            return
        }

        val candidates = RimeEngine.showCandidates
        val showComposition = RimeEngine.showComposition

        if (showComposition.isNotBlank() && candidates.isEmpty()) {
            isAssociate = false
            val filtered = filterRareCandidates(listOf(CandidateListItem("", showComposition)))
            updateCandidatesValue(filtered)
            return
        }

        if (candidates.isEmpty()) {
            isAssociate = false
            updateCandidatesValue(emptyList())
            return
        }

        isAssociate = showComposition.isBlank()
        var filtered = filterCandidatesByStrokeSequence(candidates, activeStrokeFilterSequence)
        filtered = filterRareCandidates(filtered)
        updateCandidatesValue(filtered)
    }

    /**
     * 根据传入的上下文上屏字词触发动态联想推荐
     */
    fun triggerAssociationWordPrediction(committedText: String) {
        if (committedText.isBlank()) {
            reset()
            return
        }

        val appPrefs = AppPrefs.getInstance()
        val assocMode = appPrefs.input.chinesePredictionMode.getValue()
        if (assocMode == com.yuyan.imemodule.prefs.behavior.ChineseAssociationMode.DISABLED) {
            reset()
            return
        }

        RimeEngine.predictAssociationWords(committedText)
        val assocList = RimeEngine.showCandidates

        if (assocList.isNotEmpty()) {
            isAssociate = true
            activeCandidate = 0
            activeCandidateBar = 0
            val filtered = filterRareCandidates(assocList)
            updateCandidatesValue(filtered)
        } else {
            reset()
        }
    }
}
