package com.yuyan.imemodule.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposePathEffect
import android.graphics.CornerPathEffect
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import splitties.dimensions.dp
import android.graphics.Paint.FontMetricsInt
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
import com.yuyan.imemodule.data.theme.bds.BdsSkin
import com.yuyan.imemodule.data.theme.bds.BdsSkinRenderer
import com.yuyan.imemodule.data.theme.bds.BdsSkinRepository
import com.yuyan.imemodule.data.theme.bds.BdsVariant
import com.yuyan.imemodule.manager.SingleKeyColorManager
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.data.theme.ThemeManager.prefs
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyToggle
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import com.yuyan.imemodule.utils.DevicesUtils
import kotlin.math.max
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave

/**
 * 软件盘视图
 */
@Suppress("ALL")
open class TextKeyboard(context: Context?) : BaseKeyboardView(context){
    private var mKeyboardChanged = false
    private var mBuffer: Bitmap? = null
    private var mCanvas: Canvas? = null
    private var mNormalKeyTextSize = 0   //正常按键的文本大小
    private var mNormalKeyTextSizeSmall = 0  //正常按键的文本大小(小值)
    private val mPaint: Paint = Paint()   //绘制按键的画笔
    private val mSharedCapDrawable = GradientDrawable()
    private val mFmi: FontMetricsInt
    // 原版（gurecn/YuyanIme）主字母基线的下移量：取自默认字号 Paint 的 fontMetrics 高度，
    // 是一个与键高无关的固定像素值，这里原样复刻，保证主字母相对键位的落点与原版一致。
    private val labelBaselineShift: Float = run {
        val probe = Paint().apply { isAntiAlias = true }
        val fm = probe.fontMetricsInt
        (fm.bottom - fm.top).toFloat()
    }
    private var isKeyBorder = false // 启用按键边框
    private var isKeyShadow = false // 启用按键阴影
    protected lateinit var mActiveTheme: Theme
    private var bdsSkin: BdsSkin? = null
    private var bdsVariant: BdsVariant? = null
    private var keyRadius = 0
    private var keyboardFontWeight = 2
    private var keyboardSymbol = false
    private var keyboardMnemonic = false
    protected var mDirtyRect = Rect()
    private var candidateOverlayLeft = -1f
    private var candidateOverlayBottom = -1f
    // 顶筛模式展开候选时，连最后一行（空格/回车那一行）也一起让给候选词
    private var candidateOverlayCoverLastRow = false

    /** 主题预览专用：>0 时覆盖全局环境里的尺寸与字号，保证预览始终是竖屏观感 */
    var previewWidthOverride = 0
    var previewHeightOverride = 0
    var previewKeyTextSizeOverride = 0
    var previewKeyTextSmallSizeOverride = 0

    /**
     * 真实键盘使用的高度覆盖：>0 时按这个高度测量。
     */
    var heightOverride = 0

    fun setCandidateOverlayBounds(left: Float, bottom: Float, coverLastRow: Boolean = false) {
        if (candidateOverlayLeft != left || candidateOverlayBottom != bottom || candidateOverlayCoverLastRow != coverLastRow) {
            candidateOverlayLeft = left
            candidateOverlayBottom = bottom
            candidateOverlayCoverLastRow = coverLastRow
            mBuffer = null
            mKeyboardChanged = true
            invalidateView()
            invalidate()
        }
    }

    private val symbolChangeListener = com.yuyan.imemodule.view.preference.ManagedPreference.OnChangeListener<Boolean> { _, value ->
        keyboardSymbol = value
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }
    private val fontWeightChangeListener = com.yuyan.imemodule.view.preference.ManagedPreference.OnChangeListener<Int> { _, value ->
        keyboardFontWeight = value
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }
    private val keyBorderChangeListener = com.yuyan.imemodule.view.preference.ManagedPreference.OnChangeListener<Boolean> { _, value ->
        isKeyBorder = value
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }
    private val keyShadowChangeListener = com.yuyan.imemodule.view.preference.ManagedPreference.OnChangeListener<Boolean> { _, value ->
        isKeyShadow = value
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }
    private val keyAlphaChangeListener = com.yuyan.imemodule.view.preference.ManagedPreference.OnChangeListener<Int> { _, _ ->
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }

