package com.yuyan.imemodule.utils

import android.content.Context

/**
 * 单字 → 拼音（无调，取第一读音）的轻量查询表。
 *
 * 数据来自随包的 8105 规范字表注音（assets/pinyin_char.tsv），
 * 用于 14 键全拼「锁定了某个音节后，只留首字读音相符的候选」。
 */
object PinyinDict {

    private var map: HashMap<Char, String>? = null
    /** 音节 → 按注音表文件顺序（即字频从高到低）排列的单字，供 14 键首音节单字兜底 */
    private var bySyllable: LinkedHashMap<String, ArrayList<Char>>? = null

    /** 只在第一次真正需要时读资源，之后常驻内存 */
    fun ensureLoaded(context: Context) {
        if (map != null) return
        val loaded = HashMap<Char, String>(9000)
        val grouped = LinkedHashMap<String, ArrayList<Char>>()
        try {
            context.assets.open("pinyin_char.tsv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab == 1 && line.length > tab + 1) {
                        val ch = line[0]
                        val py = line.substring(tab + 1).trim()
                        loaded[ch] = py
                        grouped.getOrPut(py) { ArrayList() }.add(ch)
                    }
                }
            }
        } catch (_: Exception) {
            // 资源缺失时退化为「不过滤」
        }
        map = loaded
        bySyllable = grouped
    }

    fun pinyinOf(ch: Char): String? = map?.get(ch)

    /** 整词的注音串（各字首读音直接拼接），遇到不认识的字符返回 null */
    fun pinyinOfText(text: String): String? {
        val m = map ?: return null
        val sb = StringBuilder(text.length * 3)
        for (ch in text) {
            val py = m[ch] ?: return null
            sb.append(py)
        }
        return sb.toString()
    }

    /** 某个音节对应的单字，按注音表顺序（字频从高到低）；无则空表 */
    fun orderedChars(syllable: String): List<Char> =
        bySyllable?.get(syllable) ?: emptyList()
}
