package com.yuyan.imemodule.data.theme.bds

import com.yuyan.imemodule.manager.InputModeSwitcher
import java.io.File

data class BdsKeySpec(
    val index: Int,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val backStyle: Int? = null,
    val foreStyles: List<Int> = emptyList(),
    /** FORE_STYLE 的摆放类型，百度用它区分居中/贴边，例如回车 39 是贴右上。 */
    val posType: List<Int> = emptyList(),
    val center: String? = null,
    val show: String? = null,
    val up: String? = null,
    val down: String? = null,
    val leftAction: String? = null,
    val rightAction: String? = null,
    val hold: String? = null,
    val holdSym: String? = null,
    val touchLeft: Float? = null,
    val touchTop: Float? = null,
    val touchWidth: Float? = null,
    val touchHeight: Float? = null,
)

class BdsLayout(
    val name: String,
    val designWidth: Int,
    val designHeight: Int,
    val keys: List<BdsKeySpec>,
)

class BdsVariant(
    val prefix: String,
    val rootDir: File,
    val designWidth: Int,
    val designHeight: Int,
    val css: BdsCss,
    val tiles: Map<String, BdsTile>,
    val layouts: Map<String, BdsLayout>,
    val imagePaths: Map<String, String>,
    val panelBackStyle: Int?,
    val candBackStyle: Int?,
) {
    /** 样式 id → 键帽图是否已经烘焙了文字/图标，懒计算结果缓存在这里。 */
    val bakedStyleCache = HashMap<Int, Boolean>()

    fun style(id: Int?): BdsStyle? = css.style(id)

    fun tile(name: String?): BdsTile? = name?.let { tiles[it.lowercase()] }

    fun imagePath(name: String?): String? = name?.let { imagePaths[it.lowercase()] }

    /**
     * 只用来找“视觉模板”：给本输入法的按键挑一张百度键帽图。
     * 不会用这里的 VIEW_RECT 替换本输入法布局。
     */
    fun layoutFor(skbValue: Int): BdsLayout? {
        val candidates = when (skbValue) {
            // 26 键优先用 en_26：它的 BACK_STYLE 是 anjian26 的完整 26 键底图
            // （含 Q/W/O/P 的照片底），FORE_STYLE 才是字母/符号。
            // py_26 在“乱序17”皮肤里只剩下 17 个字母，直接套 26 键会缺键。
            InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_PINYIN -> listOf("en_26", "en_26s", "py_26", "def_26")
            InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_ABC -> listOf("en_26", "en_26s", "py_26")
            InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN -> listOf("py_9", "def_9")
            InputModeSwitcher.MASK_SKB_LAYOUT_NUMBER -> listOf("num_26", "num_9", "num")
            InputModeSwitcher.MASK_SKB_LAYOUT_LX17 -> listOf("py_26", "en_26", "17-py_26", "17-py_9", "def_26")
            else -> emptyList()
        }
        candidates.forEach { name ->
            layouts[name]?.takeIf { it.keys.isNotEmpty() }?.let { return it }
        }
        return null
    }
}

class BdsSkin(
    val name: String,
    val rootDir: File,
    val port: BdsVariant?,
    val land: BdsVariant?,
    val info: Map<String, String>,
) {
    fun variant(landscape: Boolean): BdsVariant? = if (landscape) land ?: port else port ?: land

    val displayName: String
        get() = info["NAME"]?.takeIf { it.isNotBlank() } ?: name
}

object BdsSkinLoader {

