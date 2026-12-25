package com.yuyan.imemodule.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.view.GestureDetector
import android.view.GestureDetector.SimpleOnGestureListener
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.manager.SlideDownActionManager
import com.yuyan.imemodule.manager.SlideDownAction
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.KeyboardSymbolSlideUpMod
import com.yuyan.imemodule.prefs.behavior.PopupMenuMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.DevicesUtils
import splitties.dimensions.dp
import com.yuyan.imemodule.view.popup.PopupComponent
import com.yuyan.imemodule.view.popup.PopupComponent.Companion.get
import java.util.LinkedList
import java.util.Queue
import kotlin.math.abs
import kotlin.math.absoluteValue

/**
 * 键盘根布局
 *
 * 由于之前键盘体验问题，当前基于Android内置键盘[android.inputmethodservice.KeyboardView]进行调整开发。
 */
open class BaseKeyboardView(mContext: Context?) : View(mContext) {
    private val popupComponent: PopupComponent = get()
    protected var mSoftKeyboard: SoftKeyboard? = null
    private var mCurrentKey: SoftKey? = null
    private var mGestureDetector: GestureDetector? = null
    protected var mLongPressKey = false
    private var mAbortKey = false
    private var mHandler: Handler? = null
    protected var mDrawPending = false
    protected var mService: InputView? = null
    fun setResponseKeyEvent(service: InputView) {
        mService = service
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        initGestureDetector()
        if (mHandler == null) {
            mHandler = object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    when (msg.what) {
                        MSG_REPEAT -> {
                            if (repeatKey()) {
                                val repeat = Message.obtain(this, MSG_REPEAT)
                                sendMessageDelayed(repeat, nextRepeatInterval())
                            }
                        }

                        MSG_LONGPRESS -> openPopupIfRequired()
                    }
                }
            }
        }
    }

    private fun initGestureDetector() {
        if (mGestureDetector == null) {
            mGestureDetector = GestureDetector(context, object : SimpleOnGestureListener() {
                override fun onScroll(downEvent: MotionEvent?, currentEvent: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    if (downEvent != null) {
                        currentDistanceX = currentEvent.x - downEvent.x
                        currentDistanceY = currentEvent.y - downEvent.y
                        updateFastDeleteLatch(downEvent, currentEvent)
                    }
                    if (downEvent != null && mLongPressKey) {
                        val deltaY = downEvent.y - currentEvent.y
                        popupComponent.changeFocus(currentEvent.x - downEvent.x, currentEvent.y - downEvent.y)
                        popupComponent.onGestureEvent(deltaY)
                    } else {
                        dispatchGestureEvent(downEvent, currentEvent, distanceX, distanceY)
                    }
                    return true
                }
                override fun onDown(e: MotionEvent): Boolean {
                    currentDistanceY = 0f
                    return super.onDown(e)
                }
            })
            mGestureDetector!!.setIsLongpressEnabled(false)
        }
    }

    fun invalidateKey(key: SoftKey? = null) {
        mDrawPending = true
        if (key != null) {
            val padding = 4
            val left = (key.mLeft - padding).coerceAtLeast(0)
            val top = (key.mTop - padding).coerceAtLeast(0)
            val right = (key.mRight + padding).coerceAtMost(width)
            val bottom = (key.mBottom + padding).coerceAtMost(height)
            @Suppress("DEPRECATION")
            invalidate(left, top, right, bottom)
        } else {
            invalidate()
        }
    }

    open fun onBufferDraw() {}
    private fun openPopupIfRequired() {
        if(mCurrentKey != null) {
            val softKey = mCurrentKey!!
            val viewTop = this.top
            val keyboardSymbol = AppPrefs.getInstance().keyboardSetting.keyboardSymbol.getValue()
            if (!isSpaceKey(softKey) && softKey.getkeyLabel().isNotBlank() && softKey.code != InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI ) {
                val keyLabel = if (InputModeSwitcher.isLower) softKey.keyLabel.lowercase() else softKey.keyLabel
                val designPreset = setOf("，", "。", ",", ".")
                val smallLabel = if(designPreset.any { it == keyLabel } || !keyboardSymbol) "" else softKey.getmKeyLabelSmall()
                val bounds = Rect(softKey.mLeft, softKey.mTop + viewTop, softKey.mRight, softKey.mBottom + viewTop)
                popupComponent.showKeyboard(keyLabel, smallLabel, bounds)
                mLongPressKey = true
            } else if (softKey.code == InputModeSwitcher.USER_KEYCODE_LANG ||
                softKey.code == InputModeSwitcher.USER_KEYCODE_COMMA_EMOJI ||
                    softKey.code == KeyEvent.KEYCODE_SHIFT_LEFT ||
                softKey.code == InputModeSwitcher.USER_KEYCODE_CURSOR_DIRECTION ||
                softKey.code == KeyEvent.KEYCODE_DEL || softKey.code == KeyEvent.KEYCODE_ENTER){
                val bounds = Rect(softKey.mLeft, softKey.mTop + viewTop, softKey.mRight, softKey.mBottom + viewTop)
                popupComponent.showKeyboardMenu(softKey, bounds, currentDistanceY)
                mLongPressKey = true
            } else {
                mLongPressKey = true
                mAbortKey = true
                dismissPreview()
            }
        }
    }

    /**
     * 一次按下的待处理记录：记录按下的是哪根手指、是否会话主指。
     * 抬手时按 pointerId 精确匹配，多指快打时不会把两根手指的键位混在一起。
     */
    private class PendingDown(val pointerId: Int, val isSessionOwner: Boolean, val x: Float, val y: Float)

    private var pendingDownQueue: Queue<PendingDown> = LinkedList()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(me: MotionEvent): Boolean {
        var result = false
        if (mGestureDetector!!.onTouchEvent(me)) {
            return true
        }
        when (val action = me.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = me.x
                val y = me.y
                pendingDownQueue.offer(PendingDown(me.getPointerId(0), true, x, y))
                // 先出声、先震动：触摸落下的这一帧就给出反馈，不再排在状态重置与消息投递之后
                val keyIndex = getKeyIndices(x.toInt(), y.toInt())
                if (keyIndex != null) {
                    DevicesUtils.tryPlayKeyDown(keyIndex.code)
                    DevicesUtils.tryVibrate(this)
                }
                result = onModifiedTouchEvent(me)
                showPreview(keyIndex)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二根手指只登记，不打断首指的手势会话
                val actionIndex = me.actionIndex
                pendingDownQueue.offer(
                    PendingDown(me.getPointerId(actionIndex), false, me.getX(actionIndex), me.getY(actionIndex))
                )
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (mService?.imeService?.isSpaceVoiceActive == true) {
                    mService?.imeService?.stopSpaceVoiceRecognition()
                }
                val pending = pollPendingDown(me.getPointerId(me.actionIndex))
                if (pending == null) {
                    dismissPreview()
                    return result
                }
                if (pending.isSessionOwner) {
                    val eventToProcess = MotionEvent.obtain(
                        me.eventTime, me.eventTime, MotionEvent.ACTION_UP, pending.x, pending.y, me.metaState
                    )
                    result = onModifiedTouchEvent(eventToProcess)
                    eventToProcess.recycle()
                    dismissPreview()
                } else {
                    // 顺带点下的那根手指：抬手即按它按下时的位置上屏
                    val key = getKeyIndices(pending.x.toInt(), pending.y.toInt())
                    if (key != null) {
                        DevicesUtils.tryPlayKeyDown(key.code)
                        DevicesUtils.tryVibrate(this)
                        mService?.responseKeyEvent(key)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (mService?.imeService?.isSpaceVoiceActive == true) {
                    mService?.imeService?.stopSpaceVoiceRecognition()
                }
                while (pendingDownQueue.isNotEmpty()) {
                    val pending = pendingDownQueue.poll() ?: break
                    if (pending.isSessionOwner) {
                        val eventToProcess = MotionEvent.obtain(
                            me.eventTime, me.eventTime, MotionEvent.ACTION_CANCEL, pending.x, pending.y, me.metaState
                        )
                        result = onModifiedTouchEvent(eventToProcess)
                        eventToProcess.recycle()
                    }
                }
                dismissPreview()
            }
            else -> {
                result = onModifiedTouchEvent(me)
            }
        }
        return result
    }

    private fun pollPendingDown(pointerId: Int): PendingDown? {
        val iterator = pendingDownQueue.iterator()
        while (iterator.hasNext()) {
            val pending = iterator.next()
            if (pending.pointerId == pointerId) {
                iterator.remove()
                return pending
            }
        }
        return null
    }

    private var isCandidateSwiping = false


    // 空格/0 滑到左右边缘后停驻连续移光标
    private var edgeCursorGesture = false
    private val edgeCursorMover = EdgeCursorAutoMover { dir, _ -> onEdgeCursorStep(dir) }

    /** 手势处于移光标模式时，把手指位置喂给边缘连移控制器 */
    private fun updateEdgeCursor(x: Float) {
        if (!edgeCursorGesture || width <= 0) {
            edgeCursorMover.cancel()
            return
        }
        edgeCursorMover.update(x, width, resources.displayMetrics.density)
    }

    /** 边缘连移的每一拍：向可以移动的方向发一次方向键 */
    private fun onEdgeCursorStep(dir: Int) {
        if (!edgeCursorGesture) {
            edgeCursorMover.cancel()
            return
        }
        com.yuyan.imemodule.service.DictDecoder.reset()
        val ic = mService?.imeService?.currentInputConnection
        val isLeft = dir < 0
        val canMove = if (isLeft) {
            ic?.getTextBeforeCursor(1, 0)?.isNotEmpty() == true
        } else {
            ic?.getTextAfterCursor(1, 0)?.isNotEmpty() == true
        }
        if (canMove) {
            mService?.responseKeyEvent(SoftKey(code = if (isLeft) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT))
        }
    }

    private fun onModifiedTouchEvent(me: MotionEvent): Boolean {
        when (me.action) {
            MotionEvent.ACTION_DOWN -> {
                mCurrentKey = getKeyIndices(me.x.toInt(), me.y.toInt())
                mAbortKey = false
                mLongPressKey = false
                isCandidateSwiping = false
                edgeCursorGesture = false
                edgeCursorMover.cancel()
                fastDeleteLatched = false
                currentDistanceX = 0f
                currentDistanceY = 0f
                if (mCurrentKey?.code == KeyEvent.KEYCODE_SPACE) {
                    mService?.isCursorSwiping = true
                }
                if(mCurrentKey != null){
                    if (mCurrentKey!!.repeatable()) {
                        val msg = mHandler!!.obtainMessage(MSG_REPEAT)
                        mHandler!!.sendMessageDelayed(msg, REPEAT_START_DELAY)
                    }
                    val msg = mHandler!!.obtainMessage(MSG_LONGPRESS)
                    mHandler!!.sendMessageDelayed(msg, AppPrefs.getInstance().keyboardSetting.longPressTimeout.getValue().toLong())
                }
            }
            MotionEvent.ACTION_UP -> {
                mCurrentKey?.onReleased()
                mService?.isCursorSwiping = false
                edgeCursorGesture = false
                edgeCursorMover.cancel()
                mCurrentKey = getKeyIndices(me.x.toInt(), me.y.toInt())
                removeMessages()
                fastDeleteLatched = false

                if (isCandidateSwiping) {
                    isCandidateSwiping = false
                    currentDistanceX = 0F
                    currentDistanceY = 0F
                    return true
                }

                if (!mAbortKey && !mLongPressKey && mCurrentKey != null) {
                    mService?.responseKeyEvent(mCurrentKey!!)
                }
                currentDistanceX = 0F
                currentDistanceY = 0F
            }
            MotionEvent.ACTION_CANCEL -> {
                mCurrentKey?.onReleased()
                mSoftKeyboard?.releaseAllKeys()
                mService?.isCursorSwiping = false
                edgeCursorGesture = false
                edgeCursorMover.cancel()
                isCandidateSwiping = false
                fastDeleteLatched = false
                removeMessages()
                currentDistanceX = 0F
                currentDistanceY = 0F
            }
        }
        return true
    }

    private var lastEventX:Float = -1f
    private var lastEventY:Float = -1f
    private var currentDistanceY:Float = 0f
    private var currentDistanceX:Float = 0f
    private var lastEventActionIndex:Int = 0
    // 加速删除：长按删除键后向下滑动超过阈值即锁存加速，手指上抬回一段距离后退出
    private var fastDeleteLatched = false
    // 长按连发时上一次点亮键缝光效的时刻（用来把连发压成一闪一闪）
    private var lastRepeatGlowAt = 0L

    private fun updateFastDeleteLatch(downEvent: MotionEvent, currentEvent: MotionEvent) {
        if (mCurrentKey?.code != KeyEvent.KEYCODE_DEL) return
        if (!mLongPressKey) return
        if (currentEvent.pointerCount > 1) return
        val downDistance = currentEvent.y - downEvent.y // 正数表示手指向下
        if (!fastDeleteLatched) {
            if (downDistance >= dp(FAST_DELETE_ENTER_DP)) fastDeleteLatched = true
        } else if (downDistance <= dp(FAST_DELETE_EXIT_DP)) {
            fastDeleteLatched = false
        }
    }

    /** 重复触发的间隔：加速删除时缩短，下滑还原时放慢，其余保持按键节奏 */
    private fun nextRepeatInterval(): Long {
        val key = mCurrentKey ?: return REPEAT_INTERVAL
        if (key.code != KeyEvent.KEYCODE_DEL || !mLongPressKey) return REPEAT_INTERVAL
        return if (currentDistanceX.absoluteValue >= currentDistanceY.absoluteValue && currentDistanceX < -10f) {
            REVERT_REPEAT_INTERVAL
        } else if (fastDeleteLatched) {
            FAST_REPEAT_INTERVAL
        } else {
            REPEAT_INTERVAL
        }
    }
    // 处理手势滑动
    private fun dispatchGestureEvent(downEvent: MotionEvent?, currentEvent: MotionEvent, distanceX: Float, distanceY: Float) : Boolean {
        var result = false
        val currentX = currentEvent.x
        val currentY = currentEvent.y
        currentDistanceX = distanceX
        currentDistanceY = distanceY
        val keyLableSmall = mCurrentKey?.getmKeyLabelSmall()
        if(currentEvent.pointerCount > 1) return false    // 避免多指触控导致上屏
        if(lastEventX < 0 || lastEventActionIndex != currentEvent.actionIndex) {   // 避免多指触控导致符号上屏
            lastEventX = currentX
            lastEventY = currentY
            lastEventActionIndex = currentEvent.actionIndex
            return false
        }
        val isSpace = isSpaceKey(mCurrentKey)
        if (isSpace && !mAbortKey && downEvent != null) {
            val dy = downEvent.y - currentY // 正数表示向上滑
            val dx = abs(currentX - downEvent.x)
            if (dy > dp(25f) && dy > dx * 1.5) {
                removeMessages()
                lastEventX = currentX
                lastEventY = currentY
                lastEventActionIndex = currentEvent.actionIndex
                mLongPressKey = true
                mAbortKey = true

                val currentSkbLayout = mSoftKeyboard?.skbLayoutMode?.takeIf { it > 0 } ?: InputModeSwitcher.skbLayout
                val isT9OrStroke = currentSkbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_T9_PINYIN || currentSkbLayout == InputModeSwitcher.MASK_SKB_LAYOUT_STROKE

                if (isT9OrStroke) {
                    mService?.responseKeyEvent(SoftKey(code = KeyEvent.KEYCODE_0, label = "0"))
                } else {
                    InputModeSwitcher.switchModeForUserKey(InputModeSwitcher.USER_KEYCODE_LANG)
                }
                return true
            }
        }

        val relDiffX = abs(currentX - lastEventX)
        val relDiffY = abs(currentY - lastEventY)
        val isVertical = relDiffX * 3.0 < relDiffY  // 放宽垂直滑动判定角度
        val symbolSlideUp = EnvironmentSingleton.instance.heightForCandidatesArea / when(AppPrefs.getInstance().keyboardSetting.symbolSlideUpMod.getValue()){
            KeyboardSymbolSlideUpMod.SHORT -> 3;KeyboardSymbolSlideUpMod.MEDIUM -> 2;else -> 1
        }
        val spaceSwipeMoveCursorSpeed = kotlin.math.max(AppPrefs.getInstance().keyboardSetting.spaceSwipeMoveCursorSpeed.getValue(), dp(8f).toInt())
        if (!isVertical && relDiffX > spaceSwipeMoveCursorSpeed) {  // 左右滑动
            val isSwipeKey = isSpace || mCurrentKey?.code == KeyEvent.KEYCODE_0
            if(mCurrentKey?.code == KeyEvent.KEYCODE_DEL && distanceX > 20){// 左滑删除
                removeMessages()
                mAbortKey = true
                mService?.responseKeyEvent(SoftKey(KeyEvent.KEYCODE_CLEAR))
            } else if (isSwipeKey && AppPrefs.getInstance().keyboardSetting.spaceSwipeMoveCursor.getValue()) {  // 左右滑动
                removeMessages()
                mAbortKey = true

                val hasCandidates = !com.yuyan.imemodule.service.DictDecoder.isCandidatesEmpty &&
                        com.yuyan.imemodule.service.DictDecoder.composingStrForDisplay.isNotBlank()

                if (hasCandidates && isSpace) {
                    isCandidateSwiping = true
                    edgeCursorGesture = false
                    edgeCursorMover.cancel()
                    val steps = (relDiffX / spaceSwipeMoveCursorSpeed).toInt().coerceIn(1, 4)
                    lastEventX = currentX
                    lastEventY = currentY
                    val isRight = distanceX < 0
                    val keycode = if (isRight) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    repeat(steps) {
                        mService?.mSkbCandidatesBarView?.updateActiveCandidateNo(keycode)
                    }
                    DevicesUtils.tryPlayKeyDown()
                    DevicesUtils.tryVibrate(this)
                } else {
                    isCandidateSwiping = false
                    edgeCursorGesture = true
                    val wasOnEdge = edgeCursorMover.dir != 0
                    updateEdgeCursor(currentX)
                    if (edgeCursorMover.running || (wasOnEdge && edgeCursorMover.dir == 0)) {
                        // 手指停驻在边缘：交给 EdgeCursorAutoMover 按节奏连移，本帧不再按位移步进
                        lastEventX = currentX
                        lastEventY = currentY
                    } else {
                        val steps = (relDiffX / spaceSwipeMoveCursorSpeed).toInt().coerceIn(1, 8)
                        lastEventX = currentX
                        lastEventY = currentY
                        com.yuyan.imemodule.service.DictDecoder.reset()
                        val ic = mService?.imeService?.currentInputConnection
                        val isLeft = distanceX > 0
                        val keycode = if (isLeft) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                        repeat(steps) {
                            val canMove = if (isLeft) {
                                ic?.getTextBeforeCursor(1, 0)?.isNotEmpty() == true
                            } else {
                                ic?.getTextAfterCursor(1, 0)?.isNotEmpty() == true
                            }
                            if (canMove) {
                                mService!!.responseKeyEvent(SoftKey(code = keycode))
                            }
                        }
                    }
                }
                result = true
            }
        } else {
            val currentSkbLayout = mSoftKeyboard?.skbLayoutMode?.takeIf { it > 0 } ?: InputModeSwitcher.skbLayout
            val slideDownAction = mCurrentKey?.let { SlideDownActionManager.getEffectiveAction(currentSkbLayout, it.code) } ?: SlideDownAction.NONE
            val threshold = symbolSlideUp.toFloat()
            if (isVertical && relDiffY > threshold) {
                if (distanceY > 0 && keyLableSmall?.isNotBlank() == true && AppPrefs.getInstance().keyboardSetting.keyboardSymbol.getValue()) {   // 向上滑动
                    lastEventX = currentX
                    lastEventY = currentY
                    lastEventActionIndex = currentEvent.actionIndex
                    mLongPressKey = true
                    removeMessages()
                    mService?.responseLongKeyEvent(Pair(PopupMenuMode.Text, keyLableSmall))
                    result = true
                } else if (distanceY < 0 && slideDownAction != SlideDownAction.NONE) {   // 向下滑动触发自定义功能
                    lastEventX = currentX
                    lastEventY = currentY
                    lastEventActionIndex = currentEvent.actionIndex
                    mLongPressKey = true
                    removeMessages()
                    mService?.executeSlideDownAction(slideDownAction)
                    result = true
                }
            } else {  // 菜单
                if (isVertical && relDiffY > symbolSlideUp * 2) {   // 向上滑动
                    lastEventX = currentX
                    lastEventY = currentY
                    lastEventActionIndex = currentEvent.actionIndex
                    mLongPressKey = true
                    popupComponent.onGestureEvent(distanceY)
                } else {
                    if(downEvent != null) popupComponent.changeFocus(currentEvent.x - downEvent.x, currentEvent.y - downEvent.y)
                }
            }
        }
        return result
    }

    private fun repeatKey(): Boolean {
        if (mCurrentKey != null && mCurrentKey!!.repeatable()) {
            val key = mCurrentKey!!
            if (key.code == KeyEvent.KEYCODE_DEL && mLongPressKey) {
                // 横向滑向键盘内侧 = 恢复被删除的文字（Undo Delete），其余情况连删。
                // 删除键在右侧时朝左滑；删除键在左侧（乱序17 的左删布局）时朝左会顶到屏幕边缘滑不出去，改为朝右滑。
                val innerDir = if (isDeleteKeyOnLeft(key)) 1f else -1f
                val isHorizontalSwipe = currentDistanceX.absoluteValue >= currentDistanceY.absoluteValue
                if (isHorizontalSwipe && currentDistanceX * innerDir > 10f) {
                    mService?.responseLongKeyEvent(Pair(PopupMenuMode.Revertl, ""))
                } else {
                    flashRepeatGlow()
                    DevicesUtils.tryPlayKeyDown(KeyEvent.KEYCODE_DEL)
                    DevicesUtils.tryVibrate(this)
                    mService?.responseKeyEvent(SoftKey(KeyEvent.KEYCODE_DEL))
                }
            } else {
                DevicesUtils.tryPlayKeyDown(mCurrentKey!!.code)
                DevicesUtils.tryVibrate(this)
                mService?.responseKeyEvent(
                    if (mCurrentKey!!.code == InputModeSwitcher.USER_KEYCODE_CURSOR_DIRECTION) {
                        SoftKey(
                            if (currentDistanceX.absoluteValue >= currentDistanceY.absoluteValue) {
                                if (currentDistanceX > 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                            } else {
                                if (currentDistanceY < 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            }
                        )
                    } else mCurrentKey!!
                )
            }
        }
        return true
    }

    /** 删除键是否落在键盘左半边（乱序17 的左删布局），决定「撤回删除」往哪边滑 */
    private fun isDeleteKeyOnLeft(key: SoftKey): Boolean {
        if (key.mRight <= key.mLeft || width <= 0) return false
        return (key.mLeft + key.mRight) / 2f < width / 2f
    }

    /**
     * 长按连发（连续删除）时让键缝光效跟着一闪一闪：
     * 在删除键中心连续点亮“短命”的光斑，间隔略大于连发间隔，于是像连续点击那样一明一暗。
     */
    private fun flashRepeatGlow() {
        val key = mCurrentKey ?: return
        if (key.mRight <= key.mLeft || key.mBottom <= key.mTop) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastRepeatGlowAt < REPEAT_GLOW_INTERVAL) return
        lastRepeatGlowAt = now
        mService?.flashGlowFrom(
            this,
            (key.mLeft + key.mRight) / 2f,
            (key.mTop + key.mBottom) / 2f,
            REPEAT_GLOW_DURATION
        )
    }

    private fun removeMessages() {
        if (mHandler != null) {
            mHandler!!.removeMessages(MSG_REPEAT)
            mHandler!!.removeMessages(MSG_LONGPRESS)
            mHandler!!.removeMessages(MSG_SHOW_PREVIEW)
        }
    }

    public override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        closing()
    }

    /**
     * 显示短按气泡
     */
    private fun showPreview(key: SoftKey?) {
        val prevKey = mCurrentKey
        mCurrentKey?.onReleased()
        if (prevKey != null) {
            invalidateKey(prevKey)
        }
        if (key != null) {
            key.onPressed()
            showBalloonText(key)
            invalidateKey(key)
        } else {
            popupComponent.dismissPopup()
            invalidateKey()
        }
    }

    /**
     * 隐藏短按气泡
     */
    private fun dismissPreview() {
        if (mLongPressKey) {
            mService?.responseLongKeyEvent(popupComponent.triggerFocused())
            mLongPressKey = false
        }
        mSoftKeyboard?.releaseAllKeys()
        val prevKey = mCurrentKey
        if (prevKey != null) {
            prevKey.onReleased()
            if(mService == null) return
            invalidateKey(prevKey)
        } else {
            invalidateKey()
        }
        popupComponent.dismissPopup()
        lastEventX = -1f
    }

    open fun closing() {
        edgeCursorGesture = false
        edgeCursorMover.cancel()
        removeMessages()
    }

    private fun showBalloonText(key: SoftKey) {
        val keyboardBalloonShow = ThemeManager.prefs.keyboardBalloonShow.getValue()
        if (keyboardBalloonShow && !TextUtils.isEmpty(key.getkeyLabel())) {
            val bounds = Rect(key.mLeft, key.mTop, key.mRight, key.mBottom)
            popupComponent.showPopup(key.getkeyLabel(), bounds)
        }
    }

    protected open fun isSpaceKey(key: SoftKey?): Boolean {
        if (key == null) return false
        return key.code == KeyEvent.KEYCODE_SPACE ||
               key.label == "空格" || key.label == "En" || key.label == "cn" ||
               key.labelSmall == "En" || key.labelSmall == "cn"
    }

    open fun getKeyIndices(x: Int, y: Int): SoftKey? {
        return mSoftKeyboard?.mapToKey(x, y)
    }

    open fun setSoftKeyboard(softSkb: SoftKeyboard) {
        mSoftKeyboard = softSkb
    }

    fun getSoftKeyboard(): SoftKeyboard {
        return mSoftKeyboard!!
    }

    companion object {
        private const val MSG_SHOW_PREVIEW = 1
        private const val MSG_REPEAT = 3
        private const val MSG_LONGPRESS = 4
        private const val REPEAT_INTERVAL = 50L // ~20 keys per second
        private const val FAST_REPEAT_INTERVAL = 25L // 加速删除
        private const val REVERT_REPEAT_INTERVAL = 150L // 下滑持续还原删除历史
        private const val FAST_DELETE_ENTER_DP = 16f // 向下滑动超过该距离进入加速删除
        private const val FAST_DELETE_EXIT_DP = 8f // 手指回抬到该距离内退出加速删除
        private const val REPEAT_START_DELAY = 400L
        private const val REPEAT_GLOW_INTERVAL = 80L // 连发时点亮光斑的最小间隔，保证看得出闪烁
        private const val REPEAT_GLOW_DURATION = 130L // 连发光斑比正常按键更短命
    }
}
