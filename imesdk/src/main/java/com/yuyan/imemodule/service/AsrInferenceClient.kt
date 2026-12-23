package com.yuyan.imemodule.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AsrInferenceClient(private val context: Context) {


    interface AsrCallback {
        fun onPartialResult(text: String)
        fun onFinalResult(text: String)
        fun onError(message: String)
    }

    // ServiceConnection callbacks and recognition workers run on different
    // threads. Volatile makes the latest binder state visible to all callers.
    @Volatile
    private var service: IInferenceAsrService? = null

    @Volatile
    private var bound = false

    @Volatile
    private var connectLatch = CountDownLatch(1)

    private val asrCallbackStub = object : IInferenceAsrCallback.Stub() {
        // Binder callbacks may arrive on a Binder thread while stop/cancel
        // detaches the callback from a worker thread.
        @Volatile
        private var callback: AsrCallback? = null

        fun attach(cb: AsrCallback) { callback = cb }
        fun detach() { callback = null }

        override fun onPartialResult(text: String) {
            callback?.onPartialResult(text)
        }

        override fun onFinalResult(text: String) {
            callback?.onFinalResult(text)
        }

        override fun onError(message: String) {
            callback?.onError(message)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = IInferenceAsrService.Stub.asInterface(binder)
            bound = true
            connectLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            service = null
            bound = false
        }

        override fun onBindingDied(name: ComponentName) {
            service = null
            bound = false
            connectLatch.countDown()
        }
    }

    suspend fun ensureBound(): Boolean {
        if (bound && service != null) return true

        val boundOk = withContext(Dispatchers.Main) {
            synchronized(this@AsrInferenceClient) {
                if (bound && service != null) {
                    true
                } else {
                    connectLatch = CountDownLatch(1)
                    val intent = Intent(context, AsrInferenceService::class.java).apply {
                        setPackage(context.packageName)
                    }
                    context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                }
            }
        }
        if (!boundOk) return false
        return withContext(Dispatchers.IO) {
            connectLatch.await(5, TimeUnit.SECONDS)
            bound && service != null
        }
    }

    fun unbind() {
        try {
            context.unbindService(connection)
        } catch (_: Exception) {}
        bound = false
        service = null
    }

    private fun requireService(): IInferenceAsrService {
        return service ?: throw IllegalStateException("AsrInferenceService not bound")
    }

    suspend fun startAsr(modelDir: String, callback: AsrCallback): Boolean = withContext(Dispatchers.IO) {
        try {
            asrCallbackStub.attach(callback)
            requireService().startAsr(modelDir, asrCallbackStub)
        } catch (e: Exception) {
            asrCallbackStub.detach()
            false
        }
    }

    fun pushAsrAudio(audioData: ByteArray) {
        try {
            requireService().pushAsrAudio(audioData)
        } catch (_: Exception) {}
    }

    suspend fun stopAsr(): String = withContext(Dispatchers.IO) {
        try {
            requireService().stopAsr()
        } catch (_: Exception) {
            ""
        } finally {
            asrCallbackStub.detach()
        }
    }

    fun cancelAsr() {
        try {
            requireService().cancelAsr()
        } catch (_: Exception) {}
        asrCallbackStub.detach()
    }

    fun setKeepModelAlive(keepAlive: Boolean) {
        try {
            requireService().setKeepModelAlive(keepAlive)
        } catch (_: Exception) {}
    }

    suspend fun releaseAsr() {
        try {
            requireService().releaseAsr()
        } catch (_: Exception) {}
    }
}
