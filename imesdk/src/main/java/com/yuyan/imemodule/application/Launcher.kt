package com.yuyan.imemodule.application

import android.annotation.SuppressLint
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.preference.PreferenceManager
import com.yuyan.imemodule.data.emojicon.YuyanEmojiCompat
import com.yuyan.imemodule.data.theme.BundledThemes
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
        // 内置主题释放必须在 ThemeManager 首次扫描主题目录之前完成
        BundledThemes.prepare(context)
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
                // 冷热码表分离：初次解压排除 stroke.prism.bin (11MB) 与 stroke.table.bin (1.45MB)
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
     * 外置方案资产按版本号刷新：版本落后或文件缺失时从 APK 资产覆盖拷贝。
     * 旧逻辑只判断文件存不存在，存在就跳过，导致 p14/gedao/shoudao 的 yaml、prism 改了之后
     * 老安装一直跑旧方案（典型：pinyin14.schema.yaml 缺挂 yuyan_translator，个性化短语呼不出）。
     */
    @Synchronized
    private fun ensureExternalSchemeAssets() {
        try {
            val dictPath = CustomConstant.RIME_DICT_PATH
            val schemePref = AppPrefs.getInstance().internal.schemeAssetVersion
            val stale = schemePref.getValue() < CustomConstant.CURRENT_RIME_SCHEMA_ASSET_VERSION
            for (name in EXTERNAL_SCHEMA_FILES) {
                val target = File(dictPath, "build/$name")
                if (!target.exists() || target.length() == 0L || stale) {
                    copyFileOrDir(context, "rime", "build/$name", dictPath, stale)
                }
            }
            if (stale) schemePref.setValue(CustomConstant.CURRENT_RIME_SCHEMA_ASSET_VERSION)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * 按需方案挂载与解压：当用户切换至笔画或其他拓展方案时，按需懒解压对应码表。
     * 音节表 stroke.prism.bin 与词表 stroke.table.bin 必须成对：prism 决定音节编号，
     * table 按同一套编号存字词。历史上有一版把 prism 换成了 945KB 的精简版，编号与
     * 本地 table 错位，表现就是「有字母串、候选栏空白」，所以这里按体积校验并整对重放。
     */
    @Synchronized
    fun ensureSchemeCopied(schema: String) {
        // 格道17 / 首道双拼：只有几十 KB 的 prism 和一份编译态方案配置，跟着方案一起懒拷贝，
        // 老用户升级上来不必重放 66MB 主词库
        if (schema == CustomConstant.SCHEMA_ZH_DOUBLE_GEADAO ||
            schema == CustomConstant.SCHEMA_ZH_DOUBLE_SHOUDAO
        ) {
            val dictPath = CustomConstant.RIME_DICT_PATH
            listOf("$schema.prism.bin", "$schema.schema.yaml").forEach { name ->
                val target = File(dictPath, "build/$name")
                if (!target.exists() || target.length() == 0L) {
                    copyFileOrDir(context, "rime", "build/$name", dictPath, true)
                }
            }
        }
        if (schema == CustomConstant.SCHEMA_ZH_PINYIN14) {
            // 14 键走自己的方案：词库复用 pinyin，只多一份「键位串 → 音节」的 prism，
            // 消歧全部交给引擎（等同九键的做法）。这里释放方案文件并触发一次编译。
            ensurePinyin14Deployed()
        }
        // 26 键双拼的各套方案（小鹤/自然码/ABC/微软/搜狗/紫光/首道…）只差一份 prism：
        // 老版本升上来的设备上缺哪份，selectSchema 就会静默失败、出字停在旧方案，
        // 所以按方案名逐份补齐，缺哪个补哪个。
        if (schema.startsWith(CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY)) {
            val dictPath = CustomConstant.RIME_DICT_PATH
            val prism = File(dictPath, "build/$schema.prism.bin")
            if (!prism.exists() || prism.length() == 0L) {
                copyFileOrDir(context, "rime", "build/$schema.prism.bin", dictPath, true)
            }
        }
        if (schema == CustomConstant.SCHEMA_ZH_STROKE) {            val dictPath = CustomConstant.RIME_DICT_PATH
            val strokePrism = File(dictPath, "build/stroke.prism.bin")
            val strokeTable = File(dictPath, "build/stroke.table.bin")
            // 音节表 prism 与词表 table 必须成对来自同一套构建，否则「有字母串、候选空白」。
            // 现用上游语燕原版的一套：prism 约 11MB、table 约 1.45MB；老版本留下的 40MB prism 体积越界，直接重放。
            val prismOk = strokePrism.exists() &&
                strokePrism.length() in STROKE_PRISM_MIN_SIZE..STROKE_PRISM_MAX_SIZE
            if (!prismOk) {
                strokePrism.delete()
                copyFileOrDir(context, "rime", "build/stroke.prism.bin", dictPath, true)
            }
            val tableOk = strokeTable.exists() && strokeTable.length() > 0L
            if (!tableOk) {
                copyFileOrDir(context, "rime", "build/stroke.table.bin", dictPath, true)
            }
        }
    }

    /**
     * 14 键方案：prism 与编译态方案配置都是预置资产（和九键一样），首次切到 14 键时补齐即可。
     * prism 只有 12KB，和主词库 66MB 无关；方案本身不重新编译，避免动到 pinyin.table.bin。
     */
    @Synchronized
    private fun ensurePinyin14Deployed() {
        val dictPath = CustomConstant.RIME_DICT_PATH
        listOf("pinyin14.prism.bin", "pinyin14.schema.yaml").forEach { name ->
            val target = File(dictPath, "build/$name")
            if (!target.exists() || target.length() == 0L) {
                copyFileOrDir(context, "rime", "build/$name", dictPath, true)
            }
        }
        val prism = File(dictPath, "build/pinyin14.prism.bin")
        android.util.Log.i(
            "Launcher",
            "pinyin14 prism=" + (if (prism.exists()) prism.length() else -1L)
        )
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
     * 14 键全拼方案首次上机时编译一次：方案 yaml + 词库都在 rime 目录里，
     * 但引擎只在「部署」时才会生成 build/pinyin14.prism.bin、pinyin14.table.bin，
     * 这里借用 native 侧自带的 deployRimeSchemaFile 触发一次编译。编译产物已经存在就直接跳过。
     */
    /**
     * 可以在子线程初始化的操作
     */
    private fun onInitDataChildThread() {
        ThreadPoolUtils.executeSingleton {
            DataBaseKT.instance.sideSymbolDao().getAllSideSymbolPinyin()  // 提前在子线程创建并初始化数据库
            com.yuyan.imemodule.manager.SkbMenuOrderManager.ensureDefaultBarMenus()  // 老用户补上工具栏里的语音输入
            ensureDictCopied()
            // 外置方案(yaml/prism)按版本号刷新旧安装残留，避免升级后还跑旧方案配置
            ensureExternalSchemeAssets()
            // 笔画码表体积大，先在子线程补齐，避免首次切到笔画键盘时在主线程拷 40MB 卡顿
            ensureSchemeCopied(CustomConstant.SCHEMA_ZH_STROKE)
            // 14 键方案的 prism 也要在这里编一次，否则引擎找不到 prism 会退回普通全拼
            ensureSchemeCopied(CustomConstant.SCHEMA_ZH_PINYIN14)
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
        /** 上游原版 stroke.prism.bin 约 11MB；过小是残缺精简版，过大是老版本 40MB 那份，都要重放 */
        private const val STROKE_PRISM_MIN_SIZE = 9L * 1024 * 1024
        private const val STROKE_PRISM_MAX_SIZE = 20L * 1024 * 1024

        /**
         * 外置方案资产（不在 .so 内嵌、随 APK 资产下发的 yaml/prism）。
         * 这些文件历史上只在缺失/为空时拷贝，老安装上旧方案配置不会被刷新，
         * 改动其中任意一份都要把 [CustomConstant.CURRENT_RIME_SCHEMA_ASSET_VERSION] 加 1。
         */
        private val EXTERNAL_SCHEMA_FILES = listOf(
            "pinyin14.prism.bin", "pinyin14.schema.yaml",
            "double_pinyin_gedao.prism.bin", "double_pinyin_gedao.schema.yaml",
            "double_pinyin_shoudao.prism.bin", "double_pinyin_shoudao.schema.yaml"
        )

        @SuppressLint("StaticFieldLeak")
        val instance = Launcher()
    }
}
