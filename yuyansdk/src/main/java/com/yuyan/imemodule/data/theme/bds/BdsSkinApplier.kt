package com.yuyan.imemodule.data.theme.bds

import android.view.KeyEvent
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs

/**
 * 只把百度皮肤的“键帽图”套到本输入法自己的按键上。
 *
 * 键位、尺寸、触摸区域全部用本输入法的 SoftKey；这里只根据键值找一张同义的
 * 百度键帽（字母 a/b/c、数字 2、退格、空格、回车……），然后把 BACK_STYLE
 * 记到 SoftKey 上。找不到同义键帽时保留原生键帽。
 */
object BdsSkinApplier {

    private val t9DigitByCode = mapOf(
        KeyEvent.KEYCODE_APOSTROPHE to '1',
        KeyEvent.KEYCODE_A to '2',
        KeyEvent.KEYCODE_D to '3',
        KeyEvent.KEYCODE_G to '4',
        KeyEvent.KEYCODE_J to '5',
        KeyEvent.KEYCODE_M to '6',
        KeyEvent.KEYCODE_P to '7',
        KeyEvent.KEYCODE_T to '8',
        KeyEvent.KEYCODE_W to '9',
        KeyEvent.KEYCODE_AT to '0',
    )

    private val fCodeByOwnCode = mapOf(
        InputModeSwitcher.USER_KEYCODE_SYMBOL to listOf("F1"),
        InputModeSwitcher.USER_KEYCODE_NUMBER to listOf("F6"),
        InputModeSwitcher.USER_KEYCODE_LANG to listOf("F15", "F16"),
        KeyEvent.KEYCODE_DEL to listOf("F36"),
        KeyEvent.KEYCODE_SPACE to listOf("F38"),
        KeyEvent.KEYCODE_ENTER to listOf("F39"),
        KeyEvent.KEYCODE_CLEAR to listOf("F40"),
    )

