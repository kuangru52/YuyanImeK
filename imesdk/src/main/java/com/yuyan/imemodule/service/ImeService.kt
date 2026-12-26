package com.yuyan.imemodule.service

import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.WindowCompat
import androidx.lifecycle.Observer
import com.yuyan.imemodule.callback.IKeyboardView
import com.yuyan.imemodule.candidate.CandidateView
import com.yuyan.imemodule.data.emojicon.YuyanEmojiCompat
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager.OnThemeChangeListener
import com.yuyan.imemodule.data.theme.ThemeManager.addOnChangedListener
import com.yuyan.imemodule.data.theme.ThemeManager.onSystemDarkModeChange
import com.yuyan.imemodule.data.theme.ThemeManager.removeOnChangedListener
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.keyboard.container.ClipBoardContainer
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.prefs.AppPrefs.Companion.getInstance
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.utils.StringUtils
import com.yuyan.imemodule.utils.isDarkMode
import com.yuyan.imemodule.view.preference.ManagedPreference
import splitties.bitflags.hasFlag

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Main class of the Pinyin input method. 输入法服务
 */
class ImeService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    // 镜像宿主输入框的光标前文本，减少高频同步 InputConnection 查询。
    private val textCache = EditorTextCache { currentInputConnection }
    private val cursorMover = CursorMover({ currentInputConnection }, textCache)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    private var isHardwareKeyboard = false
    private var showVirtualKeyboardOnPhysicalKeyboard = false
    private lateinit var  candidateView:CandidateView
    private lateinit var  inputView:InputView
    private lateinit var mInputView:IKeyboardView
    private val onThemeChangeListener = OnThemeChangeListener { _: Theme? -> if (::mInputView.isInitialized) mInputView.updateTheme()}
    private val clipboardUpdateContentListener = ManagedPreference.OnChangeListener<String> { _, value ->
        if (getInstance().clipboard.clipboardSuggestion.getValue()) {
            if (value.isNotBlank()) {
                val updateTime = getInstance().internal.clipboardUpdateTime.getValue()
                val timeoutSec = getInstance().clipboard.clipboardItemTimeout.getValue()
                val elapsedMs = System.currentTimeMillis() - updateTime
                if (elapsedMs <= (timeoutSec * 1000L)) {
                    // 对齐原版：即时弹出不写展示水位，水位只由 onStartInputView 按数据库记录时间戳维护，
                    // 避免把晚于 DB 记录时间的 currentTimeMillis() 写进水位，导致下次弹键盘不再联想。
                    if (KeyboardManager.instance.currentContainer is ClipBoardContainer
                        && (KeyboardManager.instance.currentContainer as ClipBoardContainer).getMenuMode() == SkbMenuMode.ClipBoard
                    ) {
                        (KeyboardManager.instance.currentContainer as ClipBoardContainer).showClipBoardView(SkbMenuMode.ClipBoard)
                    } else {
                        if (::mInputView.isInitialized) mInputView.showSymbols(arrayOf(value))
                    }
                }
            }
        }
    }
    private val showVirtualKeyboardOnPhysicalKeyboardListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        showVirtualKeyboardOnPhysicalKeyboard = value
        handleHardwareKeyboard()
        updateInputViewShown()
    }
    private val candidatesObserver = Observer<Any?> { _ ->
        if (::inputView.isInitialized && isInputViewShown) {
            inputView.onCandidateChanged()
        } else if (::mInputView.isInitialized) {
            mInputView.onCandidateChanged()
        }
    }

    override fun onCreate() {
        android.util.Log.w("ImeLifecycle", "ImeService onCreate")
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        addOnChangedListener(onThemeChangeListener)
        getInstance().input.showVirtualKeyboardOnPhysicalKeyboard.registerOnChangeListener(showVirtualKeyboardOnPhysicalKeyboardListener)
        getInstance().internal.clipboardUpdateContent.registerOnChangeListener(clipboardUpdateContentListener)
        handleHardwareKeyboard()
        // 预加载语音输入的开始/结束提示音，避免第一次点语音键时丢音
        com.yuyan.imemodule.utils.VoicePromptTone.preload()
        DictDecoder.candidatesLiveData.observe(this, candidatesObserver)
        InputDispatcher.initImeSchema(getInstance().internal.pinyinModeRime.getValue(), force = true)
        com.yuyan.imemodule.utils.thread.ThreadPoolUtils.executeSingleton {
            CharFirstStrokeMap.init()
        }
    }

    override fun onConfigureWindow(win: android.view.Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        win.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            win.isNavigationBarContrastEnforced = false
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            win.attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val isSystemDark = com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(this)
        val isKeyboardDark = com.yuyan.imemodule.data.theme.ThemeManager.isThemeDark()
        val controller = androidx.core.view.WindowCompat.getInsetsController(win, win.decorView)
        controller.isAppearanceLightStatusBars = !isSystemDark
        controller.isAppearanceLightNavigationBars = !isKeyboardDark
    }

    override fun onCreateInputView(): View {
        window?.window?.let { win ->
            win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            win.navigationBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.setDecorFitsSystemWindows(win, false)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                win.isNavigationBarContrastEnforced = false
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                win.attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            val isSystemDark = com.yuyan.imemodule.utils.DialogStyleUtils.isDarkUiMode(this)
            val isKeyboardDark = com.yuyan.imemodule.data.theme.ThemeManager.isThemeDark()
            val controller = androidx.core.view.WindowCompat.getInsetsController(win, win.decorView)
            controller.isAppearanceLightStatusBars = !isSystemDark
            controller.isAppearanceLightNavigationBars = !isKeyboardDark
            win.setBackgroundDrawableResource(android.R.color.transparent)
            win.decorView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            win.decorView.setViewTreeLifecycleOwner(this)
            win.decorView.setViewTreeSavedStateRegistryOwner(this)
            win.decorView.setViewTreeViewModelStoreOwner(this)
        }
        if (!::inputView.isInitialized) inputView = InputView(baseContext, this)
        mInputView = inputView
        if (inputView.parent != null) {
            (inputView.parent as? android.view.ViewGroup)?.removeView(inputView)
        }
        return inputView
    }

    override fun onCreateCandidatesView(): View {
        if (!::candidateView.isInitialized) candidateView = CandidateView(baseContext, this)
        if (isHardwareKeyboard) mInputView = candidateView
        currentInputConnection?.requestCursorUpdates(InputConnection.CURSOR_UPDATE_MONITOR)
        if (candidateView.parent != null) {
            (candidateView.parent as? android.view.ViewGroup)?.removeView(candidateView)
        }
        return candidateView
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return showVirtualKeyboardOnPhysicalKeyboard || !isHardwareKeyboard
    }

    override fun onStartInput(editorInfo: EditorInfo?, restarting: Boolean) {
        android.util.Log.w("ImeLifecycle", "onStartInput restarting=$restarting, pkg=${editorInfo?.packageName}")
        val start = SystemClock.elapsedRealtime()
        try {
            super.onStartInput(editorInfo, restarting)
            textCache.onStartInput(editorInfo)
            cursorMover.onStartInput(editorInfo)
            // 换输入框后“还原”不应把上一个框删掉的字补到新框里
            if (::inputView.isInitialized) inputView.clearDeletedTextHistory()
            if (editorInfo != null) {
                YuyanEmojiCompat.setEditorInfo(editorInfo)
                if (!restarting) {
                    InputModeSwitcher.requestInputWithSkb(editorInfo)
                }
            }
            if (isHardwareKeyboard) updateCandidatesViewShown(true)
        } catch (e: Exception) {
            android.util.Log.e("ImeService", "onStartInput error: ${e.message}")
        }
        android.util.Log.d("PerfProfile", "onStartInput took ${SystemClock.elapsedRealtime() - start}ms")
    }

    override fun onStartInputView(editorInfo: EditorInfo, restarting: Boolean) {
        android.util.Log.w("ImeLifecycle", "onStartInputView restarting=$restarting")
        val start = SystemClock.elapsedRealtime()
        try {
            onSystemDarkModeChange(resources.configuration.isDarkMode())
            // 这个 App 若被单独指定成亮色/暗色主题，要覆盖系统判断
            com.yuyan.imemodule.data.theme.ThemeManager.onHostAppChanged(editorInfo.packageName)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            if (!::mInputView.isInitialized) {
                onCreateInputView()
            } else if (restarting) {
                // restarting 时（如横屏打字提交触发的重连），直接复用现有 InputView，不重置输入状态，杜绝收起再展开
                mInputView.onStartInputView(editorInfo, restarting)
                super.onStartInputView(editorInfo, restarting)
                return
            }
            val finishAccepted = try { currentInputConnection?.finishComposingText() == true } catch (_: Exception) { false }
            if (finishAccepted) textCache.onFinishComposingText() else textCache.onEditorChanged()
            InputDispatcher.reset()
            mInputView.onStartInputView(editorInfo, restarting)
            // 键盘一出现就把按键音预加载进 SoundPool，避免首次落键才 openFd+异步 load 导致丢音
            com.yuyan.imemodule.prefs.InputFeedbacks.preloadCurrentSounds()
            super.onStartInputView(editorInfo, restarting)
        } catch (e: Exception) {
            android.util.Log.e("ImeService", "onStartInputView error: ${e.message}")
        }
        android.util.Log.d("PerfProfile", "onStartInputView took ${SystemClock.elapsedRealtime() - start}ms")
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        android.util.Log.w("ImeLifecycle", "onFinishInputView finishingInput=$finishingInput")
        try {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            stopSpaceVoiceRecognition(abandon = true)
            if (::mInputView.isInitialized) {
                KeyboardManager.instance.switchKeyboardToMain()
            }
        } catch (_: Exception) {}
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        android.util.Log.w("ImeLifecycle", "onFinishInput")
        textCache.onFinishInput()
        if (::inputView.isInitialized) inputView.clearDeletedTextHistory()
        YuyanEmojiCompat.clearEditorInfo()
        super.onFinishInput()
    }

    fun deleteSurroundingText(beforeLength: Int = 1, afterLength: Int = 0): Boolean {
        val ic = currentInputConnection ?: return false
        val selectedText = ic.getSelectedText(0)
        if (!selectedText.isNullOrEmpty()) {
            ic.commitText("", 1)
            textCache.onEditorChanged()
            return true
        }
        // 退格按「一个完整字符」删：emoji 在 UTF-16 里是代理对（还可能带变体选择符、肤色修饰符），
        // 只删 1 个 char 会留下半个代理对，输入框里就显示成一个带问号的方框，得再按一次才删干净
        val actualBefore = if (beforeLength == 1 && afterLength == 0) {
            val tail = ic.getTextBeforeCursor(8, 0)?.toString().orEmpty()
            graphemeBackspaceLength(tail)
        } else {
            beforeLength
        }
        val beforeText = ic.getTextBeforeCursor(actualBefore, 0)
        val success = ic.deleteSurroundingText(actualBefore, afterLength)
        if (!success || (beforeLength == 1 && afterLength == 0 && ic.getTextBeforeCursor(1, 0) == beforeText)) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        // 删除由宿主执行，缓存无法仅凭请求结果确认实际删除范围。
        textCache.onEditorChanged()
        return true
    }

    /** 倒退一个「视觉字符」需要删掉多少个 UTF-16 char：代理对算 2，变体选择符 / 肤色修饰符 / ZWJ 一并吞掉；区域指示符成对构成国旗，整体吞掉 */
    private fun graphemeBackspaceLength(tail: String): Int {
        if (tail.isEmpty()) return 1
        fun codePointStartBefore(index: Int): Int {
            return if (index >= 2 && Character.isLowSurrogate(tail[index - 1]) && Character.isHighSurrogate(tail[index - 2])) index - 2 else index - 1
        }
        fun isCombining(cp: Int) = cp == 0xFE0E || cp == 0xFE0F || cp == 0x200D || cp in 0x1F3FB..0x1F3FF
        fun isRegionalIndicator(cp: Int) = cp in 0x1F1E6..0x1F1FF
        var cut = codePointStartBefore(tail.length)
        while (cut > 0) {
            val codePoint = tail.codePointAt(cut)
            if (isRegionalIndicator(codePoint)) {
                // 区域指示符成对构成一面国旗：前面紧邻也是 RI 时把前一个一起删掉；只剩单个残留 RI 时就只删它自己
                val prevStart = codePointStartBefore(cut)
                if (prevStart >= 0 && isRegionalIndicator(tail.codePointAt(prevStart))) {
                    cut = prevStart
                    continue
                }
                break
            }
            if (!isCombining(codePoint)) break
            cut = codePointStartBefore(cut)
            // ZWJ 前面还有一个完整的字符，一起删掉（👨‍👩‍👧 这类组合表情）
            if (codePoint == 0x200D && cut > 0) cut = codePointStartBefore(cut)
        }
        val count = tail.length - cut
        return if (count in 1..8) count else 1
    }

    override fun onDestroy() {
        android.util.Log.w("ImeLifecycle", "ImeService onDestroy")

        // 按键音池在服务存活期间常驻，只在这里释放
        try {
            com.yuyan.imemodule.prefs.InputFeedbacks.releaseSoundPool()
        } catch (_: Exception) {}

        // Stop producers and detach observers before destroying the service-owned views.
        try {
            if (spaceVoiceRecognitionHandlerLazy.isInitialized()) {
                spaceVoiceRecognitionHandlerLazy.value.release()
            }
        } catch (e: Exception) {
            android.util.Log.w("ImeLifecycle", "Failed to release voice recognition", e)
        }

        DictDecoder.candidatesLiveData.removeObserver(candidatesObserver)
        getInstance().input.showVirtualKeyboardOnPhysicalKeyboard.unregisterOnChangeListener(showVirtualKeyboardOnPhysicalKeyboardListener)
        removeOnChangedListener(onThemeChangeListener)
        getInstance().internal.clipboardUpdateContent.unregisterOnChangeListener(clipboardUpdateContentListener)

        try {
            KeyboardManager.instance.release()
        } catch (e: Exception) {
            android.util.Log.w("ImeLifecycle", "Failed to release keyboard manager", e)
        }
        com.yuyan.imemodule.service.ImeGlassBlurWindow.dismissGlobal()

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    @Volatile
    var isSpaceVoiceActive = false
        private set

    private val spaceVoiceRecognitionHandlerLazy = lazy {
        VoiceRecognitionHandler(
            context = this,
            onStateChanged = { state ->
                if (isSpaceVoiceActive) {
                    val inputViewInstance = mInputView as? InputView
                    when (state.voiceRecognitionState) {
                        com.yuyan.imemodule.speech.RecognitionState.PROCESSING -> inputViewInstance?.showComposingTag("正在识别...")
                        else -> inputViewInstance?.showComposingTag("正在倾听...")
                    }
                }
            },
            getState = { VoiceState() },
            getInputConnection = { currentInputConnection },
            onVoiceComplete = {
                val wasActive = isSpaceVoiceActive
                isSpaceVoiceActive = false
                if (wasActive) com.yuyan.imemodule.utils.VoicePromptTone.playStop()
                val inputViewInstance = mInputView as? InputView
                inputViewInstance?.hideComposingTag()
                DictDecoder.reset()
                InputDispatcher.reset()
                inputViewInstance?.resetToIdleState()
                inputViewInstance?.updateCandidateBar()
                (KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.InputBaseContainer)?.updateSymbolListView()
            },
            onAmplitudeChanged = {},
            onSpectrumChanged = {},
        ).apply { initialize() }
    }

    val spaceVoiceRecognitionHandler: VoiceRecognitionHandler get() = spaceVoiceRecognitionHandlerLazy.value

    fun startSpaceVoiceRecognition() {
        if (isSpaceVoiceActive) return
        val permission = com.hjq.permissions.Permission.RECORD_AUDIO
        DictDecoder.reset()
        InputDispatcher.reset()
        (mInputView as? InputView)?.resetToIdleState()
        if (com.hjq.permissions.XXPermissions.isGranted(this, permission)) {
            isSpaceVoiceActive = true
            com.yuyan.imemodule.utils.DevicesUtils.tryVibrate(mInputView as? View, isRelease = false)
            com.yuyan.imemodule.utils.VoicePromptTone.playStart()
            spaceVoiceRecognitionHandler.startRecognition()
            (mInputView as? InputView)?.updateCandidateBar()
        } else {
            android.widget.Toast.makeText(this@ImeService, "语音输入需要麦克风权限，请允许录音权限", android.widget.Toast.LENGTH_LONG).show()
            com.hjq.permissions.XXPermissions.with(this)
                .permission(permission)
                .request(object : com.hjq.permissions.OnPermissionCallback {
                    override fun onGranted(permissions: MutableList<String>, allGranted: Boolean) {
                        if (allGranted) {
                            isSpaceVoiceActive = true
                            com.yuyan.imemodule.utils.DevicesUtils.tryVibrate(mInputView as? View, isRelease = false)
                            com.yuyan.imemodule.utils.VoicePromptTone.playStart()
                            spaceVoiceRecognitionHandler.startRecognition()
                            (mInputView as? InputView)?.updateCandidateBar()
                        }
                    }

                    override fun onDenied(permissions: MutableList<String>, doNotAskAgain: Boolean) {
                        android.widget.Toast.makeText(this@ImeService, "未获取麦克风权限，请在系统设置中允许录音权限", android.widget.Toast.LENGTH_SHORT).show()
                        com.hjq.permissions.XXPermissions.startPermissionActivity(this@ImeService, permissions)
                    }
                })
        }
    }

    fun stopSpaceVoiceRecognition(abandon: Boolean = false) {
        if (isSpaceVoiceActive) {
            isSpaceVoiceActive = false
            com.yuyan.imemodule.utils.DevicesUtils.tryVibrate(mInputView as? View, isRelease = true)
            com.yuyan.imemodule.utils.VoicePromptTone.playStop()
            if (abandon) {
                spaceVoiceRecognitionHandler.abandonSession()
                spaceVoiceRecognitionHandler.stopRecognition()
                val inputViewInstance = mInputView as? InputView
                inputViewInstance?.hideComposingTag()
                DictDecoder.reset()
                InputDispatcher.reset()
                inputViewInstance?.resetToIdleState()
                inputViewInstance?.updateCandidateBar()
                (KeyboardManager.instance.currentContainer as? com.yuyan.imemodule.keyboard.container.InputBaseContainer)?.updateSymbolListView()
            } else {
                spaceVoiceRecognitionHandler.finishRecognition()
            }
        } else if (abandon) {
            spaceVoiceRecognitionHandler.abandonSession()
            spaceVoiceRecognitionHandler.stopRecognition()
        }
    }

    /**
     * 横竖屏无缝无闪烁原绘切换 (0ms 延迟，原位无缝更新，媲美百度输入法)
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        onSystemDarkModeChange(newConfig.isDarkMode())
        handleHardwareKeyboard(newConfig)
        EnvironmentSingleton.instance.initData(this, newConfig)
        KeyboardLoaderUtil.instance.clearKeyboardMap()
        KeyboardManager.instance.currentContainer?.updateSkbLayout()
        if (::inputView.isInitialized) {
            inputView.initView(this)
        }
        if (::mInputView.isInitialized && mInputView !== inputView) {
            mInputView.setConfiguration(newConfig)
        }
        if (::mInputView.isInitialized) {
            mInputView.updateTheme()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return if (0 != event.repeatCount || event.isShiftPressed || event.isMetaPressed) super.onKeyDown(keyCode, event)
        else if(event.isCtrlPressed && keyCode != KeyEvent.KEYCODE_SPACE)super.onKeyDown(keyCode, event)
        else if (::mInputView.isInitialized) mInputView.processKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)
        else super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        return if (0 != event.repeatCount || event.isShiftPressed || event.isMetaPressed) super.onKeyUp(keyCode, event)
        else if(event.isCtrlPressed && keyCode != KeyEvent.KEYCODE_SPACE)super.onKeyUp(keyCode, event)
        else if (::mInputView.isInitialized) mInputView.processKeyUp(event) || super.onKeyUp(keyCode, event)
        else super.onKeyUp(keyCode, event)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
    }



    override fun onEvaluateFullscreenMode(): Boolean = false //修复横屏之后输入框遮挡问题


    override fun onComputeInsets(outInsets: Insets) {
        val (x, y, width, height) = if (::mInputView.isInitialized) mInputView.getKeyboardRect() else intArrayOf(0, 0, 0,0)
        outInsets.apply {
            if(EnvironmentSingleton.instance.keyboardModeFloat) {
                contentTopInsets = EnvironmentSingleton.instance.mScreenHeight
                visibleTopInsets = EnvironmentSingleton.instance.mScreenHeight
                touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                touchableRegion.set(x, y, x + width, y + height)
            } else {
                contentTopInsets = y
                touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
                touchableRegion.setEmpty()
                visibleTopInsets = y
            }
        }
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
       super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        textCache.onUpdateSelection(newSelStart, newSelEnd)
        cursorMover.onSelectionReported(newSelStart, newSelEnd)
        if (::mInputView.isInitialized) mInputView.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesEnd)
    }

    private val cursorAnchorPosition = FloatArray(2)
    override fun onUpdateCursorAnchorInfo(cursorAnchorInfo: CursorAnchorInfo?) {
        super.onUpdateCursorAnchorInfo(cursorAnchorInfo)
        if (!isHardwareKeyboard || cursorAnchorInfo == null) return
        cursorAnchorPosition[0] = cursorAnchorInfo.insertionMarkerHorizontal
        cursorAnchorPosition[1] = cursorAnchorInfo.insertionMarkerBottom
        val matrix = cursorAnchorInfo.matrix
        if (matrix != null) {
            matrix.mapPoints(cursorAnchorPosition)
        }
        if (cursorAnchorPosition[0].isNaN() || cursorAnchorPosition[1].isNaN()) return
        if (::mInputView.isInitialized) mInputView.updatePosition(cursorAnchorPosition)
    }

    override fun onWindowShown() {
        if (::mInputView.isInitialized) {
            mInputView.onWindowShown()
            (mInputView as? com.yuyan.imemodule.keyboard.InputView)?.updateBlurWindow()
        }
        super.onWindowShown()
    }

    override fun onWindowHidden() {
        if (::mInputView.isInitialized) {
            mInputView.onWindowHidden()
            (mInputView as? com.yuyan.imemodule.keyboard.InputView)?.dismissBlurWindow()
        }
        super.onWindowHidden()
    }

    /**
     * 模拟Enter按键点击
     */
    fun sendEnterKeyEvent() {
        val inputConnection = currentInputConnection
        val info = currentInputEditorInfo ?: YuyanEmojiCompat.mEditorInfo
        if (info == null || inputConnection == null) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            textCache.onEditorChanged()
            return
        }
        info.run {
            if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL || imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            } else if (!actionLabel.isNullOrEmpty() && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                inputConnection.performEditorAction(actionId)
            } else when (val action = imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_NONE -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                else -> inputConnection.performEditorAction(action)
            }
        }
        textCache.onEditorChanged()
    }

    fun moveCursorSafely(direction: Int) {
        when {
            direction < 0 -> cursorMover.move(KeyEvent.KEYCODE_DPAD_LEFT)
            direction > 0 -> cursorMover.move(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    fun sendCombinationKeyEvents(keyEventCode: Int, alt: Boolean = false, ctrl: Boolean = false, shift: Boolean = false) {
        if (!alt && !ctrl && !shift && (keyEventCode == KeyEvent.KEYCODE_DPAD_LEFT || keyEventCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            cursorMover.move(keyEventCode)
            return
        }
        if (!alt && !ctrl && !shift && keyEventCode == KeyEvent.KEYCODE_DPAD_UP) {
            val ic = currentInputConnection
            if (ic != null) {
                val textBefore = ic.getTextBeforeCursor(1000, 0)?.toString() ?: ""
                val lastNewLine = textBefore.lastIndexOf('\n')
                if (lastNewLine >= 0) {
                    val currentColumn = textBefore.length - lastNewLine - 1
                    val prevText = textBefore.substring(0, lastNewLine)
                    val prevNewLine = prevText.lastIndexOf('\n')
                    val prevLineStart = if (prevNewLine >= 0) prevNewLine + 1 else 0
                    val targetPos = (prevLineStart + currentColumn).coerceAtMost(lastNewLine)
                    ic.setSelection(targetPos, targetPos)
                } else {
                    ic.setSelection(0, 0)
                }
                textCache.onEditorChanged()
                return
            }
        }
        if (!alt && !ctrl && !shift && keyEventCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            val ic = currentInputConnection
            if (ic != null) {
                val textAfter = ic.getTextAfterCursor(1000, 0)?.toString() ?: ""
                val nextNewLine = textAfter.indexOf('\n')
                if (nextNewLine >= 0) {
                    val textBefore = ic.getTextBeforeCursor(1000, 0)?.toString() ?: ""
                    val currentColumn = textBefore.length - (textBefore.lastIndexOf('\n') + 1)
                    val line2StartRel = nextNewLine + 1
                    val line2EndRel = textAfter.indexOf('\n', line2StartRel).let { if (it >= 0) it else textAfter.length }
                    val targetRel = (line2StartRel + currentColumn).coerceAtMost(line2EndRel)
                    val newPos = textBefore.length + targetRel
                    ic.setSelection(newPos, newPos)
                } else {
                    val textBefore = ic.getTextBeforeCursor(1000, 0)?.toString() ?: ""
                    val totalLen = textBefore.length + textAfter.length
                    ic.setSelection(totalLen, totalLen)
                }
                textCache.onEditorChanged()
                return
            }
        }

        var metaState = 0
        if (alt) metaState = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (ctrl) metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (shift) metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val eventTime = SystemClock.uptimeMillis()
        if (alt) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        if (ctrl) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        if (shift) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        sendDownKeyEvent(eventTime, keyEventCode, metaState)
        sendUpKeyEvent(eventTime, keyEventCode, metaState)
        if (shift) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        if (ctrl) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT)
        if (alt) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT)
        // 组合键可能改变任意文本或选区，不能继续使用旧镜像。
        textCache.onEditorChanged()
    }

    fun sendDownKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) {
        currentInputConnection?.sendKeyEvent(
            KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyEventCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, keyEventCode, KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE)
        )
    }

    fun sendUpKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0) {
        currentInputConnection?.sendKeyEvent(
            KeyEvent(eventTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyEventCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, keyEventCode, KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE)
        )
    }

    /**
     * 向输入框提交预选词 (设置下划线，防范微信等第三方输入框留存拼音编码)
     */
    fun setComposingText(text: CharSequence) {
        val ic = currentInputConnection ?: return
        if (text.isNotEmpty()) {
            val spannable = android.text.SpannableString(text)
            val flag = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            spannable.setSpan(android.text.style.UnderlineSpan(), 0, text.length, flag)
            if (ic.setComposingText(spannable, 1)) textCache.onSetComposingText(spannable)
            else textCache.onEditorChanged()
        } else {
            // 没有预编辑内容时再发空 composing，AOSP 会把「当前选区」当成替换区间，
            // 用户长按选中的文字会被删掉，因此有选区时直接不发。
            if (isSelectionActive) return
            if (ic.setComposingText("", 1)) textCache.onSetComposingText("")
            else textCache.onEditorChanged()
        }
    }

    /**
     * 结束提交预选词
     */
    fun finishComposingText() {
        val ic = currentInputConnection ?: return
        if (ic.finishComposingText()) textCache.onFinishComposingText()
        else textCache.onEditorChanged()
    }

    /**
     * 发送字符串给编辑框 (安全空判断，防范 Activity/预览模式下白屏闪退)
     */
    fun commitText(text: String) {
        commitText(text, 1)
    }

    /**
     * 发送字符串给编辑框
     */
    fun commitText(text: String, newCursorPosition: Int) {
        val ic = currentInputConnection ?: return
        val content = StringUtils.converted2FlowerTypeface(text)
        val accepted = try { ic.commitText(content, newCursorPosition) } catch (_: Exception) { false }
        if (accepted && newCursorPosition == 1) textCache.onCommitText(content)
        else textCache.onEditorChanged()

        // 上屏以 @ 结尾时进入常用邮箱联想；联想中上屏单个字母不打断，其它内容一律退出
        if (newCursorPosition == 1) {
            when {
                content.endsWith("@") -> com.yuyan.imemodule.service.DictDecoder.enterEmailSuggest()
                com.yuyan.imemodule.service.DictDecoder.keepsEmailSuggest(content) -> Unit
                else -> com.yuyan.imemodule.service.DictDecoder.exitEmailSuggest()
            }
        }
    }

    fun getTextBeforeCursor(length:Int) : String {
        if (textCache.isValid) return textCache.peekTextBeforeCursor(length)
        return try { currentInputConnection?.getTextBeforeCursor(length, 0)?.toString() ?: "" } catch (_: Exception) { "" }
    }

    /** 输入框里是否有选中的文字（读本地缓存，不做跨进程调用）。 */
    val isSelectionActive: Boolean
        get() {
            val start = textCache.selectionStart
            val end = textCache.selectionEnd
            return start >= 0 && end >= 0 && start != end
        }

    fun getTextAfterCursor(length: Int, flags: Int = 0) : String {
        return currentInputConnection?.getTextAfterCursor(length, flags)?.toString() ?: ""
    }

    fun commitTextEditMenu(id:Int) {
        currentInputConnection?.performContextMenuAction(id)
        textCache.onEditorChanged()
    }



    fun performEditorAction(editorAction:Int) {
        currentInputConnection?.performEditorAction(editorAction)
        textCache.onEditorChanged()
    }

    fun deleteSurroundingText(length: Int) {
        deleteSurroundingText(length, 0)
    }

    @Suppress("unused")
    fun setSelection(start: Int, end: Int) {
        val accepted = try { currentInputConnection?.setSelection(start, end) == true } catch (_: Exception) { false }
        if (accepted) textCache.onSelectionMovedByIme(start, end) else textCache.onEditorChanged()
    }

    fun handleHardwareKeyboard(newConfig: Configuration? = null): Boolean {
        val config = newConfig ?: resources.configuration
        val isHardKb = !showVirtualKeyboardOnPhysicalKeyboard && (config.keyboard != Configuration.KEYBOARD_NOKEYS && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO)
        isHardwareKeyboard = isHardKb
        if (isHardKb && ::candidateView.isInitialized && !isInputViewShown) {
            mInputView = candidateView
        } else {
            if (::inputView.isInitialized) mInputView = inputView
        }
        return isHardKb
    }

    fun updateCandidatesViewShown(shown: Boolean) {
        setCandidatesViewShown(shown)
    }

}
