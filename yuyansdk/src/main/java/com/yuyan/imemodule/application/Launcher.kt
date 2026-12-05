package com.yuyan.imemodule.application

import android.annotation.SuppressLint
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import com.yuyan.imemodule.data.emojicon.YuyanEmojiCompat
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.ThemeManager.prefs
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.service.ClipboardHelper
import com.yuyan.imemodule.service.InputDispatcher
import com.yuyan.imemodule.utils.AssetUtils.copyFileOrDir
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils
import java.io.File

class Launcher {
    lateinit var context: Context
        private set

    fun initData(context: Context) {
        this.context = context
        currentInit()
        onInitDataChildThread()
    }

    private fun currentInit() {
        AppPrefs.init(PreferenceManager.getDefaultSharedPreferences(context))
        ThemeManager.init(context.resources.configuration)
        ClipboardHelper.init()
    }

    /**
     * 核心码表初次初始化：默认仅释放拼音、双拼、英文和基础配置文件，跳过 43MB 的笔画（stroke.*）超大码表
     */
    @Synchronized
    fun ensureDictCopied() {
        try {
            val dictPath = CustomConstant.RIME_DICT_PATH
            val dictTableFile = File(dictPath, "build/pinyin.table.bin")
            val dataDictVersion = AppPrefs.getInstance().internal.dataDictVersion.getValue()
            if (!dictTableFile.exists() || dataDictVersion < CustomConstant.CURRENT_RIME_DICT_DATA_VERSIOM) {
                // 冷热码表分离：初次解压排除 stroke.prism.bin (41.5MB) 与 stroke.table.bin (1.5MB)
                copyFileOrDir(context, "rime", "", dictPath, true) { fileName ->
                    fileName.contains("stroke.prism.bin") || fileName.contains("stroke.table.bin")
                }
                AppPrefs.getInstance().internal.dataDictVersion.setValue(CustomConstant.CURRENT_RIME_DICT_DATA_VERSIOM)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 按需方案挂载与解压：当用户切换至笔画或其他拓展方案时，按需懒解压对应码表
     */
    @Synchronized
    fun ensureSchemeCopied(schema: String) {
        if (schema == CustomConstant.SCHEMA_ZH_STROKE) {
            val dictPath = CustomConstant.RIME_DICT_PATH
            val strokePrism = File(dictPath, "build/stroke.prism.bin")
            if (!strokePrism.exists()) {
                copyFileOrDir(context, "rime", "build/stroke.prism.bin", dictPath, false)
                copyFileOrDir(context, "rime", "build/stroke.table.bin", dictPath, false)
            }
        }
    }

    /**
     * 可以在子线程初始化的操作
     */
    private fun onInitDataChildThread() {
        ThreadPoolUtils.executeSingleton {
            DataBaseKT.instance.sideSymbolDao().getAllSideSymbolPinyin()  // 提前在子线程创建并初始化数据库
            ensureDictCopied()
            InputDispatcher.resetIme()  // 解决词库复制慢，导致先调用初始化问题
            YuyanEmojiCompat.init(context)
            // 初始化键盘主题（调度至主线程执行，防止跨线程触发 AppCompat 异常）
            val isFollowSystemDayNight = prefs.followSystemDayNightTheme.getValue()
            if (isFollowSystemDayNight) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                }
            }
        }
    }

    companion object {
        @SuppressLint("StaticFieldLeak")
        val instance = Launcher()
    }
}
