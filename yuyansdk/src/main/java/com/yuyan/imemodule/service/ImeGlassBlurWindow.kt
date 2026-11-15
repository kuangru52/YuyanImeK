package com.yuyan.imemodule.service

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.utils.DevicesUtils

class ImeGlassBlurWindow(private val context: Context) {

    private var blurDialog: Dialog? = null

    fun updateBlurWindow(anchorView: View, totalHeight: Int, windowToken: IBinder?) {
        try {
            val appPrefs = AppPrefs.getInstance()
            val blurEnable = appPrefs.internal.keyboardBlurEnable.getValue()
            if (!blurEnable || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || windowToken == null || !anchorView.isAttachedToWindow) {
                dismiss()
                return
            }

            val width = anchorView.width
            val height = if (totalHeight > 0) totalHeight else anchorView.height

            if (width <= 0 || height <= 0) {
                dismiss()
                return
            }

            val blurRadiusDp = appPrefs.internal.keyboardBlurRadius.getValue()
            val blurRadiusPx = DevicesUtils.dip2px(blurRadiusDp)
            val blurAlphaPercent = appPrefs.internal.keyboardBlurAlpha.getValue()

            val windowContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                anchorView.display?.let { context.createDisplayContext(it) } ?: context
            } else {
                context
            }

            if (blurDialog == null) {
                // 使用 Theme_Translucent_NoTitleBar 激活系统的 windowIsFloating，使 SurfaceControl 圆角裁切生效
                blurDialog = Dialog(windowContext, android.R.style.Theme_Translucent_NoTitleBar).apply {
                    requestWindowFeature(Window.FEATURE_NO_TITLE)
                    setCancelable(false)
                    setCanceledOnTouchOutside(false)
                    setContentView(View(windowContext))
                    window?.let { w ->
                        w.setFlags(
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        )
                    }
                }
            }

            val dialog = blurDialog ?: return
            val window = dialog.window ?: return

            val radiusDp = appPrefs.internal.windowCornerRadiusDp.getValue()
            val radiusPx = DevicesUtils.dip2px(radiusDp).toFloat()

            // 显式设置 bounds，确保 AOSP ViewRootImpl 内部 getSurfaceCornerRadius() 调用的 getOutline() 能够生成 MODE_ROUND_RECT，
            // 从而触发 ViewRootImpl 向 SurfaceFlinger 提交 SurfaceControl.Transaction.setCornerRadius，将高斯模糊真正裁切为圆角！
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val alpha255 = ((blurAlphaPercent / 100f) * 255).toInt().coerceIn(0, 255)
                setColor(Color.argb(alpha255, 255, 255, 255))
                cornerRadius = radiusPx
                setBounds(0, 0, width, height)
            }
            window.setBackgroundDrawable(drawable)

            val location = IntArray(2)
            anchorView.getLocationOnScreen(location)

            val lp = WindowManager.LayoutParams().apply {
                copyFrom(window.attributes)
                type = WindowManager.LayoutParams.TYPE_APPLICATION_MEDIA
                token = windowToken
                // 根据 anchorView 的屏幕绝对坐标动态对齐，确保单手模式（左手/右手）及悬浮键盘完美跟随
                gravity = Gravity.TOP or Gravity.START
                this.x = location[0]
                this.y = location[1]
                this.width = width
                this.height = height
                flags = flags or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.setBackgroundBlurRadius(blurRadiusPx)
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }

            window.attributes = lp

            if (!dialog.isShowing) {
                try {
                    dialog.show()
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }

            window.decorView.clipToOutline = true
            window.decorView.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    val w = if (view.width > 0) view.width else width
                    val h = if (view.height > 0) view.height else height
                    outline.setRoundRect(0, 0, w, h, radiusPx)
                }
            }
            window.decorView.invalidateOutline()
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    fun dismiss() {
        try {
            if (blurDialog?.isShowing == true) {
                blurDialog?.dismiss()
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            blurDialog = null
        }
    }
}
