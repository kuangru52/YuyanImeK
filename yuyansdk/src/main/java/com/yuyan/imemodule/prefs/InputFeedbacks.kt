package com.yuyan.imemodule.prefs

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.view.HapticFeedbackConstants
import android.view.View
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.utils.audioManager
import com.yuyan.imemodule.utils.thread.ThreadPoolUtils
import com.yuyan.imemodule.utils.vibrator

/**
 * 键盘音效与震动反馈管理（第五轮优化版）：
 * 1. 现代线性马达 Rich Haptics 预设 (Android 10+) 与后台异步分发，消除主线程 Binder 阻塞。
 * 2. SoundPool 音频生命周期管理：引入 45 秒空闲休眠与自动释放机制，防止键盘常驻在后台时长时间占用 AudioTrack 与系统音频通道。
 * 3. 动态按需加载，按键被再次敲击时无感自恢复。
 */
object InputFeedbacks {

    private val soundOnKeyPress by AppPrefs.getInstance().internal.soundOnKeyPress
    private val vibrationAmplitude by AppPrefs.getInstance().internal.vibrationAmplitude
    private val soundTimeRangeEnable by AppPrefs.getInstance().internal.soundTimeRangeEnable
    private val soundStartTime by AppPrefs.getInstance().internal.soundStartTime
    private val soundEndTime by AppPrefs.getInstance().internal.soundEndTime

    private val soundStartTimePref = AppPrefs.getInstance().internal.soundStartTime
    private val soundEndTimePref = AppPrefs.getInstance().internal.soundEndTime

    @Volatile private var cachedStartMinutes: Int = -1
    @Volatile private var cachedEndMinutes: Int = -1

    private fun getParsedStartMinutes(): Int {
        if (cachedStartMinutes < 0) {
            cachedStartMinutes = runCatching {
                val parts = soundStartTime.split(":")
                parts[0].toInt() * 60 + parts[1].toInt()
            }.getOrDefault(0)
        }
        return cachedStartMinutes
    }

    private fun getParsedEndMinutes(): Int {
        if (cachedEndMinutes < 0) {
            cachedEndMinutes = runCatching {
                val parts = soundEndTime.split(":")
                parts[0].toInt() * 60 + parts[1].toInt()
            }.getOrDefault(1439)
        }
        return cachedEndMinutes
    }

    private fun invalidateTimeRangeCache() {
        cachedStartMinutes = -1
        cachedEndMinutes = -1
    }

    private fun isCurrentTimeInSoundRange(): Boolean {
        if (!soundTimeRangeEnable) return true
        return try {
            val now = System.currentTimeMillis()
            val tzOffset = java.util.TimeZone.getDefault().getOffset(now)
            val localMinutes = (((now + tzOffset) / 60000) % 1440).toInt()

            val startMinutes = getParsedStartMinutes()
            val endMinutes = getParsedEndMinutes()

            if (startMinutes <= endMinutes) {
                localMinutes in startMinutes..endMinutes
            } else {
                localMinutes >= startMinutes || localMinutes <= endMinutes
            }
        } catch (_: Exception) {
            true
        }
    }

    private val soundEffectStandardPref = AppPrefs.getInstance().internal.soundEffectStandard
    private val soundEffectSpaceBarPref = AppPrefs.getInstance().internal.soundEffectSpaceBar
    private val soundEffectDeletePref = AppPrefs.getInstance().internal.soundEffectDelete
    private val soundEffectReturnPref = AppPrefs.getInstance().internal.soundEffectReturn

    private val vibrator = Launcher.instance.context.vibrator
    private val hasAmplitudeControl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()
    private val audioManager = Launcher.instance.context.audioManager

    // --- SoundPool 动态生命周期与休眠释放管理 ---
    private var soundPoolInstance: SoundPool? = null
    private val soundMap = mutableMapOf<String, Int>()
    private val soundPoolLock = Any()

    private const val SOUND_IDLE_RELEASE_MS = 45_000L
    private val idleHandler = Handler(Looper.getMainLooper())
    private val soundReleaseRunnable = Runnable { releaseSoundPool() }

    private fun obtainSoundPool(): SoundPool {
        synchronized(soundPoolLock) {
            idleHandler.removeCallbacks(soundReleaseRunnable)
            idleHandler.postDelayed(soundReleaseRunnable, SOUND_IDLE_RELEASE_MS)

            if (soundPoolInstance == null) {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                soundPoolInstance = SoundPool.Builder()
                    .setMaxStreams(6)
                    .setAudioAttributes(audioAttributes)
                    .build()
                soundMap.clear()
            }
            return soundPoolInstance!!
        }
    }

    fun releaseSoundPool() {
        synchronized(soundPoolLock) {
            idleHandler.removeCallbacks(soundReleaseRunnable)
            soundPoolInstance?.release()
            soundPoolInstance = null
            soundMap.clear()
        }
    }

    init {
        soundEffectStandardPref.registerOnChangeListener { _, _ -> preloadCurrentSounds() }
        soundEffectSpaceBarPref.registerOnChangeListener { _, _ -> preloadCurrentSounds() }
        soundEffectDeletePref.registerOnChangeListener { _, _ -> preloadCurrentSounds() }
        soundEffectReturnPref.registerOnChangeListener { _, _ -> preloadCurrentSounds() }
        soundStartTimePref.registerOnChangeListener { _, _ -> invalidateTimeRangeCache() }
        soundEndTimePref.registerOnChangeListener { _, _ -> invalidateTimeRangeCache() }
    }

