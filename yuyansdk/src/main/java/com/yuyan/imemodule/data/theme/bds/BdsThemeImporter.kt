package com.yuyan.imemodule.data.theme.bds

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.OpenableColumns
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeFilesManager
import com.yuyan.imemodule.data.theme.ThemePreset
import java.io.File

/**
 * 把 .bds 导入成现有 Theme.Custom，并把皮肤资源放到主题目录下的 skin/。
 *
 * 颜色字段只是给候选栏、弹窗、设置页做兜底；真正的键盘外观由 BdsSkinRenderer
 * 读取 skin/ 里的图片、CSS、TIL 和布局文件来画。
 */
object BdsThemeImporter {

    fun import(context: Context, uri: Uri): Theme.Custom? {
        val tempFile = File(context.cacheDir, "bds_${System.currentTimeMillis()}.bds")
        val tempDir = File(context.cacheDir, "bds_unpack_${System.currentTimeMillis()}")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null

            val entries = BdsArchiveReader.read(tempFile)
            tempDir.mkdirs()
            extract(entries, tempDir)

            val info = entries.entries
                .firstOrNull { it.key.trimStart('/').endsWith("Info.txt", ignoreCase = true) }
                ?.value
                ?.let { BdsIni.parse(it).sections[""]?.values }
                .orEmpty()
            val preferredName = info["NAME"]?.takeIf { it.isNotBlank() }
                ?: displayName(context, uri)?.substringBeforeLast('.')
                ?: "百度皮肤"
            val safeName = preferredName.trim()
                .replace(Regex("""[\\/:*?"<>|]"""), "_")
                .take(48)
                .ifEmpty { "百度皮肤" }

            // 百度新皮肤包里可能同时有 light/ 和 dark/ 两套资源。
            // 两套都生成独立主题，用户可以在主题列表里分别选浅色/深色。
            val hasLight = BdsSkinLoader.hasThemeMode(tempDir, dark = false)
            val hasDark = BdsSkinLoader.hasThemeMode(tempDir, dark = true)
            if (!hasLight && !hasDark) return null

            // 浅色和深色共用一份解包资源，避免同一套皮肤占两倍存储。
            val sharedRoot = File(
                ThemeFilesManager.dir,
                ".bds_shared/${System.currentTimeMillis()}_${safeName.hashCode()}"
            ).apply { mkdirs() }
            tempDir.copyRecursively(sharedRoot, overwrite = true)

            var primary: Theme.Custom? = null

            if (hasLight) {
                val lightName = ThemeFilesManager.generateUniqueThemeName(
                    if (hasDark) "$safeName 浅色" else safeName
                )
                val skin = BdsSkinLoader.load(tempDir, lightName, preferDark = false)
                val variant = skin.port ?: skin.land ?: return null
                val theme = deriveTheme(lightName, skin, variant)
                ThemeFilesManager.saveThemeFiles(theme)
                linkSkin(lightName, sharedRoot, dark = false)
                BdsSkinRepository.invalidate(lightName)
                primary = theme
            }

            if (hasDark) {
                val darkName = ThemeFilesManager.generateUniqueThemeName(
                    if (hasLight) "$safeName 深色" else safeName
                )
                val skin = BdsSkinLoader.load(tempDir, darkName, preferDark = true)
                val variant = skin.port ?: skin.land ?: return primary
                val theme = deriveTheme(darkName, skin, variant)
                ThemeFilesManager.saveThemeFiles(theme)
                linkSkin(darkName, sharedRoot, dark = true)
                BdsSkinRepository.invalidate(darkName)
                if (primary == null) primary = theme
            }

            return primary
        } catch (e: Exception) {
            android.util.Log.e("BdsThemeImporter", "导入 .bds 失败: ${e.message}", e)
            null
        } finally {
            tempFile.delete()
            tempDir.deleteRecursively()
        }
    }

    private fun linkSkin(themeName: String, sharedRoot: File, dark: Boolean) {
        val dir = ThemeFilesManager.getThemeDir(themeName)
        File(dir, "bds_skin_path.txt").writeText(sharedRoot.absolutePath)
        File(dir, "bds_skin_mode.txt").writeText(if (dark) "dark" else "light")
    }

    private fun deriveTheme(name: String, skin: BdsSkin, variant: BdsVariant): Theme.Custom {
        val base = ThemePreset.IceSkyBlue.deriveCustomNoBackground(name)
        val panelStyle = variant.style(variant.panelBackStyle)
        val candStyle = variant.style(variant.candBackStyle)
        // 面板图往往是整块玻璃底：把它上面的实际颜色取出来，工具栏、候选栏和
        // 键盘外缘才不会继续露出一层本输入法的默认蓝。
        val panelColor = styleCenterColor(variant, panelStyle)
        val keyboardColor = panelStyle?.nmColor ?: panelColor ?: base.keyboardColor
        // 工具栏没有面板图可铺，只能拿面板中心色做纯色底，才能和键盘接得上。
        val barColor = panelColor ?: keyboardColor

        val keyBack = variant.layouts.values.firstOrNull()?.keys
            ?.firstNotNullOfOrNull { styleColor(variant, variant.style(it.backStyle)) }
            ?: base.keyBackgroundColor

        val keyText = variant.layouts.values.firstOrNull()?.keys
            ?.firstNotNullOfOrNull { spec ->
                spec.foreStyles.firstNotNullOfOrNull { variant.style(it)?.nmColor }
            } ?: readableTextColor(keyBack)

        val accentSpec = variant.layouts.values.firstOrNull()?.keys?.firstOrNull {
            it.center?.startsWith("F39") == true || it.center == "回车"
        }
        val accentColor = accentSpec?.let { variant.style(it.backStyle)?.nmColor }
            ?: base.accentKeyBackgroundColor

        val isDark = luminance(keyboardColor) < 0.45f
        val press = if (isDark) 0x33FFFFFF else 0x1F000000
        // 深色皮肤统一用白字：按键、角标、功能键、侧边符号、工具栏和候选字
        // 都用同一个白色，避免皮肤自带的浅灰字在深色底上看不清。
        val textColor = if (isDark) Color.WHITE else keyText

        val darkCopy = if (isDark) {
            base.copy(
                isDark = true,
                toolbarTextColor = Color.WHITE,
                candidateTextColor = Color.WHITE,
                spaceKeyTextColor = Color.WHITE,
                deleteKeyTextColor = Color.WHITE,
                clearKeyTextColor = Color.WHITE,
                returnKeyTextColor = Color.WHITE,
                shiftKeyTextColor = Color.WHITE,
                langKeyTextColor = Color.WHITE,
                symbolKeyTextColor = Color.WHITE,
                periodKeyTextColor = Color.WHITE,
                numberKeyTextColor = Color.WHITE,
                sideSymbolKeyTextColor = Color.WHITE,
                arrowButtonTextColor = Color.WHITE,
            )
        } else base

        return darkCopy.copy(
            isDark = isDark,
            keyboardColor = keyboardColor,
            barColor = barColor,
            keyBackgroundColor = keyBack,
            keyTextColor = textColor,
            keySmallSymbolColor = textColor,
            toolbarTextColor = textColor,
            candidateTextColor = textColor,
            sideSymbolKeyTextColor = textColor,
            spaceKeyTextColor = textColor,
            deleteKeyTextColor = textColor,
            clearKeyTextColor = textColor,
            returnKeyTextColor = textColor,
            shiftKeyTextColor = textColor,
            langKeyTextColor = textColor,
            symbolKeyTextColor = textColor,
            periodKeyTextColor = textColor,
            numberKeyTextColor = textColor,
            arrowButtonTextColor = textColor,
            accentKeyBackgroundColor = accentColor,
            accentKeyTextColor = if (isDark) Color.WHITE else readableTextColor(accentColor),
            keyPressHighlightColor = press,
            functionKeyBackgroundColor = keyBack,
            functionKeyPressHighlightColor = press,
            popupBackgroundColor = keyboardColor,
            keyboardAlpha = 255,
        )
    }

    private fun extract(entries: Map<String, ByteArray>, target: File) {
        val canonicalTarget = target.canonicalFile
        entries.forEach { (rawName, bytes) ->
            val name = rawName.replace('\\', '/').trimStart('/')
            if (name.isBlank() || name.contains("..")) return@forEach
            val file = File(canonicalTarget, name)
            if (!file.canonicalPath.startsWith(canonicalTarget.path + File.separator)) return@forEach
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
    }

    private fun displayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun styleCenterColor(variant: BdsVariant, style: BdsStyle?): Int? =
        styleColorAt(variant, style, 0.5f, 0.5f)

    private fun styleColor(variant: BdsVariant, style: BdsStyle?): Int? =
        styleColorAt(variant, style, 0.12f, 0.12f)

    private fun styleColorAt(variant: BdsVariant, style: BdsStyle?, fx: Float, fy: Float): Int? {
        style?.nmColor?.let { return it }
        val ref = style?.nmImg ?: return null
        val path = variant.imagePath(ref.name) ?: return null
        val bitmap = runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }.getOrNull() ?: return null
        val tile = variant.tile(ref.name)?.image(ref.tile)?.source
        val left: Int
        val top: Int
        val width: Int
        val height: Int
        if (tile != null) {
            left = tile.x.coerceIn(0, bitmap.width - 1)
            top = tile.y.coerceIn(0, bitmap.height - 1)
            width = tile.w.coerceIn(1, bitmap.width - left)
            height = tile.h.coerceIn(1, bitmap.height - top)
        } else {
            left = 0
            top = 0
            width = bitmap.width
            height = bitmap.height
        }
        // 取键帽左上方 12% 处的颜色，避开中间烘焙的字母，得到按键底色。
        val x = left + (width * fx).toInt().coerceIn(0, width - 1)
        val y = top + (height * fy).toInt().coerceIn(0, height - 1)
        val color = bitmap.getPixel(x, y)
        bitmap.recycle()
        if (Color.alpha(color) < 10) return null
        return color
    }

    private fun readableTextColor(background: Int): Int {
        return if (luminance(background) < 0.55f) Color.WHITE else Color.BLACK
    }

    private fun luminance(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}
