package com.yuyan.inputmethod.core

import android.content.Context
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.application.Launcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class Rime(fullCheck: Boolean) {

    init {
        startup(Launcher.instance.context, fullCheck)
    }

    companion object {
        private var instance: Rime? = null
        private var mContext: RimeContext? = null
        private var mStatus: RimeStatus? = null

        private val notificationFlow_ = MutableSharedFlow<RimeNotification>(
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )

        /** Rime 引擎通知流；订阅方应在生命周期内收集，不要在回调中执行耗时 UI 操作。 */
        val notificationFlow = notificationFlow_.asSharedFlow()

        @JvmStatic
        fun getInstance(fullCheck: Boolean = false): Rime {
            if (instance == null) instance = Rime(fullCheck)
            return instance!!
        }

        init {
            System.loadLibrary("yuyanime")
        }

        fun startup(context: Context, fullCheck: Boolean = true) {
            Launcher.instance.ensureDictCopied()
            val dictPath = CustomConstant.RIME_DICT_PATH
            startupRime(context, dictPath, dictPath, fullCheck)
            updateStatus()
        }

        @JvmStatic
        fun destroy() {
            exitRime()
            instance = null
        }

        fun updateStatus() {
            mStatus = getRimeStatus() ?: RimeStatus()
        }

        fun updateContext() {
            mContext = getRimeContext() ?: RimeContext()
            updateStatus()
        }

        @JvmStatic
        val isComposing get() = mStatus?.isComposing == true

        @JvmStatic
        fun hasMenu(): Boolean {
            return isComposing && mContext?.menu?.numCandidates != 0
        }

        @JvmStatic
        fun hasRight(): Boolean {
            return hasMenu() && mContext?.menu?.isLastPage == false
        }

        @JvmStatic
        val composition: RimeComposition?
            get() = mContext?.composition

        @JvmStatic
        val compositionText: String
            get() = composition?.preedit ?: ""

        @JvmStatic
        fun processKey(keycode: Int, mask: Int): Boolean {
            if (keycode <= 0 || keycode == 0xffffff) return false
            setRimePageSize(100)
            return processRimeKey(keycode, mask).also {
                updateContext()
            }
        }

        @JvmStatic
        fun replaceKey(caretPos: Int, length: Int, key: String): Boolean {
            return replaceRimeKey(caretPos, length, key).also {
                updateContext()
            }
        }

        @JvmStatic
        fun clearComposition() { clearRimeComposition()
            updateContext()
        }

        /**
         * 只把按键送进引擎、不抓上下文。
         * 每次抓上下文都会把整页候选（默认 100 条）从 native 拷成对象，
         * 逐键抓会白白造出大量对象、直接卡 UI。
         */
        @JvmStatic
        fun processKeyQuiet(keycode: Int, mask: Int): Boolean {
            if (keycode <= 0 || keycode == 0xffffff) return false
            return processRimeKey(keycode, mask)
        }

        /** 只清组合、不抓上下文 */
        @JvmStatic
        fun clearCompositionQuiet() {
            clearRimeComposition()
        }

        /** 批量灌完拼音后统一抓一次上下文 */
        @JvmStatic
        fun refreshContext() = updateContext()

        /** 调整一页候选条数：先调小，省掉一次拷上百条候选的开销 */
        fun setPageSize(size: Int) = setRimePageSize(size)

        /** 最近一次抓到的上下文（不触发 native 调用） */
        @JvmStatic
        val cachedContext: RimeContext?
            get() = mContext

        @JvmStatic
        fun selectCandidate(index: Int): Boolean {
            return selectRimeCandidate(index).also {
                updateContext()
            }
        }

        @JvmStatic
        fun setOption(option: String, value: Boolean) {
            setRimeOption(option, value)
        }

        @JvmStatic
        fun selectSchema(schemaId: String): Boolean {
            return selectRimeSchema(schemaId).also {
                updateContext()
            }
        }

        fun getAssociateList(key: String?): Array<String?> {
            return getRimeAssociateList(key)
        }

        fun chooseAssociate(index: Int): Boolean {
            return selectRimeAssociate(index)
        }

        /**
         * 删除指定候选词（仅用户词典里的词生效，系统词库词引擎侧会忽略）。
         * 删除后候选列表会重排，需要刷新上下文。
         */
        @JvmStatic
        fun deleteCandidate(index: Int): Boolean {
            return deleteRimeCandidate(index).also {
                updateContext()
            }
        }

        /** 判断指定候选词是否来自用户词典（自造词 / 自动学习词），供 UI 决定是否允许删除。 */
        @JvmStatic
        fun isUserDictCandidate(index: Int): Boolean {
            return isYuyanUserDictCandidate(index)
        }

        /** 选中第 index 个拼音分段（点音节选字），由引擎自己完成，不改动按键串 */
        @JvmStatic
        fun selectPinyin(index: Int): Boolean {
            return selectRimePinyin(index).also {
                updateContext()
            }
        }

        /** 引擎给出的拼音分段列表，供候选栏上方的拼音选择条展示 */
        fun pinyins(): Array<String> {
            val result = getRimePinyins()
            return if (result.isEmpty()) emptyArray() else result.split("\n").toTypedArray()
        }

        /**
         * 扫描文本尾部算式并求值：返回 "1" 表示没有算式，"2" 表示窗口不够，
         * "1\n<候选>" 表示算式候选（首行后每行一个）。
         */
        fun getExpressionCandidates(text: String, window: Int): String {
            return getYuyanExpressionCandidates(text, window)
        }

        /** 常用语（yuyan_phrases.txt）三端共用的原生存储 */
        fun getPhrases(): String = getYuyanPhrases()

        fun derivePhraseCode(content: String): String = deriveYuyanPhraseCode(content)

        fun addPhrase(codes: String, content: String, keep: Boolean): Boolean =
            addYuyanPhrase(codes, content, keep)

        fun removePhrase(content: String): Boolean = removeYuyanPhrase(content)

        fun clearPhrases(): Boolean = clearYuyanPhrases()

        @JvmStatic
        external fun startupRime(context: Context, sharedDir: String, userDir: String, fullCheck: Boolean, )

        @JvmStatic
        external fun exitRime()

        /**
         * 部署指定配置文件（native 侧自带能力，此前没有 Kotlin 声明）：
         * 传入相对 rime 用户目录的文件名即可触发该方案/词库的编译。
         */
        @JvmStatic
        external fun deployRimeSchemaFile(schemaFile: String?): Boolean

        @JvmStatic
        external fun setRimePageSize(pageSize:Int)

        @JvmStatic
        external fun processRimeKey(keycode: Int, mask: Int): Boolean

        @JvmStatic
        external fun replaceRimeKey(caretPos: Int, length: Int, key: String?): Boolean

        @JvmStatic
        external fun clearRimeComposition()

        @JvmStatic
        external fun getRimeCommit(): RimeCommit?

        @JvmStatic
        external fun getRimeContext(): RimeContext?

        @JvmStatic
        external fun getRimeStatus(): RimeStatus?

        @JvmStatic
        external fun setRimeOption(option: String, value: Boolean, )

        @JvmStatic
        external fun getCurrentRimeSchema(): String

        @JvmStatic
        external fun selectRimeSchema(schemaId: String): Boolean

        @JvmStatic
        external fun selectRimeCandidate(index: Int): Boolean

        @JvmStatic
        external fun getRimeKeycodeByName(name: String): Int

        @JvmStatic
        external fun getRimeAssociateList(key: String?): Array<String?>

        @JvmStatic
        external fun selectRimeAssociate(index: Int): Boolean

        @JvmStatic
        external fun deleteRimeCandidate(index: Int): Boolean

        @JvmStatic
        external fun isYuyanUserDictCandidate(index: Int): Boolean

        @JvmStatic
        external fun selectRimePinyin(index: Int): Boolean

        @JvmStatic
        external fun getRimePinyins(): String

        @JvmStatic
        external fun getYuyanExpressionCandidates(text: String, window: Int): String

        @JvmStatic
        external fun getYuyanPhrases(): String

        @JvmStatic
        external fun deriveYuyanPhraseCode(content: String): String

        @JvmStatic
        external fun addYuyanPhrase(codes: String, content: String, keep: Boolean): Boolean

        @JvmStatic
        external fun removeYuyanPhrase(content: String): Boolean

        @JvmStatic
        external fun clearYuyanPhrases(): Boolean

        @JvmStatic
        external fun setYuyanPrivacyMode(enabled: Boolean)

        /** 供 Rime native 通知回调调用；只做非阻塞分发。 */
        @JvmStatic
        fun handleRimeNotification(messageType: String, messageValue: String) {
            notificationFlow_.tryEmit(RimeNotification.create(messageType, messageValue))
        }
    }
}
