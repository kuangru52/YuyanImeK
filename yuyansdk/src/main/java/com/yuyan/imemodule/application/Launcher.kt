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
            // 旧版本释放过 40MB 的加大版 prism，体积对不上就删掉重新按当前资源释放
            if (strokePrism.exists() && strokePrism.length() > 5L * 1024 * 1024) {
                strokePrism.delete()
            }
            if (!strokePrism.exists()) {
                copyFileOrDir(context, "rime", "build/stroke.prism.bin", dictPath, false)
                copyFileOrDir(context, "rime", "build/stroke.table.bin", dictPath, false)
            }
        }
    }

    /**
     * 可以把老版本 SQLite 里的常用语一次性搬进引擎原生短语库（yuyan_phrases.txt），搬完清空旧表。
     * 迁移是幂等的：短语库里已有的内容不会重复写入。
     */
    private fun migratePhrasesToEngine() {
        try {
            val rows = DataBaseKT.instance.phraseDao().getAll()
            val existing = com.yuyan.inputmethod.PhraseStore.list().mapTo(mutableSetOf()) { it.content }
            var migrated = 0
            rows.forEach { row ->
                val code = when {
                    row.t9.isNotEmpty() -> row.t9
                    row.lx17.isNotEmpty() -> row.lx17
                    else -> row.qwerty
                }
                val content = row.content.trim()
                if (content.isNotEmpty() && code.isNotBlank() && content !in existing) {
                    if (com.yuyan.inputmethod.PhraseStore.add(listOf(code.lowercase()), content, row.isKeep == 1)) {
                        existing.add(content)
                        migrated++
                    }
                }
            }
            if (rows.isNotEmpty()) DataBaseKT.instance.phraseDao().deleteAll()

            // 键盘内“添加常用语”写过旧表，这里一并搬进引擎短语库，避免升级后老短语丢失
            val quickRows = DataBaseKT.instance.quickPhraseDao().getAll()
            var quickMigrated = 0
            quickRows.forEach { row ->
                val content = row.content.trim()
                if (content.isNotEmpty() && content !in existing) {
                    val code = com.yuyan.imemodule.libs.pinyin4j.PinyinHelper
                        .getPinYinHeadChar(content.take(4)).lowercase()
                    if (code.isNotBlank() && com.yuyan.inputmethod.PhraseStore.add(listOf(code), content)) {
                        existing.add(content)
                        quickMigrated++
                    }
                }
            }
            if (quickRows.isNotEmpty()) DataBaseKT.instance.quickPhraseDao().deleteAll()

            if (migrated > 0 || quickMigrated > 0) {
                android.util.Log.i("Launcher", "常用语已迁移到引擎短语库：$migrated + $quickMigrated 条")
            }
        } catch (e: Exception) {
            e.printStackTrace()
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
            migratePhrasesToEngine()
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
