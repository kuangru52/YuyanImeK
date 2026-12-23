package com.yuyan.imemodule.service

import android.view.KeyEvent
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.inputmethod.RimeEngine

object InputDispatcher {

    // 初始化输入法
    @Synchronized
    fun initImeSchema(schema: String, force: Boolean = false) {
        if (schema.isNotEmpty() && (force || getCurrentRimeSchema() != schema)) {
            // 按需挂载方案码表（如笔画 scheme 仅在切换时解压 43MB 码表）
            com.yuyan.imemodule.application.Launcher.instance.ensureSchemeCopied(schema)
            var switched = RimeEngine.selectSchema(schema)
            if (!switched) {
                // 码表缺失/未部署时引擎会保持旧方案，键面却已经换成新方案——表现就是「助记变了、出字没变」。
                // 补一次方案文件再选，仍失败就记下现场，方便真机上定位到底是哪套方案没装上。
                com.yuyan.imemodule.application.Launcher.instance.ensureSchemeCopied(schema)
                switched = RimeEngine.selectSchema(schema)
                if (!switched) {
                    android.util.Log.w(
                        "InputDispatcher",
                        "selectSchema 失败: 目标=$schema, 引擎仍在=${getCurrentRimeSchema()}"
                    )
                }
            }
            nativeUpdateImeOption()
        }
    }

    fun getCurrentRimeSchema(): String {
        return RimeEngine.getCurrentRimeSchema()
    }

    // 传入一个键码
    fun inputKeyCode(event: KeyEvent) {
        DictDecoder.inputAction()
        RimeEngine.onNormalKey(event)
    }

    // 是否输入完毕，等待上屏。
    val isFinish: Boolean
        get() = RimeEngine.isFinish()

    // 选择某个候选拼音
    fun selectPrefix(index: Int) {
        DictDecoder.selectPrefix()
        RimeEngine.selectPinyin(index)
    }

    // 执行选择动作，选择了index指向的词语
    fun getWordSelectedWord(index: Int) {
        if (DictDecoder.isAssociate) RimeEngine.selectAssociation(index)
        else if(!isFinish)RimeEngine.selectCandidate(index)
    }

    // 删除操作
    fun deleteAction() {
        if (DictDecoder.popStrokeFilter()) {
            return
        }
        DictDecoder.deleteAction()
        RimeEngine.onDeleteKey()
    }

    // 重置输入状态
    fun reset() {
        DictDecoder.reset()
        RimeEngine.reset()
    }

    // 释放内存
    fun resetIme() {
        RimeEngine.destroy()
        initImeSchema(AppPrefs.getInstance().internal.pinyinModeRime.getValue(), force = true)
    }

    // 根据输入的字符查询候选词
    fun predictAssociationWords(words: String) {
        DictDecoder.getAssociateWord()
        RimeEngine.predictAssociationWords(words)
    }

    // 刷新引擎配置
    fun nativeUpdateImeOption() {
        val chineseFanTi = AppPrefs.getInstance().input.chineseFanTi.getValue()
        RimeEngine.setImeOption("traditionalization", chineseFanTi)
        val emojiInput = AppPrefs.getInstance().input.emojiInput.getValue()
        RimeEngine.setImeOption("emoji", emojiInput)
        val cnEnInput = AppPrefs.getInstance().input.cnEnInput.getValue()
        RimeEngine.setImeOption("echo", cnEnInput)
    }

    fun setCharCase(charCase: Int) {
        RimeEngine.setCharCase(charCase)
    }
}