    private fun applyKeyAlpha(color: Int): Int {
        val alphaFactor = AppPrefs.getInstance().keyboardBlur.keyAlpha.getValue() / 100f
        val a = (Color.alpha(color) * alphaFactor).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    /**
     * 构造方法
     */
    init {
        mPaint.isAntiAlias = true
        mFmi = mPaint.fontMetricsInt
        keyboardFontWeight = prefs.keyboardFontWeight.getValue()
        keyboardSymbol = AppPrefs.getInstance().keyboardSetting.keyboardSymbol.getValue()
        keyboardMnemonic = AppPrefs.getInstance().keyboardSetting.keyboardMnemonic.getValue()
        isKeyBorder = prefs.keyBorder.getValue()
        isKeyShadow = prefs.keyShadow.getValue()
    }

    private var lastTouchY: Int = -1

    override fun getKeyIndices(x: Int, y: Int): SoftKey? {
        lastTouchY = y
        val key = super.getKeyIndices(x, y)
        if (key != null && key.code == InputModeSwitcher.USER_KEYCODE_LX17_SPLIT_NUM_SYM) {
            val midY = (key.mTop + key.mBottom) / 2
            return if (y < midY) {
                SoftKey(code = InputModeSwitcher.USER_KEYCODE_NUMBER, label = "123").apply {
                    mLeft = key.mLeft
                    mRight = key.mRight
                    mTop = key.mTop
                    mBottom = midY
                }
            } else {
                SoftKey(code = InputModeSwitcher.USER_KEYCODE_SYMBOL, label = "符号").apply {
                    mLeft = key.mLeft
                    mRight = key.mRight
                    mTop = midY
                    mBottom = key.mBottom
                }
            }
        }
        if ((InputModeSwitcher.isTextEditSkb) && (x < width * 0.52f)) {
            val centerX = width * 0.27f
            val centerY = height * 0.39f
            val outerRadius = kotlin.math.min(width * 0.46f, height * 0.68f) / 2f
            val innerRadius = outerRadius * 0.40f

            val dx = x - centerX
            val dy = y - centerY
            val dist = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()

            if (dist <= innerRadius) {
                return mSoftKeyboard?.getKeyByCode(InputModeSwitcher.USER_KEYCODE_SELECT_MODE)
            } else if (dist <= outerRadius) {
                val angle = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
                val code = when {
                    angle in -135f..-45f -> KeyEvent.KEYCODE_DPAD_UP
                    angle > -45f && angle <= 45f -> KeyEvent.KEYCODE_DPAD_RIGHT
                    angle > 45f && angle <= 135f -> KeyEvent.KEYCODE_DPAD_DOWN
                    else -> KeyEvent.KEYCODE_DPAD_LEFT
                }
                return mSoftKeyboard?.getKeyByCode(code)
            }
        }
        return super.getKeyIndices(x, y)
    }

    /**
     * 设置键盘实体
     *
     * @param softSkb 键盘
     */
    var skbLayoutMode: Int = 0

    override fun setSoftKeyboard(softSkb: SoftKeyboard) {
        super.setSoftKeyboard(softSkb)
        this.skbLayoutMode = softSkb.skbLayoutMode
        isKeyBorder = prefs.keyBorder.getValue()
        isKeyShadow = prefs.keyShadow.getValue()
        keyRadius = prefs.keyRadius.getValue()
        if (!::mActiveTheme.isInitialized) {
            mActiveTheme = activeTheme
        }
        refreshBdsSkin()
        mPaint.color = mActiveTheme.keyTextColor
        mKeyboardChanged = true
        // 键盘刚绑定时就同步一次上档键/回车键状态：
        // 容器是缓存复用的，switchKeyboard() 里的 updateStates() 可能早于键盘绑定执行，
        // 结果上档键一直停在第 0 档，英文拼写模式的“A 下划线”图标永远不出现。
        updateStates()
        invalidateView()
    }

    /**
     * 刷新按键状态
     */
    fun updateStates() {
        var softKey = mSoftKeyboard?.getKeyByCode(KeyEvent.KEYCODE_ENTER) as? SoftKeyToggle
        softKey?.enableToggleState( if(mService?.isAddPhrases == true)4 else InputModeSwitcher.mToggleStates.imeAction)
        softKey = mSoftKeyboard?.getKeyByCode(KeyEvent.KEYCODE_SHIFT_LEFT) as? SoftKeyToggle
        val charCase = InputModeSwitcher.mToggleStates.modifiers
        // 上档键固定用普通箭头 0/1/2 档；拼写模式的 A 标志由 drawSoftKey 按“上滑符号”的字号直接绘制。
        softKey?.enableToggleState(charCase)
        invalidateView()
    }

    /**
     * 重置主题并清空离屏缓存，确保按键背景色与高亮色毫秒级实时重绘刷新
     */
    open fun setTheme(theme: Theme) {
        isKeyBorder = prefs.keyBorder.getValue()
        isKeyShadow = prefs.keyShadow.getValue()
        keyRadius = prefs.keyRadius.getValue()
        mActiveTheme = theme
        refreshBdsSkin()
        mPaint.color = mActiveTheme.keyTextColor
        mBuffer = null
        mKeyboardChanged = true
        invalidateView()
        invalidate()
    }

    private fun refreshBdsSkin() {
        val name = runCatching { mActiveTheme.name }.getOrNull()
        bdsSkin = if (name != null) BdsSkinRepository.find(name) else null
        bdsVariant = bdsSkin?.variant(EnvironmentSingleton.instance.isLandscape)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var measuredWidth = 0
        var measuredHeight = 0
        if (null != mSoftKeyboard) {
            // 主题预览在横屏下也要按竖屏尺寸绘制，否则预览图会跟着变成横屏
            measuredWidth = (if (previewWidthOverride > 0) previewWidthOverride else instance.skbWidth) +
                paddingLeft + paddingRight
            measuredHeight = (when {
                previewHeightOverride > 0 -> previewHeightOverride
                heightOverride > 0 -> heightOverride
                else -> instance.skbHeight
            }) + paddingTop + paddingBottom
        }
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    private fun invalidateView() {
        requestLayout()
        invalidateKey()
    }

    public override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mBuffer = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        mDirtyRect.union(0, 0, width, height)
        if (mDrawPending || (mBuffer == null) || mKeyboardChanged) {
            onBufferDraw()
        }
        // 键缝光效由 InputView 里的整卡片一层负责（能一路扩散到顶筛胶囊和工具栏），
        // 这里只负责画自己的按键位图。
        canvas.drawBitmap(mBuffer!!, 0f, 0f, null)

        // 直接在屏幕顶层 Canvas 绘制黑白相间“蚂蚁选区虚线框”，零延迟！100% 显现圈住！
        selectedKey?.let { selected ->
            val regionKeys = getSelectedRegionKeys(selected)
            drawBlackAndWhiteMarqueeBox(canvas, regionKeys)
        }
    }

    /** 按下即在落指处点亮一个键缝光斑（多指各点一个）—— 已上移到 InputView 统一处理 */

    override fun onBufferDraw() {        if (mBuffer == null || mKeyboardChanged) {
            if (mBuffer == null || mBuffer!!.width != width || mBuffer!!.height != height) {
                if (mBuffer != null && !mBuffer!!.isRecycled) {
                    mBuffer!!.recycle()
                }
                val width = max(1.0, width.toDouble()).toInt()
                val height = max(1.0, height.toDouble()).toInt()
                mBuffer = createBitmap(width, height)
                mCanvas = Canvas(mBuffer!!)
            }
            invalidateKey()
            mKeyboardChanged = false
        }
        if (mSoftKeyboard == null) return
        val isTextEdit = mSoftKeyboard?.skbLayoutMode == InputModeSwitcher.MASK_SKB_LAYOUT_TEXTEDIT
        val skinVariant = if (isTextEdit) null else bdsVariant
        // 百度皮肤只提供面板和键帽图，键位/尺寸仍然用本输入法自己的布局。
        if (skinVariant != null) {
            mCanvas!!.drawColor(0x00000000, PorterDuff.Mode.CLEAR)
            BdsSkinRenderer.drawKeyboard(
                mCanvas!!, width, height, mSoftKeyboard!!, skinVariant, mActiveTheme,
                includePanel = false
            )
        }
        mCanvas!!.withSave {
            val canvas = mCanvas
            canvas?.clipRect(mDirtyRect)
            if (skinVariant == null) {
                canvas?.drawColor(0x00000000, PorterDuff.Mode.CLEAR)
            }
            val env = instance
            mNormalKeyTextSize = if (previewKeyTextSizeOverride > 0) previewKeyTextSizeOverride else env.keyTextSize
            mNormalKeyTextSizeSmall =
                if (previewKeyTextSmallSizeOverride > 0) previewKeyTextSmallSizeOverride else env.keyTextSmallSize
            val keyXMargin = mSoftKeyboard!!.keyXMargin
            val keyYMargin = mSoftKeyboard!!.keyYMargin
            val lastRowTop = mSoftKeyboard!!.mKeyRows.lastOrNull()?.firstOrNull()?.mTop ?: Int.MAX_VALUE

            val isCornerAdaptEnabled = prefs.bottomKeyCornerAdaptEnable.getValue()
            val isTouchBottom = isCornerAdaptEnabled && DevicesUtils.isKeyboardTouchingScreenBottom(this@TextKeyboard)
            val detectedScreenRadiusPx = if (isTouchBottom) DevicesUtils.getScreenBottomCornerRadiusPx(this@TextKeyboard) else 0f

            // 覆盖最后一行时，左下角的符号键要留着：它不占候选区（叠层从符号列右侧起算）
            val keptSymbolKey = mSoftKeyboard!!.getKeyByCode(InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL)

            for (softKeys in mSoftKeyboard!!.mKeyRows) {
                for (softKey in softKeys) {
                    val isLeftSymbolKey = (softKey === keptSymbolKey ||
                            softKey.code == InputModeSwitcher.USER_KEYCODE_SYMBOL ||
                            softKey.code == InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL) &&
                            candidateOverlayLeft >= 0f &&
                            softKey.mRight <= candidateOverlayLeft + 4
                    val isLastRow = (!candidateOverlayCoverLastRow || isLeftSymbolKey) && softKey.mTop >= lastRowTop - 2
                    val isCovered = !isLastRow && candidateOverlayLeft >= 0f &&
                            candidateOverlayBottom >= 0f &&
                            softKey.mRight > candidateOverlayLeft &&
                            softKey.mTop < candidateOverlayBottom
                    if (isCovered) {
                        continue
                    }
                    canvas?.let {
                        if (InputModeSwitcher.isTextEditSkb) {
                            drawTextEditKey(it, softKey, keyXMargin, keyYMargin)
                        } else {
                            drawSoftKey(it, softKey, keyXMargin, keyYMargin, isTouchBottom, detectedScreenRadiusPx)
                        }
                    }
                }
            }
            mCanvas!!
        }
        mDrawPending = false
        mDirtyRect.setEmpty()
    }

    var selectedKey: SoftKey? = null
    var selectSingleMode: Boolean = false // false: 全部输入区按键生效, true: 仅当前按键生效
    val customKeyColorMap = mutableMapOf<String, Int>()

    private fun isEnterKey(softKey: SoftKey): Boolean {
        return softKey.code == KeyEvent.KEYCODE_ENTER ||
                softKey.label == "发送" || softKey.label == "回车" || softKey.label == "Enter" || softKey.keyLabel == "Send"
    }

    override fun isSpaceKey(key: SoftKey?): Boolean {
        key ?: return false
        return key.code == KeyEvent.KEYCODE_SPACE || key.label == "空格" || key.label == "En" || key.label == "cn" || key.labelSmall == "En" || key.labelSmall == "cn"
    }

    private fun isDeleteKey(softKey: SoftKey): Boolean {
        return softKey.code == KeyEvent.KEYCODE_DEL || softKey.label == "⌫" || softKey.label == "删除"
    }

    private fun isSymbolKey(softKey: SoftKey): Boolean {
        return softKey.code == InputModeSwitcher.USER_KEYCODE_SYMBOL || softKey.label == "符号" || softKey.keyLabel == "Sym"
    }

    private fun isNumberKey(softKey: SoftKey): Boolean {
        if (softKey.code == InputModeSwitcher.USER_KEYCODE_NUMBER) return true
        val label = softKey.label
        val cleanLabel = label.trim()
        return cleanLabel == "123" || cleanLabel == "?123" || cleanLabel == "123#" || cleanLabel.contains("123")
    }

    private fun isShiftKey(softKey: SoftKey): Boolean {
        if (softKey.code == KeyEvent.KEYCODE_SHIFT_LEFT ||
            softKey.code == KeyEvent.KEYCODE_SHIFT_RIGHT) return true
        val label = softKey.label
        val lower = label.lowercase()
        return lower.contains("shift") || lower.contains("caps") ||
               label == "⇧" || label == "▲" || label == "⬆" || label == "⇪" || label == "^"
    }

    private fun isClearKey(softKey: SoftKey): Boolean {
        return softKey.code == KeyEvent.KEYCODE_CLEAR || softKey.label == "重输" || softKey.keyLabel == "Clear"
    }

    private fun isReturnKey(softKey: SoftKey): Boolean {
        return softKey.code == InputModeSwitcher.USER_KEYCODE_RETURN || softKey.label == "返回" || softKey.keyLabel == "Back"
    }

    private fun isLangKey(softKey: SoftKey): Boolean {
        if (isEnterKey(softKey)) return false
        if (softKey.code == InputModeSwitcher.USER_KEYCODE_LANG) return true
        val label = softKey.label
        return label == "中/英" || label == "cn/En" || label == "En/中"
    }

    private fun isDotKey(softKey: SoftKey): Boolean {
        return softKey.code == KeyEvent.KEYCODE_PERIOD || softKey.label == "."
    }

    private fun isSideSymbolKey(softKey: SoftKey): Boolean {
        if (isLangKey(softKey) || isDotKey(softKey) || isShiftKey(softKey) || isNumberKey(softKey)) return false
        // 底栏的「，」/「.」键是独立按键，只是标签长得和顶筛胶囊一样，
        // 不能算进侧边符号区，否则改胶囊配色会连带把底栏逗号键也改掉
        if (softKey.code == InputModeSwitcher.USER_KEYCODE_LEFT_COMMA ||
            softKey.code == InputModeSwitcher.USER_KEYCODE_LEFT_PERIOD
        ) {
            return false
        }
        if (softKey.code == InputModeSwitcher.USER_KEYCODE_LEFT_SYMBOL) return true
        if (softKey.heightF > 0.5f) return true
        val sideLabels = arrayOf("，", "。", "？", "！", "～", "、", "；", "：", ",")
        if (softKey.label in sideLabels) return true
        val firstChar = softKey.label.getOrNull(0)
        return (firstChar != null) && (!firstChar.isLetterOrDigit()) && (softKey.code < 0) &&
                !isEnterKey(softKey) && !isSpaceKey(softKey) && !isDeleteKey(softKey) && !isSymbolKey(softKey) && !isNumberKey(softKey) && !isClearKey(softKey) && !isReturnKey(softKey) && !isShiftKey(softKey)
    }

    private fun isAlphaInputKey(softKey: SoftKey): Boolean {
        return softKey.code != InputModeSwitcher.USER_KEYCODE_LX17_SPLIT_NUM_SYM &&
               !isNumberKey(softKey) && !isEnterKey(softKey) && !isSpaceKey(softKey) && !isDeleteKey(softKey) &&
               !isSymbolKey(softKey) && !isSideSymbolKey(softKey) &&
               !isClearKey(softKey) && !isReturnKey(softKey) && !isLangKey(softKey) && !isShiftKey(softKey) && !isDotKey(softKey)
    }

    private fun darkenColor(color: Int): Int {
        val factor = 0.22f
        val a = Color.alpha(color)
        val r = (Color.red(color) * (1f - factor)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * (1f - factor)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * (1f - factor)).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun drawSplitNumSymKey(canvas: Canvas, softKey: SoftKey, keyXMargin: Int, keyYMargin: Int) {
        val maxBottom = mSoftKeyboard?.mKeyRows?.maxOfOrNull { row -> row.maxOfOrNull { it.mBottom } ?: 0 } ?: 0
        val minLeft = mSoftKeyboard?.mKeyRows?.minOfOrNull { row -> row.minOfOrNull { it.mLeft } ?: 0 } ?: 0
        val maxRight = mSoftKeyboard?.mKeyRows?.maxOfOrNull { row -> row.maxOfOrNull { it.mRight } ?: 0 } ?: 0

        val isBottomRow = kotlin.math.abs(softKey.mBottom - maxBottom) <= 15
        val isLeftEdge = kotlin.math.abs(softKey.mLeft - minLeft) <= 15
        val isRightEdge = kotlin.math.abs(softKey.mRight - maxRight) <= 15

        val outerXPadding = 0
        // 底行不再额外上收 6dp：要和同一行的空格键、回车键等高对齐，
        // 否则“123/符号”组合键看起来比旁边的键矮一截。
        val outerBottomPadding = 0

        val left = softKey.mLeft + keyXMargin + (if (isLeftEdge) outerXPadding else 0)
        val top = softKey.mTop + keyYMargin
        val right = softKey.mRight - keyXMargin - (if (isRightEdge) outerXPadding else 0)
        val bottom = softKey.mBottom - keyYMargin - (if (isBottomRow) outerBottomPadding else 0)
        val shadowDepth = dp(2f).toInt().coerceAtLeast(1)

        val topBg = applyKeyAlpha(mActiveTheme.numberKeyBackgroundColor)
        val topTextColor = mActiveTheme.numberKeyTextColor
        val bottomBg = applyKeyAlpha(mActiveTheme.symbolKeyBackgroundColor)
        val bottomTextColor = mActiveTheme.symbolKeyTextColor

        val effectiveBottom = if (isKeyBorder && isKeyShadow) bottom - shadowDepth else bottom
        val midY = (top + effectiveBottom) / 2f
        val r = keyRadius.toFloat()

        val keyMidTouchY = (softKey.mTop + softKey.mBottom) / 2
        val isTopPressed = softKey.pressed && (lastTouchY < 0 || lastTouchY <= keyMidTouchY)
        val isBottomPressed = softKey.pressed && (lastTouchY > keyMidTouchY)

        val activeTopBg = applyKeyAlpha(if (isTopPressed) mActiveTheme.numberKeyPressColor else mActiveTheme.numberKeyBackgroundColor)
        val activeBottomBg = applyKeyAlpha(if (isBottomPressed) mActiveTheme.symbolKeyPressColor else mActiveTheme.symbolKeyBackgroundColor)

        if (isKeyBorder && isKeyShadow) {
            val topShadowColor = darkenColor(topBg)
            val bottomShadowColor = darkenColor(bottomBg)

            mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
            mSharedCapDrawable.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            mSharedCapDrawable.setColor(topShadowColor)
            mSharedCapDrawable.setStroke(0, 0)
            mSharedCapDrawable.setBounds(left, top + shadowDepth, right, midY.toInt() + shadowDepth)
            mSharedCapDrawable.draw(canvas)

            mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
            mSharedCapDrawable.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            mSharedCapDrawable.setColor(bottomShadowColor)
            mSharedCapDrawable.setStroke(0, 0)
            mSharedCapDrawable.setBounds(left, midY.toInt() + shadowDepth, right, bottom)
            mSharedCapDrawable.draw(canvas)
        }

        if (isKeyBorder) {
            mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
            mSharedCapDrawable.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            mSharedCapDrawable.setColor(activeTopBg)
            mSharedCapDrawable.setStroke(0, 0)
            mSharedCapDrawable.setBounds(left, top, right, midY.toInt())
            mSharedCapDrawable.draw(canvas)

            mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
            mSharedCapDrawable.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            mSharedCapDrawable.setColor(activeBottomBg)
            mSharedCapDrawable.setStroke(0, 0)
            mSharedCapDrawable.setBounds(left, midY.toInt(), right, effectiveBottom)
            mSharedCapDrawable.draw(canvas)
        }

        // 4. 绘制中间精细分割线
        mPaint.color = if (mActiveTheme.isDark) 0x30FFFFFF.toInt() else 0x25000000.toInt()
        mPaint.strokeWidth = dp(1f)
        canvas.drawLine(left + dp(2f), midY, right - dp(2f), midY, mPaint)

        // 5. 绘制上半部分文字 (123)
        mPaint.color = topTextColor
        applyFontWeightToPaint(mPaint, keyboardFontWeight)
        mPaint.textSize = (mNormalKeyTextSizeSmall * 0.95f)

        val topText = "123"
        val fontMetrics = mPaint.fontMetrics
        val textHeightHalf = (fontMetrics.bottom - fontMetrics.top) / 2f - fontMetrics.bottom

        val topCenterY = (top + midY) / 2f
        val topTextX = left + (right - left - mPaint.measureText(topText)) / 2f
        val topTextY = topCenterY + textHeightHalf
        canvas.drawText(topText, topTextX, topTextY, mPaint)

        // 6. 绘制下半部分文字 (Sym / 符号)
        mPaint.color = bottomTextColor
        val bottomText = com.yuyan.imemodule.entity.keyboard.convertFunctionKeyToEnglish("符号")

        val bottomCenterY = (midY + bottom) / 2f
        val bottomTextX = left + (right - left - mPaint.measureText(bottomText)) / 2f
        val bottomTextY = bottomCenterY + textHeightHalf
        canvas.drawText(bottomText, bottomTextX, bottomTextY, mPaint)
    }

    private fun drawSoftKey(canvas: Canvas, softKey: SoftKey, keyXMargin: Int, keyYMargin: Int, isTouchBottom: Boolean = false, detectedScreenRadiusPx: Float = 0f) {
        if (softKey.code == InputModeSwitcher.USER_KEYCODE_LX17_SPLIT_NUM_SYM) {
            drawSplitNumSymKey(canvas, softKey, keyXMargin, keyYMargin)
            return
        }
        val maxBottom = mSoftKeyboard?.mKeyRows?.maxOfOrNull { row -> row.maxOfOrNull { it.mBottom } ?: 0 } ?: 0
        val minLeft = mSoftKeyboard?.mKeyRows?.minOfOrNull { row -> row.minOfOrNull { it.mLeft } ?: 0 } ?: 0
        val maxRight = mSoftKeyboard?.mKeyRows?.maxOfOrNull { row -> row.maxOfOrNull { it.mRight } ?: 0 } ?: 0

        val isBottomRow = kotlin.math.abs(softKey.mBottom - maxBottom) <= 15
        val isLeftEdge = kotlin.math.abs(softKey.mLeft - minLeft) <= 15
        val isRightEdge = kotlin.math.abs(softKey.mRight - maxRight) <= 15

        // 外侧按键边距保持全局一致，防止删除/回车/符号等功能键右侧或左侧出现与字母键不一致的额外内缩留白
        val outerXPadding = 0

        val left = softKey.mLeft + keyXMargin + (if (isLeftEdge) outerXPadding else 0)
        val top = softKey.mTop + keyYMargin
        val right = softKey.mRight - keyXMargin - (if (isRightEdge) outerXPadding else 0)
        val bottom = softKey.mBottom - keyYMargin

        val keyUniqueKey = softKey.label.ifEmpty { softKey.code.toString() }
        val customColor = customKeyColorMap[keyUniqueKey]
        val currentSkbLayout = if (skbLayoutMode > 0) skbLayoutMode else InputModeSwitcher.skbLayout
        val singleKeyCustomColor = SingleKeyColorManager.getEffectiveCustomColor(currentSkbLayout, softKey.customId)

        val override = mActiveTheme.keyCustomOverrides[softKey.label]
            ?: mActiveTheme.keyCustomOverrides[softKey.keyLabel]
            ?: mActiveTheme.keyCustomOverrides[softKey.code.toString()]

        // 主题自带的单键颜色：数字行按数字取 numberRowColors，其它键按客制化 id 取 keyColors。
        // 优先级低于用户自己设的单键色，高于主题的默认功能键配色。
        val themeKeyColor = if (mActiveTheme.keyColors.isEmpty() && mActiveTheme.numberRowColors.isEmpty()) {
            null
        } else com.yuyan.imemodule.data.theme.parseThemeColorHex(
            mActiveTheme.keyColors[softKey.customId.toString()]
                ?: run {
                    // 数字行按键的客制化 id 是 900000 + 序号，主题里按数字（1~0）存
                    val id = softKey.customId
                    val base = com.yuyan.imemodule.manager.SingleKeyColorManager.NUMBER_LINE_CUSTOM_ID_BASE
                    when {
                        id >= base && id < base + 10 -> mActiveTheme.numberRowColors[(id - base).toString()]
                        softKey.isNumberLineKey -> mActiveTheme.numberRowColors[softKey.label.trim()]
                        // 非数字行的按键（如乱序17键盘字母键上的角标小数字 1~0）不参与数字行配色，
                        // 否则主题的 numberRowColors 会盖掉这些键自己的 keyCustomOverrides 颜色。
                        else -> null
                    }
                }
        )

        val background = applyKeyAlpha(when {
            singleKeyCustomColor != null -> singleKeyCustomColor
            themeKeyColor != null -> themeKeyColor
            override?.bgInt() != null -> override.bgInt()!!
            customColor != null -> customColor
            isEnterKey(softKey) -> mActiveTheme.accentKeyBackgroundColor
            isSpaceKey(softKey) -> mActiveTheme.spaceKeyBackgroundColor
            isDeleteKey(softKey) -> mActiveTheme.deleteKeyBackgroundColor
            isClearKey(softKey) -> mActiveTheme.clearKeyBackgroundColor
            isShiftKey(softKey) -> when (InputModeSwitcher.mToggleStates.modifiers) {
                KeyEvent.META_CAPS_LOCK_ON -> mActiveTheme.shiftKeyLockBackgroundColor
                KeyEvent.META_SHIFT_ON -> mActiveTheme.shiftKeyActiveBackgroundColor
                else -> mActiveTheme.shiftKeyBackgroundColor
            }
            isReturnKey(softKey) -> mActiveTheme.returnKeyBackgroundColor
            isLangKey(softKey) -> mActiveTheme.langKeyBackgroundColor
            isDotKey(softKey) -> mActiveTheme.periodKeyBackgroundColor
            isSymbolKey(softKey) -> mActiveTheme.symbolKeyBackgroundColor
            isNumberKey(softKey) -> mActiveTheme.numberKeyBackgroundColor
            isSideSymbolKey(softKey) -> mActiveTheme.sideSymbolKeyBackgroundColor
            else -> mActiveTheme.keyBackgroundColor
        })

        val isPressed = softKey.pressed || (mService?.hasSelection == true && softKey.code == InputModeSwitcher.USER_KEYCODE_SELECT_MODE)
        val shadowDepth = dp(2f).toInt().coerceAtLeast(1)
        val radius = if (keyRadius > 0) keyRadius.toFloat() else dp(8f)

        val env = EnvironmentSingleton.instance
        val isFloat = env.keyboardModeFloat

        val isBottomLeftKey = (!isFloat && isBottomRow && isLeftEdge)
        val isBottomRightKey = (!isFloat && isBottomRow && isRightEdge)

        // 统一以标准单行按键高度 (standardRowHeight) 为基准计算自适应圆角，
        // 避免 T9/中文9键 等跨行大按键 (如右侧 2 行高的“完成”键) 因键体过高而导致左右圆角半径不一致。
        val bottomRowKeys = mSoftKeyboard?.mKeyRows?.lastOrNull()
        val standardRowHeight = bottomRowKeys?.firstOrNull()?.let { (it.mBottom - it.mTop).toFloat() } ?: dp(42f)

        val marginPx = dp(12f)
        val adaptiveRadiusPx = (detectedScreenRadiusPx - marginPx).coerceIn(radius, standardRowHeight * 0.45f)
        val screenCornerRadius = if (isTouchBottom && detectedScreenRadiusPx > 0f) adaptiveRadiusPx else radius

        val radii = when {
            isBottomLeftKey -> floatArrayOf(radius, radius, radius, radius, radius, radius, screenCornerRadius, screenCornerRadius)
            isBottomRightKey -> floatArrayOf(radius, radius, radius, radius, screenCornerRadius, screenCornerRadius, radius, radius)
            else -> floatArrayOf(radius, radius, radius, radius, radius, radius, radius, radius)
        }

        val hasSkinCap = softKey.bdsBackStyle >= 0 && bdsVariant != null
        val textRect = if (hasSkinCap && bdsVariant != null) {
            // 必须和皮肤键帽用同一个矩形：键帽画在 mLeft..mRight，
            // 这里若再带 keyXMargin/边缘内缩，文字就会整体偏。
            BdsSkinRenderer.contentRect(
                softKey.bdsBackStyle,
                bdsVariant!!,
                Rect(softKey.mLeft, softKey.mTop, softKey.mRight, softKey.mBottom)
            )
        } else {
            RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        }
        if (!hasSkinCap && !softKey.bdsSkipBackground && (isKeyBorder || bdsVariant != null)) {
            if (isPressed) {
                val pressColor = applyKeyAlpha(when {
                    isEnterKey(softKey) -> mActiveTheme.accentKeyPressColor
                    isSpaceKey(softKey) -> mActiveTheme.spaceKeyPressHighlightColor
                    isDeleteKey(softKey) -> mActiveTheme.deleteKeyPressColor
                    isClearKey(softKey) -> mActiveTheme.clearKeyPressColor
                    isShiftKey(softKey) -> mActiveTheme.shiftKeyPressColor
                    isReturnKey(softKey) -> mActiveTheme.returnKeyPressColor
                    isLangKey(softKey) -> mActiveTheme.langKeyPressColor
                    isDotKey(softKey) -> mActiveTheme.periodKeyPressColor
                    isSymbolKey(softKey) -> mActiveTheme.symbolKeyPressColor
                    isNumberKey(softKey) -> mActiveTheme.numberKeyPressColor
                    isSideSymbolKey(softKey) -> mActiveTheme.sideSymbolKeyPressColor
                    else -> mActiveTheme.keyPressHighlightColor
                })
                mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
                mSharedCapDrawable.cornerRadii = radii
                mSharedCapDrawable.setColor(pressColor)
                mSharedCapDrawable.setStroke(0, 0)
                mSharedCapDrawable.setBounds(left, top + shadowDepth, right, bottom)
                mSharedCapDrawable.draw(canvas)
            } else if (isKeyShadow) {
                val shadowColor = applyKeyAlpha(darkenColor(background))
                mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
                mSharedCapDrawable.cornerRadii = radii
                mSharedCapDrawable.setColor(shadowColor)
                mSharedCapDrawable.setStroke(0, 0)
                mSharedCapDrawable.setBounds(left, top + shadowDepth, right, bottom)
                mSharedCapDrawable.draw(canvas)

                mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
                mSharedCapDrawable.cornerRadii = radii
                mSharedCapDrawable.setColor(background)
                mSharedCapDrawable.setStroke(0, 0)
                mSharedCapDrawable.setBounds(left, top, right, bottom - shadowDepth)
                mSharedCapDrawable.draw(canvas)
            } else {
                val isBlurActive = AppPrefs.getInstance().internal.keyboardBlurEnable.getValue() && ThemeManager.isBlurAllowed(mActiveTheme)
                mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
                mSharedCapDrawable.cornerRadii = radii
                mSharedCapDrawable.setColor(background)
                if (isBlurActive) {
                    val strokeColor = if (mActiveTheme.isDark) 0x1AFFFFFF.toInt() else 0x12000000.toInt()
                    mSharedCapDrawable.setStroke(dp(1), strokeColor)
                } else {
                    mSharedCapDrawable.setStroke(0, 0)
                }
                mSharedCapDrawable.setBounds(left, top, right, bottom)
                mSharedCapDrawable.draw(canvas)
            }
        } else if (!hasSkinCap && (isEnterKey(softKey) || isReturnKey(softKey))) {
            // 有百度键帽时不能再盖一层主题蓝，否则皮肤里的浅蓝回车和 SEND 图标会被整块盖住。
            val enterBg = mActiveTheme.accentKeyBackgroundColor
            mSharedCapDrawable.shape = GradientDrawable.RECTANGLE
            mSharedCapDrawable.cornerRadii = radii
            mSharedCapDrawable.setColor(enterBg)
            mSharedCapDrawable.setStroke(0, 0)
            mSharedCapDrawable.setBounds(left, top, right, bottom)
            mSharedCapDrawable.draw(canvas)
        }

        val textColor = when {
            override?.textInt() != null -> override.textInt()!!
            isEnterKey(softKey) -> mActiveTheme.accentKeyTextColor
            isSpaceKey(softKey) -> mActiveTheme.spaceKeyTextColor
            isDeleteKey(softKey) -> mActiveTheme.deleteKeyTextColor
            isClearKey(softKey) -> mActiveTheme.clearKeyTextColor
            isShiftKey(softKey) -> mActiveTheme.shiftKeyTextColor
            isReturnKey(softKey) -> mActiveTheme.returnKeyTextColor
            isLangKey(softKey) -> mActiveTheme.langKeyTextColor
            isDotKey(softKey) -> mActiveTheme.periodKeyTextColor
            isSymbolKey(softKey) -> mActiveTheme.symbolKeyTextColor
            isNumberKey(softKey) -> mActiveTheme.numberKeyTextColor
            isSideSymbolKey(softKey) -> mActiveTheme.sideSymbolKeyTextColor
            else -> mActiveTheme.keyTextColor
        }

        val smallSymbolColor = override?.symbolInt() ?: mActiveTheme.keySmallSymbolColor
        val mnemonicColor = mActiveTheme.keyMnemonicColor


        var keyLabel = if(InputModeSwitcher.isLower && InputModeSwitcher.isEnglish) softKey.keyLabel.lowercase() else softKey.keyLabel
        val keyLabelSmall = softKey.getmKeyLabelSmall()
        val keyMnemonic = softKey.keyMnemonic
        var keyIcon = if(softKey.code == KeyEvent.KEYCODE_SPACE) {
            ContextCompat.getDrawable(context, R.drawable.sdk_skb_key_space_icon)
        } else softKey.keyIcon

        val effectiveBottom = if (isKeyBorder && isKeyShadow) bottom - shadowDepth else bottom
        val cx = textRect.centerX()
        val cy = textRect.centerY()

        val showSmallSymbol = keyboardSymbol && !TextUtils.isEmpty(keyLabelSmall)

        // ===== 与原版语燕完全对齐的排版基准（gurecn/YuyanIme: TextKeyboard.drawSoftKey）=====
        // 原版的三段文字都以按键原始单元格（mLeft..mRight / mTop..mBottom）为基准，而不是内缩后的键帽矩形：
        // 上滑符号：x 单元格居中，基线 = mTop + 键高/4 × 1.1
        // 主字母  ：x 单元格居中，基线 = 键中线 + 1.0 字高（存在上滑符号时 1.5 字高）
        // 双拼提示：x 单元格居中，基线 = mTop + 键高/4 × 3 + 键高/4 / 2
        val cellLeft = softKey.mLeft.toFloat()
        val cellWidth = (softKey.mRight - softKey.mLeft).toFloat()
        val cellTop = softKey.mTop.toFloat()
        val cellCenterY = (softKey.mBottom + softKey.mTop) / 2.0f
        val quarterHeight = (softKey.mBottom - softKey.mTop) / 4.0f

        // 皮肤只影响“有皮肤且皮肤键帽真的能画”的情况：预览非皮肤主题时，
        // 键位上可能残留上一套皮肤的 bdsSuppressText，此时必须继续画主题文字。
        if (bdsVariant == null || !softKey.bdsSuppressText) {
        if (showSmallSymbol && !hasSkinCap) {
            mPaint.color = smallSymbolColor
            applyFontWeightToPaint(mPaint, keyboardFontWeight)
            mPaint.textSize = mNormalKeyTextSizeSmall.toFloat()
            val x = cellLeft + (cellWidth - mPaint.measureText(keyLabelSmall)) / 2.0f
            val y = cellTop + quarterHeight * 1.1f
            canvas.drawText(keyLabelSmall, x, y, mPaint)
        }
        // 英文拼写模式：上档键右上角画“Ab + 下划线”，整体宽度压到一个上滑符号的大小
        if (!hasSkinCap && softKey.code == KeyEvent.KEYCODE_SHIFT_LEFT && isEnglishSpellMode) {
            val spellMark = "Ab"
            mPaint.color = smallSymbolColor
            applyFontWeightToPaint(mPaint, keyboardFontWeight)
            val smallSize = mNormalKeyTextSizeSmall.toFloat()
            mPaint.textSize = smallSize
            // 以上滑符号里最宽的“@”为参照，把两个字母缩到同一个占位宽度，避免整体比别的小符号大一圈
            val refWidth = mPaint.measureText("@")
            val rawWidth = mPaint.measureText(spellMark)
            val scale = if (rawWidth > 0f) (refWidth / rawWidth).coerceIn(0.45f, 1f) else 0.6f
            mPaint.textSize = smallSize * scale
            val markWidth = mPaint.measureText(spellMark)
            val markX = right - markWidth - dp(5)
            val markBaseline = cellTop + quarterHeight * 1.1f - (smallSize - smallSize * scale) * 0.55f
            canvas.drawText(spellMark, markX, markBaseline, mPaint)
            val prevStroke = mPaint.strokeWidth
            mPaint.strokeWidth = maxOf(1f, dp(1).toFloat())
            val underlineY = markBaseline + dp(1.5f)
            canvas.drawLine(markX, underlineY, markX + markWidth, underlineY, mPaint)
            mPaint.strokeWidth = prevStroke
        }
        if (null != keyIcon) {
            val rawW = if (keyIcon.intrinsicWidth > 0) keyIcon.intrinsicWidth else dp(24f).toInt()
            val rawH = if (keyIcon.intrinsicHeight > 0) keyIcon.intrinsicHeight else dp(24f).toInt()
            val cardW = right - left
            val cardH = textRect.height()
            val maxW = (cardW * 0.48f).toInt().coerceAtLeast(dp(14f).toInt())
            val maxH = (cardH * 0.48f).toInt().coerceAtLeast(dp(14f).toInt())
            val scale = minOf(1f, maxW.toFloat() / rawW, maxH.toFloat() / rawH)
            val iconW = (rawW * scale).toInt()
            val iconH = (rawH * scale).toInt()

            val iconLeft = (cx - iconW / 2.0f).toInt()
            val iconTop = (cy - iconH / 2.0f).toInt()

            keyIcon.setTint(textColor)
            keyIcon.setBounds(iconLeft, iconTop, iconLeft + iconW, iconTop + iconH)
            keyIcon.draw(canvas)
        } else if (!TextUtils.isEmpty(keyLabel)) {
            mPaint.color = textColor
            applyFontWeightToPaint(mPaint, keyboardFontWeight)
            mPaint.textSize = mNormalKeyTextSize.toFloat()
            // 皮肤键帽的内容矩形与单元格不同，仍以键帽内容区居中，避免文字跑出键帽
            val x = if (hasSkinCap) cx - mPaint.measureText(keyLabel) / 2.0f
                    else cellLeft + (cellWidth - mPaint.measureText(keyLabel)) / 2.0f
            val y = if (hasSkinCap) {
                val fontMetrics = mPaint.fontMetrics
                cy - (fontMetrics.ascent + fontMetrics.descent) / 2.0f
            } else {
                // 原版：主字母始终压在中线下方，带小符号时再额外下移半个字高
                cellCenterY + if (keyLabelSmall.isEmpty()) labelBaselineShift else labelBaselineShift * 1.5f
            }
            canvas.drawText(keyLabel, x, y, mPaint)
        }
        if (!hasSkinCap && keyboardMnemonic && !TextUtils.isEmpty(keyMnemonic)) {  // 双拼提示位于键位中下方
            mPaint.color = mnemonicColor
            applyFontWeightToPaint(mPaint, keyboardFontWeight)
            mPaint.textSize = mNormalKeyTextSizeSmall.toFloat() * 0.7f
            val x = cellLeft + (cellWidth - mPaint.measureText(keyMnemonic)) / 2.0f
            val y = cellTop + quarterHeight * 3 + quarterHeight / 2.0f
            canvas.drawText(keyMnemonic, x, y, mPaint)
        }
        }
    }

    /** 英文 26 键 + 拼写模式（英文候选开启）：上档键需要显示带下划线的 A 标志 */
    private val isEnglishSpellMode: Boolean
        get() = (if (skbLayoutMode > 0) skbLayoutMode else InputModeSwitcher.skbLayout) ==
                InputModeSwitcher.MASK_SKB_LAYOUT_QWERTY_ABC &&
                AppPrefs.getInstance().input.abcSearchEnglishCell.getValue()

    private fun applyFontWeightToPaint(paint: Paint, weightLevel: Int) {
        val customTypeface = com.yuyan.imemodule.data.theme.CustomFontManager.getTypeface(context)
        val baseTypeface = customTypeface ?: Typeface.DEFAULT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val targetWeight = when (weightLevel) {
                1 -> 300
                2 -> 400
                3 -> 600
                4 -> 750
                5 -> 900
                else -> 400
            }
            paint.typeface = Typeface.create(baseTypeface, targetWeight, false)
            paint.isFakeBoldText = weightLevel >= 4
        } else {
            when (weightLevel) {
                1 -> {
                    paint.typeface = customTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
                    paint.isFakeBoldText = false
                }
                2 -> {
                    paint.typeface = baseTypeface
                    paint.isFakeBoldText = false
                }
                3 -> {
                    paint.typeface = customTypeface ?: Typeface.DEFAULT_BOLD
                    paint.isFakeBoldText = false
                }
                4, 5 -> {
                    paint.typeface = customTypeface ?: Typeface.DEFAULT_BOLD
                    paint.isFakeBoldText = true
                }
                else -> {
                    paint.typeface = baseTypeface
                    paint.isFakeBoldText = false
                }
            }
        }
    }



    private fun drawChevronArrow(canvas: Canvas, cx: Float, cy: Float, size: Float, angleDegree: Float, color: Int) {
        val arrowPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
            isAntiAlias = true
        }

        val path = Path().apply {
            moveTo(cx - size, cy - size / 2.2f)
            lineTo(cx, cy + size / 2.2f)
            lineTo(cx + size, cy - size / 2.2f)
        }

        canvas.save()
        canvas.rotate(angleDegree, cx, cy)
        canvas.drawPath(path, arrowPaint)
        canvas.restore()
    }

