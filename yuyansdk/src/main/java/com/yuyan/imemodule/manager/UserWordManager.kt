package com.yuyan.imemodule.manager

import com.yuyan.imemodule.libs.pinyin4j.PinyinHelper
import com.yuyan.imemodule.libs.pinyin4j.format.HanyuPinyinCaseType
import com.yuyan.imemodule.libs.pinyin4j.format.HanyuPinyinOutputFormat
import com.yuyan.imemodule.libs.pinyin4j.format.HanyuPinyinToneType
import com.yuyan.imemodule.libs.pinyin4j.format.HanyuPinyinVCharType

/**
 * 词库拼音工具：拼音生成、T9 编码与导入词库缓存刷新。
 * 用户自造词由 Rime 引擎 userdb 负责，常用语由引擎原生短语库负责，这里不再写 custom_phrase.txt。
 */
object UserWordManager {

    private val noToneFormat = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    /**
     * 将汉字转为全拼（无声调小写）
     */
    fun autoGeneratePinyin(word: String): String {
        if (word.isBlank()) return ""
        return runCatching {
            PinyinHelper.toHanYuPinyin(word, noToneFormat, " ").lowercase()
        }.getOrNull().orEmpty().ifEmpty { word.lowercase() }
    }

    /**
     * 格式化拼音，确保字音音节之间以空格分隔，以便 Rime 引擎 custom_phrase 词库精准分词出词
     */
    fun formatPinyinWithSpaces(pinyin: String, word: String): String {
        if (pinyin.contains(" ")) return pinyin.lowercase()
        return autoGeneratePinyin(word).ifBlank { pinyin.lowercase() }
    }

    /**
     * 将英文拼音转为 T9 数字按键序列
     */
    fun wordToT9Key(word: String): String {
        val clean = word.replace(" ", "")
        val sb = StringBuilder(clean.length)
        for (ch in clean.lowercase()) {
            when (ch) {
                'a', 'b', 'c' -> sb.append('2')
                'd', 'e', 'f' -> sb.append('3')
                'g', 'h', 'i' -> sb.append('4')
                'j', 'k', 'l' -> sb.append('5')
                'm', 'n', 'o' -> sb.append('6')
                'p', 'q', 'r', 's' -> sb.append('7')
                't', 'u', 'v' -> sb.append('8')
                'w', 'x', 'y', 'z' -> sb.append('9')
                else -> if (ch.isDigit()) sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 导入词库变更后刷新候选缓存。
     *
     * 说明：自造词与词频已交回 Rime 引擎 userdb，常用语已迁到引擎原生 yuyan_phrases.txt，
     * 这里不再生成 custom_phrase.txt（该文件原本也没有被 schema 加载，属于死代码）。
     */
    fun syncCustomPhraseFile(reloadSchema: Boolean = false) {
        com.yuyan.inputmethod.CustomEngine.clearCache()
    }
}
