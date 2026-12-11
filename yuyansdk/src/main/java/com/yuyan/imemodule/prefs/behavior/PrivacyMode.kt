package com.yuyan.imemodule.prefs.behavior

import com.yuyan.imemodule.view.preference.ManagedPreference

/**
 * 隐私档位（沿用原版语燕的三档设计）：
 * 正常：完整功能，自造词、词频正常记录；
 * 隐私：停止自造词与词频学习，并清除已有记录；
 * 无痕：在隐私档基础上，剪切板与常用语一并停用并清除。
 */
enum class PrivacyMode {
    normal,
    privacy,
    incognito;

    val recordsUserDict: Boolean
        get() = this != normal

    val isIncognito: Boolean
        get() = this == incognito

    companion object : ManagedPreference.StringLikeCodec<PrivacyMode> {
        override fun decode(raw: String) = runCatching { valueOf(raw) }.getOrDefault(normal)
    }
}
