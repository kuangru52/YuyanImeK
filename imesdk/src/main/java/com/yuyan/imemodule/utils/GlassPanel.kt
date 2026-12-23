package com.yuyan.imemodule.utils

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.KeyboardBlurStyle

/**
 * 方案弹窗、「已切换到…」轻提示这类键盘内小面板的磨砂玻璃参数。
 *
 * 参数来源与键盘背景模糊完全一致（[KeyboardBlurStyle] / 模糊半径 / 遮罩透明度），
 * 只是面板比整块键盘小，遮罩透明度兜了个下限，保证文字仍然清楚。
 */
object GlassPanel {

    data class Spec(
        /** 背景模糊是否生效（开关打开 + 主题允许 + 系统支持跨窗口模糊） */
        val active: Boolean,
        /** 模糊半径（px），直接交给 [com.yuyan.imemodule.service.ImeGlassBlurWindow] */
        val blurRadiusPx: Int,
        /** 面板遮罩色（带 alpha），用来给面板打底 */
        val maskColor: Int,
        /** 高光描边色（带 alpha），弱于描边更接近磨砂玻璃边缘 */
        val highlightColor: Int
    )

    private const val MIN_MASK_PERCENT = 52

    fun spec(context: Context): Spec {
        val theme = ThemeManager.activeTheme
        val prefs = AppPrefs.getInstance().internal
        val active = prefs.keyboardBlurEnable.getValue() &&
            ThemeManager.isBlurAllowed(theme) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        if (!active) return Spec(false, 0, Color.TRANSPARENT, Color.TRANSPARENT)

        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val radiusDp: Int
        val alphaPercent: Int
        val highlightPercent: Int
        val baseHex: String
        when (prefs.keyboardBlurStyle.getValue()) {
            KeyboardBlurStyle.GLASS -> {
                radiusDp = 45
                alphaPercent = if (night) 30 else 25
                highlightPercent = 40
                baseHex = if (night) "#202025" else "#FFFFFF"
            }
            KeyboardBlurStyle.SOFT_GLASS -> {
                radiusDp = 65
                alphaPercent = if (night) 50 else 45
                highlightPercent = 25
                baseHex = if (night) "#121215" else "#FAFAFC"
            }
            KeyboardBlurStyle.HYPEROS_FROST -> {
                radiusDp = 40
                alphaPercent = if (night) 22 else 18
                highlightPercent = 35
                baseHex = if (night) "#1C1C1E" else "#F5F5F7"
            }
            KeyboardBlurStyle.COLOROS_MATERIAL -> {
                radiusDp = 50
                alphaPercent = if (night) 28 else 22
                highlightPercent = 30
                baseHex = if (night) "#161B22" else "#F0F4F8"
            }
            KeyboardBlurStyle.CUSTOM -> {
                radiusDp = prefs.keyboardBlurRadius.getValue()
                alphaPercent = if (night) prefs.keyboardBlurAlphaDark.getValue() else prefs.keyboardBlurAlphaLight.getValue()
                highlightPercent = if (prefs.keyboardBlurHighlightEnable.getValue()) {
                    prefs.keyboardBlurHighlightAlpha.getValue()
                } else {
                    0
                }
                baseHex = if (night) "#18181C" else "#FFFFFF"
            }
            else -> {
                radiusDp = prefs.keyboardBlurRadius.getValue()
                val alpha = if (night) prefs.keyboardBlurAlphaDark.getValue() else prefs.keyboardBlurAlphaLight.getValue()
                alphaPercent = if (alpha == 60) prefs.keyboardBlurAlpha.getValue() else alpha
                highlightPercent = 0
                baseHex = if (night) "#18181C" else "#FFFFFF"
            }
        }

        val density = context.resources.displayMetrics.density
        val alpha255 = ((alphaPercent.coerceAtLeast(MIN_MASK_PERCENT) / 100f) * 255f).toInt().coerceIn(0, 255)
        val base = Color.parseColor(baseHex)
        val mask = Color.argb(alpha255, Color.red(base), Color.green(base), Color.blue(base))
        val highlightAlpha = ((highlightPercent / 100f) * 255f).toInt().coerceIn(0, 255)
        val lighten = if (night) (highlightAlpha * 0.75f).toInt() else highlightAlpha
        val highlight = Color.argb(lighten, 255, 255, 255)
        return Spec(
            active = true,
            blurRadiusPx = (radiusDp * density).toInt().coerceAtLeast(1),
            maskColor = mask,
            highlightColor = highlight
        )
    }
}
