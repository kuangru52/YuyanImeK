package com.yuyan.imemodule.service

import android.app.ActivityManager
import android.content.ClipDescription
import android.content.ClipboardManager.OnPrimaryClipChangedListener
import android.os.Build
import android.os.Process
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.Clipboard
import com.yuyan.imemodule.manager.PrivacyManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.utils.clipboardManager
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils

/**
 * 剪切板监听（安全加固与隐私过滤版）：
 * 1. 过滤 Android 13+ (API 33) 敏感剪贴内容（如密码管理器、双重验证码等 IS_SENSITIVE 标记），杜绝敏感凭据泄露。
 * 2. 增加 SecurityException 与 DeadSystemException 全面异常兜底，防止系统未授权或无焦点读取导致输入法闪退。
 * 3. 异步 I/O 写入与重复记录去重，防止磁盘 I/O 阻塞 UI 主线程。
 *
 * 只在输入法主进程注册监听；语音推理（:asr）独立进程不重复注册、不写剪贴板库。
 */
object ClipboardHelper : OnPrimaryClipChangedListener {

    @Volatile
    private var lastCopiedText: String? = null

    fun init() {
        if (isAsrProcess()) return
        try {
            Launcher.instance.context.clipboardManager.addPrimaryClipChangedListener(this)
        } catch (_: Throwable) {}
    }

    private fun isAsrProcess(): Boolean {
        return try {
            val am = Launcher.instance.context
                .getSystemService(android.content.Context.ACTIVITY_SERVICE) as ActivityManager
            val name = am.runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }?.processName
            name != null && name.endsWith(":asr")
        } catch (_: Throwable) {
            false
        }
    }

    override fun onPrimaryClipChanged() {
        // 无痕档：完全不捕获剪切板内容
        if (PrivacyManager.isIncognito()) return
        val isClipboardListening = AppPrefs.getInstance().clipboard.clipboardListening.getValue()
        if (!isClipboardListening) return

        try {
            val clipManager = Launcher.instance.context.clipboardManager
            val clipData = clipManager.primaryClip ?: return

            // 隐私安全保护：Android 13+ 标记为敏感的内容（密码/一次性验证码等）跳过自动记录
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val description = clipData.description
                if (description != null && description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true) {
                    return
                }
            }

            if (clipData.itemCount <= 0) return
            val clipItem = clipData.getItemAt(0) ?: return
            val rawText = clipItem.text?.toString() ?: return

            if (rawText.isBlank()) return
            val data = rawText.take(20000)

            if (data == lastCopiedText) return
            lastCopiedText = data

            ThreadPoolUtils.executeSingleton {
                try {
                    DataBaseKT.instance.clipboardDao().insert(Clipboard(content = data))
                    // 按「数量上限 + 保留时间」清理旧记录（固定的不动）
                    com.yuyan.imemodule.manager.ClipboardRetention.trim()
                    if (AppPrefs.getInstance().clipboard.clipboardSuggestion.getValue()) {
                        AppPrefs.getInstance().internal.clipboardUpdateTime.setValue(System.currentTimeMillis())
                        AppPrefs.getInstance().internal.clipboardUpdateContent.setValue(data)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("ClipboardHelper", "Failed to insert clipboard data: ${e.message}")
                }
            }
        } catch (_: SecurityException) {
            // Android 10+ 后台无焦点获取剪贴板安全拒绝保护
        } catch (_: Throwable) {
            // 兜底系统服务失效
        }
    }
}
