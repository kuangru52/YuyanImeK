package com.yuyan.imemodule.speech

import android.content.Context
import androidx.preference.PreferenceManager

internal object AsrSupport {

    private const val PREF_KEEP_ENGINE_ALIVE = "asr_keep_engine_alive"

    @Volatile
    private var warmBackend: OfflineAsrBackend? = null

    fun create(context: Context): AsrBackend? {
        val resident = warmBackend
        if (resident != null) {
            return resident
        }
        return OfflineAsrBackend(context)
    }

    fun getLocalName(context: Context): String? =
        AsrModelManager(context.applicationContext).getSelectedModelInfo()?.name

    fun isKeepEngineAlive(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
            .getBoolean(PREF_KEEP_ENGINE_ALIVE, false)

    fun warmup(context: Context) {
        val appCtx = context.applicationContext
        synchronized(this) {
            if (warmBackend != null) {
                warmBackend?.setKeepModelAlive(isKeepEngineAlive(appCtx))
                return
            }
            val backend = OfflineAsrBackend(appCtx)
            if (!backend.initialize()) {
                return
            }
            backend.setKeepModelAlive(isKeepEngineAlive(appCtx))
            warmBackend = backend
        }
    }

    fun setKeepModelAlive(keepAlive: Boolean) {
        synchronized(this) {
            warmBackend?.setKeepModelAlive(keepAlive)
        }
    }

    fun releaseModel() {
        synchronized(this) {
            val backend = warmBackend
            warmBackend = null
            backend?.release()
        }
    }
}
