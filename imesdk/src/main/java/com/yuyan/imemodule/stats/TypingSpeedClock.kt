package com.yuyan.imemodule.stats

/**
 * 打字速度计时与计字（移植自 CyIME，按本输入法能力裁剪）。
 *
 * - 按键、点候选、上屏都算「在打字」，相邻两下相隔不超过 [gapMs] 的时间算打字时间；停顿想事情的时间不计。
 * - 只有打出来的字进速度：一次上屏按当前按键数折算，超出部分不进速度。
 * - 最快纪录要求一段打满一定时长与字数，几秒的快手不算。
 *
 * 纯 Kotlin，时间由调用方用 SystemClock.elapsedRealtime 传入。
 */
internal class TypingSpeedClock(private val gapMs: Long = GAP_MS) {
    private var lastAt = 0L
    /** 上次算进速度的上屏之后攒下的打字时间，下一次打出字的上屏时一起记。 */
    private var pendingMs = 0L
    private var burstMs = 0L
    private var burstChars = 0L
    /** 最快纪录（字/分）。 */
    var best = 0L

    /** 按键、点候选：这一下离上一下不超过 [gapMs] 就把这段算进打字时间，超过的不算。 */
    fun touch(now: Long): Boolean {
        val gap = now - lastAt
        val going = lastAt > 0 && gap in 0..gapMs
        if (going) pendingMs += gap
        else if (lastAt <= 0 || gap !in 0..BURST_BREAK_MS) finishBurst()
        lastAt = now
        return going
    }

    data class Span(val ms: Long, val chars: Long)

    /** 一次上屏记进速度的打字时间和字数。 */
    fun commit(now: Long, chars: Long): Span {
        val going = touch(now)
        if (chars <= 0) return NONE
        if (!going && pendingMs == 0L) return NONE
        val ms = pendingMs
        pendingMs = 0
        burstMs += ms
        burstChars += chars
        return Span(ms, chars)
    }

    /** 键盘收起：这一段结束。 */
    fun stop() {
        finishBurst()
        lastAt = 0
        pendingMs = 0
    }

    /** 包括正在打的这一段在内的最快纪录（统计页不用等键盘收起）。 */
    fun bestIncludingCurrent(): Long = maxOf(best, burstSpeed() ?: 0)

    /** 一段的速度；不到 1 分钟、30 个字，或快过 [MAX_SPEED]（不像人打出来的）都不算。 */
    private fun burstSpeed(): Long? =
        if (burstMs >= MIN_BURST_MS && burstChars >= MIN_BURST_CHARS)
            speedOf(burstChars, burstMs)?.takeIf { it <= MAX_SPEED } else null

    private fun finishBurst() {
        burstSpeed()?.let { if (it > best) best = it }
        burstMs = 0
        burstChars = 0
    }

    companion object {
        /** 两下之间停这么久算没在打字。 */
        const val GAP_MS = 5_000L
        const val MIN_BURST_MS = 60_000L
        /** 停这么久算这一段打完了（最快纪录按段算）。 */
        const val BURST_BREAK_MS = 120_000L
        const val MIN_BURST_CHARS = 30L
        /** 最快纪录的上限（字/分）：手机上打中文到不了这么快，超过的那一段不当纪录。 */
        const val MAX_SPEED = 300L
        /** 屏幕键盘：按一下最多算两个字进速度。 */
        const val MAX_CHARS_PER_PRESS = 2L

        private val NONE = Span(0, 0)

        /** 字/分；时长为 0 返回 null。 */
        fun speedOf(chars: Long, ms: Long): Long? {
            if (ms <= 0 || chars <= 0) return null
            return Math.round(chars * 60_000.0 / ms)
        }
    }
}
