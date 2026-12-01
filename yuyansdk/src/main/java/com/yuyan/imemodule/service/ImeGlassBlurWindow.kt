package com.yuyan.imemodule.service

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.WindowCompat
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.function.Consumer

/**
 * CyIME-style live blur child window.
 * The blur is a bounded TYPE_APPLICATION_MEDIA child of the IME window. It does not
 * draw a custom mask/highlight layer and does not change the IME host window's system bars.
 */
internal class ImeGlassBlurWindow(
    private val context: Context,
    private val parentDecor: () -> View?
) {
    companion object {
        private const val TAG = "ImeGlassBlurWindow"
        private val instances = WeakHashMap<ImeGlassBlurWindow, Boolean>()

        fun dismissGlobal() {
            val copy = synchronized(instances) { instances.keys.toList() }
            copy.forEach { it.dispose() }
        }
    }

    private var enabled = false
    private var visible = false
    private var disposed = false
    private var blurRadiusPx = 0
    private var cornerRadiusPx = 0f
    private var region: Rect? = null
    private var dialog: Dialog? = null
    private var background: GradientDrawable? = null
    private var boundToken: IBinder? = null
    private var failedToken: IBinder? = null
    private var appliedRegion: Rect? = null
    private var appliedBlurRadius = -1
    private var appliedCornerRadius = -1f
    private var appliedSamsungBlur = false
    private var observedParent: View? = null
    private var availabilityManager: WindowManager? = null
    private var availabilityListener: Consumer<Boolean>? = null
    private var availabilityGeneration = 0
    private var registeringAvailability = false
    private var availabilityRegistrationFailed = false
    private var blurAvailable = false

    init { synchronized(instances) { instances[this] = true } }

    private val parentAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = refresh()
        override fun onViewDetachedFromWindow(view: View) {
            removeWindow()
            failedToken = null
        }
    }
    private val parentLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }

    fun configure(enabled: Boolean, blurRadiusPx: Int, cornerRadiusPx: Float = 0f) {
        val radius = blurRadiusPx.coerceAtLeast(0)
        val corner = cornerRadiusPx.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        if (this.enabled == enabled && this.blurRadiusPx == radius && this.cornerRadiusPx == corner) return
        if (this.enabled != enabled) failedToken = null
        this.enabled = enabled
        this.blurRadiusPx = radius
        this.cornerRadiusPx = corner
        refresh()
    }

    fun setRegion(bounds: Rect?) {
        val next = bounds?.takeUnless { it.isEmpty }?.let(::Rect)
        if (region == next) return
        region = next
        refresh()
    }

    fun setVisible(visible: Boolean) {
        if (this.visible != visible) failedToken = null
        this.visible = visible
        refresh()
    }

    fun refresh() {
        if (disposed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !enabled || !visible || blurRadiusPx == 0) {
            stopObservingAvailability()
            observeParent(null)
            removeWindow()
            return
        }
        observeAvailability()
        if (!blurAvailable && !SamsungWindowBlur.usableFor(context)) {
            observeParent(null)
            removeWindow()
            return
        }
        val parent = parentDecor()
        observeParent(parent)
        val token = parent?.windowToken
        val bounds = region
        if (parent == null || !parent.isAttachedToWindow || token == null || bounds == null) {
            removeWindow()
            return
        }
        if (token == failedToken) return
        if (dialog != null && boundToken != token) removeWindow()
        try {
            val current = dialog ?: createWindow(parent, token).also {
                dialog = it
                boundToken = token
            }
            updateWindow(current.window ?: return, bounds)
            if (!current.isShowing) current.show()
        } catch (error: RuntimeException) {
            failedToken = token
            removeWindow()
            Log.w(TAG, "CyIME-style blur child unavailable", error)
        }
    }

    fun dismiss() {
        setVisible(false)
    }

    fun dispose() {
        disposed = true
        visible = false
        stopObservingAvailability()
        observeParent(null)
        removeWindow()
        synchronized(instances) { instances.remove(this) }
    }

    private fun observeAvailability() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || availabilityListener != null || availabilityRegistrationFailed) return
        registeringAvailability = true
        try {
            val manager = checkNotNull(context.getSystemService(WindowManager::class.java))
            val generation = ++availabilityGeneration
            val listener = Consumer<Boolean> { available ->
                if (generation != availabilityGeneration || disposed) return@Consumer
                val changed = blurAvailable != available
                blurAvailable = available
                if (available && changed) failedToken = null
                if (changed && !registeringAvailability) refresh()
            }
            availabilityManager = manager
            availabilityListener = listener
            blurAvailable = manager.isCrossWindowBlurEnabled
            manager.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
        } catch (error: RuntimeException) {
            stopObservingAvailability()
            availabilityRegistrationFailed = true
            Log.w(TAG, "Unable to observe cross-window blur availability", error)
        } finally {
            registeringAvailability = false
        }
    }

    private fun stopObservingAvailability() {
        val manager = availabilityManager
        val listener = availabilityListener
        availabilityManager = null
        availabilityListener = null
        availabilityGeneration++
        blurAvailable = false
        availabilityRegistrationFailed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && manager != null && listener != null) {
            try { manager.removeCrossWindowBlurEnabledListener(listener) }
            catch (error: RuntimeException) { Log.w(TAG, "Unable to remove blur listener", error) }
        }
    }

    private fun observeParent(parent: View?) {
        if (observedParent === parent) return
        observedParent?.removeOnAttachStateChangeListener(parentAttachListener)
        observedParent?.removeOnLayoutChangeListener(parentLayoutListener)
        observedParent = parent
        parent?.addOnAttachStateChangeListener(parentAttachListener)
        parent?.addOnLayoutChangeListener(parentLayoutListener)
    }

    private fun createWindow(parent: View, token: IBinder): Dialog {
        val windowContext = parent.display?.let(context::createDisplayContext) ?: context
        val child = Dialog(windowContext, android.R.style.Theme_InputMethod)
        child.setCancelable(false)
        child.setCanceledOnTouchOutside(false)
        val window = checkNotNull(child.window)
        window.requestFeature(Window.FEATURE_NO_TITLE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
        }
        window.setBackgroundDrawable(background)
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
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) and
                (WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN).inv()
            format = PixelFormat.TRANSLUCENT
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
            setTitle("YuyanImeK CyIME-style keyboard blur")
        }
        window.decorView.setPadding(0, 0, 0, 0)
        window.decorView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        window.setContentView(View(windowContext))
        window.setWindowAnimations(0)
        return child
    }

    private fun updateWindow(window: Window, bounds: Rect) {
        if (appliedRegion != bounds) {
            window.attributes = window.attributes.apply {
                x = bounds.left
                y = bounds.top
                width = bounds.width()
                height = bounds.height()
            }
            appliedRegion = Rect(bounds)
        }
        val corner = cornerRadiusPx.coerceAtMost(minOf(bounds.width(), bounds.height()) / 2f)
        val cornerChanged = appliedCornerRadius != corner
        if (cornerChanged) {
            background?.cornerRadius = corner
            window.decorView.invalidateOutline()
            appliedCornerRadius = corner
        }
        val useSamsung = !blurAvailable && SamsungWindowBlur.usableFor(context)
        if (appliedBlurRadius != blurRadiusPx || appliedSamsungBlur != useSamsung ||
            (useSamsung && cornerChanged)) {
            if (useSamsung) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.setBackgroundBlurRadius(0)
                }
                check(SamsungWindowBlur.apply(window.decorView, blurRadiusPx, corner)) {
                    "One UI window blur rejected"
                }
            } else {
                if (appliedSamsungBlur) SamsungWindowBlur.clear(window.decorView)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.setBackgroundBlurRadius(blurRadiusPx)
                }
            }
            appliedSamsungBlur = useSamsung
            appliedBlurRadius = blurRadiusPx
        }
    }

    private fun removeWindow() {
        val previous = dialog
        dialog = null
        background = null
        boundToken = null
        appliedRegion = null
        appliedBlurRadius = -1
        appliedCornerRadius = -1f
        val clearSamsungBlur = appliedSamsungBlur
        appliedSamsungBlur = false
        if (previous != null) {
            if (clearSamsungBlur) previous.window?.decorView?.let(SamsungWindowBlur::clear)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    previous.window?.setBackgroundBlurRadius(0)
                }
            } catch (_: RuntimeException) { }
            try { previous.dismiss() } catch (error: RuntimeException) { Log.w(TAG, "Unable to dismiss blur child", error) }
        }
    }
}


