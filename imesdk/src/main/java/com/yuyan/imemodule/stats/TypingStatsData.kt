package com.yuyan.imemodule.stats

/**
 * 打字统计数据模型：按天一组计数 + 一份累计，外加 24 小时时段分布与最快速度。
 *
 * 只存数字，不存打过的任何文字。纯 Kotlin，便于后台线程读写。
 */
class TypingStatsData {

    /** 一天（或累计）内的计数。 */
    class DayCounters {
        var chars: Long = 0
        var keys: Long = 0
        var deletes: Long = 0
        var picks: Long = 0
        var firstPicks: Long = 0
        var typeMs: Long = 0
        var typeChars: Long = 0

        fun copy() = DayCounters().also { it.copyFrom(this) }

        fun copyFrom(o: DayCounters) {
            chars = o.chars; keys = o.keys; deletes = o.deletes
            picks = o.picks; firstPicks = o.firstPicks
            typeMs = o.typeMs; typeChars = o.typeChars
        }

        fun add(o: DayCounters) {
            chars += o.chars; keys += o.keys; deletes += o.deletes
            picks += o.picks; firstPicks += o.firstPicks
            typeMs += o.typeMs; typeChars += o.typeChars
        }
    }

    val days = sortedMapOf<Int, DayCounters>()
    val total = DayCounters()
    val hours = LongArray(24)
    var bestSpeed: Long = 0L
    var bestDayChars: Long = 0L

    fun todayCounters(day: Int): DayCounters = days.getOrPut(day) { DayCounters() }

    fun charsOf(day: Int): Long = days[day]?.chars ?: 0L

    /** 当天速度（字/分）；没有打字时长或字数返回 null。 */
    fun speedOf(day: Int): Long? {
        val c = days[day] ?: return null
        return TypingSpeedClock.speedOf(c.typeChars, c.typeMs)
    }

    /** 整体码长：按键数 / 上屏字数。 */
    fun keysPerChar(): Double? = if (total.chars > 0) total.keys.toDouble() / total.chars else null

    /** 首选率：点选里首选占比。 */
    fun firstPickRate(): Double? = if (total.picks > 0) total.firstPicks.toDouble() / total.picks else null

    /** 删除率：删除键占全部按键（含删除）的比例。 */
    fun deleteRate(): Double? {
        val denom = total.keys + total.deletes
        return if (denom > 0) total.deletes.toDouble() / denom else null
    }

    /** 活跃天数：当天有上过屏的天数。 */
    val activeDays: Int get() = days.values.count { it.chars > 0 }

    /** 连续有字天数（含今天，往前连续；今天还没打字时从昨天往前数）。 */
    fun streak(today: Int): Int {
        if (charsOf(today) == 0L && charsOf(today - 1) == 0L) return 0
        var day = if (charsOf(today) > 0L) today else today - 1
        var n = 0
        while (charsOf(day) > 0L) { n++; day-- }
        return n
    }

    /** 高峰时段（0-23）；全天无记录返回 null。 */
    fun peakHour(): Int? {
        var best = -1
        for (i in hours.indices) if (hours[i] > hours.getOrElse(best) { 0L }) best = i
        return if (best < 0 || hours[best] <= 0L) null else best
    }

    fun copy(): TypingStatsData = TypingStatsData().also { c ->
        days.forEach { (k, v) -> c.days[k] = v.copy() }
        c.total.copyFrom(total)
        System.arraycopy(hours, 0, c.hours, 0, 24)
        c.bestSpeed = bestSpeed
        c.bestDayChars = bestDayChars
    }

    // ------------------------------------------------------------------ 序列化

    private fun encodeCounter(prefix: String, c: DayCounters, sb: StringBuilder) {
        listOf("chars" to c.chars, "keys" to c.keys, "deletes" to c.deletes,
            "picks" to c.picks, "firstPicks" to c.firstPicks,
            "typeMs" to c.typeMs, "typeChars" to c.typeChars).forEach { (f, v) ->
            if (v != 0L) sb.append(prefix).append(':').append(f).append('=').append(v).append('\n')
        }
    }

    fun encode(): String {
        val sb = StringBuilder()
        encodeCounter("total", total, sb)
        days.forEach { (day, c) -> encodeCounter("day:$day", c, sb) }
        hours.forEachIndexed { i, v -> if (v != 0L) sb.append("hour:").append(i).append('=').append(v).append('\n') }
        if (bestSpeed != 0L) sb.append("bestSpeed=").append(bestSpeed).append('\n')
        if (bestDayChars != 0L) sb.append("bestDayChars=").append(bestDayChars).append('\n')
        return sb.toString()
    }

    companion object {
        /** 算字数：不计空白；emoji、生僻字按一个字算。 */
        fun countChars(text: String): Long {
            var n = 0L
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (!Character.isWhitespace(cp)) n++
                i += Character.charCount(cp)
            }
            return n
        }

        private fun setField(c: DayCounters, name: String, value: Long) {
            when (name) {
                "chars" -> c.chars = value
                "keys" -> c.keys = value
                "deletes" -> c.deletes = value
                "picks" -> c.picks = value
                "firstPicks" -> c.firstPicks = value
                "typeMs" -> c.typeMs = value
                "typeChars" -> c.typeChars = value
            }
        }

        fun decode(raw: String): TypingStatsData {
            val d = TypingStatsData()
            raw.lineSequence().forEach { line ->
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val key = line.substring(0, eq)
                val v = line.substring(eq + 1).toLongOrNull() ?: return@forEach
                when {
                    key.startsWith("total:") -> setField(d.total, key.substring(6), v)
                    key.startsWith("day:") -> {
                        val parts = key.split(':')
                        if (parts.size == 3) {
                            val day = parts[1].toIntOrNull() ?: return@forEach
                            setField(d.todayCounters(day), parts[2], v)
                        }
                    }
                    key.startsWith("hour:") -> {
                        val i = key.substring(5).toIntOrNull() ?: return@forEach
                        if (i in 0..23) d.hours[i] = v
                    }
                    key == "bestSpeed" -> d.bestSpeed = v
                    key == "bestDayChars" -> d.bestDayChars = v
                }
            }
            return d
        }
    }
}
