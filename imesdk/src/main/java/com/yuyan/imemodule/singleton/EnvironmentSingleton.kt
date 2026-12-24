package com.yuyan.imemodule.singleton

import android.content.Context
import android.content.res.Configuration
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.data.theme.ThemeManager.prefs
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.utils.DevicesUtils
import kotlin.math.max
import kotlin.math.min

/**
 * Global environment configurations for showing soft keyboard and candidate
 * view. All original dimension values are defined in float, and the real size
 * is calculated from the float values of and screen size. In this way, this
 * input method can work even when screen size is changed.
 * 该类保存布局的一些尺寸。比如：屏幕的宽度、屏幕的高度
 * 、按键的高度、候选词区域的高度、按键气泡宽度比按键宽度大的差值、按键气泡高度比按键高度大的差值、正常按键中文本的大小
 * 、功能按键中文本的大小、正常按键气泡中文本的大小、功能按键气泡中文本的大小。
 */
class EnvironmentSingleton private constructor() {
    var systemNavbarWindowsBottom = 0 // 导航栏高度
    var mScreenWidth = 0 // 屏幕的宽度
    var mScreenHeight = 0 // 屏幕的高度
    var inputAreaHeight = 0 // 键盘区域高度
    var inputAreaWidth = 0 // 键盘区域宽度
    var skbWidth = 0 // 键盘按键区域、候选词区域宽度
        private set
    var skbHeight = 0 // 键盘按键区高度
        private set

    /**
     * 临时把按键区高度改成别的值再还原。
     */
    fun withSkbHeight(tempHeight: Int, block: () -> Unit) {
        val real = skbHeight
        skbHeight = tempHeight
        try {
            block()
        } finally {
            skbHeight = real
        }
    }
    var holderWidth = 0 // 单手模式下键盘占位区域宽度
        private set
    var heightForCandidatesArea = 0 // 候选词区域的高度
    var heightForComposing = 0 // 候选词拼音区域的高度
    var heightForCandidates = 0 // 候选词区域的高度
    var heightForFullDisplayBar = 0 // 智能导航栏高度
    var heightForKeyboardMove = 0 // 悬浮键盘移动条高度
    var keyTextSize = 0 // 正常按键中文本的大小
    var keyTextSmallSize = 0 // 正常按键中文本的大小,小值
    var candidateTextSize = 0f // 候选词字体大小
    var composingTextSize = 0f // 候选词字体大小
    var isLandscape = false //键盘是否横屏
    var keyXMargin = 0 //键盘按键水平间距
    var keyYMargin = 0 //键盘按键垂直间距
    // 按键 + 候选词+拼音总高度，值是相对于竖屏宽度，横屏高度。
    private var keyboardHeightRatio = 0f

    init {
        initData()
    }

    fun initData(context: Context = Launcher.instance.context, config: Configuration? = null) {
        val resources = context.resources
        val dm = resources.displayMetrics
        var w = dm.widthPixels
        var h = dm.heightPixels
        if (config != null && config.orientation != Configuration.ORIENTATION_UNDEFINED) {
            val maxDim = max(dm.widthPixels, dm.heightPixels)
            val minDim = min(dm.widthPixels, dm.heightPixels)
            if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                w = maxDim
                h = minDim
            } else if (config.orientation == Configuration.ORIENTATION_PORTRAIT) {
                w = minDim
                h = maxDim
            }
        }
        mScreenWidth = w
        mScreenHeight = h
        isLandscape = mScreenHeight <= mScreenWidth
        var screenWidthVertical = mScreenWidth
        var screenHeightVertical = mScreenHeight
        if(keyboardModeFloat){
            screenWidthVertical = (min(dm.widthPixels, dm.heightPixels) * 3f / 4).toInt()
            screenHeightVertical = (max(dm.widthPixels, dm.heightPixels) * 3f / 4).toInt()
        }
        val oneHandedMod = AppPrefs.getInstance().keyboardSetting.oneHandedModSwitch.getValue()
        // 键盘占位宽度（用于单手模式），值是相对于竖屏宽度，横屏高度。
        holderWidth = if (oneHandedMod) (screenWidthVertical * 0.2f).toInt() else 0
        skbWidth = screenWidthVertical - holderWidth
        inputAreaWidth = skbWidth
        var candidatesHeightRatio = AppPrefs.getInstance().internal.candidatesHeightRatio.getValue()
        // 按键 + 后续高度，值是相对于竖屏宽度，横屏高度。
        if(isLandscape && !keyboardModeFloat){
            inputAreaWidth = mScreenWidth
            skbWidth = mScreenWidth
            keyboardHeightRatio = AppPrefs.getInstance().internal.keyboardHeightRatioLandscape.getValue()
            candidatesHeightRatio = AppPrefs.getInstance().internal.candidatesHeightRatioLandscape.getValue()
        } else {
            keyboardHeightRatio = AppPrefs.getInstance().internal.keyboardHeightRatio.getValue()
        }
        skbHeight = (screenHeightVertical * keyboardHeightRatio).toInt()
        heightForCandidatesArea = (screenHeightVertical * candidatesHeightRatio * 1.3f).toInt().coerceAtLeast(DevicesUtils.dip2px(42f))
        heightForComposing = (heightForCandidatesArea * 0.35f).toInt()
        heightForCandidates = (heightForCandidatesArea * 0.65f).toInt()
        composingTextSize = DevicesUtils.px2sp((heightForComposing * 0.85f).toInt())

