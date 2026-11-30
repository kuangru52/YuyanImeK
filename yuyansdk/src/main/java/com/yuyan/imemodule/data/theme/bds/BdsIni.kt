package com.yuyan.imemodule.data.theme.bds

import java.nio.charset.Charset

/**
 * 轻量 INI 解析器，兼容百度皮肤的 UTF-8 BOM、CRLF、重复 key、没有 section 的 Info.txt。
 */
class BdsIni private constructor(
    val sections: LinkedHashMap<String, BdsSection>,
) {

    data class BdsSection(
        val name: String,
        val values: LinkedHashMap<String, String> = LinkedHashMap(),
    ) {
        operator fun get(key: String): String? = values[key.uppercase()]
        fun int(key: String): Int? = get(key)?.trim()?.toIntOrNull()
        fun float(key: String): Float? = get(key)?.trim()?.toFloatOrNull()
        fun bool(key: String): Boolean = get(key)?.trim() == "1"
    }

    operator fun get(name: String): BdsSection? = sections[name.uppercase()]

    fun value(section: String, key: String): String? = get(section)?.get(key)

    companion object {
        private val SECTION_REGEX = Regex("""^\[(.+)]$""")

        fun parse(bytes: ByteArray): BdsIni = parse(decode(bytes))

        fun parse(text: String): BdsIni {
            val sections = LinkedHashMap<String, BdsSection>()
            var current = BdsSection("")
            sections[""] = current

            text.removePrefix("\uFEFF")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .lineSequence()
                .forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#") || line.startsWith(";") || line.startsWith("//")) {
                        return@forEach
                    }
                    val sectionMatch = SECTION_REGEX.matchEntire(line)
                    if (sectionMatch != null) {
                        val name = sectionMatch.groupValues[1].trim().uppercase()
                        current = sections.getOrPut(name) { BdsSection(name) }
                        return@forEach
                    }
                    val index = line.indexOf('=')
                    if (index <= 0) return@forEach
                    val key = line.substring(0, index).trim().uppercase()
                    val value = line.substring(index + 1).trim()
                    if (key.isNotEmpty()) current.values[key] = value
                }
            return BdsIni(sections)
        }

        fun decode(bytes: ByteArray): String {
            val utf8 = runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault("")
            val replacementCount = utf8.count { it == '\uFFFD' }
            if (replacementCount == 0) return utf8
            return runCatching { String(bytes, Charset.forName("GBK")) }.getOrDefault(utf8)
        }

        fun parseCsvInts(raw: String?): List<Int> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(',', ' ', '\t')
                .mapNotNull { it.trim().toIntOrNull() }
        }

        fun parseColor(raw: String?): Int? {
            if (raw.isNullOrBlank()) return null
            val clean = raw.trim()
                .removePrefix("#")
                .removePrefix("0x")
                .removePrefix("0X")
            return try {
                when (clean.length) {
                    6 -> (0xFF000000L or clean.toLong(16)).toInt()
                    8 -> clean.toLong(16).toInt()
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
