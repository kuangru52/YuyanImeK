package com.yuyan.inputmethod.util

object DoublePinYinUtils {
    val double_pinyin_abc = mapOf(
        'a' to "zh",
        'e' to "ch",
        'v' to "sh",
        ';' to "ing",
    )
    val double_pinyin_ziguang = mapOf(
        'u' to "zh",
        'a' to "ch",
        'i' to "sh",
        ';' to "ing",
    )
    val double_pinyin_ls17 = mapOf(
        'z' to "zh",
        'c' to "ch",
        's' to "sh",
    )
    // 格道17：键面把声母印在格子上，zh/ch/sh 各占一格，z/c/s 借 f/m/w 格，r/k 借 t/p 格。
    // 单键简拼时气泡按这张表还原成真正的声母，而不是键子上的那个字母。
    val double_pinyin_gedao = mapOf(
        'z' to "zh",
        'c' to "ch",
        's' to "sh",
        'f' to "z",
        'm' to "c",
        'w' to "s",
        't' to "r",
        'p' to "k",
    )
    // 首道双拼：键面把 zh/ch/sh 印在 V/I/E 上。E 同时是韵母 e，
    // 但单键只会命中简拼（零声母 e 要按两键 ee），所以气泡按声母还原成 sh。
    val double_pinyin_shoudao = mapOf(
        'v' to "zh",
        'i' to "ch",
        'e' to "sh",
    )
    val double_pinyin = mapOf(
        'v' to "zh",
        'i' to "ch",
        'u' to "sh",
        ';' to "ing",
    )

    val doublePinyinMap = mapOf(
        "double_pinyin_abc" to double_pinyin_abc,
        "double_pinyin_ziguang" to double_pinyin_ziguang,
        "double_pinyin_ls17" to double_pinyin_ls17,
        "double_pinyin_gedao" to double_pinyin_gedao,
        "double_pinyin_shoudao" to double_pinyin_shoudao,
    )

    fun getDoublePinYinComposition(rimeSchema: String, composition: String, comment: String): String {
        val table = doublePinyinMap.getOrElse(rimeSchema) { double_pinyin }
        // 17 键的键面是大写（Zh/Ch/Sh），码流也可能是大写，查表一律忽略大小写，
        // 否则单键简拼永远匹配不到表项，气泡只剩键子上那个字母。
        fun mapChar(c: Char): String = table[c.lowercaseChar()] ?: c.toString()
        val compositionList = composition.filter { it.code <= 0xFF }.split("'".toRegex())
        return buildSpannedString {
            append(composition.filter { it.code > 0xFF })
            if(comment.isEmpty()){
                composition.forEach{  char -> append(mapChar(char)) }
            } else comment.split("'").zip(compositionList).forEach { (pinyin, compo) ->
                if(compo.isEmpty()) ""
                else if (compo.length == 1) append(mapChar(compo[0]))
                else if (compo.length == 2) append(pinyin)
                else if (compo.all { it.isLowerCase() }) append(pinyin)
                else {
                    append(pinyin)
                    compo.drop(2).forEach{  char -> append(mapChar(char)) }
                }
                append("'")
            }
        }
    }
}