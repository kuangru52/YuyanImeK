package com.yuyan.imemodule.data.theme.bds

/**
 * .til 切片表：一张图集被切成 N 块，每块有 SOURCE_RECT/INNER_RECT/SCALE。
 *
 * SOURCE_RECT 是图集中的像素区域，坐标为 x/y/w/h。
 * INNER_RECT 保留原始值，后续可做九宫格；当前渲染器优先按 SOURCE_RECT 整体缩放，
 * 对绝大多数键帽已经足够，也避免误读不同皮肤厂商的 INNER_RECT 语义。
 */
data class BdsRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
}

data class BdsTileImage(
    val source: BdsRect?,
    val inner: BdsRect?,
    val scale: List<Int>,
)

class BdsTile(
    val useAlpha: Boolean,
    val tileNum: Int,
    val images: List<BdsTileImage>,
) {
    fun image(index: Int): BdsTileImage? = images.getOrNull((index - 1).coerceAtLeast(0))

    companion object {
        fun parse(bytes: ByteArray): BdsTile {
            val ini = BdsIni.parse(bytes)
            val global = ini["GLOBAL"]
            val images = ArrayList<BdsTileImage>()
            ini.sections.forEach { (name, section) ->
                if (!name.startsWith("IMG")) return@forEach
                images.add(
                    BdsTileImage(
                        source = parseRect(section["SOURCE_RECT"]),
                        inner = parseRect(section["INNER_RECT"]),
                        scale = BdsIni.parseCsvInts(section["SCALE"]),
                    )
                )
            }
            return BdsTile(
                useAlpha = global?.bool("USE_ALPHA") ?: true,
                tileNum = global?.int("TILE_NUM") ?: images.size,
                images = images,
            )
        }

        private fun parseRect(raw: String?): BdsRect? {
            val values = BdsIni.parseCsvInts(raw)
            if (values.size < 4) return null
            return BdsRect(values[0], values[1], values[2], values[3])
        }
    }
}
