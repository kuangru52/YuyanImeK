package com.yuyan.imemodule.data.theme.bds

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import android.util.LruCache
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.manager.InputModeSwitcher
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard

/**
 * 百度皮肤视觉层：面板背景 + 匹配到的键帽图。
 *
 * 按键的位置/尺寸来自本输入法的 SoftKey，不使用百度布局的 VIEW_RECT。
 * 键帽图里的文字由 [BdsSkinApplier] 判断是否需要抑制系统文字。
 */
object BdsSkinRenderer {

    private val imageCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** 擦掉中心烘焙文字后的通用键帽底框。 */
    private val contentCache = HashMap<String, Rect>()
    private val glyphBoxCache = HashMap<String, Rect>()

    private val clearedCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun drawKeyboard(
        canvas: Canvas,
        width: Int,
        height: Int,
        keyboard: SoftKeyboard,
        variant: BdsVariant,
        theme: Theme,
        includePanel: Boolean = true,
    ) {
        // 整张输入法卡片已经铺了同一张面板图时，按键层不再重复铺一次，
        // 否则工具栏下方会出现第二张缩放后的面板，接缝明显。
        if (includePanel) drawPanel(canvas, width, height, variant, theme)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        keyboard.mKeyRows.forEach { row ->
            row.forEach { key ->
                if (key.bdsBackStyle >= 0) {
                    if (key.bdsClearGlyph) {
                        drawClearedKeyCap(canvas, key, variant, theme, paint)
                    } else {
                        drawKeyCap(canvas, key, variant, theme, paint)
                    }
                }
            }
        }
    }

    /**
     * 取面板图靠近底部的颜色，供底部导航栏区域补齐底色。
     * 键盘画布只到按键区下沿，系统导航条那一条通常由外层 Holder 承担；
     * 百度皮肤如果继续透明，就会露出黑色系统底，形成“没有贴到底”的断层。
     */
    fun panelBottomColor(variant: BdsVariant, theme: Theme): Int =
        panelColorAt(variant, theme, 0.92f)
    /** 取面板图裁切后的完整位图，供整张输入法卡片作为统一背景。 */
    fun panelBitmap(variant: BdsVariant): Bitmap? {
        val style = variant.style(variant.panelBackStyle) ?: return null
        val ref = style.nmImg ?: return null
        val full = bitmap(ref.name, variant) ?: return null
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return null
        val left = tile.x.coerceIn(0, full.width - 1)
        val top = tile.y.coerceIn(0, full.height - 1)
        val w = tile.w.coerceIn(1, full.width - left)
        val h = tile.h.coerceIn(1, full.height - top)
        return runCatching { Bitmap.createBitmap(full, left, top, w, h) }.getOrNull()
    }


    /** 按面板图高度的 0..1 位置取样，给底部安全边距做同色延伸。 */
    fun panelColorAt(variant: BdsVariant, theme: Theme, fraction: Float): Int {
        val style = variant.style(variant.panelBackStyle)
        val ref = style?.nmImg
        val fallback = style?.nmColor ?: theme.keyboardColor
        if (ref == null) return fallback
        val bmp = bitmap(ref.name, variant) ?: return fallback
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return fallback
        val x = (tile.x + tile.w / 2).coerceIn(tile.x, (tile.x + tile.w - 1).coerceAtLeast(tile.x))
        val y = (tile.y + (tile.h * fraction.coerceIn(0f, 1f)).toInt())
            .coerceIn(tile.y, (tile.y + tile.h - 1).coerceAtLeast(tile.y))
        if (x >= bmp.width || y >= bmp.height) return fallback
        val c = bmp.getPixel(x, y)
        return if (Color.alpha(c) < 128) fallback else (c or 0xFF000000.toInt())
    }

    fun drawPanel(canvas: Canvas, width: Int, height: Int, variant: BdsVariant, theme: Theme) {
        val dst = Rect(0, 0, width, height)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val style = variant.style(variant.panelBackStyle)
        if (!drawStyle(canvas, dst, style, variant, paint)) {
            paint.color = theme.keyboardColor
            canvas.drawRect(dst, paint)
        }
    }

