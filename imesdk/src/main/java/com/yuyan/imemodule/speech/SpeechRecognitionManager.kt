package com.yuyan.imemodule.speech

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresPermission
import java.util.ArrayDeque

class SpeechRecognitionManager(private val context: Context) {

    companion object {
        private const val TAG = "SpeechRecognitionManager"
        private const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val BUFFER_SIZE_SECONDS = 0.1f
        private const val SPEECH_THRESHOLD = 25
        private const val JOIN_TIMEOUT_MS = 5000L
    }

    private var backend: AsrBackend? = null
    @Volatile
    private var recordingThread: RecordingThread? = null
    private val recordingLock = Any()
    @Volatile
    private var releaseRequested = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private var sessionId = 0

    @Volatile
    private var loadingInProgress = false
    @Volatile
    private var loadingCancelled = false

    private var resultCallback: ((String) -> Unit)? = null
    private var partialResultCallback: ((String) -> Unit)? = null
    private var stateCallback: ((RecognitionState) -> Unit)? = null
    @Volatile
    private var currentState: RecognitionState = RecognitionState.IDLE
    private var errorCallback: ((String, Boolean) -> Unit)? = null
    private var amplitudeCallback: ((Float) -> Unit)? = null
    private var spectrumCallback: ((FloatArray) -> Unit)? = null

    private var preStartedRecord: AudioRecord? = null
    private val preStartTimeoutRunnable = Runnable { cancelPreStart() }