    fun apply(keyboard: SoftKeyboard, variant: BdsVariant, skbValue: Int) {
        val layout = variant.layoutFor(skbValue)
        // 必须保留“只有 FORE_STYLE、没有 BACK_STYLE”的键（en_26 的 Q/W/O/P），
        // 它们的底图来自覆盖两键的合成 BACK。
        val specs = layout?.keys.orEmpty()
        val isT9 = skbValue == InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN
        // 通用键帽底框：优先拿一个字母键的图，擦掉中心烘焙文字后，
        // 给所有“皮肤里没有同义键帽”的键兜底，避免它们还是原版白键。
        val baseStyleId = baseCapStyle(variant, skbValue)

        keyboard.mKeyRows.flatten().forEach { key ->
            key.bdsSkipBackground = false
            val keyW = (key.mRight - key.mLeft).coerceAtLeast(1)
            val keyH = (key.mBottom - key.mTop).coerceAtLeast(1)
            // 九键左侧那根“符号选择区”是一个跨多行的长按键。百度键帽是
            // 给单行键设计的，纵向拉满后圆角会变成枣核形；这种长条键交回
            // 本输入法自己绘制（圆角按标准行高收敛），符号由 PrefixAdapter 覆盖。
            val isTallSideSymbol = (key.code == InputModeSwitcher.USER_KEYCODE_LEFT_COMMA ||
                key.code == InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL) &&
                keyH > keyW * 1.6f
            if (isTallSideSymbol) {
                key.bdsBackStyle = genericCapStyle(variant) ?: baseCapStyle(variant, skbValue) ?: -1
                key.bdsClearGlyph = false
                key.bdsForeStyles = emptyList()
                key.bdsLetterFores = emptyList()
                key.bdsSmallText = ""
                key.bdsMnemonic = ""
                key.bdsSuppressText = true
                key.bdsSkipBackground = false
                return@forEach
            }
            val spec = findSpec(key, specs, isT9)
            // 分词键、逗号键在百度皮肤里常常没有独立键帽，直接借字母键底图，
            // 避免它们还是系统灰键。
            val forceBase = key.code == KeyEvent.KEYCODE_APOSTROPHE ||
                key.code == KeyEvent.KEYCODE_COMMA ||
                key.code == InputModeSwitcher.USER_KEYCODE_LEFT_COMMA
            var styleId = if (forceBase) null else spec?.backStyle
            var cropLeft = 0f
            var cropWidth = 1f
            if (styleId == null && spec != null) {
                // Q/W、O/P 在百度里是一张 220px 合成底图盖住两个键。
                val bg = specs.firstOrNull { bg ->
                    bg.backStyle != null && bg.center.isNullOrBlank() &&
                        bg.width >= spec.width * 1.6f &&
                        spec.left >= bg.left - 1f && spec.left < bg.left + bg.width &&
                        spec.top >= bg.top - 1f && spec.top < bg.top + bg.height
                }
                if (bg?.backStyle != null) {
                    styleId = bg.backStyle
                    cropWidth = (spec.width / bg.width).coerceIn(0.2f, 1f)
                    cropLeft = ((spec.left - bg.left) / bg.width).coerceIn(0f, 1f - cropWidth)
                }
            }
            val style = styleId?.let { variant.style(it) }
            val matched = style != null &&
                (style.nmImg != null || style.nmColor != null) &&
                (style.nmImg == null || variant.imagePath(style.nmImg.name) != null) &&
                style.nmImg?.name?.equals("blank", ignoreCase = true) != true

            if (matched) {
                key.bdsBackStyle = styleId ?: -1
                key.bdsBackCropLeft = cropLeft
                key.bdsBackCropWidth = cropWidth
                key.bdsClearGlyph = false
                key.bdsForeStyles = spec?.foreStyles.orEmpty()
                key.bdsForeTopRight = key.code == KeyEvent.KEYCODE_ENTER &&
                    spec?.posType?.firstOrNull() == 39
                key.bdsSmallText = ""
                // 乱序17 一个键上有两个/三个字母（HP、SH、oXv…），百度键帽的
                // FORE 图往往只烘焙了其中一个字母。此时宁可让本输入法自己
                // 画完整字母，也不能只显示皮肤里的那一个。
                val isLetterKey = key.code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z
                val isFuncEnglishEnabled = AppPrefs.getInstance().internal.functionKeyEnglishEnable.getValue()
                val rawLabel = key.label
                val englishLabel = com.yuyan.imemodule.entity.keyboard.convertFunctionKeyToEnglish(rawLabel)
                val isFuncWithEnglishLabel = isFuncEnglishEnabled && englishLabel != rawLabel

                if (isLetterKey) {
                    // 字母键一律用本输入法文字：单字母皮肤图与拼字图的字号
                    // 无法自然对齐，统一走原生文字才能保证 B 和 HP 完全一致。
                    key.bdsForeStyles = emptyList()
                    key.bdsLetterFores = emptyList()
                    key.bdsSuppressText = false
                } else if (isFuncWithEnglishLabel) {
                    // 开启【功能按键英文显示】且该键有对应英文标签 (如"分词"->"Split"、"重输"->"Clear"、"符号"->"Sym"、"回车"->"Enter")：
                    // 若键帽自带烘焙中文，开启擦字模式并允许原生绘制英文 Label；
                    // 若仅为纯图标/箭头，保留原图展示。
                    val hasBakedText = shouldSuppressText(spec!!, variant)
                    if (hasBakedText) {
                        key.bdsClearGlyph = true
                        key.bdsForeStyles = emptyList()
                        key.bdsSuppressText = false
                    } else {
                        key.bdsSuppressText = true
                    }
                } else {
                    key.bdsSuppressText = shouldSuppressText(spec!!, variant)
                }
                // 上滑符号和韵母统一由皮肤层绘制，字号/位置才一致；
                // 多字母键的主字母仍由本输入法原生文字绘制。
                val showSmall = AppPrefs.getInstance().keyboardSetting.keyboardSymbol.getValue()
                val showMnemonic = AppPrefs.getInstance().keyboardSetting.keyboardMnemonic.getValue()
                key.bdsSmallText = if (showSmall) {
                    key.getmKeyLabelSmall().trim()
                        .takeIf { it.isNotEmpty() && it.length <= 3 && !it.startsWith("F", true) }
                        .orEmpty()
                } else ""
                key.bdsMnemonic = if (showMnemonic) key.keyMnemonic.trim() else ""
            } else if (baseStyleId != null) {
                key.bdsBackCropLeft = 0f
                key.bdsBackCropWidth = 1f
                key.bdsBackStyle = baseStyleId
                // 兜底键帽本身没有烘焙文字，不能再走“擦字”路径，
                // 否则会被当成整块底色画成扁平矩形。
                key.bdsClearGlyph = false
                key.bdsForeStyles = emptyList()
                key.bdsForeTopRight = false
                key.bdsSmallText = ""
                key.bdsSuppressText = false
            }
        }
    }