    private fun drawJumpArrow(canvas: Canvas, cx: Float, cy: Float, isStart: Boolean, color: Int) {
        val drawable = ContextCompat.getDrawable(context, R.drawable.ic_jump_arrow)?.mutate() ?: return
        drawable.setTint(color)
        val iconSize = dp(22f).toInt()
        val left = (cx - iconSize / 2f).toInt()
        val top = (cy - iconSize / 2f).toInt()
        drawable.setBounds(left, top, left + iconSize, top + iconSize)

        canvas.save()
        if (!isStart) {
            // 水平镜像翻转：以 (cx, cy) 为中心进行 (-1f, 1f) 镜像翻转！
            canvas.scale(-1f, 1f, cx, cy)
        }
        drawable.draw(canvas)
        canvas.restore()
    }

    private fun drawRingSectorHighlight(canvas: Canvas, cx: Float, cy: Float, innerR: Float, outerR: Float, startAngle: Float, fillPaint: Paint) {
        val path = Path().apply {
            val outerRect = RectF(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            val innerRect = RectF(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
            arcTo(outerRect, startAngle, 90f, false)
            arcTo(innerRect, startAngle + 90f, -90f, false)
            close()
        }
        canvas.drawPath(path, fillPaint)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun drawTextEditKey(canvas: Canvas, softKey: SoftKey, keyXMargin: Int, keyYMargin: Int) {
        val centerX = width * 0.27f
        val centerY = height * 0.39f
        val outerRadius = kotlin.math.min(width * 0.46f, height * 0.68f) / 2f
        val innerRadius = outerRadius * 0.40f
        val arrowDist = (outerRadius + innerRadius) / 2f

        val strokePaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = (height * 0.002f).coerceAtLeast(1.5f)
            color = (mActiveTheme.keyTextColor and 0x00FFFFFF) or 0x44000000
            isAntiAlias = true
        }

        val fillPaint = Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = true
        }

        val textPaint = Paint().apply {
            color = mActiveTheme.keyTextColor
            typeface = Typeface.DEFAULT_BOLD
            textSize = height * 0.04f
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
        }

        when (softKey.code) {
            InputModeSwitcher.USER_KEYCODE_SELECT_MODE -> { // 中央内圆 [18%, 29%, 18%, 30%]
                val isSelected = mService?.hasSelection == true || softKey.pressed
                val circleColor = if (isSelected) mActiveTheme.accentKeyBackgroundColor else mActiveTheme.keyBackgroundColor
                fillPaint.color = circleColor
                canvas.drawCircle(centerX, centerY, innerRadius, fillPaint)
                canvas.drawCircle(centerX, centerY, innerRadius, strokePaint)

                // 中央大圆盘外圆外框 [4%, 10%, 46%, 68%]
                canvas.drawCircle(centerX, centerY, outerRadius, strokePaint)

                // 绘制 4 条 45 度斜对角线，将圆盘环形区切割为上下左右 4 个 90 度环形扇区
                for (angle in listOf(45f, 135f, 225f, 315f)) {
                    val rad = Math.toRadians(angle.toDouble())
                    val x1 = (centerX + innerRadius * kotlin.math.cos(rad)).toFloat()
                    val y1 = (centerY + innerRadius * kotlin.math.sin(rad)).toFloat()
                    val x2 = (centerX + outerRadius * kotlin.math.cos(rad)).toFloat()
                    val y2 = (centerY + outerRadius * kotlin.math.sin(rad)).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, strokePaint)
                }

                textPaint.color = if (isSelected) mActiveTheme.accentKeyTextColor else mActiveTheme.keyTextColor
                val fontMetrics = textPaint.fontMetrics
                val textY = centerY - (fontMetrics.ascent + fontMetrics.descent) / 2f
                canvas.drawText("选择", centerX, textY, textPaint)
            }

            KeyEvent.KEYCODE_DPAD_UP -> { // 上箭头
                val arrowX = centerX
                val arrowY = centerY - arrowDist
                if (softKey.pressed) {
                    fillPaint.color = mActiveTheme.keyPressHighlightColor
                    drawRingSectorHighlight(canvas, centerX, centerY, innerRadius, outerRadius, 225f, fillPaint)
                }
                drawChevronArrow(canvas, arrowX, arrowY, dp(6f), 180f, mActiveTheme.keyTextColor)
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> { // 下箭头
                val arrowX = centerX
                val arrowY = centerY + arrowDist
                if (softKey.pressed) {
                    fillPaint.color = mActiveTheme.keyPressHighlightColor
                    drawRingSectorHighlight(canvas, centerX, centerY, innerRadius, outerRadius, 45f, fillPaint)
                }
                drawChevronArrow(canvas, arrowX, arrowY, dp(6f), 0f, mActiveTheme.keyTextColor)
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> { // 左箭头
                val arrowX = centerX - arrowDist
                if (softKey.pressed) {
                    fillPaint.color = mActiveTheme.keyPressHighlightColor
                    drawRingSectorHighlight(canvas, centerX, centerY, innerRadius, outerRadius, 135f, fillPaint)
                }
                drawChevronArrow(canvas, arrowX, centerY, dp(6f), 90f, mActiveTheme.keyTextColor)
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> { // 右箭头
                val arrowX = centerX + arrowDist
                if (softKey.pressed) {
                    fillPaint.color = mActiveTheme.keyPressHighlightColor
                    drawRingSectorHighlight(canvas, centerX, centerY, innerRadius, outerRadius, 315f, fillPaint)
                }
                drawChevronArrow(canvas, arrowX, centerY, dp(6f), -90f, mActiveTheme.keyTextColor)
            }

            InputModeSwitcher.USER_KEYCODE_MOVE_START, InputModeSwitcher.USER_KEYCODE_MOVE_END -> { // 底部 |＜ 和 ＞| 按钮：增大尺寸，箭头与竖线无缝连结
                val isStart = softKey.code == InputModeSwitcher.USER_KEYCODE_MOVE_START
                val cx = if (isStart) width * 0.10f else width * 0.42f
                val cy = (softKey.mTop + softKey.mBottom) / 2f
                val btnR = dp(21f) // 增大按钮尺寸

                val btnBgColor = if (softKey.pressed) mActiveTheme.keyPressHighlightColor else mActiveTheme.keyBackgroundColor
                fillPaint.color = btnBgColor
                canvas.drawCircle(cx, cy, btnR, fillPaint)
                canvas.drawCircle(cx, cy, btnR, strokePaint)

                drawJumpArrow(canvas, cx, cy, isStart, mActiveTheme.keyTextColor)
            }

            else -> { // 右侧 3x2 网格区按键
                drawSoftKey(canvas, softKey, dp(2f).toInt(), dp(2f).toInt())
            }
        }
    }

    private fun getSelectedRegionKeys(selected: SoftKey): List<SoftKey> {
        if (selectSingleMode) {
            return listOf(selected)
        }
        if (selected.code == InputModeSwitcher.USER_KEYCODE_LX17_SPLIT_NUM_SYM ||
            isShiftKey(selected) || isDeleteKey(selected) || isClearKey(selected) ||
            isReturnKey(selected) || isLangKey(selected) || isDotKey(selected) ||
            isSpaceKey(selected) || isEnterKey(selected) || isSymbolKey(selected) || isNumberKey(selected)) {
            return listOf(selected)
        }

        val keys = mutableListOf<SoftKey>()
        val skb = mSoftKeyboard ?: return keys
        val selectedIsAlpha = isAlphaInputKey(selected)
        val selectedIsSide = isSideSymbolKey(selected)
        if (selectedIsSide) {
            return emptyList()
        }
        val selectedIsDel = isDeleteKey(selected)
        val selectedIsClear = isClearKey(selected)
        val selectedIsShift = isShiftKey(selected)
        val selectedIsReturn = isReturnKey(selected)
        val selectedIsLang = isLangKey(selected)
        val selectedIsDot = isDotKey(selected)
        val selectedIsSym = isSymbolKey(selected)
        val selectedIsNum = isNumberKey(selected)
        val selectedIsSpace = isSpaceKey(selected)
        val selectedIsEnter = isEnterKey(selected)

        for (row in skb.mKeyRows) {
            for (key in row) {
                val isMatch = when {
                    selectedIsAlpha -> isAlphaInputKey(key)
                    selectedIsDel -> isDeleteKey(key)
                    selectedIsClear -> isClearKey(key)
                    selectedIsShift -> isShiftKey(key)
                    selectedIsReturn -> isReturnKey(key)
                    selectedIsLang -> isLangKey(key)
                    selectedIsDot -> isDotKey(key)
                    selectedIsSym -> isSymbolKey(key)
                    selectedIsNum -> isNumberKey(key)
                    selectedIsSpace -> isSpaceKey(key)
                    selectedIsEnter -> isEnterKey(key)
                    else -> key == selected
                }
                if (isMatch) keys.add(key)
            }
        }
        return keys
    }

    private fun drawBlackAndWhiteMarqueeBox(canvas: Canvas, keys: List<SoftKey>) {
        if (keys.isEmpty()) return

        val strokeHalfWidth = dp(1.5f)
        val padding = dp(2.5f)
        val r = (keyRadius.toFloat() + padding).coerceAtLeast(dp(6f))
        val marqueePath = Path()

        val maxAllowedX = width.toFloat() - strokeHalfWidth
        val maxAllowedY = height.toFloat() - strokeHalfWidth

        // 使用直角矩形合并，彻底消灭按键交叉中心夹角处留下的星形内孔与小黑点！
        for (k in keys) {
            val rectF = RectF(
                (k.mLeft - padding).coerceAtLeast(strokeHalfWidth),
                (k.mTop - padding).coerceAtLeast(strokeHalfWidth),
                (k.mRight + padding).coerceAtMost(maxAllowedX),
                (k.mBottom + padding).coerceAtMost(maxAllowedY),
            )
            val subPath = Path().apply {
                addRect(rectF, Path.Direction.CW)
            }
            marqueePath.op(subPath, Path.Op.UNION)
        }

        val dashWidth = dp(5f)
        val dashGap = dp(5f)

        // 使用 PathEffect.chainPathEffect 为最外廓整体大框架外拐角平滑磨圆
        val cornerEffect = CornerPathEffect(r)

        val blackPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2.5f)
            color = Color.BLACK
            pathEffect = ComposePathEffect(
                DashPathEffect(floatArrayOf(dashWidth, dashGap), 0f),
                cornerEffect,
            )
            isAntiAlias = true
        }

        val whitePaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2.5f)
            color = Color.WHITE
            pathEffect = ComposePathEffect(
                DashPathEffect(floatArrayOf(dashWidth, dashGap), dashWidth),
                cornerEffect,
            )
            isAntiAlias = true
        }