    private fun loadSoundFromAssets(fileName: String, pool: SoundPool): Int {
        synchronized(soundPoolLock) {
            return soundMap.getOrPut(fileName) {
                try {
                    Launcher.instance.context.assets.openFd("sound/$fileName").use { afd ->
                        pool.load(afd, 1)
                    }
                } catch (e: Exception) {
                    0
                }
            }
        }
    }

    fun preloadCurrentSounds() {
        if (soundOnKeyPress < 10) return
        val pool = obtainSoundPool()
        val choices = listOf(
            soundEffectStandardPref.getValue(),
            soundEffectSpaceBarPref.getValue(),
            soundEffectDeletePref.getValue(),
            soundEffectReturnPref.getValue()
        )
        for (choice in choices) {
            val customFile = mapChoiceToFileName(choice)
            if (customFile != null) {
                loadSoundFromAssets(customFile, pool)
            }
        }
    }

    private fun mapChoiceToFileName(choice: String): String? {
        return when (choice) {
            "微信点击", "微信默认点击" -> "wx_click.wav"
            "微信空格", "微信空格音效" -> "wx_click.wav"
            "微信删除", "微信删除音效" -> "wx_delete.wav"
            "微信回车", "微信回车/动作音效" -> "wx_action.wav"

            "百度红轴" -> "bd_axis_red.ogg"
            "百度青轴" -> "bd_axis_green.ogg"
            "百度茶轴" -> "bd_axis_tea.ogg"
            "百度机械" -> "bd_axis_mechanical.ogg"
            "百度黑莓" -> "bd_device_blackberry.ogg"
            "百度轻敲" -> "bd_device_tap.ogg"
            "百度可爱" -> "bd_style_cute.ogg"
            "百度卡通" -> "bd_style_cartoon.ogg"
            "百度快板" -> "bd_style_allegro.ogg"
            "百度经典" -> "bd_classic_click.ogg"
            "百度动作" -> "bd_classic_func.ogg"
            else -> null
        }
    }

    fun hapticFeedback(view: View, isRelease: Boolean = false) {
        val amp = vibrationAmplitude
        if (amp <= 1) {
            if (amp == 0) {
                @Suppress("DEPRECATION")
                val flags = HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING or HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                val hfc = if (isRelease && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    HapticFeedbackConstants.KEYBOARD_RELEASE
                } else if (isRelease) {
                    HapticFeedbackConstants.KEYBOARD_TAP
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                }
                view.performHapticFeedback(hfc, flags)
            }
            return
        }

        ThreadPoolUtils.executeSingleton {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val effectId = if (isRelease) {
                        VibrationEffect.EFFECT_TICK
                    } else {
                        VibrationEffect.EFFECT_CLICK
                    }
                    vibrator.vibrate(VibrationEffect.createPredefined(effectId))
                } else {
                    val duration = when (amp) {
                        2 -> if (isRelease) 6L else 14L
                        3 -> if (isRelease) 12L else 25L
                        else -> if (isRelease) 20L else 40L
                    }
                    if (hasAmplitudeControl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(VibrationEffect.createOneShot(duration, if (isRelease) 90 else -1))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(duration)
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    enum class SoundEffect {
        Standard, SpaceBar, Delete, Return
    }

    fun soundEffect(effect: SoundEffect) {
        if (!isCurrentTimeInSoundRange()) return

        val baseVolume = when {
            soundOnKeyPress < 5 -> -1f
            soundOnKeyPress < 10 -> return
            else -> (soundOnKeyPress - 10) / 30f
        }

        val keyPressVolPercentage = AppPrefs.getInstance().internal.keyPressVolume.getValue().coerceIn(1, 100)
        val volMultiplier = keyPressVolPercentage / 100.0f
        val playVol = (if (baseVolume < 0f) 0.8f else baseVolume) * volMultiplier

        val choice = when (effect) {
            SoundEffect.Standard -> soundEffectStandardPref.getValue()
            SoundEffect.SpaceBar -> soundEffectSpaceBarPref.getValue()
            SoundEffect.Delete -> soundEffectDeletePref.getValue()
            SoundEffect.Return -> soundEffectReturnPref.getValue()
        }

        val customFile = mapChoiceToFileName(choice)

        if (customFile != null) {
            val pool = obtainSoundPool()
            val soundId = loadSoundFromAssets(customFile, pool)
            if (soundId != 0) {
                pool.play(soundId, playVol, playVol, 1, 0, 1.0f)
                return
            }
        }

        val fx = when (effect) {
            SoundEffect.Standard -> AudioManager.FX_KEYPRESS_STANDARD
            SoundEffect.SpaceBar -> AudioManager.FX_KEYPRESS_SPACEBAR
            SoundEffect.Delete -> AudioManager.FX_KEYPRESS_DELETE
            SoundEffect.Return -> AudioManager.FX_KEYPRESS_RETURN
        }
        audioManager.playSoundEffect(fx, playVol)
    }
}