    private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    fun load(rootDir: File, name: String, preferDark: Boolean = false): BdsSkin {
        // 有些包把所有资源放在顶层 skin/ 目录里；先下钻到真正包含 Info.txt 的目录，
        // 避免逻辑路径去掉 skin/ 前缀后，图片实际路径却指到不存在的目录。
        val baseDir = resolveBaseDir(rootDir, preferDark)
        val allFiles = HashMap<String, ByteArray>()
        baseDir.walkTopDown()
            .filter { it.isFile }
            .forEach { file ->
                val relative = file.relativeTo(baseDir).invariantSeparatorsPath
                allFiles[relative] = file.readBytes()
            }

        val rootOnly = allFiles.filterKeys { !it.startsWith("port/") && !it.startsWith("land/") }
        val port = buildVariant(allFiles, rootOnly, "port", baseDir)
        val land = buildVariant(allFiles, rootOnly, "land", baseDir)
        val rootVariant = buildVariant(allFiles, rootOnly, "", baseDir)
        val infoBytes = allFiles["Info.txt"]
            ?: File(rootDir, "Info.txt").takeIf { it.isFile }?.readBytes()
        val info = infoBytes?.let { BdsIni.parse(it).sections[""]?.values } ?: emptyMap()

        if (port == null && land == null && rootVariant == null) {
            throw IllegalArgumentException("皮肤内没有可用布局")
        }
        return BdsSkin(
            name = name,
            rootDir = baseDir,
            port = port ?: rootVariant,
            land = land ?: rootVariant ?: port,
            info = info,
        )
    }

    /**
     * 找出真正放 port/land/res 的目录。
     *
     * 老皮肤：根目录直接有 port/、land/、res/。
     * 新皮肤：根目录只有 Info.txt，真正的资源在 light/ 或 dark/ 下面，
     * 每个主题目录里再分 port/、land/、res/。
     * 其它皮肤也可能多套一层 skin/。统一往下找，不写死目录名。
     */
    private fun resolveBaseDir(rootDir: File, preferDark: Boolean = false): File {
        fun looksLikeThemeRoot(dir: File): Boolean {
            return File(dir, "port").isDirectory ||
                File(dir, "land").isDirectory ||
                File(dir, "gen.ini").isFile
        }
        if (looksLikeThemeRoot(rootDir)) return rootDir

        val candidates = rootDir.walkTopDown()
            .maxDepth(4)
            .filter { it.isDirectory && looksLikeThemeRoot(it) }
            .toList()
        if (preferDark) {
            candidates.firstOrNull { it.name.equals("dark", true) || it.name.equals("night", true) }
                ?.let { return it }
        }
        // 有 light/日间就用它，其次任意一个；只有 dark 的包也能导入。
        candidates.firstOrNull { it.name.equals("light", true) }?.let { return it }
        candidates.firstOrNull { it.name.equals("day", true) }?.let { return it }
        candidates.firstOrNull { it.name.equals("dark", true) }?.let { return it }
        return candidates.firstOrNull() ?: rootDir
    }

    /** 这个皮肤包里是否存在指定的深色/浅色主题目录。 */
    fun hasThemeMode(rootDir: File, dark: Boolean): Boolean {
        fun looksLikeThemeRoot(dir: File): Boolean {
            return File(dir, "port").isDirectory ||
                File(dir, "land").isDirectory ||
                File(dir, "gen.ini").isFile
        }
        if (!dark && looksLikeThemeRoot(rootDir)) return true
        return rootDir.walkTopDown()
            .maxDepth(4)
            .filter { it.isDirectory && looksLikeThemeRoot(it) }
            .any {
                if (dark) it.name.equals("dark", true) || it.name.equals("night", true)
                else it.name.equals("light", true) || it.name.equals("day", true)
            }
    }