        canvas.drawPath(marqueePath, blackPaint)
        canvas.drawPath(marqueePath, whitePaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        AppPrefs.getInstance().keyboardSetting.keyboardSymbol.registerOnChangeListener(symbolChangeListener)
        prefs.keyboardFontWeight.registerOnChangeListener(fontWeightChangeListener)
        prefs.keyBorder.registerOnChangeListener(keyBorderChangeListener)
        prefs.keyShadow.registerOnChangeListener(keyShadowChangeListener)
        AppPrefs.getInstance().keyboardBlur.keyAlpha.registerOnChangeListener(keyAlphaChangeListener)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        AppPrefs.getInstance().keyboardSetting.keyboardSymbol.unregisterOnChangeListener(symbolChangeListener)
        prefs.keyboardFontWeight.unregisterOnChangeListener(fontWeightChangeListener)
        prefs.keyBorder.unregisterOnChangeListener(keyBorderChangeListener)
        prefs.keyShadow.unregisterOnChangeListener(keyShadowChangeListener)
        AppPrefs.getInstance().keyboardBlur.keyAlpha.unregisterOnChangeListener(keyAlphaChangeListener)
        closing()
    }

    override fun closing() {
        super.closing()
        if (mBuffer != null && !mBuffer!!.isRecycled) {
            mBuffer!!.recycle()
        }
        mBuffer = null
        mCanvas = null
    }
}