        val candidateSizePercent = prefs.candidateTextSize.getValue()
        val baseCandidateSp = DevicesUtils.px2sp((heightForCandidatesArea.toFloat() * 0.52f).toInt())
        candidateTextSize = baseCandidateSp * (candidateSizePercent / 100f)
        // 优化条高度按设置的比例计算（默认 0.16，与原版固定值一致），并保证不小于 44dp
        val barRatio = AppPrefs.getInstance().internal.fullDisplayBarHeightRatio.getValue()
        heightForFullDisplayBar = (skbHeight * barRatio).toInt().coerceAtLeast(DevicesUtils.dip2px(44f))
        heightForKeyboardMove = (heightForCandidatesArea * 0.2f).toInt()

        val keyboardFontSizeRatio = prefs.keyboardFontSize.getValue()/100f
        keyTextSize = (skbHeight * 0.06f * keyboardFontSizeRatio).toInt()
        keyTextSmallSize = (skbHeight * 0.04f * keyboardFontSizeRatio).toInt()
        keyXMargin = (prefs.keyXMargin.getValue() / 1000f * skbWidth).toInt()
        keyYMargin = (prefs.keyYMargin.getValue() / 1000f * skbHeight).toInt()
        inputAreaHeight = skbHeight + heightForCandidatesArea
    }

    var keyBoardHeightRatio: Float
        /**
         * 获取键盘高度比例：相对于屏幕宽度
         */
        get() = keyboardHeightRatio
        /**
         * 设置键盘高度比例：相对于屏幕宽度
         */
        set(keyBoardHeightRatio) {
            keyboardHeightRatio = keyBoardHeightRatio
            if(isLandscape) AppPrefs.getInstance().internal.keyboardHeightRatioLandscape.setValue(keyBoardHeightRatio)
            else AppPrefs.getInstance().internal.keyboardHeightRatio.setValue(keyBoardHeightRatio)
        }

    var keyboardModeFloat:Boolean  // 悬浮键盘模式
        get() = if (isLandscape) AppPrefs.getInstance().internal.keyboardModeFloatLandscape.getValue() else AppPrefs.getInstance().internal.keyboardModeFloat.getValue()
        set(isFloatMode) {
            if (isFloatMode) {
                AppPrefs.getInstance().keyboardSetting.oneHandedModSwitch.setValue(false)
            }
            if(isLandscape) AppPrefs.getInstance().internal.keyboardModeFloatLandscape.setValue(isFloatMode)
            else AppPrefs.getInstance().internal.keyboardModeFloat.setValue(isFloatMode)
        }

    val skbAreaHeight:Int
        get() = instance.inputAreaHeight + if(!instance.keyboardModeFloat) {
            AppPrefs.getInstance().internal.keyboardBottomPadding.getValue() + instance.systemNavbarWindowsBottom +
            if(AppPrefs.getInstance().internal.fullDisplayKeyboardEnable.getValue()) instance.heightForFullDisplayBar else 0
        } else instance.heightForKeyboardMove

    val leftMarginWidth:Int
        get() = if(!instance.keyboardModeFloat) (instance.inputAreaWidth - instance.skbWidth)/2 else 0

    companion object {
        @JvmStatic
        val instance: EnvironmentSingleton by lazy(mode = LazyThreadSafetyMode.SYNCHRONIZED) {
            EnvironmentSingleton()
        }
    }
}
