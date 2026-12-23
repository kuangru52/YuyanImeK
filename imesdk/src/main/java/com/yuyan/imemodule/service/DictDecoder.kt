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
            // 14 键全拼：已点选的音节按「bai du」这样浮在候选区上方，剩下没选的码继续跟在后面
            if (InputModeSwitcher.skbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14 &&
                p14LockSyllables.isNotEmpty()
            ) {
                val raw = RimeEngine.rawComposition.lowercase().filter { it in 'a'..'z' }
                val rest = if (p14LockKeysUsed in 0..raw.length) raw.substring(p14LockKeysUsed) else ""
                return (p14LockSyllables + listOfNotNull(rest.ifEmpty { null })).joinToString(" ")
            }
            val comp = restorePreeditOrder(RimeEngine.showComposition)
            if (activeStrokeFilterSequence.isEmpty()) return comp
            val strokeDisplay = activeStrokeFilterSequence.joinToString("") {
                CharFirstStrokeMap.getLabelByCode(it)
            }
            return if (comp.isBlank()) strokeDisplay else "$comp $strokeDisplay"
        }

    /**
     * 还原拼音编码的显示顺序。
     *
     * 引擎的 preedit 在遇到分词符时会重新分段，把 `'` 挪到音节段前面、并丢掉后段的字母
     * （例如 `q'e` 被显示成 `'q`）。这里以引擎的原始键入序列为准，一旦发现字母序列与
     * preedit 不一致，就按键入顺序重建显示串，其余情况原样返回（保留九键/全键的空格分段）。
     */
    private fun restorePreeditOrder(preedit: String): String {
        if (preedit.isEmpty()) return preedit
        // 双拼的显示串是一两个键位展开出来的完整拼音，字母数天生和键入串不同，重排只会把它还原成键位串
        if (RimeEngine.isDoublePinYinSchema) return preedit
        // 14 键同理：showComposition 已经是合并码翻出来的真拼音（xue xi / xu），
        // 按键入串重排会把它还原成 zce'zu 这种码串，直接原样显示
        if (InputModeSwitcher.skbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14) return preedit
        val raw = RimeEngine.rawComposition
        if (raw.isEmpty()) return preedit
        val preeditLetters = preedit.lowercase().filter { it in 'a'..'z' }
        val rawLetters = raw.lowercase().filter { it in 'a'..'z' }
        if (preeditLetters.isEmpty() || preeditLetters == rawLetters) return preedit
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' -> sb.append(ch.lowercaseChar())
                ch == '\'' || ch == ' ' -> if (sb.isNotEmpty() && sb.last() != '\'') sb.append('\'')
            }
        }
        return sb.toString().trim('\'').ifEmpty { preedit }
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

    /** 中英混输英文候选的默认候选栏位置：第 3 个（下标 2），中文候选可信时才用它 */
    private const val ENGLISH_SLOT_INDEX = 2

    /** 中英混输每轮最多补几条英文词，避免占满候选栏 */
    private const val ENGLISH_MAX_CANDIDATES = 2

    /** 17 键单键时，这一键在长按弹窗里的字母要全给出来（CM 一格就 4 个），不按两条截断 */
    private const val ENGLISH_SINGLE_KEY_CANDIDATES = 8

    /** 中英混输英文候选的标记（复用引擎候选的 comment 字段，只做标记不显示） */
    private const val ENGLISH_COMMENT = "🔤"

    /** 当前这一轮列出来的域名候选（用于判断点中的是不是域名） */
    private var currentEmailItems: List<CandidateListItem> = emptyList()

    /** 上屏了 @ 后进入邮箱联想 */
    fun enterEmailSuggest() {
        isEmailSuggesting = true
        currentEmailItems = emailDomains.take(EMAIL_MAX_CANDIDATES).map { CandidateListItem("", it) }
        isAssociate = false
        activeCandidate = 0
        activeCandidateBar = 0
        updateCandidatesValue(currentEmailItems)
    }

    fun exitEmailSuggest() {
        if (!isEmailSuggesting) return
        isEmailSuggesting = false
        currentEmailItems = emptyList()
        updateCandidatesValue(emptyList())
    }

    /**
     * 邮箱联想：按已经打出的前缀过滤域名，追加在正常候选后面。
     * 正常候选（拼音/英文/数字）一个都不动，所以「接着打字」和「点域名」可以并存。
     */
    private fun matchedEmailCandidates(rawPrefix: String): List<CandidateListItem> {
        val prefix = rawPrefix.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
        return emailDomains.asSequence()
            .filter { it.startsWith(prefix) }
            .take(EMAIL_MAX_CANDIDATES)
            .map { CandidateListItem("", it) }
            .toList()
    }

    /** 联想期间上屏的单个字母不打断联想（英文模式下字母是直接上屏的） */
    fun keepsEmailSuggest(text: String): Boolean =
        isEmailSuggesting && text.length == 1 &&
            (text[0].isLetterOrDigit() || text[0] == '.' || text[0] == '-' || text[0] == '_')

    /** 若该位置是域名联想候选，取出域名并结束联想 */
    fun takeEmailCandidate(candId: Int): String? {        if (!isEmailSuggesting) return null
        val item = candidatesLiveData.value?.getOrNull(candId) ?: return null
        if (currentEmailItems.none { it.text == item.text }) return null
        isEmailSuggesting = false
        currentEmailItems = emptyList()
        // 丢掉可能残留的英文 composition，随后由调用方上屏完整域名
        RimeEngine.reset()
        updateCandidatesValue(emptyList())
        return item.text
    }

    /** 中英混输：这一轮列出来的 9 键 / 乱序 17 键英文候选 */
    private var currentEnglishItems: List<CandidateListItem> = emptyList()

    /** 其中属于用户自造英文词的那部分：它们要压在中文候选前面，永远排第一 */
    private var currentUserEnglishItems: List<CandidateListItem> = emptyList()

    /**
     * 中英混输：当前键位编码能对上的英文单词。
     *
     * 9 键 / 乱序 17 键送给引擎的编码本身就是键位字母串，英文单词逐字母映射后落在同一串上，
     * 所以这里拿原始编码直接查英文词表即可（拼音全键不走这条路，引擎自己的 echo 就是单词）。
     * 开关沿用「输入设置 → 中英混输」，之前只对拼音全键生效，现在一并覆盖 9 键与乱序 17 键。
     *
     * 用户自造词（用户词库 → 英文自造词）优先于内置词表，且排在最前面。
     */
    private fun buildEnglishCandidates(): List<CandidateListItem> {
        val layout = InputModeSwitcher.skbLayout
        // 英文键盘（26 键拼写模式）：引擎的英文候选只来自内置词表，用户自造词得自己补进去，
        // 敲 kuan 就要先出 kuangru，和 9 键 / 乱序 17 键补全完全一致。
        if (layout == InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_ABC) {
            // 关掉「英文候选」时是纯直输：字母逐个直接上屏，没有组合串，也就没有候选栏可以插
            if (!AppPrefs.getInstance().input.abcSearchEnglishCell.getValue()) {
                currentUserEnglishItems = emptyList()
                return emptyList()
            }
            val letters = RimeEngine.rawComposition.filter { it in 'a'..'z' || it in 'A'..'Z' }
            if (letters.isBlank()) {
                currentUserEnglishItems = emptyList()
                return emptyList()
            }
            val items = EnglishWordStore.prefixMatches(letters)
                .take(ENGLISH_MAX_CANDIDATES)
                .map { CandidateListItem(ENGLISH_COMMENT, it) }
            currentUserEnglishItems = items
            return items
        }
        if (!AppPrefs.getInstance().input.cnEnInput.getValue()) {
            currentUserEnglishItems = emptyList()
            return emptyList()
        }
        val isT9 = layout == InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN
        val isLx17 = layout == InputModeSwitcher.MASK_SKB_LAYOUT_LX17 ||
                layout == InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14
        if (!isT9 && !isLx17) {
            currentUserEnglishItems = emptyList()
            return emptyList()
        }
        val code = RimeEngine.rawComposition
        if (code.isBlank()) {
            currentUserEnglishItems = emptyList()
            return emptyList()
        }
        val englishLimit = if (!isT9 && code.length == 1) ENGLISH_SINGLE_KEY_CANDIDATES else ENGLISH_MAX_CANDIDATES
        val userItems = EnglishCandidatePredictor.predictUserWords(code, isT9)
            .take(englishLimit)
            .map { CandidateListItem(ENGLISH_COMMENT, it) }
        currentUserEnglishItems = userItems
        EnglishCandidatePredictor.preload()
        val dictItems = EnglishCandidatePredictor.predict(code, isT9)
            .asSequence()
            .filter { word -> userItems.none { it.text.equals(word, ignoreCase = true) } }
            .take(englishLimit)
            .map { CandidateListItem(ENGLISH_COMMENT, it) }
            .toList()
        return userItems + dictItems
    }

    /**
     * 中英混输：英文候选该插在第几位。
     *
     * 固定第三位会让「和来信 / 何来」「啥下批内」这类逐音节硬拼出来的生造词压在 hello、shopping 前面，
     * 所以改成看首个中文候选的成色：
     * - 三字及以上的多字组合，绝大多数是引擎按音节拼接的，不像是真词 → 英文排第一；
     * - 单字、双字更像词典里真实存在的词（词频通常不低）→ 中文留在前面，英文仍插第三位；
     * - 首个候选里混了生僻字 → 同样不可信，英文排第一；
     * - 一个中文候选都没有（只有拼写串）→ 英文直接排第一。
     */
    private fun englishInsertIndex(base: List<CandidateListItem>): Int {
        val first = base.firstOrNull { it.comment != ENGLISH_COMMENT } ?: return 0
        val text = first.text
        if (text.isEmpty()) return 0
        // 用户扩展词库/自造词：用户自己的词优先，英文照旧往后放
        if (first.comment == "📋") return minOf(ENGLISH_SLOT_INDEX, base.size)
        val chineseChars = text.filter { isChineseChar(it.code) }
        // 没有汉字（纯拼写串、数字、符号），中文这一侧没有可比较的候选
        if (chineseChars.isEmpty()) return 0
        if (chineseChars.length >= 3) return 0
        val hasRare = chineseChars.any { !CharFirstStrokeMap.isLevel1And2Char(it) }
        return if (hasRare) 0 else minOf(ENGLISH_SLOT_INDEX, base.size)
    }

    /**
     * 英文候选合并：用户自造词直接压在最前面，内置词表词仍按 [englishInsertIndex] 定的位置插。
     */
    private fun mergeEnglishCandidates(
        base: List<CandidateListItem>,
        english: List<CandidateListItem>
    ): List<CandidateListItem> {
        if (english.isEmpty()) return base
        val existing = HashSet<String>(base.size)
        for (item in base) existing.add(item.text.lowercase())
        val userTexts = currentUserEnglishItems.mapTo(HashSet()) { it.text.lowercase() }
        val userItems = english.filter {
            val text = it.text.lowercase()
            text in userTexts && text !in existing
        }
        val dictItems = english.filter {
            val text = it.text.lowercase()
            text !in userTexts && text !in existing
        }
        if (userItems.isEmpty() && dictItems.isEmpty()) return base
        if (dictItems.isEmpty()) {
            return ArrayList<CandidateListItem>(base.size + userItems.size).apply {
                addAll(userItems)
                addAll(base)
            }
        }
        val insertAt = englishInsertIndex(base)
        return ArrayList<CandidateListItem>(base.size + userItems.size + dictItems.size).apply {
            addAll(userItems)
            addAll(base.subList(0, insertAt))
            addAll(dictItems)
            addAll(base.subList(insertAt, base.size))
        }
    }

    /** 若该位置是中英混输的英文候选，取出单词并清空编码，随后由调用方上屏 */
    fun takeEnglishCandidate(candId: Int): String? {
        if (currentEnglishItems.isEmpty()) return null
        val item = candidatesLiveData.value?.getOrNull(candId) ?: return null
        if (currentEnglishItems.none { it.text == item.text }) return null
        currentEnglishItems = emptyList()
        // 整串编码都归这个英文词，清掉不再让引擎残留拼音
        RimeEngine.reset()
        updateCandidatesValue(emptyList())
        return item.text
    }

    /**
     * 重置候选词
     */
    fun reset() {
        isEmailSuggesting = false
        isAssociate = false
        currentEnglishItems = emptyList()
        currentUserEnglishItems = emptyList()
        justCommittedAssociateWord = false
        sessionCommittedText = ""
        activeCandidate = 0
        activeCandidateBar = 0
        activeStrokeFilterSequence.clear()
        clearPinyin14LockSyllables()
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
        // 邮箱联想：域名候选只是追加在正常候选后面，打字照旧走拼音/英文流程
        currentEmailItems = if (isEmailSuggesting) {
            matchedEmailCandidates(RimeEngine.showComposition).also { if (it.isEmpty()) isEmailSuggesting = false }
        } else {
            emptyList()
        }
        val emailItems = currentEmailItems

        // 中英混输：9 键 / 乱序 17 键的英文候选插在第 3 位
        val englishItems = buildEnglishCandidates()
        currentEnglishItems = englishItems

        val candidates = RimeEngine.showCandidates
        val showComposition = RimeEngine.showComposition

        if (showComposition.isNotBlank() && candidates.isEmpty()) {
            isAssociate = false
            val filtered = filterRareCandidates(listOf(CandidateListItem("", showComposition)))
            val merged = mergeEnglishCandidates(filtered, englishItems)
            updateCandidatesValue(if (emailItems.isEmpty()) merged else merged + emailItems)
            return
        }

        if (candidates.isEmpty()) {
            isAssociate = false
            currentEnglishItems = emptyList()
            currentUserEnglishItems = emptyList()
            updateCandidatesValue(emailItems)
            return
        }

        isAssociate = showComposition.isBlank()
        var filtered = filterCandidatesByStrokeSequence(candidates, activeStrokeFilterSequence)
        filtered = filterRareCandidates(filtered)
        filtered = filterCandidatesByPinyin14Lock(filtered)
        val merged = mergeEnglishCandidates(filtered, englishItems)
        updateCandidatesValue(if (emailItems.isEmpty()) merged else merged + emailItems)
    }

    // ---------------- 14 键全拼：已选定的音节（相当于九键 selectPrefix 之后的状态） ----------------
    /** 已点选的音节，按顺序保存，例如 [bai, du] */
    private val p14LockSyllables = ArrayList<String>()
    /** 这些音节一共吃掉了几个按键 */
    private var p14LockKeysUsed: Int = 0
    private var p14LockLetters: String = ""

    val pinyin14LockSyllables: List<String>
        get() = p14LockSyllables

    val pinyin14LockKeysUsed: Int
        get() = p14LockKeysUsed

    val pinyin14LockLetters: String
        get() = p14LockLetters

    /** 追加一个已点选的音节 */
    fun appendPinyin14LockSyllable(syllable: String, keysUsed: Int, refreshCandidates: Boolean = true) {
        if (syllable.isEmpty()) return
        p14LockSyllables.add(syllable)
        p14LockKeysUsed += keysUsed
        p14LockLetters += syllable
        if (!refreshCandidates) return
        var list = filterCandidatesByStrokeSequence(RimeEngine.showCandidates, activeStrokeFilterSequence)
        list = filterRareCandidates(list)
        list = filterCandidatesByPinyin14Lock(list)
        updateCandidatesValue(list)
    }

    fun clearPinyin14LockSyllables() {
        if (p14LockSyllables.isEmpty() && p14LockLetters.isEmpty()) return
        p14LockSyllables.clear()
        p14LockKeysUsed = 0
        p14LockLetters = ""
    }

    fun filterCandidatesByPinyin14Lock(list: List<CandidateListItem>): List<CandidateListItem> {
        if (p14LockLetters.isEmpty() || list.isEmpty()) return list
        if (InputModeSwitcher.skbLayout != InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14) return list
        val kept = list.filter { item ->
            val pinyin = com.yuyan.imemodule.utils.PinyinDict.pinyinOfText(item.text)
            pinyin != null && pinyin.startsWith(p14LockLetters)
        }
        // 一条都不剩就别把候选清空，宁可维持原样
        return kept.ifEmpty { list }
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
