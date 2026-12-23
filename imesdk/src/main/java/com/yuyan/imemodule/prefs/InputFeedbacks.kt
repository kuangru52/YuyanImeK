package com.yuyan.imemodule.prefs

import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.view.HapticFeedbackConstants
import android.view.View
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.utils.audioManager
import com.yuyan.imemodule.utils.vibrator

/**
 * 键盘音效与震动反馈管理（第五轮优化版）：
 * 1. 现代线性马达 Rich Haptics 预设 (Android 10+) 与后台异步分发，消除主线程 Binder 阻塞。
 * 2. SoundPool 音频生命周期管理：引入 45 秒空闲休眠与自动释放机制，防止键盘常驻在后台时长时间占用 AudioTrack 与系统音频通道。
 * 3. 动态按需加载，按键被再次敲击时无感自恢复。
 * 4. 按键音静音时段：默认 22:00 → 次日 07:00 内不播放按键音，判断逻辑见 [SoundQuietHours]。
 */
object InputFeedbacks {

    private val soundOnKeyPress by AppPrefs.getInstance().internal.soundOnKeyPress
    private val vibrationAmplitude by AppPrefs.getInstance().internal.vibrationAmplitude

    // 按键音静音时段：默认开启，默认 22:00 → 次日 07:00 内不响
    private val quietHoursEnable by AppPrefs.getInstance().internal.soundQuietHoursEnable
    private val quietStartTimePref = AppPrefs.getInstance().internal.soundQuietStartTime
    private val quietEndTimePref = AppPrefs.getInstance().internal.soundQuietEndTime

    private val defaultQuietStart = SoundQuietHours.parseMinutes(SoundQuietHours.DEFAULT_START, 22 * 60)
    private val defaultQuietEnd = SoundQuietHours.parseMinutes(SoundQuietHours.DEFAULT_END, 7 * 60)

    @Volatile private var cachedQuietStart: Int = 22 * 60
    @Volatile private var cachedQuietEnd: Int = 7 * 60
    @Volatile private var cachedQuietStartRaw: String? = null
    @Volatile private var cachedQuietEndRaw: String? = null

    /** 读取当前静音窗口（一天内分钟数），时段字符串变化时自动重新解析 */
    private fun refreshQuietWindow() {
        val startRaw = quietStartTimePref.getValue()
        val endRaw = quietEndTimePref.getValue()
        if (startRaw != cachedQuietStartRaw || endRaw != cachedQuietEndRaw) {
            cachedQuietStart = SoundQuietHours.parseMinutes(startRaw, defaultQuietStart)
            cachedQuietEnd = SoundQuietHours.parseMinutes(endRaw, defaultQuietEnd)
            cachedQuietStartRaw = startRaw
            cachedQuietEndRaw = endRaw
        }
    }

    @Volatile private var cachedMinuteOfDay: Int = -1
    @Volatile private var cachedMinuteStamp: Long = Long.MIN_VALUE

    /** 当前本地时间在一天内的分钟数，按分钟粒度缓存，避免每次按键都新建 Calendar */
    private fun minuteOfDay(now: Long): Int {
        val stamp = Math.floorDiv(now, 60_000L)
        if (stamp != cachedMinuteStamp) {
            val calendar = java.util.Calendar.getInstance().apply { timeInMillis = now }
            cachedMinuteOfDay = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60 + calendar.get(java.util.Calendar.MINUTE)
            cachedMinuteStamp = stamp
        }
        return cachedMinuteOfDay
    }

    /** 当前是否处于用户设置的静音时段（该时段内不播放按键音） */
    @JvmStatic
    fun isQuietHoursNow(now: Long = System.currentTimeMillis()): Boolean {
        if (!quietHoursEnable) return false
        return try {
            refreshQuietWindow()
            SoundQuietHours.isQuiet(minuteOfDay(now), cachedQuietStart, cachedQuietEnd)
        } catch (_: Exception) {
            // 判断失败时不静音，避免误吞按键音
            false
        }
    }

    // --- 临时静音（功能栏「静音30分」）：从现在起限时不出声，到时自动恢复 ---

    private val muteUntilPref = AppPrefs.getInstance().internal.soundMuteUntil

    /** 临时静音剩余毫秒数，0 表示当前没有临时静音 */
    @JvmStatic
    fun temporaryMuteRemainingMs(now: Long = System.currentTimeMillis()): Long {
        return try {
            (muteUntilPref.getValue() - now).coerceAtLeast(0L)
        } catch (_: Exception) {
            0L
        }
    }

    /** 是否处于临时静音中 */
    @JvmStatic
    fun isTemporaryMuteActive(now: Long = System.currentTimeMillis()): Boolean =
        temporaryMuteRemainingMs(now) > 0L

