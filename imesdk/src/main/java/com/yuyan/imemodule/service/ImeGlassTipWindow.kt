package com.yuyan.imemodule.service

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.TextView
import androidx.core.view.WindowCompat

/**
 * 键盘上方的磨砂轻提示窗口。
 *
 * 和 [ImeGlassBlurWindow] 同一套做法：它是输入法窗口的 `TYPE_APPLICATION_MEDIA` 子窗口，
 * 自己带 `setBackgroundBlurRadius` 的实时模糊，所以提示本体和模糊就在一个窗口里，
 * 位置由调用方给（键盘上沿往上一点），不会和键盘按键互相覆盖。
 */
internal class ImeGlassTipWindow(
    private val context: Context,
    private val parentDecor: () -> View?
) {

    companion object {
        private const val TAG = "ImeGlassTipWindow"
    }

    private var dialog: Dialog? = null
    private var boundToken: IBinder? = null
    private var label: TextView? = null
    private var pill: GradientDrawable? = null
    private var appliedBlurRadius = -1

    /**
     * 在屏幕坐标系 [bounds] 处显示磨砂提示。
     *
     * @param blurRadiusPx 0 表示不做模糊，只用半透明底
     */
    fun show(
        text: String,
        bounds: Rect,
        textColor: Int,
        fillColor: Int,
        strokeColor: Int,
        blurRadiusPx: Int,
        cornerPx: Float
    ) {
        if (text.isBlank() || bounds.isEmpty) return
        val parent = parentDecor()
        val token = parent?.windowToken
        if (parent == null || !parent.isAttachedToWindow || token == null) {
            hide()
            return
        }
        try {
            val window = obtainWindow(parent, token)
            applyStyle(text, textColor, fillColor, strokeColor, cornerPx)
            applyBounds(window, bounds, cornerPx)
            applyBlur(window, blurRadiusPx)
            if (!dialog!!.isShowing) dialog!!.show()
            // show 之后窗口尺寸才最终确定，再对齐一次
            applyBounds(window, bounds, cornerPx)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Unable to show glass tip", error)
            hide()
        }
    }

    fun hide() {
        val previous = dialog
        dialog = null
        label = null
        pill = null
        boundToken = null
        appliedBlurRadius = -1
        if (previous != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) previous.window?.setBackgroundBlurRadius(0)
            } catch (_: RuntimeException) { }
            try {
                if (previous.isShowing) previous.dismiss()
            } catch (error: RuntimeException) {
                Log.w(TAG, "Unable to dismiss glass tip", error)
            }
        }
    }

    private fun obtainWindow(parent: View, token: IBinder): Window {
        val existing = dialog
        if (existing != null && boundToken == token) return checkNotNull(existing.window)
        hide()
        val windowContext = parent.display?.let(context::createDisplayContext) ?: context
        val child = Dialog(windowContext, android.R.style.Theme_InputMethod)
        child.setCancelable(false)
        child.setCanceledOnTouchOutside(false)
        val window = checkNotNull(child.window)
        window.requestFeature(Window.FEATURE_NO_TITLE)
        window.setBackgroundDrawable(GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
        })
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setDimAmount(0f)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        window.attributes = window.attributes.apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_MEDIA
            this.token = token
            gravity = Gravity.TOP or Gravity.START
            flags = (flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            format = PixelFormat.TRANSLUCENT
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
            setTitle("YuyanImeK glass tip")
        }
        window.decorView.setPadding(0, 0, 0, 0)
        window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val textView = TextView(windowContext).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        window.setContentView(textView)
        label = textView
        dialog = child
        boundToken = token
        return window
    }

    private fun applyStyle(text: String, textColor: Int, fillColor: Int, strokeColor: Int, cornerPx: Float) {
        val textView = label ?: return
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        textView.setTextColor(textColor)
        textView.textSize = 14f
        textView.setPadding(dp(22), dp(14), dp(22), dp(14))
        val background = GradientDrawable().apply {
            this.cornerRadius = cornerPx
            setColor(fillColor)
            if (Color.alpha(strokeColor) != 0) setStroke(dp(1), strokeColor)
        }
        pill = background
        textView.background = background
        textView.text = text
    }

    private fun applyBounds(window: Window, bounds: Rect, cornerPx: Float) {
        window.attributes = window.attributes.apply {
            x = bounds.left
            y = bounds.top
            width = bounds.width()
            height = bounds.height()
        }
        pill?.cornerRadius = cornerPx.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f)
        window.decorView.invalidateOutline()
    }

    private fun applyBlur(window: Window, blurRadiusPx: Int) {
        if (appliedBlurRadius == blurRadiusPx) return
        appliedBlurRadius = blurRadiusPx
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            window.setBackgroundBlurRadius(blurRadiusPx.coerceAtLeast(0))
        } catch (error: RuntimeException) {
            Log.w(TAG, "Background blur rejected for glass tip", error)
        }
    }
}
