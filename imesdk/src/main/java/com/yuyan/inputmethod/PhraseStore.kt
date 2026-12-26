package com.yuyan.inputmethod

import android.content.Context
import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.manager.PrivacyManager
import com.yuyan.inputmethod.core.Rime
import org.json.JSONArray
import org.json.JSONObject

/**
 * 常用语存储。
 *
 * 有输入码的短语由 Rime 引擎保存在用户目录（yuyan_phrases.txt），三端共用同一份文件。
 * 未设编码（codes 为空）的短语不能走 native：闭源引擎在收到空码时会按内容自动派生一串键码，
 * 纯英文内容又派生不出码而写入失败。因此空码短语单独存在应用本地 SP，不参与引擎按码匹配，
 * 只用于设置页展示与面板点选上屏。
 */
object PhraseStore {

    private const val LOCAL_PREFS = "phrase_local_entries"
    private const val LOCAL_KEY = "entries"

    /** 历史调试残留条目：启动迁移时直接清除 */
    private val REMOVED_CONTENTS = listOf(
        "「14键全拼」已经不在列表里。",
    )

    private val t9KeyLetters = "adgjmptw".toSet()

    data class Entry(
        val content: String,
        val codes: List<String>,
        val keep: Boolean,
        val updatedAt: Long,
    ) {
        /** 编辑器展示用的字母编码 */
        val qwerty: String
            get() {
                val pinyin = codes.filter { code -> code.all { it in 'a'..'z' } }
                return pinyin.firstOrNull { code -> code.any { it !in t9KeyLetters } }
                    ?: pinyin.firstOrNull().orEmpty()
            }

        /** 展示用的完整编码串 */
        val displayCodes: String get() = codes.joinToString(", ")
    }

    fun list(): List<Entry> {
        val native = Rime.getPhrases().lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull(::parse)
            .toList()
        val local = readLocal()
        val seen = native.map { it.content }.toMutableSet()
        val merged = native + local.filter { seen.add(it.content) }
        // 与原版短语/剪贴板一致：置顶(keep)在前，其余按更新时间新到旧；排序稳定，时间相同保持原相对顺序
        return merged.sortedWith(
            compareByDescending(Entry::keep).thenByDescending(Entry::updatedAt)
        )
    }

    fun query(code: String): List<Entry> {
        val needle = code.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        // 空码本地条目不参与按码匹配
        return list().filter { it.codes.isNotEmpty() && needle in it.codes }
    }

    fun add(codes: Collection<String>, content: String, keep: Boolean = false): Boolean {
        // 无痕档：禁止新增常用语
        if (PrivacyManager.isIncognito()) return false
        // 输入码可留空：只要求短语内容非空
        if (content.isEmpty()) return false
        val cleanCodes = codes.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        return if (cleanCodes.isEmpty()) {
            // 空码：走本地存储；顺手清掉 native 里同名旧条目（避免历史有码残留）
            runCatching { Rime.removePhrase(content) }
            val local = readLocal().filter { it.content != content }
            writeLocal(local + Entry(content, emptyList(), keep, System.currentTimeMillis()))
            true
        } else {
            // 有码：清掉本地同名旧条目，再交引擎落盘
            writeLocal(readLocal().filter { it.content != content })
            Rime.addPhrase(cleanCodes.joinToString(","), content, keep)
        }
    }

    fun remove(content: String): Boolean {
        PhraseLayoutStore.remove(content)
        val removedNative = runCatching { Rime.removePhrase(content) }.getOrDefault(false)
        val local = readLocal()
        val removedLocal = local.any { it.content == content }
        if (removedLocal) writeLocal(local.filter { it.content != content })
        return removedNative || removedLocal
    }

    /**
     * 一次性迁移：出厂内置与历史遗留常用语统一改为无输入码（本地空码，不按码匹配、不绑生效布局）。
     * 仅在老版本升级 / 首次启动时由 Launcher 跑一次；之后用户新建的有码短语不受影响。
     * 调试残留条目直接删除；其余现有条目去码并保留置顶(keep)状态。
     */
    fun normalizeLegacyPhrases() {
        REMOVED_CONTENTS.forEach { content ->
            if (list().any { it.content == content }) remove(content)
        }
        list().forEach { entry ->
            if (entry.codes.isNotEmpty()) {
                add(emptyList(), entry.content, entry.keep)
            }
        }
    }

    /**
     * 切换置顶状态：保留原编码与生效布局归属，只改写 keep 标记。
     * 空码条目改本地，有码条目交引擎重建。
     */
    fun setKeep(content: String, keep: Boolean): Boolean {
        val entry = list().firstOrNull { it.content == content } ?: return false
        if (entry.codes.isEmpty()) {
            writeLocal(readLocal().map {
                if (it.content == content) it.copy(keep = keep) else it
            })
            return true
        }
        // 不经过 remove()：那会连带清掉生效布局归属 SP
        Rime.removePhrase(content)
        return Rime.addPhrase(entry.codes.joinToString(","), content, keep)
    }

    /** 清空本地空码条目（备份覆盖模式收尾用） */
    fun clearLocal() = writeLocal(emptyList())

    private fun readLocal(): List<Entry> = runCatching {
        val raw = localContext().getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)
            .getString(LOCAL_KEY, null) ?: return emptyList()
        val arr = JSONArray(raw)
        val result = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val content = obj.optString("content")
            if (content.isEmpty()) continue
            result += Entry(
                content = content,
                codes = emptyList(),
                keep = obj.optBoolean("keep", false),
                updatedAt = obj.optLong("updatedAt", 0L),
            )
        }
        result
    }.getOrDefault(emptyList())

    private fun writeLocal(entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(JSONObject().apply {
                put("content", entry.content)
                put("keep", entry.keep)
                put("updatedAt", entry.updatedAt)
            })
        }
        localContext().getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)
            .edit().putString(LOCAL_KEY, arr.toString()).apply()
    }

    private fun localContext(): Context = Launcher.instance.context

    private fun parse(line: String): Entry? {
        val fields = line.split('\t')
        if (fields.size < 4) return null
        val codes = fields[0].split(',').filter { it.isNotEmpty() }
        val content = unescape(fields[3])
        // 输入码可留空：只要求短语内容非空
        if (content.isEmpty()) return null
        return Entry(
            content = content,
            codes = codes,
            keep = fields[1].trim() == "1",
            updatedAt = fields[2].trim().toLongOrNull() ?: 0L,
        )
    }

    private fun unescape(value: String): String {
        if ('\\' !in value) return value
        val builder = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val current = value[index]
            if (current != '\\' || index + 1 >= value.length) {
                builder.append(current)
                index++
                continue
            }
            when (val next = value[++index]) {
                't' -> builder.append('\t')
                'n' -> builder.append('\n')
                'r' -> builder.append('\r')
                '\\' -> builder.append('\\')
                else -> builder.append('\\').append(next)
            }
            index++
        }
        return builder.toString()
    }
}