    private fun buildVariant(
        allFiles: Map<String, ByteArray>,
        rootOnly: Map<String, ByteArray>,
        prefix: String,
        rootDir: File,
    ): BdsVariant? {
        val merged = LinkedHashMap<String, ByteArray>()
        merged.putAll(rootOnly)
        if (prefix.isNotEmpty()) {
            allFiles.forEach { (path, bytes) ->
                if (path.startsWith("$prefix/")) {
                    merged[path.removePrefix("$prefix/")] = bytes
                }
            }
        }

        val genBytes = merged["gen.ini"] ?: return null
        val gen = BdsIni.parse(genBytes)
        val size = parseSize(gen.value("PANEL", "SIZE"))
        val designWidth = size.first
        val designHeight = size.second

        val css = merged["res/default.css"]?.let { BdsCss.parse(it) } ?: BdsCss(emptyMap())

        val tiles = LinkedHashMap<String, BdsTile>()
        merged.forEach { (path, bytes) ->
            if (path.startsWith("res/", true) && path.endsWith(".til", true)) {
                val tileName = File(path).nameWithoutExtension.lowercase()
                runCatching { BdsTile.parse(bytes) }.getOrNull()?.let { tiles[tileName] = it }
            }
        }

        val imagePaths = LinkedHashMap<String, String>()
        merged.forEach { (path, _) ->
            if (!path.startsWith("res/", true)) return@forEach
            val ext = File(path).extension.lowercase()
            if (ext in imageExtensions) {
                val actualPath = if (prefix.isNotEmpty() && allFiles.containsKey("$prefix/$path")) {
                    "$prefix/$path"
                } else {
                    path
                }
                imagePaths[File(path).nameWithoutExtension.lowercase()] =
                    File(rootDir, actualPath).absolutePath
            }
        }

        val layouts = LinkedHashMap<String, BdsLayout>()
        merged.forEach { (path, bytes) ->
            if (!path.endsWith(".ini", true)) return@forEach
            val base = File(path).nameWithoutExtension.lowercase()
            if (base in setOf("gen", "help", "logo")) return@forEach
            val layout = runCatching { parseLayout(base, bytes, designWidth, designHeight) }.getOrNull()
            if (layout != null && layout.keys.isNotEmpty()) layouts[base] = layout
        }

        if (layouts.isEmpty()) return null

        return BdsVariant(
            prefix = prefix,
            rootDir = rootDir,
            designWidth = designWidth,
            designHeight = designHeight,
            css = css,
            tiles = tiles,
            layouts = layouts,
            imagePaths = imagePaths,
            panelBackStyle = gen.value("PANEL", "BACK_STYLE")?.toIntOrNull(),
            candBackStyle = gen.value("CAND", "BACK_STYLE")?.toIntOrNull(),
        )
    }

    private fun parseLayout(name: String, bytes: ByteArray, designWidth: Int, designHeight: Int): BdsLayout? {
        val ini = BdsIni.parse(bytes)
        val keys = ArrayList<BdsKeySpec>()
        ini.sections.forEach { (sectionName, section) ->
            val index = sectionName.removePrefix("KEY").toIntOrNull() ?: return@forEach
            val rect = BdsIni.parseCsvInts(section["VIEW_RECT"])
            if (rect.size < 4 || rect[2] <= 0 || rect[3] <= 0) return@forEach
            val touch = BdsIni.parseCsvInts(section["TOUCH_RECT"])
            keys.add(
                BdsKeySpec(
                    index = index,
                    left = rect[0].toFloat(),
                    top = rect[1].toFloat(),
                    width = rect[2].toFloat(),
                    height = rect[3].toFloat(),
                    backStyle = section["BACK_STYLE"]?.toIntOrNull(),
                    foreStyles = BdsIni.parseCsvInts(section["FORE_STYLE"]),
                    posType = BdsIni.parseCsvInts(section["POS_TYPE"]),
                    center = section["CENTER"]?.takeIf { it.isNotBlank() },
                    show = section["SHOW"]?.takeIf { it.isNotBlank() },
                    up = section["UP"]?.takeIf { it.isNotBlank() },
                    down = section["DOWN"]?.takeIf { it.isNotBlank() },
                    leftAction = section["LEFT"]?.takeIf { it.isNotBlank() },
                    rightAction = section["RIGHT"]?.takeIf { it.isNotBlank() },
                    hold = section["HOLD"]?.takeIf { it.isNotBlank() },
                    holdSym = section["HOLDSYM"]?.takeIf { it.isNotBlank() },
                    touchLeft = touch.getOrNull(0)?.toFloat(),
                    touchTop = touch.getOrNull(1)?.toFloat(),
                    touchWidth = touch.getOrNull(2)?.toFloat(),
                    touchHeight = touch.getOrNull(3)?.toFloat(),
                )
            )
        }
        if (keys.isEmpty()) return null
        keys.sortBy { it.index }
        return BdsLayout(name, designWidth, designHeight, keys)
    }

    private fun parseSize(raw: String?): Pair<Int, Int> {
        val values = BdsIni.parseCsvInts(raw)
        if (values.size >= 2 && values[0] > 0 && values[1] > 0) return values[0] to values[1]
        return 1125 to 595
    }
}
