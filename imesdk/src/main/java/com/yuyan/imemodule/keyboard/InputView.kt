package com.yuyan.imemodule.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.graphics.scale
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.get
import androidx.core.view.postDelayed
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.callback.CandidateViewListener
import com.yuyan.imemodule.callback.IKeyboardView
import com.yuyan.imemodule.callback.IResponseKeyEvent
import com.yuyan.imemodule.data.emojicon.EmojiconData.SymbolPreset
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.bds.BdsSkinRepository
import com.yuyan.imemodule.data.theme.bds.BdsSkinRenderer
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.Clipboard
import com.yuyan.imemodule.entity.StringQueue
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.utils.getEffectiveUnicodeChar
import com.yuyan.imemodule.keyboard.container.CandidatesContainer
import com.yuyan.imemodule.keyboard.container.ClipBoardContainer
import com.yuyan.imemodule.keyboard.container.InputBaseContainer
import com.yuyan.imemodule.keyboard.container.SymbolContainer
import com.yuyan.imemodule.keyboard.container.T9TextContainer
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs.Companion.getInstance
import com.yuyan.imemodule.prefs.behavior.ChineseAssociationMode
import com.yuyan.imemodule.prefs.behavior.KeyboardBlurStyle
import com.yuyan.imemodule.prefs.behavior.KeyboardOneHandedMod
import com.yuyan.imemodule.prefs.behavior.PopupMenuMode
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.service.DictDecoder
import com.yuyan.imemodule.service.ImeService
import com.yuyan.imemodule.service.InputDispatcher
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.DevicesUtils
import com.yuyan.imemodule.utils.InputMethodUtil
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.utils.StringUtils
import com.yuyan.imemodule.utils.clipboardManager
import com.yuyan.imemodule.view.CandidatesBar
import com.yuyan.imemodule.view.EditPhrasesView
import com.yuyan.imemodule.view.FullDisplayKeyboardBar
import com.yuyan.imemodule.view.popup.PopupComponent
import com.yuyan.imemodule.view.preference.ManagedPreference
import com.yuyan.inputmethod.CustomEngine
import com.yuyan.inputmethod.core.CandidateListItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.dimensions.dp
import splitties.views.bottomPadding
import splitties.views.rightPadding

/**
 * 输入法主界面。
 * 包含拼音显示、候选词栏、键盘界面等。
 */
@SuppressLint("ViewConstructor")
class InputView(context: Context, private val service: ImeService) : IKeyboardView(context), IResponseKeyEvent {
    val imeService: ImeService get() = service
    private val appPrefs = getInstance()
    private var chinesePredictionMode = ChineseAssociationMode.CONTINUOUS
    var isAddPhrases = false
    var isInternalOperation = false
    var isCursorSwiping = false
    private val mChoiceNotifier = ChoiceNotifier()
    var mSkbRoot: RelativeLayout
    var mSkbCandidatesBarView: CandidatesBar
    private var mHoderLayoutLeft: LinearLayout
    private var mHoderLayoutRight: LinearLayout
    private lateinit var mOnehandHoderLayout: LinearLayout
    var mAddPhrasesLayout: EditPhrasesView
    private var mLlKeyboardBottomHolder: LinearLayout
    private var mInputKeyboardContainer: ViewGroup
    private var mLlMainKeyboardCard: ViewGroup
    private var mComposingTagContainer: LinearLayout
    private var mComposingView: TextView
    /** 编码标签主题缓存：主题色没变就不每键重建背景、不重设字号触发重排 */
    private var composingTagBgColor = Int.MIN_VALUE
    private var composingTagTextColor = Int.MIN_VALUE
    private lateinit var mRightPaddingKey: ManagedPreference.PInt
    private lateinit var mBottomPaddingKey: ManagedPreference.PInt
    private var mFullDisplayKeyboardBar: FullDisplayKeyboardBar? = null
    /** 键缝光效：铺满整张键盘卡片的一层光斑（含候选工具栏、顶筛胶囊、按键区、底部横条） */
    private lateinit var mKeyGapGlow: KeyGapGlow
    private lateinit var mKeyGapGlowLayoutParams: RelativeLayout.LayoutParams
    // 系统注入的 IME 导航栏按钮条（收起键盘 / 切换输入法）及其当前高度
    private var imeNavBarView: View? = null
    private var imeNavBarHeight = 0
    private var navbarHookInstalled = false
    var hasSelection = false
    var hasSelectionAll = false
    // 记录删除内容
    private val textBeforeCursors = StringQueue(50)

    /** 切换输入框时清空删除历史，避免把上一个输入框删掉的字还原到新框 */
    fun clearDeletedTextHistory() = textBeforeCursors.clear()
    private var imeGlassBlurWindow: com.yuyan.imemodule.service.ImeGlassBlurWindow? = null
    private var blurListenersRegistered = false
    /** 单手模式两侧圆形按钮各配一个独立模糊窗口，只罩住圆盘本身，不模糊整条侧栏 */
    private val oneHandBlurWindows = mutableListOf<com.yuyan.imemodule.service.ImeGlassBlurWindow>()
    /** 方案弹窗 / 键盘内轻提示各自的磨砂底：都只有自身大小，跟着面板位置贴着走 */
    private var popupGlassBlurWindow: com.yuyan.imemodule.service.ImeGlassBlurWindow? = null
    private var oneHandBlurLayoutHooked = false
    /** 模糊开启时键盘卡片的遮罩色（含 alpha），圆形按钮取同款半透明底，让模糊透出来 */
    private var blurMaskArgbForButtons: Int = 0
    private var blurActiveForButtons: Boolean = false

