package com.yuyan.imemodule.prefs.behavior

import com.yuyan.imemodule.view.preference.ManagedPreference

enum class KeyStyleMode {
    NONE,      // 无 (平实按键)
    GLASS,     // 玻璃质感 (黑白光感自适应)
    LIQUID;    // 液态玻璃 (Liquid Glass / 流体光影)

    companion object : ManagedPreference.StringLikeCodec<KeyStyleMode> {
        override fun decode(raw: String): KeyStyleMode = runCatching { valueOf(raw) }.getOrDefault(GLASS)
    }
}
