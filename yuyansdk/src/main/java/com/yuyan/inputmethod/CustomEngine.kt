package com.yuyan.inputmethod

import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.UserWord
import com.yuyan.imemodule.manager.InputModeSwitcher
import java.util.concurrent.ConcurrentHashMap

/**
 * 导入词库候选层。
 *
 * K 版把原来的"自造词 / 常用语 / 日期时间"注入全部交还给了 Rime 引擎：
 * - 自造词与词频：引擎 userdb 学习（与原版一致）
 * - 常用语：引擎原生 yuyan_phrases.txt（yuyan_translator）
 * - 日期时间：引擎 yuyan_date
 * - 算式：引擎算式扫描接口
 *
 * 这里只剩一件引擎做不到的事：把用户导入的第三方词库（搜狗/百度/QQ/txt）里的词
 * 按拼音塞进候选栏。只有 fileName 非空的记录才参与，用户自造词不会走这条路。
 */
object CustomEngine {

    private val importedWordCache = ConcurrentHashMap<String, List<String>>()

    fun clearCache() {
        importedWordCache.clear()
    }

    /**
     * 根据输入拼音文本估计音节数：按元音串出现次数计，9 键的数字串按每 3 位一个音节粗估。
     * 之前按整串长度拍数字，会把 "banl"（2 个音节）当成 1 个，导致长词全被过滤掉。
     */
    private fun estimateSyllableCount(rawComposition: String): Int {
        if (rawComposition.isBlank()) return 1
        val text = rawComposition.trim()
        if (text.all { it in '0'..'9' }) {
            return ((text.length + 2) / 3).coerceAtLeast(1)
        }
        var groups = 0
        var previousIsVowel = false
        for (ch in text.lowercase()) {
            val isVowel = ch in "aeiouvü"
            if (isVowel && !previousIsVowel) groups++
            previousIsVowel = isVowel
        }
        return groups.coerceAtLeast(1)
    }

    fun processImportedWords(text: String): MutableList<String> {
        val cleanText = text.replace("'", "").replace(" ", "").trim()
        if (cleanText.isEmpty()) return mutableListOf()

        val lowerCleanText = cleanText.lowercase()
        val currentLayoutName = when (InputModeSwitcher.skbLayout) {
            InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN -> "中文 9 键"
            InputModeSwitcher.MASK_SKB_LAYOUT_LX17 -> "乱序 17"
            else -> "拼音全键"
        }
        val inputSyllables = estimateSyllableCount(text)

        val cacheKey = currentLayoutName + "|" + cleanText
        val cached = importedWordCache[cacheKey]
        if (cached != null) return cached.toMutableList()

        val rawWords = runCatching {
            val dao = DataBaseKT.instance.userWordDao()
            if (lowerCleanText.length <= 1) {
                dao.queryImportedExactByLayout(cleanText, currentLayoutName)
                    .ifEmpty { dao.queryImportedExactByLayout(lowerCleanText, currentLayoutName) }
            } else {
                dao.queryImportedByLayout(cleanText, currentLayoutName)
                    .ifEmpty { dao.queryImportedByLayout(lowerCleanText, currentLayoutName) }
            }
        }.getOrDefault(emptyList())

        val words = sortImportedWords(rawWords, inputSyllables)
        importedWordCache[cacheKey] = words
        return words.toMutableList()
    }

    /** 结合输入音节数与词长动态衰减加权，避免单音节时超长词抢占首位 */
    private fun sortImportedWords(list: List<UserWord>, inputSyllables: Int): List<String> {
        if (list.isEmpty()) return emptyList()
        val sorted = list.sortedWith(Comparator { a, b ->
            val lenA = a.word.length
            val lenB = b.word.length
            val isExactA = lenA == inputSyllables
            val isExactB = lenB == inputSyllables
            if (isExactA != isExactB) {
                return@Comparator if (isExactA) -1 else 1
            }
            val penaltyA = if (lenA > inputSyllables) (inputSyllables.toDouble() / lenA).let { it * it * 0.1 } else 1.0
            val penaltyB = if (lenB > inputSyllables) (inputSyllables.toDouble() / lenB).let { it * it * 0.1 } else 1.0
            (b.frequency * penaltyB).compareTo(a.frequency * penaltyA)
        })
        return if (inputSyllables == 1) {
            sorted.filter { it.word.length == 1 }.map { it.word } +
                sorted.filter { it.word.length > 1 }.take(2).map { it.word }
        } else {
            val maxShortLen = maxOf(3, inputSyllables + 1)
            sorted.filter { it.word.length <= maxShortLen }.map { it.word } +
                sorted.filter { it.word.length > maxShortLen }.take(4).map { it.word }
        }
    }
}