    private fun drawKeyCap(
        canvas: Canvas,
        key: SoftKey,
        variant: BdsVariant,
        theme: Theme,
        paint: Paint,
    ) {
        val dst = Rect(key.mLeft, key.mTop, key.mRight, key.mBottom)
        if (dst.width() <= 0 || dst.height() <= 0) return
        val style = variant.style(key.bdsBackStyle)
        val img = style?.nmImg
        if (img != null) {
            val special = key.bdsBackCropWidth >= 1f && (
                key.code == KeyEvent.KEYCODE_SPACE ||
                    key.code == KeyEvent.KEYCODE_ENTER ||
                    key.code == KeyEvent.KEYCODE_DEL ||
                    key.code == KeyEvent.KEYCODE_COMMA ||
                    key.code == InputModeSwitcher.USER_KEYCODE_LEFT_COMMA ||
                    img.name.equals("aj", ignoreCase = true)
                )
            val drawn = if (special) {
                drawImageRef9(canvas, dst, img, variant, paint)
            } else {
                drawImageRef(canvas, dst, img, variant, paint,
                    key.bdsBackCropLeft, key.bdsBackCropWidth)
            }
            if (!drawn) {
                paint.color = theme.keyBackgroundColor
                canvas.drawRect(dst, paint)
                return
            }
        } else if (!drawStyle(canvas, dst, style, variant, paint)) {
            paint.color = theme.keyBackgroundColor
            canvas.drawRect(dst, paint)
            return
        }
        if (key.pressed) {
            val hl = style?.hlImg
            val sameImage = style?.nmImg != null && hl != null &&
                style.nmImg.name.equals(hl.name, true) && style.nmImg.tile == hl.tile
            if (hl != null && !sameImage) {
                drawImageRef(canvas, dst, hl, variant, paint)
            } else {
                paint.color = 0x33000000
                canvas.drawRect(dst, paint)
            }
        }
        drawForeStyles(canvas, dst, key, variant, theme, paint)
    }

    /**
     * 多字母键（HP/SH/oXv）与带符号字母键（Q~）：
     * 使用百度单字母 FORE 烘焙图按顺序拼装展示，如果包含 ~ 等非字母符号则紧随其后绘制。
     */
    private fun drawCompositeLetters(
        canvas: Canvas,
        key: SoftKey,
        variant: BdsVariant,
        paint: Paint,
    ) {
        val cap = contentRect(key.bdsBackStyle, variant,
            Rect(key.mLeft, key.mTop, key.mRight, key.mBottom))
        val glyphs = key.bdsLetterFores.mapNotNull { id ->
            val ref = variant.style(id)?.nmImg ?: return@mapNotNull null
            val bmp = bitmap(ref.name, variant) ?: return@mapNotNull null
            val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return@mapNotNull null
            val box = glyphAlphaBox(ref, bmp, tile)
            if (box.width() <= 0 || box.height() <= 0) return@mapNotNull null
            Triple(ref, bmp, box)
        }
        if (glyphs.isEmpty()) return

        // 检查 key.label 中是否有字母之外的附加符号（如 Q~ 中的 ~）
        val rawLabel = key.label.trim()
        val extraSymbol = rawLabel.filter { !it.isLetter() && !it.isWhitespace() }

        var h = cap.height() * (if (glyphs.size == 1 && extraSymbol.isEmpty()) 0.55f else 0.52f)
        var gap = cap.width() * 0.02f

        // 计算烘焙字母的总宽度
        var visibleW = 0f
        glyphs.forEach { visibleW += h * it.third.width() / it.third.height().toFloat() }
        visibleW += gap * (glyphs.size - 1)

        // 如果有附加符号，计算其绘制宽度
        var symbolWidth = 0f
        val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = h * 0.7f
            typeface = Typeface.DEFAULT_BOLD
        }
        if (extraSymbol.isNotEmpty()) {
            symbolWidth = symbolPaint.measureText(extraSymbol) + gap
        }

