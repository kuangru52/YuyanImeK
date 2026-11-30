package com.yuyan.imemodule.data.theme.bds

import com.yuyan.imemodule.data.theme.ThemeFilesManager
import com.yuyan.imemodule.data.theme.ThemeManager
import java.io.File

/**
 * 按主题名缓存已导入的百度皮肤。
 *
 * 约定：皮肤解压到 files/theme/<主题名>/skin/ 下，Info.txt 存在即视为 .bds 皮肤。
 * 这样不需要改 Theme.Custom 的持久化格式，也不会破坏现有 .yus 主题。
 */
object BdsSkinRepository {

    private val cache = HashMap<String, BdsSkin?>()

    fun hasSkin(themeName: String): Boolean {
        val dir = ThemeFilesManager.getThemeDir(themeName)
        val root = skinRoot(dir) ?: return false
        return File(root, "Info.txt").exists()
    }

    fun find(themeName: String): BdsSkin? {
        if (!hasSkin(themeName)) return null
        if (cache.containsKey(themeName)) return cache[themeName]
        val dir = ThemeFilesManager.getThemeDir(themeName)
        val root = skinRoot(dir) ?: return null
        val preferDark = runCatching {
            File(dir, "bds_skin_mode.txt").readText().trim().equals("dark", ignoreCase = true)
        }.getOrDefault(false)
        val skin = runCatching {
            BdsSkinLoader.load(root, themeName, preferDark)
        }.getOrNull()
        cache[themeName] = skin
        return skin
    }

    fun activeSkin(): BdsSkin? {
        val theme = runCatching { ThemeManager.activeTheme }.getOrNull() ?: return null
        return find(theme.name)
    }

    private fun skinRoot(themeDir: File): File? {
        // 浅色/深色两个皮肤共用同一份解包资源，主题目录里只放一个路径指针。
        val pointer = File(themeDir, "bds_skin_path.txt")
        if (pointer.isFile) {
            return runCatching { File(pointer.readText().trim()) }
                .getOrNull()?.takeIf { it.isDirectory }
        }
        return File(themeDir, "skin").takeIf { it.isDirectory }
    }

    fun invalidate(themeName: String? = null) {
        if (themeName == null) cache.clear() else cache.remove(themeName)
    }
}