    /** 取一个字母键的底图，供皮肤里没有同义键帽的按键兜底。 */
    fun baseCapStyle(variant: BdsVariant, skbValue: Int): Int? {
        // 优先用当前布局自己的字母键；九键皮肤没有 py_9 时，退到 26 键的
        // 字母键帽，至少保证九个数字键、分词键、逗号键都有统一底图。
        // 皮肤里有一张专用的“空白键帽”（aj 图集的第 10 格），
        // 用它兜底最稳：形状、阴影、圆角都与普通键一致，且没有烘焙文字。
        genericCapStyle(variant)?.let { return it }
        val names = when (skbValue) {
            InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN -> listOf("py_9", "def_9", "en_26", "en_26s", "py_26", "def_26")
            InputModeSwitcher.MASK_SKB_LAYOUT_NUMBER -> listOf("num_9", "num_26", "def_9", "en_26")
            else -> listOf("en_26", "en_26s", "py_26", "def_26", "py_9", "def_9")
        }
        names.forEach { name ->
            val keys = variant.layouts[name]?.keys ?: return@forEach
            val usable = keys.filter { spec ->
                spec.width > 0f && spec.height > 0f &&
                    spec.width < variant.designWidth * 0.8f &&
                    styleUsable(variant, spec.backStyle)
            }
            // 九键里没有单个字母，优先借数字键帽；否则再找小尺寸键帽。
            val digit = usable.firstOrNull { spec ->
                spec.center?.trim()?.let { it.length == 1 && it[0] in '0'..'9' } == true
            }
            val letter = usable.firstOrNull { spec ->
                spec.center?.trim()?.let { it.length == 1 && it[0].isLetter() } == true
            }
            val anySmall = usable.firstOrNull { it.width < variant.designWidth * 0.2f }
            val spec = digit ?: letter ?: anySmall
            if (spec?.backStyle != null) return spec.backStyle
        }
        return null
    }

    private fun styleUsable(variant: BdsVariant, id: Int?): Boolean {
        val style = variant.style(id) ?: return false
        val ref = style.nmImg ?: return false
        if (ref.name.equals("blank", ignoreCase = true)) return false
        return variant.imagePath(ref.name) != null
    }

    /** 百度皮肤的空白键帽：aj 图集里的普通态那一格。 */
    private fun genericCapStyle(variant: BdsVariant): Int? {
        variant.css.styles.values.firstOrNull { style ->
            val ref = style.nmImg
            ref != null && ref.name.equals("aj", ignoreCase = true) && ref.tile == 10 &&
                variant.imagePath(ref.name) != null
        }?.let { return it.id }
        return variant.css.styles.values.firstOrNull { style ->
            val ref = style.nmImg
            ref != null && ref.name.startsWith("aj", ignoreCase = true) && ref.tile >= 10 &&
                variant.imagePath(ref.name) != null
        }?.id
    }

    /** 从任意布局里找某个字母对应的 FORE 图样式。 */
    private fun findLetterForeStyle(
        variant: BdsVariant,
        ch: Char,
        preferred: List<BdsKeySpec>,
    ): Int? {
        val target = ch.lowercaseChar()
        val candidates = preferred.asSequence() + variant.layouts.values.asSequence()
            .flatMap { it.keys.asSequence() }
        return candidates
            .firstOrNull { spec ->
                val center = spec.center?.trim().orEmpty()
                center.length == 1 && center[0].lowercaseChar() == target
            }
            ?.foreStyles
            ?.firstOrNull { id ->
                val ref = variant.style(id)?.nmImg ?: return@firstOrNull false
                !ref.name.equals("blank", ignoreCase = true) && variant.imagePath(ref.name) != null
            }
    }

    private fun findSpec(key: SoftKey, specs: List<BdsKeySpec>, isT9: Boolean): BdsKeySpec? {
        if (isT9) {
            val digit = t9DigitByCode[key.code]
            if (digit != null) {
                specs.firstOrNull { it.show?.trim() == digit.toString() }?.let { return it }
            }
        }

        if (key.code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            val letter = ('a'.code + (key.code - KeyEvent.KEYCODE_A)).toChar()
            specs.firstOrNull { spec ->
                spec.center?.trim()?.lowercase()?.let { center ->
                    center.length == 1 && center[0] == letter
                } == true
            }?.let { return it }
        }

        fCodeByOwnCode[key.code]?.forEach { fCode ->
            specs.firstOrNull { it.center?.trim()?.equals(fCode, ignoreCase = true) == true }
                ?.let { return it }
        }

        val label = key.label.trim()
        if (label.isNotEmpty()) {
            specs.firstOrNull { spec ->
                val center = spec.center?.trim().orEmpty()
                center.equals(label, ignoreCase = true) || spec.show?.trim() == label
            }?.let { return it }
        }
        return null
    }

    private fun shouldSuppressText(spec: BdsKeySpec, variant: BdsVariant): Boolean {
        // 百度用 FORE_STYLE 单独画字母/符号时，系统文字必须让位。
        val hasForeImage = spec.foreStyles.any { id ->
            val style = variant.style(id) ?: return@any false
            val ref = style.nmImg ?: return@any false
            !ref.name.equals("blank", ignoreCase = true) && variant.imagePath(ref.name) != null
        }
        if (hasForeImage) return true

        // 皮肤明确给了字体样式，说明文字由百度自己绘制，键帽图只是底框；
        // 这种情况要保留本输入法的文字。
        val hasFontStyle = spec.foreStyles.any { id ->
            variant.style(id)?.let { it.fontSize != null || it.nmColor != null } == true
        }
        if (hasFontStyle) return false
        return BdsSkinRenderer.hasBakedGlyph(variant, variant.style(spec.backStyle))
    }
}