        val totalW = visibleW + symbolWidth
        val maxW = cap.width() * 0.90f
        if (totalW > maxW) {
            val k = maxW / totalW
            h *= k
            gap *= k
            if (extraSymbol.isNotEmpty()) {
                symbolPaint.textSize = h * 0.7f
                symbolWidth = symbolPaint.measureText(extraSymbol) + gap
            }
            visibleW = 0f
            glyphs.forEach { visibleW += h * it.third.width() / it.third.height().toFloat() }
            visibleW += gap * (glyphs.size - 1)
        }

        var left = cap.centerX() - (visibleW + symbolWidth) / 2f
        val top = cap.centerY() - h / 2f

        // 1. 绘制烘焙字母
        glyphs.forEach { (_, bmp, box) ->
            val gw = h * box.width() / box.height().toFloat()
            canvas.drawBitmap(bmp, box, Rect(
                left.toInt(), top.toInt(),
                (left + gw).toInt(), (top + h).toInt()
            ), paint)
            left += gw + gap
        }

        // 2. 绘制附加符号（如 ~）
        if (extraSymbol.isNotEmpty()) {
            symbolPaint.colorFilter = null
            symbolPaint.alpha = 255
            symbolPaint.color = paint.color.takeIf { it != 0 } ?: 0xFF000000.toInt()
            symbolPaint.textAlign = Paint.Align.LEFT
            val fontMetrics = symbolPaint.fontMetrics
            val symbolY = cap.centerY() - (fontMetrics.ascent + fontMetrics.descent) / 2f
            canvas.drawText(extraSymbol, left, symbolY, symbolPaint)
        }
    }

    /** FORE 图的真实字母边界，避免透明边距把拼字缩得很小。 */
    private fun glyphAlphaBox(ref: BdsImageRef, bmp: Bitmap, tile: BdsRect): Rect {
        val key = "${ref.name}:${ref.tile}:${tile.x},${tile.y},${tile.w},${tile.h}"
        return glyphBoxCache.getOrPut(key) {
            val left = tile.x.coerceIn(0, bmp.width - 1)
            val top = tile.y.coerceIn(0, bmp.height - 1)
            val right = (tile.x + tile.w).coerceIn(left + 1, bmp.width)
            val bottom = (tile.y + tile.h).coerceIn(top + 1, bmp.height)
            var l = right
            var t = bottom
            var r = left
            var b = top
            for (y in top until bottom) {
                for (x in left until right) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 20) {
                        if (x < l) l = x
                        if (x > r) r = x
                        if (y < t) t = y
                        if (y > b) b = y
                    }
                }
            }
            if (r <= l || b <= t) Rect(left, top, right, bottom)
            else Rect(l, t, r + 1, b + 1)
        }
    }

    /** 画百度 FORE_STYLE 里的字母、符号、数字前景图。 */
    private fun drawForeStyles(
        canvas: Canvas,
        dst: Rect,
        key: SoftKey,
        variant: BdsVariant,
        theme: Theme,
        paint: Paint,
    ) {
        if (key.bdsLetterFores.isNotEmpty()) {
            drawCompositeLetters(canvas, key, variant, paint)
        }
        key.bdsForeStyles.forEachIndexed { index, id ->
            // 第二张及以后是百度自带的小符号；本输入法的小符号可能和它不同，
            // 统一不画，改用下面 bdsSmallText 里的本输入法符号。
            if (index > 0) return@forEachIndexed
            val ref = variant.style(id)?.nmImg ?: return@forEachIndexed
            if (ref.name.equals("blank", ignoreCase = true)) return@forEachIndexed
            if (variant.imagePath(ref.name) == null) return@forEachIndexed
            val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return@forEachIndexed
            val w = tile.w
            val h = tile.h
            val left: Int
            val top: Int
            if (index == 0 && key.bdsForeTopRight) {
                // 百度回车的“确认 SEND”贴在键帽右上角。
                left = dst.right - w - dst.width() * 4 / 100
                top = dst.top + dst.height() * 4 / 100
            } else if (index == 0) {
                // 第一个前景图是主字母，按原始像素大小居中。
                left = dst.centerX() - w / 2
                top = dst.centerY() - h / 2
            } else {
                // 后面的小符号/数字贴左上角，和百度 26 键的排布一致。
                left = dst.left + dst.width() * 2 / 100
                top = dst.top + dst.height() * 3 / 100
            }
            drawImageRef(canvas, Rect(left, top, left + w, top + h), ref, variant, paint)
        }
        val cap = contentRect(key.bdsBackStyle, variant, dst)
        val small = key.bdsSmallText
        if (small.isNotEmpty()) {
            paint.colorFilter = null
            paint.alpha = 255
            paint.color = theme.keySmallSymbolColor
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = (cap.height() * 0.21f).coerceAtLeast(14f)
            paint.isFakeBoldText = false
            canvas.drawText(small, cap.centerX(),
                cap.top + cap.height() * 0.025f + paint.textSize, paint)
        }
        val mnemonic = key.bdsMnemonic
        if (mnemonic.isNotEmpty()) {
            paint.colorFilter = null
            paint.alpha = 255
            paint.color = theme.keySmallSymbolColor
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = (cap.height() * 0.19f).coerceAtLeast(13f)
            paint.isFakeBoldText = false
            canvas.drawText(mnemonic, cap.centerX(),
                cap.bottom - cap.height() * 0.015f - paint.fontMetrics.descent, paint)
        }
    }

    /** FORE_STYLE 里的图是否真的有像素；百度大量皮肤用小符号图做占位空白。 */
    fun hasVisiblePixels(variant: BdsVariant, ref: BdsImageRef?): Boolean {
        ref ?: return false
        if (ref.name.equals("blank", ignoreCase = true)) return false
        val path = variant.imagePath(ref.name) ?: return false
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return false
        val bmp = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inScaled = false })
        }.getOrNull() ?: return false
        return try {
            val x0 = tile.x.coerceIn(0, bmp.width - 1)
            val y0 = tile.y.coerceIn(0, bmp.height - 1)
            val x1 = tile.right.coerceIn(1, bmp.width)
            val y1 = tile.bottom.coerceIn(1, bmp.height)
            var seen = false
            var y = y0
            while (y < y1 && !seen) {
                var x = x0
                while (x < x1) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 12) { seen = true; break }
                    x += 2
                }
                y += 2
            }
            seen
        } finally {
            bmp.recycle()
        }
    }


    /** 键帽图里真正不透明的白色键面范围，供文字/韵母定位，避免画到透明边距外。 */
    fun contentRect(styleId: Int, variant: BdsVariant, dst: Rect): RectF {
        val style = variant.style(styleId) ?: return RectF(dst)
        val bmp = clearedBitmap(style, variant) ?: return RectF(dst)
        val key = "${style.id}:${style.nmImg?.name}:${style.nmImg?.tile}"
        val box = contentCache.getOrPut(key) {
            var l = bmp.width
            var t = bmp.height
            var r = 0
            var b = 0
            for (y in 0 until bmp.height step 2) {
                for (x in 0 until bmp.width step 2) {
                    if (Color.alpha(bmp.getPixel(x, y)) > 12) {
                        if (x < l) l = x
                        if (x > r) r = x
                        if (y < t) t = y
                        if (y > b) b = y
                    }
                }
            }
            if (r <= l || b <= t) Rect(0, 0, bmp.width, bmp.height)
            else Rect(l, t, r + 1, b + 1)
        }
        val sx = dst.width().toFloat() / bmp.width
        val sy = dst.height().toFloat() / bmp.height
        // 可见键面按 dst 中心对称摆放。alpha 边界会被右下阴影拉偏，
        // 直接用它当文字中心会让字母整体偏左上。
        val w = (box.width() * sx).coerceAtMost(dst.width().toFloat())
        val h = (box.height() * sy).coerceAtMost(dst.height().toFloat())
        val cx = dst.centerX().toFloat()
        val cy = dst.centerY().toFloat()
        return RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /**
     * 给键盘外的快捷符号栏画一张和字母键同款的键帽底图。
     * 用九宫格拉伸，避免把圆角和阴影横向拉扁。
     */
    fun drawCapBackground(
        canvas: Canvas,
        dst: Rect,
        styleId: Int,
        variant: BdsVariant,
        theme: Theme,
        centerSquare: Boolean = false,
    ) {
        if (dst.width() <= 0 || dst.height() <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = true
        }
        val style = variant.style(styleId)
        val cleared = clearedBitmap(style, variant)
        if (cleared == null) {
            paint.color = theme.keyBackgroundColor
            canvas.drawRect(dst, paint)
            return
        }
        val target = if (centerSquare) {
            val size = minOf(dst.width(), dst.height())
            val left = dst.centerX() - size / 2
            val top = dst.centerY() - size / 2
            Rect(left, top, left + size, top + size)
        } else dst
        // 空白键帽不需要擦字，直接保留原始高光/内阴影。
        if (style?.nmImg != null && !hasBakedGlyph(variant, style)) {
            drawImageRef9(canvas, target, style.nmImg, variant, paint)
        } else {
            drawBitmap9(canvas, cleared, target, paint)
        }
    }

    private fun drawBitmap9(
        canvas: Canvas,
        bmp: Bitmap,
        dst: Rect,
        paint: Paint,
        base: Rect = Rect(0, 0, bmp.width, bmp.height),
        insets: Rect? = null,
    ) {
        val (sxLeft, syTop, sxRight, syBottom) = if (insets != null) {
            val l = insets.left.coerceIn(1, (base.width() / 2 - 1).coerceAtLeast(1))
            val t = insets.top.coerceIn(1, (base.height() / 2 - 1).coerceAtLeast(1))
            val r = insets.right.coerceIn(1, (base.width() / 2 - 1).coerceAtLeast(1))
            val b = insets.bottom.coerceIn(1, (base.height() / 2 - 1).coerceAtLeast(1))
            intArrayOf(l, t, r, b)
        } else {
            val defX = (base.width() * 0.20f).toInt().coerceIn(1, (base.width() / 2 - 1).coerceAtLeast(1))
            val defY = (base.height() * 0.20f).toInt().coerceIn(1, (base.height() / 2 - 1).coerceAtLeast(1))
            intArrayOf(defX, defY, defX, defY)
        }

        // 智能 9-Patch 边距计算：按键四角的圆角/阴影尺寸在绘制目标点时保持固定（上限为目标宽高的 1/3），
        // 绝不随键高或键宽的放大而纵向/横向按比例无限膨胀，保证长条按键（如侧边符号栏底板）与回车键、
        // 字母键的圆角弧度完全一致，彻底解决长条按键变形为“橄榄球/椭圆形”的问题！
        val dxLeft = sxLeft.coerceIn(1, (dst.width() / 3).coerceAtLeast(1))
        val dxRight = sxRight.coerceIn(1, (dst.width() / 3).coerceAtLeast(1))
        val dyTop = syTop.coerceIn(1, (dst.height() / 3).coerceAtLeast(1))
        val dyBottom = syBottom.coerceIn(1, (dst.height() / 3).coerceAtLeast(1))

        // 四角保持固定圆角弧度，中间区域平滑拉伸
        val xs = intArrayOf(base.left, base.left + sxLeft, base.right - sxRight, base.right)
        val ys = intArrayOf(base.top, base.top + syTop, base.bottom - syBottom, base.bottom)
        val xd = intArrayOf(dst.left, dst.left + dxLeft, dst.right - dxRight, dst.right)
        val yd = intArrayOf(dst.top, dst.top + dyTop, dst.bottom - dyBottom, dst.bottom)
        for (row in 0..2) {
            for (col in 0..2) {
                val src = Rect(xs[col], ys[row], xs[col + 1], ys[row + 1])
                val out = Rect(xd[col], yd[row], xd[col + 1], yd[row + 1])
                if (src.width() > 0 && src.height() > 0 && out.width() > 0 && out.height() > 0) {
                    canvas.drawBitmap(bmp, src, out, paint)
                }
            }
        }
    }

    private fun drawClearedKeyCap(
        canvas: Canvas,
        key: SoftKey,
        variant: BdsVariant,
        theme: Theme,
        paint: Paint,
    ) {
        val dst = Rect(key.mLeft, key.mTop, key.mRight, key.mBottom)
        if (dst.width() <= 0 || dst.height() <= 0) return
        val style = variant.style(key.bdsBackStyle)
        val cleared = clearedBitmap(style, variant)
        if (cleared == null) {
            paint.color = theme.keyBackgroundColor
            canvas.drawRect(dst, paint)
            return
        }
        // 回车键保留主题强调色，否则白底 + 白箭头会看不见。
        if (key.code == KeyEvent.KEYCODE_ENTER) {
            paint.colorFilter = PorterDuffColorFilter(theme.accentKeyBackgroundColor, PorterDuff.Mode.MULTIPLY)
        }
        canvas.drawBitmap(cleared, Rect(0, 0, cleared.width, cleared.height), dst, paint)
        paint.colorFilter = null
        if (key.pressed) {
            paint.color = 0x33000000
            canvas.drawRect(dst, paint)
        }
    }

    private fun clearedBitmap(style: BdsStyle?, variant: BdsVariant): Bitmap? {
        val ref = style?.nmImg ?: return null
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source ?: return null
        val cacheKey = "clear:${ref.name}:${ref.tile}:${tile.x},${tile.y},${tile.w},${tile.h}"
        clearedCache.get(cacheKey)?.let { return it }

        val full = bitmap(ref.name, variant) ?: return null
        val left = tile.x.coerceIn(0, full.width - 1)
        val top = tile.y.coerceIn(0, full.height - 1)
        val width = tile.w.coerceIn(1, full.width - left)
        val height = tile.h.coerceIn(1, full.height - top)
        if (width < 20 || height < 20) return null

        val base = Bitmap.createBitmap(full, left, top, width, height)
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val bg = full.getPixel(left + width / 10, top + height / 10)
        val bgR = Color.red(bg)
        val bgG = Color.green(bg)
        val bgB = Color.blue(bg)
        // 逐像素擦掉烘焙文字：只保留最外圈 2% 的圆角和阴影，
        // 内部凡是和底色差异大的像素都填回底色。
        val x0 = width * 4 / 100
        val x1 = width * 96 / 100
        val y0 = height * 4 / 100
        val y1 = height * 96 / 100
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val color = out.getPixel(x, y)
                val diff = kotlin.math.abs(Color.red(color) - bgR) +
                    kotlin.math.abs(Color.green(color) - bgG) +
                    kotlin.math.abs(Color.blue(color) - bgB)
                if (diff > 45) out.setPixel(x, y, bg)
            }
        }
        clearedCache.put(cacheKey, out)
        return out
    }

    private fun drawStyle(
        canvas: Canvas,
        dst: Rect,
        style: BdsStyle?,
        variant: BdsVariant,
        paint: Paint,
    ): Boolean {
        if (style == null) return false
        if (style.nmImg != null) {
            return drawImageRef(canvas, dst, style.nmImg, variant, paint)
        }
        if (style.nmColor != null) {
            paint.color = style.nmColor
            canvas.drawRect(dst, paint)
            return true
        }
        return false
    }

    private fun drawImageRef(
        canvas: Canvas,
        dst: Rect,
        ref: BdsImageRef,
        variant: BdsVariant,
        paint: Paint,
        cropLeft: Float = 0f,
        cropWidth: Float = 1f,
    ): Boolean {
        val bitmap = bitmap(ref.name, variant) ?: return false
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source
        val src = if (tile != null) {
            Rect(
                tile.x.coerceIn(0, bitmap.width - 1),
                tile.y.coerceIn(0, bitmap.height - 1),
                tile.right.coerceIn(1, bitmap.width),
                tile.bottom.coerceIn(1, bitmap.height),
            )
        } else {
            Rect(0, 0, bitmap.width, bitmap.height)
        }
        if (src.width() <= 0 || src.height() <= 0) return false
        if (cropWidth < 1f) {
            val w = (src.width() * cropWidth.coerceIn(0.1f, 1f)).toInt()
            val l = src.left + (src.width() * cropLeft.coerceIn(0f, 1f - cropWidth.coerceIn(0.1f, 1f))).toInt()
            src.set(l, src.top, (l + w).coerceAtMost(src.right), src.bottom)
        }
        if (src.width() <= 0) return false
        paint.alpha = 255
        paint.colorFilter = null
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        canvas.drawBitmap(bitmap, src, dst, paint)
        return true
    }

    private fun drawImageRef9(
        canvas: Canvas,
        dst: Rect,
        ref: BdsImageRef,
        variant: BdsVariant,
        paint: Paint,
    ): Boolean {
        val bitmap = bitmap(ref.name, variant) ?: return false
        val tileImg = variant.tile(ref.name)?.image(ref.tile)
        val tile = tileImg?.source
        val inner = tileImg?.inner

        val src = if (tile != null) {
            Rect(
                tile.x.coerceIn(0, bitmap.width - 1),
                tile.y.coerceIn(0, bitmap.height - 1),
                tile.right.coerceIn(1, bitmap.width),
                tile.bottom.coerceIn(1, bitmap.height),
            )
        } else {
            Rect(0, 0, bitmap.width, bitmap.height)
        }
        if (src.width() <= 0 || src.height() <= 0) return false

        val insets = if (tile != null && inner != null && inner.w > 0 && inner.h > 0 &&
            (inner.x > tile.x || inner.y > tile.y || inner.right < tile.right || inner.bottom < tile.bottom)) {
            val l = (inner.x - tile.x).coerceAtLeast(1)
            val t = (inner.y - tile.y).coerceAtLeast(1)
            val r = (tile.right - inner.right).coerceAtLeast(1)
            val b = (tile.bottom - inner.bottom).coerceAtLeast(1)
            Rect(l, t, r, b)
        } else null

        paint.alpha = 255
        paint.colorFilter = null
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        drawBitmap9(canvas, bitmap, dst, paint, src, insets)
        return true
    }

    /**
     * 判断一张键帽图内部是否烘焙了文字/图标。
     *
     * 取图像中心 25%..75% 区域逐像素采样，和左上角底色比较亮度差；
     * 差异像素占比超过 2.5% 就认为有字。
     * 阈值不能定太高：像 l、i、1 这类细字母在中心区域只占 4%~6%。
     */
    fun hasBakedGlyph(variant: BdsVariant, style: BdsStyle?): Boolean {
        val id = style?.id ?: return false
        variant.bakedStyleCache[id]?.let { return it }
        val ref = style.nmImg ?: return false
        val bitmap = bitmap(ref.name, variant) ?: return false
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source
        if (tile == null) {
            variant.bakedStyleCache[id] = true
            return true
        }

        val left = tile.x.coerceIn(0, bitmap.width - 1)
        val top = tile.y.coerceIn(0, bitmap.height - 1)
        val width = tile.w.coerceIn(1, bitmap.width - left)
        val height = tile.h.coerceIn(1, bitmap.height - top)
        if (width < 20 || height < 20) {
            variant.bakedStyleCache[id] = false
            return false
        }

        val bg = bitmap.getPixel(left + width / 10, top + height / 10)
        val bgLum = luminance(bg)
        var ink = 0
        var total = 0
        val step = (minOf(width, height) / 40).coerceAtLeast(2)
        val startX = left + width * 25 / 100
        val endX = left + width * 75 / 100
        val startY = top + height * 25 / 100
        val endY = top + height * 75 / 100
        var y = startY
        while (y < endY) {
            var x = startX
            while (x < endX) {
                if (x < bitmap.width && y < bitmap.height) {
                    total++
                    val lum = luminance(bitmap.getPixel(x, y))
                    if (kotlin.math.abs(lum - bgLum) > 0.13f) ink++
                }
                x += step
            }
            y += step
        }
        val baked = total > 0 && ink.toFloat() / total > 0.025f
        variant.bakedStyleCache[id] = baked
        return baked
    }

    private fun luminance(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private fun bitmap(name: String, variant: BdsVariant): Bitmap? {
        val path = variant.imagePath(name) ?: return null
        imageCache.get(path)?.let { return it }
        val bitmap = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }.getOrNull() ?: return null
        imageCache.put(path, bitmap)
        return bitmap
    }
}


/** 快捷符号栏用的键帽 Drawable。 */
class BdsCapDrawable(
    private val variant: BdsVariant,
    private val styleId: Int,
    private val theme: Theme,
    private val centerSquare: Boolean = false,
) : Drawable() {
    override fun draw(canvas: Canvas) {
        BdsSkinRenderer.drawCapBackground(canvas, bounds, styleId, variant, theme, centerSquare)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
