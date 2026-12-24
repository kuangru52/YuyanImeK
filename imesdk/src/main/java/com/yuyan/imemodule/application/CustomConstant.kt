package com.yuyan.imemodule.application

import com.yuyan.imemodule.data.flower.FlowerTypefaceMode
import java.io.File

/**
 * 用户自定义常量类
 */
object CustomConstant {
    val RIME_DICT_PATH: String
        get() {
            val ctx = Launcher.instance.context
            val extDir = runCatching { ctx.getExternalFilesDir("rime") }.getOrNull()
            val dir = if (extDir != null && (extDir.exists() || extDir.mkdirs())) extDir else File(ctx.filesDir, "rime")
            if (!dir.exists()) dir.mkdirs()
            return dir.absolutePath
        }
    const val SCHEMA_ZH_T9 = "t9_pinyin" // 拼音九键
    const val SCHEMA_ZH_QWERTY = "pinyin" // 拼音全键
    // 拼音14键：每格管两个字母，按一次键只上报该格代表字母。方案 pinyin14 与九键同构——
    // 词库复用 pinyin 主词库，只多一份 build/pinyin14.prism.bin（键位串 → 音节），
    // 多出来的键位歧义由引擎按词频/组句打分消解。
    const val SCHEMA_ZH_PINYIN14 = "pinyin14"

    const val SCHEMA_EN = "english"         // 英语方案
    const val SCHEMA_ZH_DOUBLE_FLYPY = "double_pinyin_" // 小鹤双拼
    const val SCHEMA_ZH_DOUBLE_LX17 = "double_pinyin_ls17" // 乱序17双拼
    const val SCHEMA_ZH_DOUBLE_GEADAO = "double_pinyin_gedao" // 格道17双拼（同一套 17 键，换一套声韵映射）
    const val SCHEMA_ZH_DOUBLE_SHOUDAO = "double_pinyin_shoudao" // 首道双拼（26 全键双拼方案）
    const val SCHEMA_ZH_STROKE = "stroke" // 五笔画

    /**
     * 17 键键盘上可以挂两套双拼方案：乱序17(ls17)与格道17(gedao)。
     * 键位格子完全相同，只有「键→声母/韵母」的映射不同，所以布局模式常量共用一个。
     */
    fun isLx17Schema(schemaId: String?): Boolean =
        schemaId == SCHEMA_ZH_DOUBLE_LX17 || schemaId == SCHEMA_ZH_DOUBLE_GEADAO

    const val CURRENT_RIME_DICT_DATA_VERSIOM = 20261229
    /**
     * 外置方案资产（yaml/prism）版本号：改动 pinyin14、gedao、shoudao 的方案文件后 +1，
     * 强制覆盖老安装上残留的旧文件（旧逻辑只判文件存不存在，存在就不刷新）。
     */
    const val CURRENT_RIME_SCHEMA_ASSET_VERSION = 1
    const val YUYAN_IME_REPO = "https://github.com/kuangru52/YuyanImeK"
    const val ORIGINAL_YUYAN_REPO = "https://github.com/gurecn/YuyanIme"
    const val XIME_REPO = "https://github.com/ximeiorg/Xime"
    const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"
    const val FEEDBACK_TXC_REPO = "https://github.com/kuangru52/YuyanImeK/issues"

    // 花漾字状态
    var flowerTypeface = FlowerTypefaceMode.Disabled
    // 剪切板/常用语界面锁定
    var lockClipBoardEnable: Boolean
        get() = com.yuyan.imemodule.prefs.AppPrefs.getInstance().internal.lockClipBoardEnable.getValue()
        set(value) { com.yuyan.imemodule.prefs.AppPrefs.getInstance().internal.lockClipBoardEnable.setValue(value) }
}