    /** 从现在起静音指定分钟数，到点自动恢复 */
    @JvmStatic
    fun startTemporaryMute(minutes: Int) {
        if (minutes <= 0) return
        muteUntilPref.setValue(System.currentTimeMillis() + minutes * 60_000L)
    }

    /** 取消临时静音，立即恢复按键音 */
    @JvmStatic
    fun cancelTemporaryMute() {
        muteUntilPref.setValue(0L)
    }

    /** 当前是否整体不出声：静音时段 或 临时静音 命中其一即静音 */
    @JvmStatic
    fun isSilentNow(now: Long = System.currentTimeMillis()): Boolean =
        isQuietHoursNow(now) || isTemporaryMuteActive(now)

    private val soundEffectStandardPref = AppPrefs.getInstance().internal.soundEffectStandard
    private val soundEffectSpaceBarPref = AppPrefs.getInstance().internal.soundEffectSpaceBar
    private val soundEffectDeletePref = AppPrefs.getInstance().internal.soundEffectDelete
    private val soundEffectReturnPref = AppPrefs.getInstance().internal.soundEffectReturn

    private val vibrator = Launcher.instance.context.vibrator
    private val hasAmplitudeControl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator.hasAmplitudeControl()
    private val audioManager = Launcher.instance.context.audioManager

    // --- SoundPool 常驻：打字过程中绝不重建 ---
    // 之前是「空闲 45 秒就 release，下次按键再重建 + 异步 load」，
    // 重建要重新建 AudioTrack 池、load 是异步的，于是下一按键的声音会晚到甚至丢音 ——
    // 这就是「按键音不跟手」的主因。现在只在输入法隐藏/服务销毁时释放。
    private var soundPoolInstance: SoundPool? = null
    private val soundMap = mutableMapOf<String, Int>()
    private val soundPoolLock = Any()

    private fun obtainSoundPool(): SoundPool {
        synchronized(soundPoolLock) {
            val existing = soundPoolInstance
            if (existing != null) return existing

            val audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val pool = SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(audioAttributes)
                .build()
            soundMap.clear()
            soundPoolInstance = pool
            return pool
        }
    }

    fun releaseSoundPool() {
        synchronized(soundPoolLock) {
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
        // 不再按「音效开关」提前 return：默认配置也必须先把文件 load 进池，
        // 否则第一次按键才去 openFd + 异步 load，那一键必然没声或晚到。
        val pool = obtainSoundPool()
        val choices = listOf(
            SoundEffect.Standard to soundEffectStandardPref.getValue(),
            SoundEffect.SpaceBar to soundEffectSpaceBarPref.getValue(),
            SoundEffect.Delete to soundEffectDeletePref.getValue(),
            SoundEffect.Return to soundEffectReturnPref.getValue()
        )
        for ((effect, choice) in choices) {
            val customFile = mapChoiceToFileName(choice, effect)
            if (customFile != null) {
                loadSoundFromAssets(customFile, pool)
            }
        }
    }

    private fun mapChoiceToFileName(choice: String, effect: SoundEffect? = null): String? {
        return when (choice) {
            // 默认音效对齐最新版原版语燕输入法内置四音（res/keypress_*）：
            // 普通键/空格/删除/回车各用一份，避免走 AudioManager.playSoundEffect
            // 绕 AudioService 带来的 20~80ms 延迟与系统触摸音开关影响。
            "默认" -> when (effect) {
                SoundEffect.Standard -> "yy_standard.wav"
                SoundEffect.SpaceBar -> "yy_space.wav"
                SoundEffect.Delete -> "yy_delete.wav"
                SoundEffect.Return -> "yy_return.wav"
                else -> "yy_standard.wav"
            }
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
                // 按下用 KEYBOARD_TAP：之前借用 LONG_PRESS，系统会走「长按」触感波形，
                // 手感又重又慢，是「震动不跟手」的直接原因之一。
                val hfc = if (isRelease && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    HapticFeedbackConstants.KEYBOARD_RELEASE
                } else {
                    HapticFeedbackConstants.KEYBOARD_TAP
                }
                view.performHapticFeedback(hfc, flags)
            }
            return
        }

        // 同步触发：原来丢进单线程池，池里一旦排着别的任务（取词、导入等），
        // 震动就晚到几十毫秒，主观就是「不跟手」。Vibrator.vibrate 本身是毫秒级的 Binder 调用，
        // 放当前线程直接发，延迟最小。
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

    enum class SoundEffect {
        Standard, SpaceBar, Delete, Return
    }

    /**
     * 播放按键音。
     * @param ignoreQuietHours 仅设置页试听时传 true：静音时段内也能试听到所选音效，
     *                         避免用户半夜调音效时误以为音效坏了。
     */
    fun soundEffect(effect: SoundEffect, ignoreQuietHours: Boolean = false) {
        if (!ignoreQuietHours && isSilentNow()) return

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

        val customFile = mapChoiceToFileName(choice, effect)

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
