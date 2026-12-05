package com.yuyan

import android.app.Application
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.utils.CrashHandler

/**
 * Applicaiton入口
 * @since 2019/6/18
 */
class BaseApplication : Application(){
    override fun onCreate() {
        super.onCreate()
        CrashHandler.instance.init(this)
        Launcher.instance.initData(baseContext)
        // 优化：移除在主输入法进程无条件加载 28MB libonnxruntime.so 的行为。
        // ASR 引擎已在独立的 :asr 进程由 AsrInferenceService 按需加载，彻底节省主进程启动耗时与显存。
    }
}
