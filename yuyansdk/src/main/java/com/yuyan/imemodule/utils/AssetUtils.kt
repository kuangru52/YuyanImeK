package com.yuyan.imemodule.utils

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 资产文件解压复制工具类（按需分包与大缓冲优化版）：
 * 1. 采用 64KB 大缓冲，加速解压；
 * 2. 支持 excludeFilter 过滤机制，实现冷热码表按需解压，避免冷启动解压冷门大文件。
 */
object AssetUtils {

    private const val BUFFER_SIZE = 64 * 1024 // 64 KB 缓冲

    @JvmStatic
    @JvmOverloads
    fun copyFileOrDir(
        context: Context,
        parent: String,
        path: String,
        destParent: String,
        overwrite: Boolean,
        excludeFilter: ((fileName: String) -> Boolean)? = null
    ) {
        val assetManager = context.assets
        try {
            val assetPath = if (path.isEmpty()) parent else "$parent/$path"
            val normalizedAssetPath = assetPath.replace('\\', '/')
            val assets = assetManager.list(normalizedAssetPath)
            if (assets.isNullOrEmpty()) {
                // Files
                if (excludeFilter?.invoke(path) == true) return
                copyFile(context, parent, path, destParent, overwrite)
            } else {
                // Dirs
                val dir = File(destParent, path)
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                for (asset in assets) {
                    val subPath = if (path.isEmpty()) asset else "$path/$asset"
                    if (excludeFilter?.invoke(subPath) == true) continue
                    copyFileOrDir(context, parent, subPath, destParent, overwrite, excludeFilter)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun copyFile(context: Context, parentAssetPath: String, filename: String, destParent: String, overwrite: Boolean) {
        val assetManager = context.assets
        try {
            val assetPath = if (filename.isEmpty()) parentAssetPath else "$parentAssetPath/$filename"
            val normalizedAssetPath = assetPath.replace('\\', '/')
            val newFile = File(destParent, filename)
            if (newFile.exists() && !overwrite) return
            newFile.parentFile?.mkdirs()

            assetManager.open(normalizedAssetPath).use { rawIn ->
                BufferedInputStream(rawIn, BUFFER_SIZE).use { input ->
                    BufferedOutputStream(FileOutputStream(newFile), BUFFER_SIZE).use { out ->
                        input.copyTo(out, bufferSize = BUFFER_SIZE)
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
