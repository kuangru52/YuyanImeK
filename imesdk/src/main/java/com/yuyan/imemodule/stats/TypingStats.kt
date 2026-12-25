package com.yuyan.imemodule.stats

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.preference.PreferenceManager
import com.yuyan.imemodule.manager.PrivacyManager
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * 打字统计记录入口（移植自 CyIME，按本输入法能力裁剪）。
 *
 * 只在本机计数，不记录、不保存、不发送打过的任何文字。无痕（隐私/无痕档）时什么都不记。
 * 打字路径上只做内存里的加法（一把不争用的锁，微秒级），不读写磁盘；需要时后台线程写一次文件。
 */
object TypingStats {

    private const val FILE_NAME = "typing_stats.txt"
    private const val PREF_ENABLED = "typing_stats_enabled"

    private val lock = Any()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "typing-stats").apply { isDaemon = true } }
    @Volatile private var appContext: Context? = null
    @Volatile private var enabled = true
    @Volatile private var loaded = false
    private var data = TypingStatsData()
    private var dirty = false

    private var clock = TypingSpeedClock()

    // 按键、点选候选发生在上屏之前，先攒着，下一次上屏时记到那次上屏里。
    private var pendingKeys = 0L
    private var pendingDeletes = 0L
    private var pendingPicks = 0L
    private var pendingFirstPicks = 0L

    /** 输入法服务启动时调用；读盘在后台线程。 */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        enabled = prefs(app).getBoolean(PREF_ENABLED, true)
        io.execute { ensureLoaded() }
    }

    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    internal fun recording(): Boolean = enabled && appContext != null && !PrivacyManager.isIncognito()

    /** 屏幕键盘按下一个普通键（拼音/英文输入键，不含删除键）。 */
    fun onKeyDown() {
        if (!recording()) return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            clock.touch(now)
            val today = dayIndex(System.currentTimeMillis())
            val c = data.todayCounters(today)
            c.keys++; data.total.keys++
            pendingKeys++
            dirty = true
        }
    }

    /** 按下删除键。 */
    fun onDelete() {
        if (!recording()) return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            clock.touch(now)
            val today = dayIndex(System.currentTimeMillis())
            val c = data.todayCounters(today)
            c.deletes++; data.total.deletes++
            pendingDeletes++
            dirty = true
        }
    }

    /** 点选了第 [index] 个候选。 */
    fun onCandidatePicked(index: Int) {
        if (!recording()) return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            clock.touch(now)
            val today = dayIndex(System.currentTimeMillis())
            val c = data.todayCounters(today)
            c.picks++; data.total.picks++
            pendingPicks++
            if (index == 0) { c.firstPicks++; data.total.firstPicks++; pendingFirstPicks++ }
            dirty = true
        }
    }

    /** 文字上屏（已被编辑框接受）。 */
    fun onCommit(text: String) {
        if (!recording()) return
        val chars = TypingStatsData.countChars(text)
        if (chars == 0L) return
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val day = dayIndex(now)
        synchronized(lock) {
            dirty = true
            val c = data.todayCounters(day)
            c.chars += chars; data.total.chars += chars
            data.hours[hourOf(now)] += chars
            if (chars > data.bestDayChars) data.bestDayChars = chars

            // 算进速度的字数：按当前按键（不含删除）加点候选次数折算，一次上屏最多算两个字/键。
            val presses = (pendingKeys - pendingDeletes + pendingPicks).coerceAtLeast(0)
            val speedChars = minOf(chars, presses * TypingSpeedClock.MAX_CHARS_PER_PRESS)
            val span = clock.commit(elapsed, speedChars)
            if (span.chars > 0) {
                c.typeMs += span.ms; data.total.typeMs += span.ms
                c.typeChars += span.chars; data.total.typeChars += span.chars
            }
            if (clock.best > data.bestSpeed) data.bestSpeed = clock.best

            pendingKeys = 0; pendingDeletes = 0; pendingPicks = 0; pendingFirstPicks = 0
        }
    }

    /** 键盘收起 / 服务销毁：结算这一段速度，后台写盘。 */
    fun flush() {
        synchronized(lock) {
            clock.stop()
            if (clock.best > data.bestSpeed) { data.bestSpeed = clock.best; dirty = true }
            pendingKeys = 0; pendingDeletes = 0; pendingPicks = 0; pendingFirstPicks = 0
            if (!dirty) return
        }
        io.execute { save() }
    }

    /** 给统计页：读盘（如还没读）后的一份拷贝。后台线程调用。 */
    fun snapshot(context: Context): TypingStatsData {
        init(context)
        ensureLoaded()
        synchronized(lock) {
            val copy = data.copy()
            copy.bestSpeed = maxOf(copy.bestSpeed, clock.bestIncludingCurrent())
            return copy
        }
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(PREF_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        init(context)
        enabled = value
        prefs(context).edit().putBoolean(PREF_ENABLED, value).apply()
    }

    fun today(): Int = dayIndex(System.currentTimeMillis())

    // ------------------------------------------------------------------ 内部

    @Volatile private var zone: TimeZone = TimeZone.getDefault()

    fun dayIndex(millis: Long): Int {
        val local = millis + zone.getOffset(millis)
        return Math.floorDiv(local, 86_400_000L).toInt()
    }

    private fun hourOf(millis: Long): Int {
        val local = millis + zone.getOffset(millis)
        return (Math.floorMod(local, 86_400_000L) / 3_600_000L).toInt()
    }

    private val loadLock = Any()

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (loaded) return
            val stored = runCatching {
                file()?.takeIf { it.exists() }?.readText()?.let { TypingStatsData.decode(it) }
            }.getOrNull()
            synchronized(lock) {
                if (stored != null) data = stored
                loaded = true
            }
        }
    }

    private fun file(): File? = appContext?.filesDir?.let { File(it, FILE_NAME) }

    private fun save() {
        ensureLoaded()
        val text = synchronized(lock) {
            if (!dirty) return
            dirty = false
            zone = TimeZone.getDefault()
            data.encode()
        }
        val target = file() ?: return
        runCatching {
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        }
    }

    @Suppress("unused")
    private fun clear(context: Context) {
        init(context)
        synchronized(lock) {
            data = TypingStatsData()
            dirty = false
            clock = TypingSpeedClock()
        }
        io.execute { runCatching { file()?.delete() } }
    }
}