    fun setCallbacks(
        onResult: (String) -> Unit,
        onPartialResult: (String) -> Unit,
        onStateChange: (RecognitionState) -> Unit,
        onError: (String, Boolean) -> Unit,
        onAmplitude: (Float) -> Unit,
        onSpectrum: (FloatArray) -> Unit
    ) {
        resultCallback = onResult
        partialResultCallback = onPartialResult
        stateCallback = onStateChange
        errorCallback = onError
        amplitudeCallback = onAmplitude
        spectrumCallback = onSpectrum
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun startRecognition() {
        if (releaseRequested || synchronized(recordingLock) { recordingThread != null }) {
            return
        }

        setState(RecognitionState.PROCESSING)

        val currentBackend = synchronized(preloadLock) { backend }
        if (currentBackend == null || synchronized(preloadLock) { isPreloading }) {
            synchronized(preloadLock) {
                if (loadingInProgress) {
                    loadingCancelled = false
                    return
                }
                loadingInProgress = true
                loadingCancelled = false
            }
            Thread {
                try {
                    synchronized(preloadLock) {
                        while (isPreloading) {
                            try {
                                preloadLock.wait()
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                return@Thread
                            }
                        }
                    }
                    val ok = preload()
                    if (!ok || synchronized(preloadLock) { backend } == null) {
                        mainHandler.post {
                            errorCallback?.invoke("未导入离线语音模型：请在【设置-方案与数据-语音识别设置】中导入模型包", true)
                            setState(RecognitionState.ERROR)
                        }
                        return@Thread
                    }
                    if (loadingCancelled) {
                        mainHandler.post {
                            setState(RecognitionState.IDLE)
                        }
                        return@Thread
                    }
                    mainHandler.post {
                        if (!releaseRequested && recordingThread == null && !loadingCancelled) {
                            startRecording()
                        }
                    }
                } finally {
                    synchronized(preloadLock) {
                        loadingInProgress = false
                        preloadLock.notifyAll()
                    }
                }
            }.start()
            return
        }

        startRecording()
    }

    private fun startRecording() {
        synchronized(recordingLock) {
            if (releaseRequested || recordingThread != null) return
            val currentBackend = synchronized(preloadLock) { backend } ?: run {
                setState(RecognitionState.ERROR)
                return
            }
            synchronized(preloadLock) { sessionId++ }

            val preStarted = synchronized(this) {
                preStartedRecord.also { preStartedRecord = null }
            }
            mainHandler.removeCallbacks(preStartTimeoutRunnable)

            val thread = RecordingThread(currentBackend, preStarted)
            thread.setCallbacks(
                onResult = { text -> resultCallback?.invoke(text) },
                onPartialResult = { text -> partialResultCallback?.invoke(text) },
                onError = { err -> errorCallback?.invoke(err, false) }
            )
            currentBackend.setCallbacks(
                onResult = { text -> resultCallback?.invoke(text) },
                onPartialResult = { text -> partialResultCallback?.invoke(text) },
                onStateChange = { state -> setState(state) },
                onError = { err -> errorCallback?.invoke(err, false) }
            )
            // Keep the worker registered until its finally block has actually completed.
            recordingThread = thread
            thread.start()
        }
    }

    private fun onRecordingThreadFinished(thread: RecordingThread) {
        val shouldReturnToIdle = synchronized(recordingLock) {
            if (recordingThread === thread) recordingThread = null
            thread.stopRequested && !releaseRequested
        }
        if (shouldReturnToIdle) {
            mainHandler.post {
                if (!releaseRequested) setState(RecognitionState.IDLE)
            }
        }
    }

    fun stopRecognition() {
        val thread = synchronized(recordingLock) { recordingThread }
        if (thread == null) {
            if (loadingInProgress) {
                loadingCancelled = true
                setState(RecognitionState.IDLE)
            }
            return
        }
        thread.requestStop()
        setState(RecognitionState.PROCESSING)

        // Do not clear recordingThread here. The worker owns that transition and
        // clears it only after AudioRecord and the backend have been released.
        Thread({
            try {
                thread.join(JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (thread.isAlive) {
                Log.w(TAG, "Recording worker did not stop within ${JOIN_TIMEOUT_MS}ms; a new session remains blocked")
            }
        }, "AsrStopWaiter").start()
    }

    fun release() {
        if (releaseRequested) return
        releaseRequested = true
        loadingCancelled = true
        cancelPreStart()

        // The worker's finally block calls backend.stop(); release() waits for it
        // before releasing native backend resources.
        val thread = synchronized(recordingLock) { recordingThread }
        thread?.requestStop()
        setState(RecognitionState.PROCESSING)

        Thread({
            try {
                thread?.join()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }

            val backendToRelease = synchronized(preloadLock) {
                while (isPreloading) {
                    try {
                        preloadLock.wait()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                val current = backend
                backend = null
                current
            }
            try {
                backendToRelease?.release()
            } catch (e: Exception) {
                Log.e(TAG, "ASR backend release failed", e)
            } finally {
                mainHandler.post { setState(RecognitionState.IDLE) }
            }
        }, "AsrRelease").start()
    }

    private fun setState(state: RecognitionState) {
        currentState = state
        stateCallback?.invoke(state)
    }

    private val preloadLock = Object()
    private var isPreloading = false

    fun startPreStart() {}

    fun cancelPreStart() {
        mainHandler.removeCallbacks(preStartTimeoutRunnable)
        synchronized(this) {
            preStartedRecord?.release()
            preStartedRecord = null
        }
    }

    private fun preload(): Boolean {
        synchronized(preloadLock) {
            // release() may race with the asynchronous loading worker. Do not
            // create a backend after the manager has begun shutting down.
            if (releaseRequested) return false
            if (backend != null) return true
            isPreloading = true
        }
        try {
            val b = AsrBackendFactory.create(context)
            if (b != null) {
                val ok = b.initialize()
                if (ok) {
                    synchronized(preloadLock) {
                        backend = b
                    }
                    return true
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "preload failed", e)
        } finally {
            synchronized(preloadLock) {
                isPreloading = false
            }
        }
        return false
    }

    private fun isSpeech(data: ByteArray): Boolean {
        var energy = 0L
        for (i in data.indices step 2) {
            if (i + 1 >= data.size) break
            val s = (data[i].toInt() and 0xFF) or ((data[i + 1].toInt() and 0xFF) shl 8)
            val sample = if (s > 32767) s - 65536 else s
            energy += (sample * sample).toLong()
        }
        val rms = kotlin.math.sqrt((energy / (data.size / 2)).toDouble())
        return rms > SPEECH_THRESHOLD
    }

    private inner class RecordingThread(
        private val currentBackend: AsrBackend,
        private val preStarted: AudioRecord? = null
    ) : Thread("AsrRecording") {

        private val spectrumAnalyzer = SpectrumAnalyzer()

        @Volatile
        var stopRequested = false

        @Volatile
        private var audioRecord: AudioRecord? = null

        fun requestStop() {
            stopRequested = true
            // AudioRecord.read() may be blocked. Stopping it from the owner thread
            // helps unblock read so the worker can reach its finally block.
            try {
                audioRecord?.stop()
            } catch (_: Exception) {
                // The recorder may not have started yet or may already be stopped.
            }
        }

        private var resResultCallback: ((String) -> Unit)? = null
        private var resPartialCallback: ((String) -> Unit)? = null
        private var resErrorCallback: ((String) -> Unit)? = null

        fun setCallbacks(
            onResult: (String) -> Unit,
            onPartialResult: (String) -> Unit,
            onError: (String) -> Unit
        ) {
            resResultCallback = onResult
            resPartialCallback = onPartialResult
            resErrorCallback = onError
        }

        override fun run() {
            var recorder: AudioRecord? = null
            var backendStartAttempted = false
            try {
                recorder = preStarted ?: createAudioRecord()
                if (recorder == null) {
                    mainHandler.post {
                        errorCallback?.invoke("无法启动录音", false)
                        setState(RecognitionState.ERROR)
                    }
                    return
                }
                audioRecord = recorder
                if (stopRequested || releaseRequested) return

                // 先把麦克风开起来：后端 start 是跨进程 Binder + nativeReset，
                // 等待期间如果不采音，用户开口的前一小段会被丢掉。先 startRecording，
                // 就绪前读到的音频留在 AudioRecord 内部缓冲，后端起来后按序喂入。
                if (!stopRequested && recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.startRecording()
                }

                backendStartAttempted = true
                if (!currentBackend.start()) {
                    mainHandler.post {
                        errorCallback?.invoke("启动引擎失败", false)
                        setState(RecognitionState.ERROR)
                    }
                    return
                }
                if (stopRequested || releaseRequested) return

                mainHandler.post { setState(RecognitionState.LISTENING) }

                val buffer = ShortArray((SAMPLE_RATE * BUFFER_SIZE_SECONDS).toInt())
                val byteBuffer = ByteArray(buffer.size * 2)
                var speechDetected = false
                val preSpeechBuffer = ArrayDeque<ByteArray>()
                // 保留约 0.8s 开口前的前置音频，软起首字不至于被门限判断丢掉；超出后滚存最旧块。
                val maxPreSpeechChunks = 8

                while (!interrupted() && !stopRequested && !releaseRequested) {
                    val nread = recorder.read(buffer, 0, buffer.size)
                    if (nread > 0) {
                        var peak = 0
                        for (i in 0 until nread) {
                            val sample = buffer[i].toInt()
                            byteBuffer[i * 2] = (sample and 0xFF).toByte()
                            byteBuffer[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
                            val absolute = if (sample < 0) -sample else sample
                            if (absolute > peak) peak = absolute
                        }
                        val normalized = (peak / 32768f).coerceIn(0f, 1f)
                        val spectrum = spectrumAnalyzer.analyze(buffer, nread)
                        mainHandler.post {
                            amplitudeCallback?.invoke(normalized)
                            spectrumCallback?.invoke(spectrum)
                        }

                        val chunk = byteBuffer.copyOf(nread * 2)
                        if (!speechDetected) {
                            preSpeechBuffer.addLast(chunk)
                            if (preSpeechBuffer.size > maxPreSpeechChunks) {
                                preSpeechBuffer.removeFirst()
                            }
                            if (isSpeech(chunk)) {
                                speechDetected = true
                                while (preSpeechBuffer.isNotEmpty()) {
                                    currentBackend.processAudioChunk(preSpeechBuffer.removeFirst())
                                }
                            }
                        } else {
                            currentBackend.processAudioChunk(chunk)
                        }
                    } else if (nread < 0) {
                        if (!stopRequested && !releaseRequested) {
                            Log.w(TAG, "AudioRecord.read returned $nread")
                        }
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Recording worker failed", e)
                mainHandler.post {
                    if (!stopRequested && !releaseRequested) {
                        errorCallback?.invoke("录音过程发生错误：${e.message ?: "未知错误"}", false)
                        setState(RecognitionState.ERROR)
                    }
                }
            } finally {
                try {
                    recorder?.let {
                        if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
                    }
                } catch (_: Exception) { }
                try { recorder?.release() } catch (_: Exception) { }
                audioRecord = null
                if (backendStartAttempted) {
                    try { currentBackend.stop() } catch (e: Exception) {
                        Log.w(TAG, "ASR backend stop failed", e)
                    }
                }
                onRecordingThreadFinished(this)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        val bufferSize = maxOf(minBufferSize, SAMPLE_RATE * 2)
        try {
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                return record
            }
            record.release()
        } catch (_: Exception) {
        }
        return null
    }
}