    private val blurThemeUpdateListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        post {
            updateTheme()
            applyTopWindowCornerRadius()
            updateBlurWindow()
        }
    }
    private val blurUpdateListener = ManagedPreference.OnChangeListener<Any> { _, _ ->
        post {
            updateBlurWindow()
        }
    }
    private val cornerRadiusListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        post {            applyTopWindowCornerRadius()
            updateBlurWindow()
        }
    }
    private val backgroundBlurLayoutChangeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        post { updateBlurWindow() }
    }

    init {
        mSkbRoot = LayoutInflater.from(context).inflate(R.layout.sdk_skb_container, this, false) as RelativeLayout
        addView(mSkbRoot)
        mSkbCandidatesBarView = mSkbRoot.findViewById(R.id.candidates_bar)
        mLlMainKeyboardCard = mSkbRoot.findViewById(R.id.ll_main_keyboard_card)
        mComposingTagContainer = mSkbRoot.findViewById(R.id.composing_tag_container)
        mComposingView = mSkbRoot.findViewById(R.id.tv_composing_text)
        mHoderLayoutLeft = mSkbRoot.findViewById(R.id.ll_skb_holder_layout_left)
        mHoderLayoutRight = mSkbRoot.findViewById(R.id.ll_skb_holder_layout_right)
        mInputKeyboardContainer = mSkbRoot.findViewById(R.id.ll_input_keyboard_container)
        mAddPhrasesLayout = EditPhrasesView(context)
        mLlKeyboardBottomHolder = mSkbRoot.findViewById(R.id.iv_keyboard_holder)
        initNavbarBackground(service)
        KeyboardManager.instance.setData(mSkbRoot.findViewById(R.id.skb_input_keyboard_view), this)
        PopupComponent.get().root.let { root ->
            root.parent?.let { (it as ViewGroup).removeView(root) }
            addView(
                root,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    addRule(ALIGN_BOTTOM, mSkbRoot.id)
                    addRule(ALIGN_LEFT, mSkbRoot.id)
                },
            )
        }
        initView(context)
        initKeyGapGlow()
        mSkbRoot.findViewById<View>(R.id.v_background_blur)?.addOnLayoutChangeListener(backgroundBlurLayoutChangeListener)
        mLlMainKeyboardCard.addOnLayoutChangeListener(backgroundBlurLayoutChangeListener)
        imeGlassBlurWindow?.dispose()
        imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
    }

    /** 按键不透明度变化后，顶筛胶囊等非 TextKeyboard 绘制的按键也要跟着重绘 */
    private val keyAlphaListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        post {
            (KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.InputBaseContainer)?.updateSymbolListView()
            updateOneHandButtonsTheme()
        }
    }

    /** 键缝光效：铺满整张键盘卡片的一层，永远压在内容层下面（光只从键缝里透出） */
    private fun initKeyGapGlow() {
        val card = mLlMainKeyboardCard as? ViewGroup ?: return
        mKeyGapGlow = KeyGapGlow(context)
        mKeyGapGlowLayoutParams = RelativeLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT
        ).apply {
            addRule(RelativeLayout.ALIGN_TOP, R.id.ll_foreground_content)
            addRule(RelativeLayout.ALIGN_BOTTOM, R.id.ll_foreground_content)
        }
        // 背景模糊层是 0 号，光效层插在它上面、所有内容下面
        card.addView(mKeyGapGlow, 1, mKeyGapGlowLayoutParams)
    }

    /** 触摸特效：任何一根手指按下就在落指处点亮光斑（按键区、顶筛胶囊、工具栏都算） */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::mKeyGapGlow.isInitialized && mKeyGapGlow.isGlowOn()) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val index = ev.actionIndex
                    mKeyGapGlow.onPressFrom(this, ev.getX(index), ev.getY(index))
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * 长按连发（如连续删除）时点亮光斑：坐标是 [view] 自己的坐标系。
     * 传 [durationMs] 可以让这一次光斑比正常按键更短命，连发时就是一明一暗的闪。
     */
    fun flashGlowFrom(view: View, x: Float, y: Float, durationMs: Long = 0L) {
        if (::mKeyGapGlow.isInitialized && mKeyGapGlow.isGlowOn()) {
            mKeyGapGlow.onPressFrom(view, x, y, durationMs)
        }
    }

    private fun registerBlurListeners() {
        if (blurListenersRegistered) return
        appPrefs.keyboardBlur.keyAlpha.registerOnChangeListener(keyAlphaListener)
        appPrefs.internal.keyboardBlurEnable.registerOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurStyle.registerOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurRadius.registerOnChangeListener(blurUpdateListener)
        appPrefs.internal.keyboardBlurAlpha.registerOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurAlphaLight.registerOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurAlphaDark.registerOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurHighlightEnable.registerOnChangeListener(blurUpdateListener)
        appPrefs.internal.keyboardBlurHighlightAlpha.registerOnChangeListener(blurUpdateListener)
        appPrefs.internal.windowCornerRadiusDp.registerOnChangeListener(cornerRadiusListener)
        blurListenersRegistered = true
    }

    private fun unregisterBlurListeners() {
        if (!blurListenersRegistered) return
        appPrefs.internal.keyboardBlurEnable.unregisterOnChangeListener(blurThemeUpdateListener)
        appPrefs.keyboardBlur.keyAlpha.unregisterOnChangeListener(keyAlphaListener)
        appPrefs.internal.keyboardBlurStyle.unregisterOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurRadius.unregisterOnChangeListener(blurUpdateListener)
        appPrefs.internal.keyboardBlurAlpha.unregisterOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurAlphaLight.unregisterOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurAlphaDark.unregisterOnChangeListener(blurThemeUpdateListener)
        appPrefs.internal.keyboardBlurHighlightEnable.unregisterOnChangeListener(blurUpdateListener)
        appPrefs.internal.keyboardBlurHighlightAlpha.unregisterOnChangeListener(blurUpdateListener)
        appPrefs.internal.windowCornerRadiusDp.unregisterOnChangeListener(cornerRadiusListener)
        blurListenersRegistered = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerBlurListeners()
        updateBlurWindow()
    }

    override fun onDetachedFromWindow() {
        dismissBlurWindow()
        unregisterBlurListeners()
        super.onDetachedFromWindow()
    }

    override fun requestLayout() {
        super.requestLayout()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        post {
            updateBlurWindow()
        }
    }

    fun updateBlurWindow() {
        if (!isAttachedToWindow) return
        val token = windowToken ?: return
        val vBackgroundBlur: View = mSkbRoot.findViewById(R.id.v_background_blur)
        val targetView = if (vBackgroundBlur.height > 0 && vBackgroundBlur.width > 0) vBackgroundBlur else mLlMainKeyboardCard
        if (targetView.width <= 0 || targetView.height <= 0) return

        val activeTheme = com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
        val enabled = appPrefs.internal.keyboardBlurEnable.getValue() &&
            com.yuyan.imemodule.data.theme.ThemeManager.isBlurAllowed(activeTheme) &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
        val radiusPx = dp(appPrefs.internal.keyboardBlurRadius.getValue())
        val cornerPx = dp(appPrefs.internal.windowCornerRadiusDp.getValue()).toFloat()
        val location = IntArray(2)
        targetView.getLocationInWindow(location)
        val bounds = android.graphics.Rect(
            location[0], location[1],
            location[0] + targetView.width,
            location[1] + targetView.height
        )

        imeGlassBlurWindow?.configure(enabled, radiusPx, cornerPx)
        imeGlassBlurWindow?.setRegion(bounds)
        imeGlassBlurWindow?.setVisible(enabled && token != null)
        updateOneHandBlurWindows()
    }

    /**
     * 单手模式两个圆形按钮的高斯模糊：每个按钮一个只有它自己大小的圆形模糊窗口，
     * 这样只有圆盘内部是磨砂玻璃，侧栏空白区域保持原样。
     */
    fun updateOneHandBlurWindows() {
        val blurEnabled = appPrefs.internal.keyboardBlurEnable.getValue() &&
            com.yuyan.imemodule.data.theme.ThemeManager.isBlurAllowed(com.yuyan.imemodule.data.theme.ThemeManager.activeTheme) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val holderReady = ::mOnehandHoderLayout.isInitialized &&
            mOnehandHoderLayout.visibility == VISIBLE && isAttachedToWindow
        if (!blurEnabled || !holderReady) {
            oneHandBlurWindows.forEach { it.setVisible(false) }
            return
        }
        val buttons = (0 until mOnehandHoderLayout.childCount)
            .mapNotNull { mOnehandHoderLayout.getChildAt(it) as? ImageButton }
            .filter { it.isShown && it.width > 0 && it.height > 0 }
        if (buttons.isEmpty()) {
            oneHandBlurWindows.forEach { it.setVisible(false) }
            return
        }
        while (oneHandBlurWindows.size < buttons.size) {
            oneHandBlurWindows.add(com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView })
        }
        val radiusPx = dp(appPrefs.internal.keyboardBlurRadius.getValue())
        val loc = IntArray(2)
        oneHandBlurWindows.forEachIndexed { index, window ->
            val btn = buttons.getOrNull(index)
            if (btn == null) {
                window.setVisible(false)
                return@forEachIndexed
            }
            btn.getLocationInWindow(loc)
            val size = minOf(btn.width, btn.height)
            window.configure(true, radiusPx, size / 2f)
            window.setRegion(
                android.graphics.Rect(loc[0], loc[1], loc[0] + size, loc[1] + size)
            )
            window.setVisible(true)
        }
    }

    fun dismissBlurWindow() {
        imeGlassBlurWindow?.dismiss()
        dismissTransientTip()
    }

    /**
     * 方案弹窗下面的磨砂底：面板自己画半透明遮罩，这里在它正下方开一个只有面板大小的模糊窗口，
     * 模糊面板后面的界面内容——和键盘背景模糊用的是同一套 [com.yuyan.imemodule.service.ImeGlassBlurWindow]。
     *
     * @param bounds 面板在输入法窗口坐标系里的矩形，传 null 收起
     * @param cornerPx 和面板一致的圆角，让模糊区域跟着卡片拐角
     */
    fun updatePopupGlassBlur(bounds: android.graphics.Rect?, cornerPx: Float = 0f) {
        val window = popupGlassBlurWindow ?: if (bounds != null) {
            com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
                .also { popupGlassBlurWindow = it }
        } else {
            null
        }
        applyPanelGlassBlur(window, bounds, cornerPx)
    }

    /** 键盘主体在输入法窗口坐标系里的顶部坐标；键盘未布局时返回 0 */
    fun keyboardTopInWindow(): Int {
        if (mSkbRoot.height == 0) return 0
        val loc = IntArray(2)
        mSkbRoot.getLocationInWindow(loc)
        return loc[1]
    }

    /** 键盘主体顶边在屏幕上的 y 坐标；键盘未布局时退回输入法窗口顶边 */
    fun keyboardTopOnScreen(): Int {
        val loc = IntArray(2)
        if (mSkbRoot.height == 0) {
            rootView.getLocationOnScreen(loc)
            return loc[1]
        }
        mSkbRoot.getLocationOnScreen(loc)
        return loc[1]
    }

    private fun applyPanelGlassBlur(
        window: com.yuyan.imemodule.service.ImeGlassBlurWindow?,
        bounds: android.graphics.Rect?,
        cornerPx: Float
    ) {
        window ?: return
        if (bounds == null || bounds.isEmpty) {
            window.setVisible(false)
            return
        }
        val spec = com.yuyan.imemodule.utils.GlassPanel.spec(context)
        if (!spec.active) {
            window.setVisible(false)
            return
        }
        window.configure(true, spec.blurRadiusPx, cornerPx)
        window.setRegion(bounds)
        window.setVisible(true)
    }

    fun showComposingTag(text: String) {
        if (text.isNotBlank()) {
            mComposingView.text = text
            mComposingTagContainer.visibility = VISIBLE
            updateComposingTagTheme()
        } else if (!imeService.isSpaceVoiceActive) {
            mComposingTagContainer.visibility = GONE
        }
    }

    fun hideComposingTag() {
        if (imeService.isSpaceVoiceActive) return
        mComposingTagContainer.visibility = GONE
    }

    private var transientTipProbe: TextView? = null
    private var transientTipRunnable: Runnable? = null
    private var transientTipWindow: com.yuyan.imemodule.service.ImeGlassTipWindow? = null

    /**
     * 键盘上方的轻提示（「已切换到…」「已静音 30 分钟」这类），到点自动消失。
     *
     * 提示本体不再画在键盘里，而是用 IME 窗口的一个磨砂子窗口摆在键盘上沿之上，
     * 所以既不会压住按键，背景模糊开启时也跟着有实时模糊。不用系统 Toast（部分 ROM 会拦掉）。
     */
    fun showTransientTip(text: String, durationMs: Long = 1600L) {
        // 提示只是锦上添花，任何异常都不该把输入法带崩
        try {
            doShowTransientTip(text, durationMs)
        } catch (error: Throwable) {
            android.util.Log.w("InputView", "showTransientTip failed", error)
            dismissTransientTip()
        }
    }

    private fun doShowTransientTip(text: String, durationMs: Long) {
        if (text.isBlank()) return
        val theme = com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
        val density = resources.displayMetrics.density
        fun dp2(value: Int): Int = (value * density + 0.5f).toInt()
        val glass = com.yuyan.imemodule.utils.GlassPanel.spec(context)

        val probe = transientTipProbe ?: TextView(context).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = android.view.Gravity.CENTER
            includeFontPadding = false
            setPadding(dp2(22), dp2(14), dp2(22), dp2(14))
            // 只用来量文字大小、不挂到视图树上，所以必须自带 LayoutParams，
            // 否则 TextView.setText 里 checkForRelayout 会 NPE 闪退
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }.also { transientTipProbe = it }
        probe.text = text
        probe.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(
                resources.displayMetrics.widthPixels,
                android.view.View.MeasureSpec.AT_MOST
            ),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
        )
        val tipWidth = probe.measuredWidth
        val tipHeight = probe.measuredHeight

        // 摆到键盘上沿之上：水平跟着键盘居中，垂直留 10dp 间距
        val kbLoc = IntArray(2)
        mSkbRoot.getLocationOnScreen(kbLoc)
        val kbWidth = mSkbRoot.width.coerceAtLeast(resources.displayMetrics.widthPixels)
        val centerX = kbLoc[0] + kbWidth / 2
        val left = (centerX - tipWidth / 2).coerceAtLeast(dp2(8))
        val top = (kbLoc[1] - dp2(10) - tipHeight).coerceAtLeast(dp2(8))
        // 子窗口的 x/y 是相对输入法窗口的，换算一次
        val windowOrigin = IntArray(2)
        rootView.getLocationOnScreen(windowOrigin)
        val bounds = android.graphics.Rect(
            left - windowOrigin[0],
            top - windowOrigin[1],
            left - windowOrigin[0] + tipWidth,
            top - windowOrigin[1] + tipHeight
        )

        val window = transientTipWindow ?: com.yuyan.imemodule.service.ImeGlassTipWindow(context) { this.rootView }
            .also { transientTipWindow = it }
        window.show(
            text = text,
            bounds = bounds,
            textColor = theme.keyTextColor,
            fillColor = if (glass.active) glass.maskColor else theme.keyboardColor,
            strokeColor = if (glass.active) glass.highlightColor
            else (theme.keyTextColor and 0x00FFFFFF) or 0x33000000,
            blurRadiusPx = if (glass.active) glass.blurRadiusPx else 0,
            cornerPx = dp2(14).toFloat()
        )

        transientTipRunnable?.let { removeCallbacks(it) }
        val hide = Runnable {
            transientTipWindow?.hide()
            transientTipRunnable = null
        }
        transientTipRunnable = hide
        postDelayed(hide, durationMs)
    }

    /** 键盘收起 / 重建时把提示窗口一起收掉 */
    fun dismissTransientTip() {
        transientTipRunnable?.let { removeCallbacks(it) }
        transientTipRunnable = null
        transientTipWindow?.hide()
    }

    override fun onCandidateChanged() {
        updateCandidateBar()
        onCandidateChangedRest()
    }

    private fun onCandidateChangedRest() {
        if (imeService.isSpaceVoiceActive) {
            val text = if (mComposingView.text.isNotBlank()) mComposingView.text.toString() else "正在倾听..."
            showComposingTag(text)
            return
        }
        val composingText = DictDecoder.composingStrForDisplay
        val isInputBoxDisplay = appPrefs.keyboardSetting.composingDisplayMode.getValue() == com.yuyan.imemodule.prefs.behavior.ComposingDisplayMode.INPUT_BOX
        if (isInputBoxDisplay) {
            mComposingTagContainer.visibility = GONE
            // 有选区时只写非空编码（等同替换选区），空 composing 由 ImeService 挡掉，
            // 否则 AOSP 会把选中的文字当成替换区间删掉
            val textToComposing = if (DictDecoder.isCandidatesEmpty) "" else DictDecoder.composingStrForDisplay
            if (textToComposing.isNotBlank()) {
                setComposingText(textToComposing)
            } else {
                setComposingText("")
            }
        } else {
            if (composingText.isNotBlank()) {
                mComposingView.text = composingText
                mComposingView.typeface = android.graphics.Typeface.DEFAULT
                mComposingTagContainer.visibility = VISIBLE
                updateComposingTagTheme()
            } else {
                mComposingTagContainer.visibility = GONE
            }
        }
        val container = KeyboardManager.instance.currentContainer as? InputBaseContainer
        if (container != null && container.isCandidatesExpanded()) {
            if (DictDecoder.isCandidatesEmpty || composingText.isBlank()) {
                container.toggleCandidatesMore()
                updateCandidateBar()
            } else {
                container.onCandidateChanged()
            }
        }
        (KeyboardManager.instance.currentContainer as? CandidatesContainer)?.showCandidatesView()
        (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
    }

    @Suppress("DiscouragedApi", "InternalInsetResource", "RedundantQualifierName")
    @SuppressLint("ClickableViewAccessibility")
    fun initView(context: Context) {
        clipChildren = false
        clipToPadding = false
        mSkbRoot.clipChildren = false
        mSkbRoot.clipToPadding = false
        mInputKeyboardContainer.clipChildren = false
        mInputKeyboardContainer.clipToPadding = false
        mSkbCandidatesBarView.clipChildren = false
        mSkbCandidatesBarView.clipToPadding = false

        if (isAddPhrases) {
            if (mAddPhrasesLayout.parent == null) {
                addView(mAddPhrasesLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    addRule(ABOVE, mSkbRoot.id)
                    addRule(ALIGN_LEFT, mSkbRoot.id)
                })
                mAddPhrasesLayout.handleAddPhrasesView()
            }
        } else {
            removeView(mAddPhrasesLayout)
        }
        mSkbCandidatesBarView.initialize(mChoiceNotifier)
        val env = EnvironmentSingleton.instance
        val keyboardSetting = appPrefs.keyboardSetting
        val oneHandedModSwitch = keyboardSetting.oneHandedModSwitch.getValue()
        val oneHandedMod = keyboardSetting.oneHandedMod.getValue()
        if (::mOnehandHoderLayout.isInitialized) mOnehandHoderLayout.visibility = GONE
        if (oneHandedModSwitch) {
            mOnehandHoderLayout = if (oneHandedMod == KeyboardOneHandedMod.LEFT) mHoderLayoutRight else mHoderLayoutLeft
            mOnehandHoderLayout.apply {
                visibility = VISIBLE
                get(0).setOnClickListener { onClick(it) }
                get(1).setOnClickListener { onClick(it) }
                (get(1) as ImageButton).setImageResource(
                    if (oneHandedMod == KeyboardOneHandedMod.LEFT) R.drawable.ic_menu_one_hand_right else R.drawable.ic_menu_one_hand
                )
                layoutParams = layoutParams.apply {
                    width = env.holderWidth
                    height = env.skbHeight
                }
            }
            updateOneHandButtonsTheme()
            if (!oneHandBlurLayoutHooked) {
                oneHandBlurLayoutHooked = true
                mOnehandHoderLayout.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    updateOneHandBlurWindows()
                }
            }
        } else {
            updateOneHandButtonsTheme()
        }
        mLlKeyboardBottomHolder.removeAllViews()
        mLlKeyboardBottomHolder.layoutParams.width = env.skbWidth
        mInputKeyboardContainer.layoutParams.width = env.inputAreaWidth

        val inputContainerParams = mInputKeyboardContainer.layoutParams as RelativeLayout.LayoutParams
        inputContainerParams.removeRule(RelativeLayout.CENTER_HORIZONTAL)
        inputContainerParams.removeRule(RelativeLayout.ALIGN_PARENT_START)
        inputContainerParams.removeRule(RelativeLayout.ALIGN_PARENT_END)

        if (env.keyboardModeFloat) {
            inputContainerParams.addRule(RelativeLayout.CENTER_HORIZONTAL)
        } else if (oneHandedModSwitch) {
            if (oneHandedMod == KeyboardOneHandedMod.LEFT) {
                inputContainerParams.addRule(RelativeLayout.ALIGN_PARENT_START)
            } else {
                inputContainerParams.addRule(RelativeLayout.ALIGN_PARENT_END)
            }
        } else {
            inputContainerParams.addRule(RelativeLayout.CENTER_HORIZONTAL)
        }
        mInputKeyboardContainer.layoutParams = inputContainerParams

        val mLlForegroundContent = mSkbRoot.findViewById<LinearLayout>(R.id.ll_foreground_content)
        mLlForegroundContent?.findViewWithTag<View>("keyboard_move_handle")?.let {
            mLlForegroundContent.removeView(it)
        }

        if (env.keyboardModeFloat) {
            val isLand = env.isLandscape
            val dm = context.resources.displayMetrics
            val screenW = if (isLand) kotlin.math.max(dm.widthPixels, dm.heightPixels) else kotlin.math.min(dm.widthPixels, dm.heightPixels)
            val screenH = if (isLand) kotlin.math.min(dm.widthPixels, dm.heightPixels) else kotlin.math.max(dm.widthPixels, dm.heightPixels)

            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            val statusBarH = if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(24)
            val topSafetyMargin = statusBarH + dp(10)

            (mInputKeyboardContainer.layoutParams as? RelativeLayout.LayoutParams)?.apply {
                addRule(RelativeLayout.CENTER_HORIZONTAL)
                removeRule(RelativeLayout.ALIGN_PARENT_END)
                removeRule(RelativeLayout.ALIGN_PARENT_START)
                removeRule(RelativeLayout.RIGHT_OF)
                removeRule(RelativeLayout.END_OF)
            }
            (mLlKeyboardBottomHolder.layoutParams as? RelativeLayout.LayoutParams)?.apply {
                addRule(RelativeLayout.CENTER_HORIZONTAL)
                removeRule(RelativeLayout.ALIGN_PARENT_END)
                removeRule(RelativeLayout.ALIGN_PARENT_START)
                removeRule(RelativeLayout.RIGHT_OF)
                removeRule(RelativeLayout.END_OF)
            }

            val internal = appPrefs.internal
            mBottomPaddingKey = if (isLand) internal.keyboardBottomPaddingLandscapeFloat else internal.keyboardBottomPaddingFloat
            mRightPaddingKey = if (isLand) internal.keyboardRightPaddingLandscapeFloat else internal.keyboardRightPaddingFloat

            val transX = if (isLand) appPrefs.internal.floatTranslationXLand.getValue() else appPrefs.internal.floatTranslationXPort.getValue()
            val transY = if (isLand) appPrefs.internal.floatTranslationYLand.getValue() else appPrefs.internal.floatTranslationYPort.getValue()

            val moveHeight = env.heightForKeyboardMove.coerceAtLeast(dp(24))
            mLlKeyboardBottomHolder.minimumHeight = moveHeight

            val skbRootHeight = env.inputAreaHeight + moveHeight
            val maxTransX = ((screenW - env.skbWidth) / 2f).coerceAtLeast(0f)
            val maxTransY = (screenH - skbRootHeight - topSafetyMargin).toFloat().coerceAtLeast(0f)

            mSkbRoot.translationX = transX.coerceIn(-maxTransX, maxTransX)
            mSkbRoot.translationY = transY.coerceIn(-maxTransY, 0f)

            mLlForegroundContent?.findViewWithTag<View>("keyboard_move_handle")?.let {
                mLlForegroundContent.removeView(it)
            }
            mLlKeyboardBottomHolder.findViewWithTag<View>("keyboard_move_handle")?.let {
                mLlKeyboardBottomHolder.removeView(it)
            }

            val mIvKeyboardMove = ImageView(context).apply {
                tag = "keyboard_move_handle"
                setImageResource(R.drawable.ic_horizontal_line)
                setColorFilter(if (com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(context)) 0xB0FFFFFF.toInt() else 0x90000000.toInt())
                isClickable = true
                isEnabled = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(20), dp(4), dp(20), dp(4))
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, moveHeight).apply {
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                }
            }

            mLlKeyboardBottomHolder.addView(mIvKeyboardMove)
            mIvKeyboardMove.setOnTouchListener { v, event -> onMoveKeyboardEvent(v, event) }
        } else {
            mSkbRoot.translationX = 0f
            mSkbRoot.translationY = 0f
            val fallbackNav = getNavigationBarHeight()
            if (env.systemNavbarWindowsBottom <= 0 && fallbackNav > 0) {
                env.systemNavbarWindowsBottom = fallbackNav
            }
            val fullDisplayEnable = appPrefs.internal.fullDisplayKeyboardEnable.getValue()
            if (fullDisplayEnable && !env.isLandscape) {
                mFullDisplayKeyboardBar = FullDisplayKeyboardBar(context, this)
                mLlKeyboardBottomHolder.addView(mFullDisplayKeyboardBar)
            }
            // 统一走 updateBottomHolderHeight，保证把系统 IME 导航栏按钮条的高度算进去
            updateBottomHolderHeight()
            bottomPadding = 0
            rightPadding = 0
            mBottomPaddingKey = appPrefs.internal.keyboardBottomPadding
            mRightPaddingKey = appPrefs.internal.keyboardRightPadding
            // 百度皮肤：卡片铺到屏幕底，12dp 安全边距改由 ll_foreground_content
            // 内部 padding 承担，这样背景到边、按键仍留在边距以上。
            val bdsTheme = BdsSkinRepository.hasSkin(ThemeManager.activeTheme.name)
            val isBlurEnabled = appPrefs.internal.keyboardBlurEnable.getValue() && ThemeManager.isBlurAllowed(ThemeManager.activeTheme)
            mSkbRoot.bottomPadding = if (bdsTheme || isBlurEnabled) 0 else mBottomPaddingKey.getValue()
            mSkbRoot.rightPadding = mRightPaddingKey.getValue()
            val autoPaddingDp = getAutoKeyboardBottomPaddingDp()
            val bottomPaddingDp = if ((bdsTheme || isBlurEnabled) && autoPaddingDp == 0 && env.systemNavbarWindowsBottom <= 0) {
                mBottomPaddingKey.getValue()
            } else {
                autoPaddingDp
            }
            mLlForegroundContent?.setPadding(0, 0, 0, dp(bottomPaddingDp))
        }
        KeyboardManager.instance.switchKeyboard()
        applyTopWindowCornerRadius()
        post { updateBlurWindow() }
    }

    private fun getAutoKeyboardBottomPaddingDp(): Int {
        val env = EnvironmentSingleton.instance
        val fullDisplayEnable = appPrefs.internal.fullDisplayKeyboardEnable.getValue()
        val hasSystemBottomBar = env.systemNavbarWindowsBottom > 0
        return if (hasSystemBottomBar || fullDisplayEnable) 0 else 12
    }

    /**
     * 卡片底边离屏幕底边的间距（px）。绝大多数机型 IME 窗口贴到屏幕最底边时为 0；
     * 个别机型/场景（悬浮、系统把窗口抬起来）会有间距，圆角半径要按这个间距内缩才对得上屏幕弧度。
     */
    private var lastKeyboardBottomGapPx: Int = 0

    /**
     * 屏幕底部两个角的物理圆角半径（px）。取不到（旧系统 / 全面屏圆角为 0）时返回 0。
     * 用来让键盘卡片的下两角跟屏幕弧度对齐，避免边线被屏幕圆角裁掉。
     */
    private fun screenBottomCornerRadiusPx(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0f
        return try {
            val display = context.display ?: return 0f
            val left = display.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
            val right = display.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius ?: 0
            maxOf(left, right).toFloat()
        } catch (_: Throwable) {
            0f
        }
    }

    fun applyTopWindowCornerRadius(customBackground: Drawable? = null) {
        val env = EnvironmentSingleton.instance
        val activeTheme = ThemeManager.activeTheme
        val radiusDp = appPrefs.internal.windowCornerRadiusDp.getValue()
        val bdsTheme = BdsSkinRepository.hasSkin(activeTheme.name)
        val isBlurEnabled = appPrefs.internal.keyboardBlurEnable.getValue() && ThemeManager.isBlurAllowed(activeTheme)
        val autoPaddingDp = getAutoKeyboardBottomPaddingDp()
        val bottomPaddingDp = if ((bdsTheme || isBlurEnabled) && autoPaddingDp == 0 && env.systemNavbarWindowsBottom <= 0) {
            mBottomPaddingKey.getValue()
        } else {
            autoPaddingDp
        }
        val foregroundContent = mSkbRoot.findViewById<LinearLayout>(R.id.ll_foreground_content)
        foregroundContent?.setPadding(0, 0, 0, dp(bottomPaddingDp))
        val radiusPx = dp(radiusDp).toFloat()
        val baseColor = activeTheme.keyboardColor

        val isNightMode = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val blurStyle = appPrefs.internal.keyboardBlurStyle.getValue()

        data class BlurConfig(
            val blurRadiusDp: Int,
            val maskAlphaPercent: Int,
            val maskColorHex: String,
            val highlightEnable: Boolean,
            val highlightAlphaPercent: Int
        )

        val config = when (blurStyle) {
            KeyboardBlurStyle.DEFAULT -> {
                val radius = appPrefs.internal.keyboardBlurRadius.getValue()
                val alpha = if (isNightMode) appPrefs.internal.keyboardBlurAlphaDark.getValue() else appPrefs.internal.keyboardBlurAlphaLight.getValue()
                val effectiveAlpha = if (alpha == 60) appPrefs.internal.keyboardBlurAlpha.getValue() else alpha
                BlurConfig(radius, effectiveAlpha, if (isNightMode) "#18181C" else "#FFFFFF", highlightEnable = false, highlightAlphaPercent = 0)
            }
            KeyboardBlurStyle.GLASS -> {
                BlurConfig(45, if (isNightMode) 30 else 25, if (isNightMode) "#202025" else "#FFFFFF", highlightEnable = true, highlightAlphaPercent = 40)
            }
            KeyboardBlurStyle.SOFT_GLASS -> {
                BlurConfig(65, if (isNightMode) 50 else 45, if (isNightMode) "#121215" else "#FAFAFC", highlightEnable = true, highlightAlphaPercent = 25)
            }
            KeyboardBlurStyle.HYPEROS_FROST -> {
                BlurConfig(40, if (isNightMode) 22 else 18, if (isNightMode) "#1C1C1E" else "#F5F5F7", highlightEnable = true, highlightAlphaPercent = 35)
            }
            KeyboardBlurStyle.COLOROS_MATERIAL -> {
                BlurConfig(50, if (isNightMode) 28 else 22, if (isNightMode) "#161B22" else "#F0F4F8", highlightEnable = true, highlightAlphaPercent = 30)
            }
            KeyboardBlurStyle.CUSTOM -> {
                val radius = appPrefs.internal.keyboardBlurRadius.getValue()
                val alpha = if (isNightMode) appPrefs.internal.keyboardBlurAlphaDark.getValue() else appPrefs.internal.keyboardBlurAlphaLight.getValue()
                val highlight = appPrefs.internal.keyboardBlurHighlightEnable.getValue()
                val hlAlpha = appPrefs.internal.keyboardBlurHighlightAlpha.getValue()
                BlurConfig(radius, alpha, if (isNightMode) "#18181C" else "#FFFFFF", highlightEnable = highlight, highlightAlphaPercent = hlAlpha)
            }
        }

        val alphaChannel = if (isBlurEnabled) {
            config.maskAlphaPercent
        } else {
            (activeTheme.keyboardAlpha / 255f * 100).toInt()
        }
        val alpha255 = ((alphaChannel / 100f) * 255).toInt().coerceIn(0, 255)

        val themeBgColor = activeTheme.keyboardColor
        val maskBaseColor = try {
            if (themeBgColor != 0) {
                themeBgColor
            } else {
                config.maskColorHex.toColorInt()
            }
        } catch (_: Throwable) {
            if (isNightMode) Color.BLACK else Color.WHITE
        }
        val maskColorArgb = Color.argb(alpha255, Color.red(maskBaseColor), Color.green(maskBaseColor), Color.blue(maskBaseColor))
        // 供单手模式圆形按钮复用同一份模糊遮罩色
        blurActiveForButtons = isBlurEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        blurMaskArgbForButtons = maskColorArgb

        val isFloat = env.keyboardModeFloat
        val hasWallpaper = activeTheme.backgroundImage != null || activeTheme.keyboardResources != 0
        val actualCustomBg = customBackground ?: if (hasWallpaper) activeTheme.backgroundDrawable() else null
        val isBdsSkin = BdsSkinRepository.hasSkin(activeTheme.name)

        // 键盘贴到屏幕底边时，屏幕两个下角是半径很大的物理圆角，会把卡片自带的圆弧整个裁在屏幕外，
        // 只剩中间一条光秃秃的底边线。这里把卡片下两角放大到紧随屏幕物理圆角：
        // 半径 = 屏幕圆角 - 卡片底边到屏幕底的间距 + 2dp，圆弧与屏幕弧度相切，细线就能顺着拐上去连成一整圈。
        val cardRadii = floatArrayOf(
            radiusPx, radiusPx, radiusPx, radiusPx,
            radiusPx, radiusPx, radiusPx, radiusPx
        )
        var bottomCornerRadiusPx = radiusPx
        if (!isFloat) {
            val screenBottomRadiusPx = screenBottomCornerRadiusPx()
            val targetRadius = screenBottomRadiusPx - lastKeyboardBottomGapPx + dp(2)
            if (targetRadius > radiusPx + 0.5f) {
                bottomCornerRadiusPx = targetRadius
                // 顺序：左上、右上、右下、左下（每角两个分量）
                cardRadii[4] = bottomCornerRadiusPx
                cardRadii[5] = bottomCornerRadiusPx
                cardRadii[6] = bottomCornerRadiusPx
                cardRadii[7] = bottomCornerRadiusPx
            }
        }
        // 底色仍然铺满到屏幕边缘（下两角直角，超出屏幕圆角的部分由系统黑边盖住），
        // 只有细线跟着放大的圆角走；否则底色缩进去会在屏幕圆角处漏出底下的界面。
        run {
            val wm = context.getSystemService(android.view.WindowManager::class.java)
            val ins = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm?.currentWindowMetrics?.windowInsets else null
            val rl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ins?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius else null
            val rr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ins?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius else null
            android.util.Log.d("KB_CORNER", "radiusDp=$radiusDp displayR=${screenBottomCornerRadiusPx()} insetsR=$rl/$rr navBottom=${env.systemNavbarWindowsBottom} isFloat=$isFloat full=${appPrefs.internal.fullDisplayKeyboardEnable.getValue()} blur=$isBlurEnabled highlight=${config.highlightEnable} pad=$bottomPaddingDp bottomRadius=$bottomCornerRadiusPx")
            post {
                val loc = IntArray(2)
                mLlMainKeyboardCard.getLocationInWindow(loc)
                android.util.Log.d("KB_CORNER", "card top=${loc[1]} bottom=${loc[1] + mLlMainKeyboardCard.height} screenH=${resources.displayMetrics.heightPixels} cardW=${mLlMainKeyboardCard.width} cardH=${mLlMainKeyboardCard.height}")
            }
        }
        val fillRadii = cardRadii.copyOf()
        if (bottomCornerRadiusPx > radiusPx + 0.5f) {
            fillRadii[4] = 0f
            fillRadii[5] = 0f
            fillRadii[6] = 0f
            fillRadii[7] = 0f
        }

        val bg: Drawable = if (isBdsSkin) {
            // 百度皮肤：整张输入法卡片共用同一张面板图，
            // 工具栏、按键区、底部 12dp 安全边距都看得到同一份背景。
            val variant = BdsSkinRepository.activeSkin()?.variant(env.isLandscape)
            val top = variant?.let { BdsSkinRenderer.panelColorAt(it, activeTheme, 0.78f) }
                ?: activeTheme.keyboardColor
            val bottom = variant?.let { BdsSkinRenderer.panelColorAt(it, activeTheme, 0.97f) }
                ?: activeTheme.keyboardColor
            val fallback = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)
            ).apply {
                shape = GradientDrawable.RECTANGLE
                setCornerRadii(fillRadii)
            }
            val panel = variant?.let { BdsSkinRenderer.panelBitmap(it) }
            if (panel != null) {
                val panelDrawable = BitmapDrawable(context.resources, panel).apply {
                    gravity = android.view.Gravity.FILL
                    isFilterBitmap = true
                }
                LayerDrawable(arrayOf(fallback, panelDrawable))
            } else {
                fallback
            }
        } else if (hasWallpaper && actualCustomBg != null) {
            if (actualCustomBg is BitmapDrawable) {
                val fullDisplayEnable = appPrefs.internal.fullDisplayKeyboardEnable.getValue()
                val totalH = env.inputAreaHeight + if (fullDisplayEnable && !env.isLandscape) env.heightForFullDisplayBar else 0
                val targetW = if (env.skbWidth > 0) env.skbWidth else (if (width > 0) width else dp(1080))
                val targetH = if (totalH > 0) totalH else (if (height > 0) height else dp(800))
                val scaledBitmap = actualCustomBg.bitmap.scale(targetW, targetH)
                scaledBitmap.toDrawable(context.resources).apply {
                    colorFilter = actualCustomBg.colorFilter
                }
            } else {
                actualCustomBg
            }
        } else {
            val maskDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(if (isBlurEnabled) maskColorArgb else ((baseColor and 0x00FFFFFF) or (alpha255 shl 24)))
                setCornerRadii(fillRadii)
            }

            if (isBlurEnabled && config.highlightEnable && config.highlightAlphaPercent > 0) {
                val highlightStrokePx = dp(1)
                val hlAlpha255 = ((config.highlightAlphaPercent / 100f) * 255).toInt().coerceIn(0, 255)
                val strokeColor = if (isNightMode) {
                    Color.argb((hlAlpha255 * 0.75f).toInt(), 255, 255, 255)
                } else {
                    Color.argb(hlAlpha255, 255, 255, 255)
                }
                val highlightDrawable = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(Color.TRANSPARENT)
                    setStroke(highlightStrokePx, strokeColor)
                    setCornerRadii(cardRadii)
                }
                android.graphics.drawable.LayerDrawable(arrayOf(maskDrawable, highlightDrawable))
            } else {
                maskDrawable
            }
        }

        val vBackgroundBlur: View = mSkbRoot.findViewById(R.id.v_background_blur)
        vBackgroundBlur.background = bg

        val cardOutlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                val w = if (view.width > 0) view.width else (if (env.skbWidth > 0) env.skbWidth else dp(1080))
                val h = if (view.height > 0) view.height else (if (env.skbHeight > 0) env.skbHeight else dp(800))
                if (bottomCornerRadiusPx > radiusPx + 0.5f) {
                    // 下两角只让细线跟着屏幕圆角走，卡片底色仍铺到屏幕边缘（边角由系统黑边盖住），
                    // 否则底色跟着缩进去，屏幕圆角那一圈会漏出底下的应用界面。
                    val clipRadii = floatArrayOf(
                        radiusPx, radiusPx, radiusPx, radiusPx,
                        0f, 0f, 0f, 0f
                    )
                    val path = android.graphics.Path().apply {
                        addRoundRect(
                            android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()),
                            clipRadii,
                            android.graphics.Path.Direction.CW
                        )
                    }
                    try {
                        outline.setConvexPath(path)
                    } catch (_: IllegalArgumentException) {
                        outline.setRoundRect(0, 0, w, h, radiusPx)
                    }
                } else {
                    outline.setRoundRect(0, 0, w, h, radiusPx)
                }
            }
        }
        val shouldClip = radiusPx > 0f
        vBackgroundBlur.clipToOutline = shouldClip
        vBackgroundBlur.outlineProvider = if (shouldClip) cardOutlineProvider else android.view.ViewOutlineProvider.BACKGROUND
        if (shouldClip) vBackgroundBlur.invalidateOutline()

        mLlMainKeyboardCard.clipToOutline = shouldClip
        mLlMainKeyboardCard.outlineProvider = if (shouldClip) cardOutlineProvider else android.view.ViewOutlineProvider.BACKGROUND
        if (shouldClip) mLlMainKeyboardCard.invalidateOutline()
        vBackgroundBlur.invalidate()

        mLlMainKeyboardCard.background = null

        // 保证内部子容器保持透明，统一复用 mLlMainKeyboardCard 主卡片的背景与不透明度，实现工具栏与输入区一体化同频变化！
        val mLlForegroundContent = mSkbRoot.findViewById<LinearLayout>(R.id.ll_foreground_content)
        mLlForegroundContent?.background = null
        // 有壁纸时候选栏必须有自己的不透明底，否则壁纸和候选字会混在一起；
        // 无壁纸的主题继续跟键盘卡片共用底，保持原来的透明一体感。
        val hasOwnBackdrop = activeTheme.backgroundImage != null ||
            BdsSkinRepository.hasSkin(activeTheme.name)
        mSkbCandidatesBarView.background = if (isBdsSkin) {
            // 工具栏也透明，直接露出整张卡片的面板图，形成一整块连续背景。
            null
        } else if (hasOwnBackdrop && activeTheme.barColor != 0) {
            val c = activeTheme.barColor
            android.graphics.drawable.ColorDrawable(
                Color.rgb(Color.red(c), Color.green(c), Color.blue(c))
            )
        } else null

        if (isFloat) {
            mLlKeyboardBottomHolder.setBackgroundColor(Color.TRANSPARENT)
        } else if (isBdsSkin || isBlurEnabled) {
            // 百度皮肤或高斯模糊开启时：整张卡片（含 v_background_blur）延伸到最底部，
            // 底部 Holder 保持透明，让高斯模糊与半透明遮罩连续穿透 12dp 空间与导航栏，彻底消除割裂感！
            mLlKeyboardBottomHolder.setBackgroundColor(Color.TRANSPARENT)
        } else {
            val holderColor = if (maskBaseColor != 0) {
                Color.rgb(Color.red(maskBaseColor), Color.green(maskBaseColor), Color.blue(maskBaseColor))
            } else if (activeTheme.keyboardColor != 0) {
                Color.rgb(Color.red(activeTheme.keyboardColor), Color.green(activeTheme.keyboardColor), Color.blue(activeTheme.keyboardColor))
            } else {
                if (isNightMode) Color.parseColor("#18181C") else Color.WHITE
            }
            mLlKeyboardBottomHolder.setBackgroundColor(holderColor)
        }
        mSkbRoot.background = null
        updateOneHandButtonsTheme()
        updateBlurWindow()

        // 布局完再量一次卡片底边离屏幕底还有多少：和这次算圆角用的间距不一致，就按真实间距重算一遍（只补一次）。
        vBackgroundBlur.post {
            if (isFloat || vBackgroundBlur.height <= 0) return@post
            val loc = IntArray(2)
            vBackgroundBlur.getLocationOnScreen(loc)
            val gap = (resources.displayMetrics.heightPixels - (loc[1] + vBackgroundBlur.height)).coerceAtLeast(0)
            if (gap != lastKeyboardBottomGapPx) {
                lastKeyboardBottomGapPx = gap
                applyTopWindowCornerRadius(customBackground)
            }
        }
    }

    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var initialTranslationX = 0f
    private var initialTranslationY = 0f
    private var lastMoveClickTime = 0L

    @Suppress("DiscouragedApi", "InternalInsetResource")
    private fun onMoveKeyboardEvent(v: View, event: MotionEvent?): Boolean {
        if (event == null) return false
        val env = EnvironmentSingleton.instance
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                v.parent?.requestDisallowInterceptTouchEvent(true)
                mSkbRoot.requestDisallowInterceptTouchEvent(true)
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                initialTranslationX = mSkbRoot.translationX
                initialTranslationY = mSkbRoot.translationY
                updateBlurWindow()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                v.parent?.requestDisallowInterceptTouchEvent(true)
                mSkbRoot.requestDisallowInterceptTouchEvent(true)
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY

                val isLand = env.isLandscape
                val dm = context.resources.displayMetrics
                val screenW = if (isLand) kotlin.math.max(dm.widthPixels, dm.heightPixels) else kotlin.math.min(dm.widthPixels, dm.heightPixels)
                val screenH = if (isLand) kotlin.math.min(dm.widthPixels, dm.heightPixels) else kotlin.math.max(dm.widthPixels, dm.heightPixels)

                val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                val statusBarH = if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(24)
                val topSafetyMargin = statusBarH + dp(10)
                val moveHeight = env.heightForKeyboardMove.coerceAtLeast(dp(24))
                val skbRootHeight = env.inputAreaHeight + moveHeight

                val maxTransX = ((screenW - env.skbWidth) / 2f).coerceAtLeast(0f)
                val maxTransY = (screenH - skbRootHeight - topSafetyMargin).toFloat().coerceAtLeast(0f)

                mSkbRoot.translationX = (initialTranslationX + dx).coerceIn(-maxTransX, maxTransX)
                mSkbRoot.translationY = (initialTranslationY + dy).coerceIn(-maxTransY, 0f)

                updateBlurWindow()

                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = kotlin.math.abs(event.rawX - initialTouchX)
                val dy = kotlin.math.abs(event.rawY - initialTouchY)
                if (dx < dp(8) && dy < dp(8)) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastMoveClickTime < 350L) {
                        lastMoveClickTime = 0L
                        DevicesUtils.tryPlayKeyDown()
                        DevicesUtils.tryVibrate(v)
                        EnvironmentSingleton.instance.keyboardModeFloat = false
                        EnvironmentSingleton.instance.initData()
                        KeyboardLoaderUtil.instance.clearKeyboardMap()
                        KeyboardManager.instance.clearKeyboard()
                        KeyboardManager.instance.switchKeyboard()
                        return true
                    }
                    lastMoveClickTime = now
                }
                if (env.isLandscape) {
                    appPrefs.internal.floatTranslationXLand.setValue(mSkbRoot.translationX)
                    appPrefs.internal.floatTranslationYLand.setValue(mSkbRoot.translationY)
                } else {
                    appPrefs.internal.floatTranslationXPort.setValue(mSkbRoot.translationX)
                    appPrefs.internal.floatTranslationYPort.setValue(mSkbRoot.translationY)
                }
                updateBlurWindow()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (env.isLandscape) {
                    appPrefs.internal.floatTranslationXLand.setValue(mSkbRoot.translationX)
                    appPrefs.internal.floatTranslationYLand.setValue(mSkbRoot.translationY)
                } else {
                    appPrefs.internal.floatTranslationXPort.setValue(mSkbRoot.translationX)
                    appPrefs.internal.floatTranslationYPort.setValue(mSkbRoot.translationY)
                }
                updateBlurWindow()
                return true
            }
        }
        return false
    }

    override fun updateTheme() {
        setBackgroundResource(android.R.color.transparent)
        updateNavbarAppearance()
        // 主题换了，弹窗复用池里的旧背景色已失效
        PopupComponent.get().clearContainerCache()
        val activeTheme = ThemeManager.activeTheme
        val keyTextColor = activeTheme.keyTextColor
        val env = EnvironmentSingleton.instance
        val isKeyBorder = ThemeManager.prefs.keyBorder.getValue()
        val isBdsSkin = BdsSkinRepository.hasSkin(activeTheme.name)
        val rawBackground = if (isBdsSkin) {
            ColorDrawable(Color.TRANSPARENT)
        } else {
            activeTheme.backgroundDrawable(isKeyBorder)
        }
        val fullDisplayEnable = appPrefs.internal.fullDisplayKeyboardEnable.getValue()

        val totalH = env.inputAreaHeight + if (fullDisplayEnable && !env.isLandscape) env.heightForFullDisplayBar else 0
        val targetW = if (width > 0) width else env.skbWidth
        val targetH = if (height > 0) height else (if (totalH > 0) totalH else dp(300))

        val background = (rawBackground as? BitmapDrawable) ?: if (targetW > 0 && targetH > 0) {
            try {
                val bitmap = androidx.core.graphics.createBitmap(targetW, targetH)
                val canvas = android.graphics.Canvas(bitmap)
                rawBackground.setBounds(0, 0, targetW, targetH)
                rawBackground.draw(canvas)
                bitmap.toDrawable(context.resources)
            } catch (_: Exception) {
                rawBackground
            }
        } else {
            rawBackground
        }

        mSkbCandidatesBarView.updateTheme(keyTextColor)
        updateOneHandButtonsTheme()
        mFullDisplayKeyboardBar?.updateTheme(keyTextColor)
        mAddPhrasesLayout.updateTheme(activeTheme)
        updateComposingTagTheme()

        com.yuyan.imemodule.utils.KeyboardLoaderUtil.instance.clearKeyboardMap()
        KeyboardManager.instance.currentContainer?.updateSkbLayout()
        val skbContainer = mSkbRoot.findViewById<View>(R.id.skb_input_keyboard_view)
        if (skbContainer != null) {
            updateChildThemes(skbContainer, activeTheme)
        }
        applyTopWindowCornerRadius(background)
    }

    private fun updateChildThemes(view: View, theme: Theme) {
        if (view is TextKeyboard) {
            view.setTheme(theme)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                updateChildThemes(view.getChildAt(i), theme)
            }
        }
    }

    fun updateOneHandButtonsTheme() {
        if (!::mOnehandHoderLayout.isInitialized) return
        mOnehandHoderLayout.background = null
        val activeTheme = ThemeManager.activeTheme
        val isDark = activeTheme.isDark
        val keyTextColor = activeTheme.keyTextColor

        for (i in 0 until mOnehandHoderLayout.childCount) {
            val btn = mOnehandHoderLayout.getChildAt(i) as? ImageButton ?: continue
            // 开启背景模糊时圆形按钮改用与键盘卡片同款的半透明遮罩色，让圆盘里的模糊透出来
            val fillColor = if (blurActiveForButtons && blurMaskArgbForButtons != 0) {
                blurMaskArgbForButtons
            } else {
                activeTheme.functionKeyBackgroundColor
            }
            val btnBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fillColor)
                if (isDark) {
                    setStroke(dp(1), 0x40FFFFFF.toInt())
                } else {
                    setStroke(dp(1), 0x20000000.toInt())
                }
            }
            btn.background = btnBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btn.setRenderEffect(null)
            }
            btn.drawable?.mutate()?.setTint(keyTextColor)
            val btnSize = dp(42)
            val p = dp(9)
            btn.setPadding(p, p, p, p)
            val lp = btn.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                lp.width = btnSize
                lp.height = btnSize
                lp.weight = 0f
                lp.setMargins(dp(4), dp(16), dp(4), dp(16))
                btn.layoutParams = lp
            }
        }
        post { updateOneHandBlurWindows() }
    }

    fun updateComposingTagTheme() {
        val activeTheme = ThemeManager.activeTheme
        val bgColor = activeTheme.composingTagBackgroundColor
        val textColor = activeTheme.composingTagTextColor
        // 主题色未变：背景/字号/字体都和上一次一致，跳过重建（避免每键一次 GradientDrawable 分配 + setTextSize 重排）
        if (bgColor == composingTagBgColor && textColor == composingTagTextColor) return
        composingTagBgColor = bgColor
        composingTagTextColor = textColor
        val tagBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6f)
            setColor(bgColor)
        }
        mComposingTagContainer.background = tagBg
        mComposingView.setTextColor(textColor)
        mComposingView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        mComposingView.typeface = android.graphics.Typeface.DEFAULT
    }

    private fun onClick(view: View) {
        val keyboardSetting = appPrefs.keyboardSetting
        if (view.id == R.id.ib_holder_one_hand_none) {
            val enable = !keyboardSetting.oneHandedModSwitch.getValue()
            if (enable) {
                EnvironmentSingleton.instance.keyboardModeFloat = false
            }
            keyboardSetting.oneHandedModSwitch.setValue(enable)
        } else {
            val currentMod = keyboardSetting.oneHandedMod.getValue()
            keyboardSetting.oneHandedMod.setValue(if (currentMod == KeyboardOneHandedMod.LEFT) KeyboardOneHandedMod.RIGHT else KeyboardOneHandedMod.LEFT)
        }
        EnvironmentSingleton.instance.initData()
        KeyboardLoaderUtil.instance.clearKeyboardMap()
        KeyboardManager.instance.apply {
            clearKeyboard()
            switchKeyboard()
        }
    }

    override fun responseLongKeyEvent(result: Pair<PopupMenuMode, String>) {
        val (mode, value) = result
        if ((value == "cn") || (value == "En") || (value == "空格")) {
            return
        }
        if (mode != PopupMenuMode.None && !DictDecoder.isAssociate && !DictDecoder.isCandidatesEmpty && DictDecoder.composingStrForDisplay.isNotBlank()) {
            if (InputModeSwitcher.isChinese || InputModeSwitcher.isEnglish) chooseAndUpdate()
        }

        when (mode) {
            PopupMenuMode.Text -> {
                clearStaleAssociationIfNeeded()
                if (SymbolPreset.containsKey(value)) commitPairSymbol(value) else commitText(value)
            }
            PopupMenuMode.SwitchIME -> InputMethodUtil.showPicker()
            PopupMenuMode.EMOJI -> onSettingsMenuClick(SkbMenuMode.Emojicon)
            PopupMenuMode.EnglishCell -> {
                val pref = appPrefs.input.abcSearchEnglishCell
                pref.setValue(!pref.getValue())
                KeyboardManager.instance.switchKeyboard()
                // 缓存复用的键盘容器不会重建，这里立即同步一次按键状态，让上档键的“字母A”图标马上切换
                (KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.InputBaseContainer)?.updateStates()
            }
            PopupMenuMode.Clear -> {
                if (isAddPhrases) mAddPhrasesLayout.clearPhrasesContent()
                else service.getTextBeforeCursor(1000).takeIf { it.isNotEmpty() }?.let {
                    textBeforeCursors.push(it)
                    service.deleteSurroundingText(1000)
                }
            }
            PopupMenuMode.Revertl -> textBeforeCursors.popInReverseOrder()?.takeIf { it.isNotEmpty() }?.let { commitText(it) }
            PopupMenuMode.Enter -> commitText("\n")
            PopupMenuMode.SwitchLang -> {
                InputModeSwitcher.switchModeForUserKey(InputModeSwitcher.USER_KEYCODE_LANG)
                KeyboardManager.instance.switchKeyboard()
            }
            else -> {}
        }
        if (mode == PopupMenuMode.Clear) resetToIdleState()
    }

    fun executeSlideDownAction(action: com.yuyan.imemodule.manager.SlideDownAction) {
        when (action) {
            com.yuyan.imemodule.manager.SlideDownAction.SELECT_ALL -> {
                val ic = service.currentInputConnection
                if (ic != null) {
                    val textBefore = ic.getTextBeforeCursor(100000, 0)?.toString() ?: ""
                    val textAfter = ic.getTextAfterCursor(100000, 0)?.toString() ?: ""
                    val totalLen = textBefore.length + textAfter.length
                    ic.setSelection(0, totalLen)
                }
            }
            com.yuyan.imemodule.manager.SlideDownAction.PASTE -> {
                var pasteText: String? = null
                try {
                    val clipManager = context.clipboardManager
                    if (clipManager.hasPrimaryClip()) {
                        val clipData = clipManager.primaryClip
                        if (clipData != null && clipData.itemCount > 0) {
                            pasteText = clipData.getItemAt(0)?.coerceToText(context)?.toString()
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("InputView", "Failed to get clipboard text: ${e.message}")
                }
                if (pasteText.isNullOrEmpty()) {
                    try {
                        val latestClip = DataBaseKT.instance.clipboardDao().getAll().firstOrNull()
                        pasteText = latestClip?.content
                    } catch (_: Exception) {}
                }

                if (!pasteText.isNullOrEmpty()) {
                    commitDecInfoText(pasteText)
                } else {
                    service.commitTextEditMenu(android.R.id.paste)
                }
            }
            com.yuyan.imemodule.manager.SlideDownAction.COPY -> {
                service.commitTextEditMenu(android.R.id.copy)
            }
            com.yuyan.imemodule.manager.SlideDownAction.CUT -> {
                service.commitTextEditMenu(android.R.id.cut)
            }
            com.yuyan.imemodule.manager.SlideDownAction.CLEAR -> {
                val ic = service.currentInputConnection
                if (ic != null) {
                    ic.finishComposingText()
                    // 先把整个输入框选中再提交空文本，绝大多数 EditText 一步清干净
                    val before = ic.getTextBeforeCursor(100000, 0)?.length ?: 0
                    val after = ic.getTextAfterCursor(100000, 0)?.length ?: 0
                    if (before > 0 || after > 0) {
                        ic.setSelection(0, before + after)
                        ic.commitText("", 1)
                    }
                    // 兜底：个别宿主不认“选中后替换”，就分块删；内容不变即认为删不动，及时退出
                    var guard = 0
                    var prevSnapshot = ""
                    while (guard++ < 300) {
                        val b = ic.getTextBeforeCursor(2048, 0)?.toString() ?: ""
                        val a = ic.getTextAfterCursor(2048, 0)?.toString() ?: ""
                        if (b.isEmpty() && a.isEmpty()) break
                        val snapshot = "${b.length}:${a.length}:$b$a"
                        if (snapshot == prevSnapshot) break
                        prevSnapshot = snapshot
                        ic.deleteSurroundingText(b.length, a.length)
                    }
                    resetToIdleState()
                }
            }
            else -> {}
        }
    }

    override fun responseKeyEvent(sKey: SoftKey) {
        responseKeyEventInner(sKey)
    }

    private fun responseKeyEventInner(sKey: SoftKey) {
        val keyCode = sKey.code
        if (keyCode == KeyEvent.KEYCODE_SPACE || sKey.label == "cn" || sKey.label == "En" || sKey.labelSmall == "cn" || sKey.labelSmall == "En") {
            val metaState = InputModeSwitcher.mToggleStates.modifiers
            processKeyUp(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, 0, metaState, 0, 0, KeyEvent.FLAG_SOFT_KEYBOARD))
            return
        }
        if(sKey.isUserDefKey)processUserDefKey(keyCode, sKey.keyLabel)
        else if(sKey.isUniStrKey){
            if (!DictDecoder.isAssociate && !DictDecoder.isCandidatesEmpty && DictDecoder.composingStrForDisplay.isNotBlank()) chooseAndUpdate()
            clearStaleAssociationIfNeeded()
            sKey.label.takeIf(String::isNotEmpty)?.let {
                if (SymbolPreset.containsKey(it)) commitPairSymbol(it) else commitText(it)
            }
        } else {
            val metaState = when(InputDispatcher.getCurrentRimeSchema()) {
                CustomConstant.SCHEMA_ZH_T9, CustomConstant.SCHEMA_ZH_STROKE -> KeyEvent.META_CAPS_LOCK_ON
                else -> InputModeSwitcher.mToggleStates.modifiers
            }
            processKeyUp(KeyEvent(0, 0, KeyEvent.ACTION_UP, keyCode, 0, metaState, 0, 0, KeyEvent.FLAG_SOFT_KEYBOARD))
        }
    }


    override fun processKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DEL -> return true
            KeyEvent.KEYCODE_BACK -> return service.isInputViewShown
        }
        return false
    }

    val isKeyCaptureInput: Boolean
        get() = service.currentInputEditorInfo?.privateImeOptions == "com.yuyan.KEY_CAPTURE"

    override fun processKeyUp(event: KeyEvent): Boolean {
        if(event.isSystem) return processSystemKeys(event)
        if (isKeyCaptureInput) return processKeyCaptureInput(event)
        else if(isFunctionKey(event.keyCode)){
            processFunctionKey(event)
            return true
        }
        InputModeSwitcher.resetCharCase()
        val englishCellDisable = InputModeSwitcher.isEnglish && !appPrefs.input.abcSearchEnglishCell.getValue()
        return when {
            englishCellDisable -> processEnglishKey(event)
            InputModeSwitcher.isEnglish || InputModeSwitcher.isChinese -> processInput(event)
            else -> processEnglishKey(event)
        }
//        return if(appPrefs.input.abcSearchEnglishCell.getValue() || InputModeSwitcherManager.isChinese)processInput(event) else processEnglishKey(event)
    }

    @Suppress("SameReturnValue")
    private fun processKeyCaptureInput(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val keyChar = event.getEffectiveUnicodeChar()

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            service.deleteSurroundingText(1, 0)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_ENTER) {
            sendKeyEvent(keyCode)
            return true
        }

        val skbLayout = InputModeSwitcher.skbLayout
        val capturedKey = when (skbLayout) {
            InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN -> {
                when (keyCode) {
                    KeyEvent.KEYCODE_1 -> "1"
                    KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_C -> "2"
                    KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_F -> "3"
                    KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_I -> "4"
                    KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L -> "5"
                    KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_O -> "6"
                    KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_S -> "7"
                    KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_V -> "8"
                    KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_Z -> "9"
                    KeyEvent.KEYCODE_0 -> "0"
                    else -> {
                        val ch = keyChar.toChar()
                        if (ch in 'a'..'z' || ch in 'A'..'Z') {
                            com.yuyan.inputmethod.util.T9PinYinUtils.pinyin2T9Key(ch.lowercaseChar()).toString()
                        } else if (ch.isDigit()) {
                            ch.toString()
                        } else ""
                    }
                }
            }

            InputModeSwitcher.MASK_SKB_LAYOUT_LX17 -> {
                when (keyCode) {
                    KeyEvent.KEYCODE_H -> "H"
                    KeyEvent.KEYCODE_S -> "S"
                    KeyEvent.KEYCODE_Z -> "Z"
                    KeyEvent.KEYCODE_B -> "B"
                    KeyEvent.KEYCODE_X -> "X"
                    KeyEvent.KEYCODE_M -> "M"
                    KeyEvent.KEYCODE_L -> "L"
                    KeyEvent.KEYCODE_D -> "D"
                    KeyEvent.KEYCODE_Y -> "Y"
                    KeyEvent.KEYCODE_W -> "W"
                    KeyEvent.KEYCODE_J -> "J"
                    KeyEvent.KEYCODE_N -> "N"
                    KeyEvent.KEYCODE_C -> "C"
                    KeyEvent.KEYCODE_Q -> "Q"
                    KeyEvent.KEYCODE_G -> "G"
                    KeyEvent.KEYCODE_F -> "F"
                    KeyEvent.KEYCODE_T -> "T"
                    else -> {
                        val ch = keyChar.toChar()
                        if (ch in 'a'..'z' || ch in 'A'..'Z') {
                            com.yuyan.inputmethod.util.LX17PinYinUtils.pinyin2Lx17Key(ch.lowercaseChar()).uppercase()
                        } else ""
                    }
                }
            }
            InputModeSwitcher.MASK_SKB_LAYOUT_PINYIN14 -> {
                val ch = keyChar.toChar()
                when {
                    ch in 'a'..'z' || ch in 'A'..'Z' ->
                        com.yuyan.inputmethod.util.Pinyin14Codec.merged(ch.lowercaseChar().toString())
                    ch.isDigit() -> ch.toString()
                    keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ->
                        com.yuyan.inputmethod.util.Pinyin14Codec.merged(
                            ('a' + (keyCode - KeyEvent.KEYCODE_A)).toString()
                        )
                    else -> ""
                }
            }
            else -> {
                val ch = keyChar.toChar()
                if (ch != Character.MIN_VALUE && ch.code > 32) {
                    ch.lowercaseChar().toString()
                } else if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
                    ('a' + (keyCode - KeyEvent.KEYCODE_A)).toString()
                } else ""
            }
        }

        if (capturedKey.isNotEmpty()) {
            service.commitText(capturedKey)
        }
        return true
    }

    private fun processEnglishKey(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val keyChar = event.getEffectiveUnicodeChar()
        val label = keyChar.toChar().toString()
        var result = true
        when {
            keyCode == KeyEvent.KEYCODE_DEL -> {
                service.getTextBeforeCursor(1).takeIf { it.isNotEmpty() }?.let { textBeforeCursors.push(it) }
                service.deleteSurroundingText(1, 0)
            }
            keyCode in (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) -> {
                textBeforeCursors.clear()
                commitText(label)
            }
            keyCode != 0 -> {
                learnEnglishWordBeforeSeparator()
                sendKeyEvent(keyCode)
            }
            label.isNotEmpty() -> {
                learnEnglishWordBeforeSeparator()
                if (SymbolPreset.containsKey(label)) commitPairSymbol(label) else commitText(label)
            }
            else -> result = false
        }
        return result
    }

    /**
     * 英文自造词：在英文键盘上打完一个词、按下分隔符（空格/回车/标点）之前，
     * 把这段字母当成一个词记下来，和中文自造词一样自动学习、无需用户维护。
     *
     * 英文 26 键开着「英文候选」时字母是先组合、按空格才上屏的，
     * 所以要把组合串、preedit 原始串、编辑框光标前的词都试一遍，
     * 哪一条能取到纯字母的词就用哪一条（关掉候选时字母是逐个直接上屏的，只有编辑框里有）。
     */
    private fun learnEnglishWordBeforeSeparator() {
        runCatching {
            val store = com.yuyan.imemodule.service.EnglishWordStore
            val sources = listOf(
                DictDecoder.composingStrForCommit,
                DictDecoder.composingStrForDisplay,
                com.yuyan.inputmethod.RimeEngine.rawComposition,
                service.getTextBeforeCursor(64)
            )
            for (source in sources) {
                if (source.isBlank()) continue
                if (store.learnFromText(source)) return@runCatching
            }
        }
    }

    // 系统按键只处理返回键，当点击返回键且软键盘显示时，隐藏键盘并消费事件
    private fun processSystemKeys(event: KeyEvent): Boolean {
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> if (service.isInputViewShown) { requestHideSelf(); true } else false
            else -> false
        }
    }

    fun isFunctionKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_CLEAR, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_LANGUAGE_SWITCH, KeyEvent.KEYCODE_SYM,
            KeyEvent.KEYCODE_PICTSYMBOLS, KeyEvent.KEYCODE_NUM -> return true
        }
        return false
    }

    private fun processFunctionKey(event: KeyEvent) {
        when (val keyCode = event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE -> {
                learnEnglishWordBeforeSeparator()
                if (DictDecoder.isCandidatesEmpty) {
                    sendKeyEvent(keyCode)
                    resetToIdleState()
                } else {
                    chooseAndUpdate()
                }
            }
            KeyEvent.KEYCODE_CLEAR -> resetToIdleState()
            KeyEvent.KEYCODE_ENTER -> {
                learnEnglishWordBeforeSeparator()
                if (!DictDecoder.isAssociate && DictDecoder.composingStrForDisplay.isNotBlank()) {
                    commitDecInfoText(DictDecoder.composingStrForCommit)
                } else {
                    sendKeyEvent(keyCode)
                }
                resetToIdleState()
            }
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> {
                if(InputModeSwitcher.isChinese && !InputDispatcher.isFinish) processInput(KeyEvent(0, 0, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_APOSTROPHE, 0, 0, 0, 0, KeyEvent.FLAG_SOFT_KEYBOARD))
                else InputModeSwitcher.processShiftKey(keyCode)
            }
        }
    }


    private fun processUserDefKey(keyCode: Int, label: String) {
        when {
            keyCode == InputModeSwitcher.USER_KEYCODE_CURSOR_DIRECTION -> {
                resetToIdleState()
                return
            }
            !DictDecoder.isAssociate && !DictDecoder.isCandidatesEmpty && DictDecoder.composingStrForDisplay.isNotBlank() -> {
                if (InputModeSwitcher.isChinese || InputModeSwitcher.isEnglish) chooseAndUpdate()
            }
        }

        when (keyCode) {
            InputModeSwitcher.USER_KEYCODE_RETURN -> {
                // 点击数字键盘/工具栏上的 [返回] 键，直接毫秒级平滑返回主输入打字界面！
                KeyboardManager.instance.switchKeyboardToMain()
            }
            InputModeSwitcher.USER_KEYCODE_SYMBOL -> {
                KeyboardManager.instance.switchKeyboard(KeyboardManager.KeyboardType.SYMBOL)
                (KeyboardManager.instance.currentContainer as? SymbolContainer)?.setSymbolsView()
            }
            InputModeSwitcher.USER_KEYCODE_EMOJI -> onSettingsMenuClick(SkbMenuMode.Emojicon)
            InputModeSwitcher.USER_KEYCODE_CLIPBOARD -> onSettingsMenuClick(SkbMenuMode.ClipBoard)
            in InputModeSwitcher.USER_KEYCODE_NUMBER..InputModeSwitcher.USER_KEYCODE_LANG -> InputModeSwitcher.switchModeForUserKey(keyCode)
            in InputModeSwitcher.USER_KEYCODE_PASTE..InputModeSwitcher.USER_KEYCODE_CUT -> commitTextEditMenu(KeyPreset.textEditMenuPreset[keyCode])
            InputModeSwitcher.USER_KEYCODE_MOVE_START -> {
                val ic = service.currentInputConnection
                if (ic != null) {
                    if (hasSelection) {
                        ic.setSelection(selEnd, 0)
                    } else {
                        ic.setSelection(0, 0)
                    }
                }
            }
            InputModeSwitcher.USER_KEYCODE_MOVE_END -> {
                val ic = service.currentInputConnection
                if (ic != null) {
                    val textBefore = ic.getTextBeforeCursor(100000, 0)?.toString() ?: ""
                    val textAfter = ic.getTextAfterCursor(100000, 0)?.toString() ?: ""
                    val totalLen = textBefore.length + textAfter.length
                    if (hasSelection) {
                        ic.setSelection(selStart, totalLen)
                    } else {
                        ic.setSelection(totalLen, totalLen)
                    }
                }
            }
            InputModeSwitcher.USER_KEYCODE_SELECT_MODE -> {
                hasSelection = !hasSelection
                if (!hasSelection) service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
            InputModeSwitcher.USER_KEYCODE_SELECT_ALL -> {
                hasSelectionAll = !hasSelectionAll
                if (!hasSelectionAll) service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                else commitTextEditMenu(KeyPreset.textEditMenuPreset[keyCode])
            }
            else -> {
                if(label.isNotEmpty()){
                    clearStaleAssociationIfNeeded()
                    if (SymbolPreset.containsKey(label)) commitPairSymbol(label) else commitText(label)
                }
            }
        }
    }

    private fun processInput(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val keyChar = event.getEffectiveUnicodeChar()
        val label = keyChar.toChar().toString()

        return when {
            keyCode == KeyEvent.KEYCODE_DEL -> {
                if (!InputDispatcher.isFinish) {
                    InputDispatcher.deleteAction()
                    updateCandidate()
                } else if (DictDecoder.isAssociate) {
                    service.getTextBeforeCursor(1).takeIf { it.isNotEmpty() }?.let { textBeforeCursors.push(it) }
                    isInternalOperation = true
                    service.deleteSurroundingText(1, 0)
                    DictDecoder.reset()
                    updateCandidateBar()
                } else {
                    service.getTextBeforeCursor(1).takeIf { it.isNotEmpty() }?.let { textBeforeCursors.push(it) }
                    isInternalOperation = true
                    service.deleteSurroundingText(1, 0)
                }
                true
            }
            (Character.isLetterOrDigit(keyChar) && keyCode != KeyEvent.KEYCODE_0) || keyCode == KeyEvent.KEYCODE_APOSTROPHE || keyCode == KeyEvent.KEYCODE_SEMICOLON -> {
                textBeforeCursors.clear()
                val rimeCommitBefore = com.yuyan.inputmethod.RimeEngine.preCommitText
                InputDispatcher.inputKeyCode(event)
                val rimeCommitAfter = com.yuyan.inputmethod.RimeEngine.preCommitText
                updateCandidate()
                if (rimeCommitAfter.isNotEmpty() && rimeCommitAfter != rimeCommitBefore && DictDecoder.isCandidatesEmpty) {
                    commitText(rimeCommitAfter)
                }
                true
            }
            keyCode != 0 -> {
                if (!DictDecoder.isCandidatesEmpty && !DictDecoder.isAssociate && DictDecoder.composingStrForDisplay.isNotBlank()) chooseAndUpdate()
                sendKeyEvent(keyCode)
                resetToIdleState()
                true
            }
            label.isNotEmpty() -> {
                if (!DictDecoder.isCandidatesEmpty && !DictDecoder.isAssociate && DictDecoder.composingStrForDisplay.isNotBlank()) chooseAndUpdate()
                clearStaleAssociationIfNeeded()
                if (SymbolPreset.containsKey(label)) commitPairSymbol(label) else commitText(label)
                true
            }
            else -> false
        }
    }

    fun resetToIdleState() {
        resetCandidateWindow()
        if (hasSelectionAll) hasSelectionAll = false
    }

    /** 显式提交标点/符号（非选词）前，若当前展示的是上一轮残留的联想词，先清掉，避免随后按空格把过时联想词误上屏 */
    private fun clearStaleAssociationIfNeeded() {
        if (DictDecoder.isAssociate) resetCandidateWindow()
    }

    fun chooseAndUpdate(candId: Int = mSkbCandidatesBarView.getActiveCandNo()) {
        // 中英混输：9 键 / 乱序 17 键点英文候选，整串编码都给这个单词，直接上屏
        DictDecoder.takeEnglishCandidate(candId)?.let { word ->
            commitText(word)
            service.finishComposingText()
            resetToIdleState()
            return
        }
        // 邮箱联想：点选即补齐域名，不追加英文模式的尾随空格
        DictDecoder.takeEmailCandidate(candId)?.let { domain ->
            service.commitText(domain)
            service.finishComposingText()
            resetToIdleState()
            return
        }
        val candidate = DictDecoder.getCandidate(candId)
        if (candidate?.comment == "📋") {
            commitDecInfoText(candidate.text)
            resetToIdleState()
        } else {
            val choice = DictDecoder.chooseDecodingCandidate(candId)
            if (choice.isNotEmpty()) {
                commitDecInfoText(choice)
            }
            if (DictDecoder.isCandidatesEmpty || DictDecoder.isAssociate) {
                KeyboardManager.instance.switchKeyboard()
                (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
                if (DictDecoder.isCandidatesEmpty) {
                    resetToIdleState()
                }
            } else {
                (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
                if (InputModeSwitcher.isEnglish) {
                    setComposingText(DictDecoder.composingStrForCommit)
                } else if (appPrefs.keyboardSetting.composingDisplayMode.getValue() == com.yuyan.imemodule.prefs.behavior.ComposingDisplayMode.INPUT_BOX) {
                    val remaining = DictDecoder.uncommittedComposition
                    if (remaining.isNotBlank()) {
                        setComposingText(remaining)
                    } else {
                        setComposingText("")
                    }
                }
            }
        }
    }

    fun updateCandidate() {
        DictDecoder.updateDecodingCandidate()
        if (!DictDecoder.isCandidatesEmpty) {
            (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
        } else if (InputDispatcher.isFinish) {
            resetToIdleState()
        }
        if (InputModeSwitcher.isEnglish) setComposingText(DictDecoder.composingStrForCommit)
    }

    fun updateCandidateBar() = mSkbCandidatesBarView.scheduleShowCandidates()

    private var mClipboardSuggestionDismissRunnable: Runnable? = null

    private fun resetCandidateWindow(clearComposingText: Boolean = true) {
        // INPUT_BOX 模式下要把编码从输入框里清掉，但必须确认「确实处在编码中」才发空 composing：
        // AOSP BaseInputConnection.setComposingText("") 在没有 composing span 时会把当前选区当成
        // 替换区间，长按选中的文字会被直接删掉，系统选择菜单（FloatingActionMode）也随之关闭。
        val wasComposing = !InputDispatcher.isFinish || DictDecoder.composingStrForDisplay.isNotBlank()
        cancelAssociation()
        mClipboardSuggestionDismissRunnable?.let { handler.removeCallbacks(it) }
        DictDecoder.reset()
        InputDispatcher.reset()
        (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
        if (clearComposingText && wasComposing && !hasSelection()) {
            if (appPrefs.keyboardSetting.composingDisplayMode.getValue() == com.yuyan.imemodule.prefs.behavior.ComposingDisplayMode.INPUT_BOX) {
                setComposingText("")
            }
        }
        hideComposingTag()
    }

    /** 输入框里当前是否存在用户选中的文字（长按 / 滑动选择）。纯本地状态，不做跨进程调用。 */
    private fun hasSelection(): Boolean {
        if (selStart != selEnd) return true
        return service.isSelectionActive
    }

    inner class ChoiceNotifier internal constructor() : CandidateViewListener {
        override fun onClickChoice(choiceId: Int) {
            DevicesUtils.tryPlayKeyDown()
            DevicesUtils.tryVibrate(KeyboardManager.instance.currentContainer)
            chooseAndUpdate(choiceId)
        }

        override fun onClickMore(level: Int) {
            if (level == 0) {
                onSettingsMenuClick(SkbMenuMode.CandidatesMore)
            } else {
                KeyboardManager.instance.switchKeyboard()
                (KeyboardManager.instance.currentContainer as? InputBaseContainer)?.updateSymbolListView()
            }
        }

        override fun onClickMenu(skbMenuMode: SkbMenuMode) = onSettingsMenuClick(skbMenuMode)

        override fun onClickClearCandidate() {
            // 关闭联想词只清空候选和联想状态，不能再去切换键盘，
            // 否则 switchKeyboard 会把同一批联想词重新灌回来。
            resetToIdleState()
        }

        override fun onClickClearClipBoard() {
            DataBaseKT.instance.clipboardDao().deleteAllExceptKeep()
            (KeyboardManager.instance.currentContainer as? ClipBoardContainer)?.showClipBoardView(SkbMenuMode.ClipBoard)
        }
    }

    fun onSettingsMenuClick(skbMenuMode: SkbMenuMode, extra: com.yuyan.inputmethod.PhraseStore.Entry? = null) {
        if (skbMenuMode == SkbMenuMode.SwitchIME) {
            InputMethodUtil.showPicker()
            return
        }
        if (skbMenuMode == SkbMenuMode.AddPhrases) {
            isAddPhrases = true
            KeyboardManager.instance.switchKeyboard(InputModeSwitcher.skbImeLayout)
            initView(context)
            imeGlassBlurWindow?.dispose()
            imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
            if (extra != null) {
                com.yuyan.inputmethod.PhraseStore.remove(extra.content)
                mAddPhrasesLayout.setExtraData(extra)
            } else {
                mAddPhrasesLayout.clearPhrasesContent()
            }
        } else {
            onSettingsMenuClick(this, skbMenuMode)
        }
        mSkbCandidatesBarView.initMenuView()
    }

    fun selectPrefix(position: Int) {
        DevicesUtils.tryPlayKeyDown()
        DevicesUtils.tryVibrate(this)
        InputDispatcher.selectPrefix(position)
        updateCandidate()
    }

    override fun showSymbols(symbols: Array<String>) {
        if (symbols.isEmpty()) {
            resetCandidateWindow()
            return
        }
        val list = symbols.map { CandidateListItem("📋", it) }.toTypedArray()
        DictDecoder.cacheCandidates(list, associate = true)

        mClipboardSuggestionDismissRunnable?.let { handler.removeCallbacks(it) }

        val isClipboardSuggestion = symbols.size == 1 && !symbols[0].startsWith("=") && !symbols[0].startsWith("≈")
        if (isClipboardSuggestion) {
            val updateTime = appPrefs.internal.clipboardUpdateTime.getValue()
            val timeoutSec = appPrefs.clipboard.clipboardItemTimeout.getValue()
            val elapsedMs = System.currentTimeMillis() - updateTime
            val remainingMs = (timeoutSec * 1000L - elapsedMs).coerceAtLeast(3000L)

            mClipboardSuggestionDismissRunnable = Runnable {
                if (DictDecoder.isAssociate && DictDecoder.candidates.any { it.comment == "📋" }) {
                    DictDecoder.reset()
                    mSkbCandidatesBarView.initMenuView()
                }
            }
            handler.postDelayed(mClipboardSuggestionDismissRunnable!!, remainingMs)
        }
    }

    fun requestHideSelf() = service.requestHideSelf(0)

    private fun sendKeyEvent(keyCode: Int) {
        if (isAddPhrases) {
            mAddPhrasesLayout.sendKeyEvent(keyCode)
            if (keyCode == KeyEvent.KEYCODE_ENTER) {
                isAddPhrases = false
                initView(context)
                imeGlassBlurWindow?.dispose()
                imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
                onSettingsMenuClick(SkbMenuMode.Phrases)
            }
        } else {
            when (keyCode) {
                KeyEvent.KEYCODE_ENTER -> service.sendEnterKeyEvent()
                in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    service.sendCombinationKeyEvents(keyCode, shift = hasSelection)
                    if (hasSelectionAll) hasSelectionAll = false
                }
                else -> service.sendCombinationKeyEvents(keyCode)
            }
        }
    }

    /** 上一次真正写给宿主的组合串：内容没变就别再写一次 */
    private var lastComposingText: String? = null

    /** 宿主自己动过编辑框（切光标、上屏、换输入框）后调用，让下一次写入一定发出去 */
    fun invalidateComposingCache() {
        lastComposingText = null
    }

    private fun setComposingText(text: CharSequence) {
        if (isAddPhrases) {
            service.setComposingText(text)
            return
        }
        // 每次 setComposingText 都会让宿主的输入框重新排一遍文本（实测单次 10~20ms）。
        // 一次按键里往往被调好几遍、且内容常常是同一个串，这里只放行真正变化的那次。
        val value = text.toString()
        if (value == lastComposingText) return
        lastComposingText = value
        service.setComposingText(text)
    }

    private fun commitText(text: String) {
        isInternalOperation = true
        // 上屏后宿主编辑框里的组合串已经没了，缓存要作废，下一次组合必须重新写
        lastComposingText = null
        if (isAddPhrases) mAddPhrasesLayout.commitText(text)
        else service.commitText(StringUtils.converted2FlowerTypeface(text))
    }

    fun commitClipboardText(text: String) {
        isInternalOperation = true
        commitText(text)
        resetToIdleState()
    }

    private fun commitPairSymbol(text: String) {
        isInternalOperation = true
        if (isAddPhrases) {
            mAddPhrasesLayout.commitText(text)
        } else {
            if (appPrefs.input.symbolPairInput.getValue()) {
                service.commitText(text + SymbolPreset[text]!!)
                postDelayed(300) { service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT) }
            } else {
                service.commitText(text)
            }
        }
    }

    private fun commitTextEditMenu(id: Int?) {
        id?.let { service.commitTextEditMenu(it) }
    }

    fun performEditorAction(editorAction: Int) = service.performEditorAction(editorAction)

    private fun commitDecInfoText(resultText: String?) {
        resultText ?: return
        if (isAddPhrases) {
            mAddPhrasesLayout.commitText(resultText)
        } else {
            service.commitText(StringUtils.converted2FlowerTypeface(resultText))
            if (InputModeSwitcher.isEnglish){
                service.finishComposingText()
                if(appPrefs.input.abcSpaceAuto.getValue()) service.commitText(" ")
                resetToIdleState()
            }
        }
    }

    private fun initNavbarBackground(service: ImeService?) {
        updateNavbarAppearance(service)
        val fallbackNav = getNavigationBarHeight()
        if (EnvironmentSingleton.instance.systemNavbarWindowsBottom <= 0 && fallbackNav > 0) {
            EnvironmentSingleton.instance.systemNavbarWindowsBottom = fallbackNav
            updateBottomHolderHeight()
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val env = EnvironmentSingleton.instance
            // 三路 insets 取最大：navigationBars / tappableElement / 忽略可见性，兼容三键导航与部分 ROM
            val fromInsets = maxOf(
                insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom,
                insets.getInsets(WindowInsetsCompat.Type.tappableElement()).bottom,
                insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars()).bottom
            )
            // 首次显示或 ROM 不给 insets 时，用 WindowMetrics 兜底，再退到系统 dimen
            val navBottom = if (fromInsets > 0) {
                fromInsets
            } else {
                navbarBottomFromWindowMetrics().takeIf { it > 0 } ?: getNavigationBarHeight()
            }
            env.systemNavbarWindowsBottom = navBottom
            updateBottomHolderHeight()
            insets
        }
        hookPlatformImeNavBar()
        if (!navbarHookInstalled) {
            navbarHookInstalled = true
            // 系统注入的 IME 导航栏要等窗口首帧布局之后才有高度，这里用全局布局回调反复补挂
            viewTreeObserver.addOnGlobalLayoutListener {
                if (imeNavBarView == null) hookPlatformImeNavBar()
            }
        }
        listOf(120L, 400L, 900L).forEach { delay ->
            postDelayed({ if (imeNavBarView == null) hookPlatformImeNavBar() }, delay)
        }
    }

    private fun getNavigationBarHeight(): Int {
        val res = context.resources
        val resId = res.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (resId > 0) res.getDimensionPixelSize(resId) else 0
    }

    /** 从当前窗口度量里读系统栏底部高度，兜住 insets 缺失的场景 */
    private fun navbarBottomFromWindowMetrics(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0
        val wm = context.getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager ?: return 0
        val insets = wm.currentWindowMetrics.windowInsets
        val types = android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
        return maxOf(
            insets.getInsets(types).bottom,
            insets.getInsetsIgnoringVisibility(types).bottom
        )
    }

    private fun updateBottomHolderHeight() {
        val holder = mLlKeyboardBottomHolder ?: return
        val env = EnvironmentSingleton.instance
        val fullDisplayEnable = appPrefs.internal.fullDisplayKeyboardEnable.getValue()
        // 部分机型（ColorOS / 原生 Android 的 mImeDrawsImeNavBar）由系统在输入法窗口底部
        // 注入一条「收起键盘 / 切换输入法」按钮条，高度往往大于 navigationBar inset，
        // 只按 inset 留白会让按钮压在按键上，这里取实际按钮条高度兜住。
        val navAreaHeight = maxOf(env.systemNavbarWindowsBottom, imeNavBarHeight)
        val target = when {
            env.keyboardModeFloat -> 0
            fullDisplayEnable -> env.heightForFullDisplayBar + navAreaHeight
            else -> navAreaHeight
        }
        if (holder.minimumHeight != target) {
            holder.minimumHeight = target
            holder.requestLayout()
        }
    }

    /** 找到系统注入的 IME 导航栏后长期跟踪它的高度变化（如横竖屏切换）。 */
    private fun hookPlatformImeNavBar() {
        imeNavBarView?.let { frame ->
            if (frame.isAttachedToWindow) {
                if (frame.height > 0) imeNavBarHeight = frame.height
                updateBottomHolderHeight()
                return
            }
        }
        imeNavBarView = null
        val frame = findPlatformImeNavBarView() ?: return
        imeNavBarView = frame
        frame.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val h = bottom - top
            if (h > 0 && h != imeNavBarHeight) {
                imeNavBarHeight = h
                updateBottomHolderHeight()
            } else if (h <= 0 && oldBottom - oldTop > 0) {
                imeNavBarHeight = 0
                updateBottomHolderHeight()
            }
            if (v.visibility != View.VISIBLE) {
                imeNavBarHeight = 0
                updateBottomHolderHeight()
            }
        }
        if (frame.height > 0) imeNavBarHeight = frame.height
        updateBottomHolderHeight()
    }

    /** 查找系统注入到输入法窗口里的 IME 导航栏（收起键盘 / 切换输入法按钮条）。 */
    private fun findPlatformImeNavBarView(): View? {
        val decor = try {
            service?.window?.window?.decorView as? ViewGroup
        } catch (_: Throwable) {
            null
        } ?: return null
        var found: View? = null
        fun walk(v: View, depth: Int) {
            if (found != null || depth > 12) return
            val name = v.javaClass.name
            if (name.contains("NavigationBarFrame") || name.contains("ImeNavBar")) {
                found = v
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i), depth + 1)
            }
        }
        walk(decor, 0)
        return found
    }

    private fun updateNavbarAppearance(service: ImeService? = this.service) {
        try {
            service?.window?.window?.also { win ->
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                WindowCompat.setDecorFitsSystemWindows(win, false)

                val activeTheme = ThemeManager.activeTheme
                val env = EnvironmentSingleton.instance
                val isBdsSkin = BdsSkinRepository.hasSkin(activeTheme.name)
                val isNightMode = com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(context)

                val isBlurEnabled = appPrefs.internal.keyboardBlurEnable.getValue() && ThemeManager.isBlurAllowed(activeTheme)

                val bottomColor = if (isBlurEnabled) {
                    Color.TRANSPARENT
                } else if (isBdsSkin) {
                    val variant = BdsSkinRepository.activeSkin()?.variant(env.isLandscape)
                    variant?.let { com.yuyan.imemodule.data.theme.bds.BdsSkinRenderer.panelBottomColor(it, activeTheme) } ?: activeTheme.keyboardColor
                } else {
                    val maskBaseColor = try {
                        if (activeTheme.keyboardColor != 0) activeTheme.keyboardColor else if (isNightMode) Color.parseColor("#18181C") else Color.WHITE
                    } catch (_: Throwable) {
                        if (isNightMode) Color.parseColor("#18181C") else Color.WHITE
                    }
                    if (maskBaseColor != 0) {
                        Color.rgb(Color.red(maskBaseColor), Color.green(maskBaseColor), Color.blue(maskBaseColor))
                    } else if (activeTheme.keyboardColor != 0) {
                        Color.rgb(Color.red(activeTheme.keyboardColor), Color.green(activeTheme.keyboardColor), Color.blue(activeTheme.keyboardColor))
                    } else {
                        if (isNightMode) Color.parseColor("#18181C") else Color.WHITE
                    }
                }

                win.navigationBarColor = bottomColor
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    win.isNavigationBarContrastEnforced = false
                }
                val isKeyboardDark = ThemeManager.isThemeDark()
                val controller = WindowCompat.getInsetsController(win, win.decorView)
                controller.isAppearanceLightStatusBars = !isNightMode
                controller.isAppearanceLightNavigationBars = !isKeyboardDark
            }
        } catch (_: Exception) {}
    }

    override fun onStartInputView(editorInfo: EditorInfo, restarting: Boolean) {
        // 换了输入框/新会话：宿主的组合串一定是空的，缓存作废
        lastComposingText = null
        // 输入法窗口可能被重建，导航栏按钮条要重新挂一次
        if (imeNavBarView?.isAttachedToWindow != true) {
            imeNavBarView = null
            imeNavBarHeight = 0
        }
        hookPlatformImeNavBar()
        if (!restarting) {
            resetToIdleState()
            val clipboard = appPrefs.clipboard
            if (clipboard.clipboardSuggestion.getValue()) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val clipManager = context.clipboardManager
                        if (clipManager.hasPrimaryClip()) {
                            val clipItem = clipManager.primaryClip?.getItemAt(0)?.text?.toString()
                            if (!clipItem.isNullOrBlank()) {
                                val trimmed = clipItem.take(20000)
                                val internal = appPrefs.internal
                                val lastContent = internal.clipboardUpdateContent.getValue()
                                if (trimmed != lastContent) {
                                    DataBaseKT.instance.clipboardDao().insert(Clipboard(content = trimmed))
                                    com.yuyan.imemodule.manager.ClipboardRetention.trim()
                                    internal.clipboardUpdateTime.setValue(System.currentTimeMillis())
                                    internal.clipboardUpdateContent.setValue(trimmed)
                                }
                                val updateTime = internal.clipboardUpdateTime.getValue()
                                val timeoutSec = clipboard.clipboardItemTimeout.getValue()
                                val elapsedMs = System.currentTimeMillis() - updateTime
                                // 同一次复制只在第一次弹键盘时联想一次，避免反复弹同一条
                                val shownTime = internal.clipboardSuggestShownTime.getValue()
                                if (updateTime > shownTime && elapsedMs <= timeoutSec * 1000L) {
                                    internal.clipboardSuggestShownTime.setValue(updateTime)
                                    withContext(Dispatchers.Main) {
                                        showSymbols(arrayOf(trimmed))
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }
        ensureKeyboardVisible()
    }

    fun ensureKeyboardVisible() {
        try {
            val container = KeyboardManager.instance.currentContainer
            val skbInputView = mSkbRoot.findViewById<ViewGroup>(R.id.skb_input_keyboard_view)
            if (container == null || skbInputView?.childCount == 0) {
                KeyboardManager.instance.switchKeyboard()
            } else {
                if (container.parent == null && skbInputView != null) {
                    skbInputView.removeAllViews()
                    skbInputView.addView(container)
                }
                container.visibility = VISIBLE
                skbInputView?.visibility = VISIBLE
            }
        } catch (_: Exception) {
            try {
                KeyboardManager.instance.switchKeyboard()
            } catch (_: Exception) {}
        }
    }

    override fun onWindowShown() {
        chinesePredictionMode = appPrefs.input.chinesePredictionMode.getValue()
        initView(context)
        imeGlassBlurWindow?.dispose()
        imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
        updateTheme()
        ensureKeyboardVisible()
    }

    override fun onWindowHidden() {
        expressionToken++
        if (isAddPhrases) {
            isAddPhrases = false
            mAddPhrasesLayout.addPhrasesHandle()
            initView(context)
        imeGlassBlurWindow?.dispose()
        imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
        }
        resetToIdleState()
    }

    override fun updatePosition(anchor: FloatArray) {}

    override fun getKeyboardRect(): IntArray {
        val location = intArrayOf(0, 0).also {
            if (isAddPhrases) {
                mAddPhrasesLayout.getLocationInWindow(it)
            } else {
                mLlMainKeyboardCard.getLocationInWindow(it)
            }
        }
        val cardHeight = mLlMainKeyboardCard.height.takeIf { it > 0 }
            ?: (EnvironmentSingleton.instance.skbHeight + EnvironmentSingleton.instance.heightForCandidatesArea)
        val bottomHolderHeight = mLlKeyboardBottomHolder.height.takeIf { it > 0 }
            ?: EnvironmentSingleton.instance.heightForKeyboardMove.coerceAtLeast(dp(40))
        val height = cardHeight + bottomHolderHeight

        var y = location[1]
        if (y <= 0 && !isAttachedToWindow) {
            val screenH = EnvironmentSingleton.instance.mScreenHeight
            y = (screenH - height).coerceAtLeast(0)
        }
        val env = EnvironmentSingleton.instance
        val isFloat = env.keyboardModeFloat
        val width = if (isFloat) env.mScreenWidth else env.inputAreaWidth
        val startX = if (isFloat) 0 else location[0]
        return intArrayOf(startX, y, width, height)
    }

    override fun setConfiguration(newConfig: Configuration) {
        initView(context)
        imeGlassBlurWindow?.dispose()
        imeGlassBlurWindow = com.yuyan.imemodule.service.ImeGlassBlurWindow(context) { this.rootView }
    }

    private var selStart = 0
    private var selEnd = 0
    private var expressionToken = 0 // 公式扩窗的请求序号，产生新选区后旧回调作废

    private var pendingAssociationText: String? = null // 排队待查的光标前文本，选区连续变化时被覆盖
    private var lastAssociationText: String? = null    // 最近一次已查联想的文本，重复的选区回报不再查
    private val associationTask = Runnable { runAssociation() }
    private val ASSOCIATION_PREDICT_DELAY = 100L // 选区停止变化多久后才查联想词

    /** 光标移动会连续产生选区回报，联想词查询合并到选区稳定后再执行 */
    private fun scheduleAssociation(textBeforeCursor: String) {
        if (textBeforeCursor == lastAssociationText) return
        pendingAssociationText = textBeforeCursor
        removeCallbacks(associationTask)
        postDelayed(associationTask, ASSOCIATION_PREDICT_DELAY)
    }

    private fun cancelAssociation() {
        pendingAssociationText = null
        lastAssociationText = null
        removeCallbacks(associationTask)
    }

    private fun runAssociation() {
        val textBeforeCursor = pendingAssociationText
        pendingAssociationText = null
        removeCallbacks(associationTask)
        if (textBeforeCursor == null) return
        if (chinesePredictionMode == ChineseAssociationMode.DISABLED || !InputModeSwitcher.isChinese) return
        lastAssociationText = textBeforeCursor
        if (textBeforeCursor.isBlank()) {
            resetCandidateWindow()
        } else {
            InputDispatcher.predictAssociationWords(textBeforeCursor)
            updateCandidate()
        }
    }

    /**
     * 从窗口尾部取算式：表达式顶到窗口左边界就扩大窗口再取一次
     */
    private fun requestExpressionCandidates(window: Int) {
        val token = expressionToken
        val textBeforeCursor = service.getTextBeforeCursor(window)
        if (textBeforeCursor.isEmpty()) return
        if (token != expressionToken) return // 选区已变化，丢弃过期结果
        when (val response = com.yuyan.inputmethod.RimeEngine.getExpressionCandidates(textBeforeCursor, window)) {
            is com.yuyan.inputmethod.RimeEngine.ExpressionResponse.Candidates ->
                showSymbols(response.values.toTypedArray())
            com.yuyan.inputmethod.RimeEngine.ExpressionResponse.None -> resetCandidateWindow()
            com.yuyan.inputmethod.RimeEngine.ExpressionResponse.NeedMore -> {
                val next = com.yuyan.inputmethod.RimeEngine.nextExpressionWindow(window)
                if (next == null) resetCandidateWindow() else requestExpressionCandidates(next)
            }
        }
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesEnd: Int) {
        expressionToken++
        if (isCursorSwiping || isInternalOperation) {
            isInternalOperation = false
            return
        }
        selStart = newSelStart
        selEnd = newSelEnd

        // 如果处于打字编码过程，绝对不能在中途因光标刷新而复位/清空当前正在输入的编码！
        if (!InputDispatcher.isFinish) return

        // 长按 / 滑动选中文字：只把候选区收起来，绝不能向输入框写任何东西，
        // 否则选中的文字会被删掉、系统选择菜单也会被关掉
        if (newSelStart != newSelEnd) {
            resetCandidateWindow(clearComposingText = false)
            return
        }

        // 如果光标后面还有文字（即光标位于文字中间），无论是点击还是滑动改变光标位置，均绝对不进行任何联想或预测！
        val textAfter = service.getTextAfterCursor(1, 0)
        if (textAfter.isNotEmpty()) {
            resetCandidateWindow()
            return
        }
        if (oldSelStart == newSelStart) return
        when {
            InputModeSwitcher.isNumberSkb -> {
                requestExpressionCandidates(com.yuyan.inputmethod.RimeEngine.EXPRESSION_INITIAL_WINDOW)
            }
            chinesePredictionMode != ChineseAssociationMode.DISABLED && InputModeSwitcher.isChinese -> {
                if (KeyboardManager.instance.currentContainer is com.yuyan.imemodule.keyboard.container.VoiceKeyboardContainer
                    || service.isSpaceVoiceActive) {
                    resetCandidateWindow()
                    return
                }
                if (chinesePredictionMode == ChineseAssociationMode.SINGLE_WORD && DictDecoder.justCommittedAssociateWord) {
                    DictDecoder.justCommittedAssociateWord = false
                    resetCandidateWindow()
                } else {
                    val textBeforeCursor = service.getTextBeforeCursor(10)
                    if (textBeforeCursor.isBlank()) {
                        cancelAssociation()
                        resetCandidateWindow()
                    } else {
                        scheduleAssociation(textBeforeCursor)
                    }
                }
            }
            else -> resetCandidateWindow()
        }
    }
}
