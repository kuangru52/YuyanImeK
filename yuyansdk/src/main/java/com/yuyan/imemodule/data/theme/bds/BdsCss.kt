package com.yuyan.imemodule.data.theme.bds

/**
 * default.css 的样式表。一个样式可以同时包含图片（NM_IMG/HL_IMG）和字体、颜色、边框。
 */
data class BdsImageRef(val name: String, val tile: Int)

data class BdsStyle(
    val id: Int,
    val nmImg: BdsImageRef? = null,
    val hlImg: BdsImageRef? = null,
    val nmColor: Int? = null,
    val hlColor: Int? = null,
    val borderColor: Int? = null,
    val borderSize: Float? = null,
    val fontSize: Float? = null,
    val fontWeight: Int? = null,
    val show: String? = null,
    val info: String? = null,
)

class BdsCss(val styles: Map<Int, BdsStyle>) {

    fun style(id: Int?): BdsStyle? = id?.let { styles[it] }

    companion object {
        fun parse(bytes: ByteArray): BdsCss {
            val ini = BdsIni.parse(bytes)
            val styles = LinkedHashMap<Int, BdsStyle>()
            ini.sections.forEach { (name, section) ->
                val id = name.removePrefix("STYLE").toIntOrNull() ?: return@forEach
                styles[id] = BdsStyle(
                    id = id,
                    nmImg = parseImageRef(section["NM_IMG"]),
                    hlImg = parseImageRef(section["HL_IMG"]),
                    nmColor = BdsIni.parseColor(section["NM_COLOR"]),
                    hlColor = BdsIni.parseColor(section["HL_COLOR"]),
                    borderColor = BdsIni.parseColor(section["BORDER_COLOR"]),
                    borderSize = section.float("BORDER_SIZE"),
                    fontSize = section.float("FONT_SIZE"),
                    fontWeight = section.int("FONT_WEIGHT"),
                    show = section["SHOW"],
                    info = section["INFO"],
                )
            }
            return BdsCss(styles)
        }

        private fun parseImageRef(raw: String?): BdsImageRef? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(',')
            val name = parts.getOrNull(0)?.trim().orEmpty()
            if (name.isEmpty()) return null
            val tile = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
            return BdsImageRef(name, tile)
        }
    }
}
