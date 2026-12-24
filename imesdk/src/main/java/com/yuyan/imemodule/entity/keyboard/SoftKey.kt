package com.yuyan.imemodule.entity.keyboard

import android.graphics.drawable.Drawable
import android.view.KeyEvent
import com.yuyan.imemodule.keyboard.keyIconRecords
import com.yuyan.imemodule.manager.InputModeSwitcher
import java.util.Objects

/**
 * 按键的属性
 */
open class SoftKey(var code: Int = 0, var label: String = "", var labelSmall: String = "", var keyMnemonic: String = ""){

    /** 键盘上下左右位置百分比 ，mLeft = (int) (mLeftF * skbWidth);  */
    var mLeftF = -1f
    var mTopF = -1f
    var widthF = 0f
    var heightF = 0.25f

    /** 键盘上下左右位置坐标边界; */
    var mLeft = 0
    var mRight = 0
    var mTop = 0
    var mBottom = 0

    var stateId = 0
    var pressed = false
    var keyType = KeyType.Normal

    /** 匹配到的百度皮肤按键背景样式；-1 表示用原生键帽。 */
    var bdsBackStyle: Int = -1

    /** 皮肤键帽图已经烘焙了文字/图标时，不再叠加系统文字。 */
    var bdsSuppressText: Boolean = false

    /** 借用的百度键帽底框，中心文字已经擦掉。 */
    var bdsClearGlyph: Boolean = false

    /** 由皮肤层/侧栏自己负责底框时，跳过本输入法的原生键帽。 */
    var bdsSkipBackground: Boolean = false

    /** 百度 FORE_STYLE：键帽上的字母/符号/数字前景图。 */
    var bdsForeStyles: List<Int> = emptyList()

    /** 多键合成底图（如 Q+W 共用 220px 图片）的裁切起点与宽度，单位 0..1。 */
    var bdsBackCropLeft: Float = 0f
    var bdsBackCropWidth: Float = 1f

    /** 百度回车的前景图贴右上（POS_TYPE=39），不是所有皮肤的回车都这样。 */
    var bdsForeTopRight: Boolean = false

    /** 皮肤没有提供小符号图片时，用百度 UP/SHOW 里的符号补上。 */
    var bdsSmallText: String = ""

    /** 皮肤模式下由皮肤层补画的双拼韵母提示。 */
    var bdsMnemonic: String = ""

    /** 多字母键用百度单字母 FORE 图拼字时的样式 id 列表。 */
    var bdsLetterFores: List<Int> = emptyList()

    /**
     * 数字行（1..0）那一整行的键。这类键 code 都是 0（uni-str 键，点击直接上屏 label），
     * 因此只能单独改颜色，不提供上滑符号/下滑功能。
     */
    var isNumberLineKey: Boolean = false

    /**
     * 顶筛/侧筛那一排符号胶囊里被选中的单个符号。
     * 它们整行共用一个 USER_KEYCODE_LEFT_SYMBOL，点击上屏的符号由位置决定，
     * 所以客制化只能改颜色，不提供上滑符号/下滑功能。
     */
    var isSideSymbolItem: Boolean = false

    /**
     * 被选中的是顶筛那一排的第几格（0 起）；-1 表示不是按格选中的。
     * 颜色/选框都按格子走，这样用户把这一格的符号改成别的字符后，颜色不会跟着丢。
     */
    var sideSymbolSlot: Int = -1

    /**
     * 只开放「按键背景颜色」定制的功能键：分词 / 符号 / 123 / 删除 / 回车 / 空格。
     * 这些键的上滑符号、下滑功能都有固定语义（上屏标点、退格、换行…），
     * 让用户改会和输入行为打架，所以客制化里只给颜色。
     */
    val isColorOnlyFunctionKey: Boolean
        get() {
            if (isNumberLineKey || isSideSymbolItem) return false
            return when (code) {
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DEL,
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                InputModeSwitcher.USER_KEYCODE_SYMBOL,
                InputModeSwitcher.USER_KEYCODE_NUMBER -> true
                KeyEvent.KEYCODE_APOSTROPHE -> label == "分词" || keyLabel == "Split"
                else -> false
            }
        }

    /**
     * 「按键客制化」持久化用的稳定标识，默认取 code。
     * 数字行 10 个键的 code 全是 0，必须各自给一个独立 id，否则改一个颜色会 10 个键一起变。
     */
    var customIdOverride: Int? = null

    /** 客制化（颜色/符号/手势）实际使用的 key */
    val customId: Int
        get() = customIdOverride ?: code


    fun onPressed() {
        pressed = true
    }

    fun onReleased() {
        pressed = false
    }

    fun setKeyDimensions(left: Float, top: Float) {
        mLeftF = left
        mTopF = top
    }
    fun setKeyDimensions(left: Float, top: Float, height:Float) {
        setKeyDimensions(left, top)
        heightF = height
    }

    /**
     * 设置按键的区域
     */
    fun setSkbCoreSize(skbWidth: Int, skbHeight: Int) {
        mLeft = (mLeftF * skbWidth).toInt()
        mRight = ((mLeftF + widthF) * skbWidth).toInt()
        mTop = (mTopF * skbHeight).toInt()
        mBottom = ((mTopF + heightF) * skbHeight).toInt()
    }

    open val keyIcon: Drawable?
        get() = keyIconRecords[Objects.hash(code, stateId)]

    open val keyLabel: String
        get() = convertFunctionKeyToEnglish(label)

    fun getmKeyLabelSmall(): String {
        return labelSmall
    }

    fun getkeyLabel(): String {
        return convertFunctionKeyToEnglish(label)
    }

    open fun changeCase(upperCase: Boolean) {
        label = if (upperCase) label.uppercase() else label.lowercase()
    }

    val isKeyCodeKey: Boolean
        get() = code > 0

    val isUserDefKey: Boolean
        get() = code < 0

    val isUniStrKey: Boolean
        get() = code == 0

    fun repeatable(): Boolean {
        return code == KeyEvent.KEYCODE_DEL
                || code == InputModeSwitcher.USER_KEYCODE_CURSOR_DIRECTION
                || code in KeyEvent.KEYCODE_DPAD_UP .. KeyEvent.KEYCODE_DPAD_RIGHT
    }

    fun width(): Int {
        return mRight - mLeft
    }

    fun height(): Int {
        return mBottom - mTop
    }
}

fun convertFunctionKeyToEnglish(label: String): String {
    if (!com.yuyan.imemodule.prefs.AppPrefs.getInstance().internal.functionKeyEnglishEnable.getValue()) {
        return label
    }
    return when (label) {
        "符号" -> "Sym"
        "重输" -> "Clear"
        "返回" -> "Back"
        "发送" -> "Send"
        "回车" -> "Enter"
        "去往", "进入" -> "Go"
        "搜索" -> "Search"
        "下一个", "下一项" -> "Next"
        "上一个" -> "Prev"
        "完成" -> "Done"
        "分词" -> "Split"
        "确定" -> "OK"
        "按 住 说 话", "按住说话" -> "Hold to Talk"
        "松 开 结 束", "松开结束" -> "Release to End"
        "点 击 说 话", "点击说话" -> "Tap to Talk"
        "点 击 结 束", "点击结束" -> "Tap to Stop"
        else -> label
    }
}