/** CyIME's optional One UI live-blur fallback, adapted without its app-specific platform layer. */
private object SamsungWindowBlur {
    private data class Api(
        val builder: Constructor<*>, val mode: Int,
        val radius: Method, val color: Method, val corners: Method,
        val build: Method, val apply: Method
    )

    private val api: Api? by lazy {
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true) || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null
        else runCatching {
            val info = Class.forName("android.view.SemBlurInfo")
            val builder = Class.forName("android.view.SemBlurInfo\$Builder")
            fun Class<*>.method(name: String, vararg types: Class<*>): Method =
                runCatching { getMethod(name, *types) }.getOrElse { getMethod("hidden_$name", *types) }
            Api(
                builder.getConstructor(Int::class.javaPrimitiveType),
                info.getField("BLUR_MODE_WINDOW").getInt(null),
                builder.method("setRadius", Int::class.javaPrimitiveType!!),
                builder.method("setBackgroundColor", Int::class.javaPrimitiveType!!),
                builder.method("setBackgroundCornerRadius", Float::class.javaPrimitiveType!!),
                builder.method("build"), View::class.java.method("semSetBlurInfo", info)
            )
        }.getOrNull()
    }

    fun usableFor(context: Context): Boolean = api != null &&
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true

    fun apply(view: View, radiusPx: Int, cornerRadiusPx: Float): Boolean {
        val methods = api ?: return false
        return runCatching {
            val builder = methods.builder.newInstance(methods.mode)
            methods.radius.invoke(builder, radiusPx.coerceAtLeast(0))
            methods.color.invoke(builder, Color.TRANSPARENT)
            methods.corners.invoke(builder, cornerRadiusPx)
            methods.apply.invoke(view, methods.build.invoke(builder))
        }.isSuccess
    }

    fun clear(view: View) {
        val methods = api ?: return
        runCatching { methods.apply.invoke(view, null) }
    }
}
