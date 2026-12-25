package com.yuyan.inputmethod

import android.content.Context
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.application.Launcher
import org.json.JSONArray
import org.json.JSONObject

/**
 * 常用语在各输入方案上的「生效 / 排除」状态。
 *
 * 引擎短语文件（yuyan_phrases.txt）只保存裸码并列、不带布局归属，native 引擎直接出候选，
 * 应用层无法在候选侧过滤，因此每条短语被排除了哪些方案，需要本地单独记一份。
 *
 * 本期自动换算覆盖：全键、9 键、乱序17、格道17；其它双拼方案沿用录入时捕获的码，不纳入排除清单。
 */
enum class PhraseLayoutKey(val label: String) {
    QWERTY("全键"),
    T9("9键"),
    LS17("乱序"),
    GEDAO("格道");

    /**
     * 该归属项覆盖的 rime 方案。
     * [QWERTY]「全键」同时覆盖 26 键上的拼音全键（pinyin）与全键双拼
     * （double_pinyin_*，不含 17 键的 ls17 / gedao）。
     */
    fun matchesSchema(schema: String?): Boolean = when (this) {
        QWERTY -> schema == CustomConstant.SCHEMA_ZH_QWERTY ||
            (schema != null && schema.startsWith(CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY) &&
                !CustomConstant.isLx17Schema(schema))
        T9 -> schema == CustomConstant.SCHEMA_ZH_T9
        LS17 -> schema == CustomConstant.SCHEMA_ZH_DOUBLE_LX17
        GEDAO -> schema == CustomConstant.SCHEMA_ZH_DOUBLE_GEADAO
    }

    companion object {
        fun fromName(name: String?): PhraseLayoutKey? =
            entries.firstOrNull { it.name == name }
    }
}

object PhraseLayoutStore {

    private const val PREFS_NAME = "phrase_layout_meta"
    private const val KEY_META = "meta"

    private fun prefs(): Context = Launcher.instance.context

    private fun readMeta(): JSONObject = runCatching {
        val raw = prefs().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_META, null) ?: "{}"
        JSONObject(raw)
    }.getOrDefault(JSONObject())

    private fun writeMeta(meta: JSONObject) {
        prefs().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_META, meta.toString()).apply()
    }

    /** 该短语被排除的方案集合 */
    fun excluded(content: String): Set<PhraseLayoutKey> {
        val entry = readMeta().optJSONObject(content) ?: return emptySet()
        val arr = entry.optJSONArray("excluded") ?: return emptySet()
        val result = mutableSetOf<PhraseLayoutKey>()
        for (i in 0 until arr.length()) {
            PhraseLayoutKey.fromName(arr.optString(i))?.let(result::add)
        }
        return result
    }

    fun isExcluded(content: String, key: PhraseLayoutKey): Boolean =
        excluded(content).contains(key)

    /** 记录某方案是否被排除；excluded=true 表示该方案下不出现此短语 */
    fun setExcluded(content: String, key: PhraseLayoutKey, excluded: Boolean) {
        val meta = readMeta()
        val entry = meta.optJSONObject(content) ?: JSONObject()
        val arr = entry.optJSONArray("excluded") ?: JSONArray()
        val current = mutableListOf<String>()
        for (i in 0 until arr.length()) current.add(arr.optString(i))

        if (excluded) {
            if (key.name !in current) current.add(key.name)
        } else {
            current.remove(key.name)
        }

        entry.put("excluded", JSONArray(current))
        meta.put(content, entry)
        writeMeta(meta)
    }

    fun remove(content: String) {
        val meta = readMeta()
        meta.remove(content)
        writeMeta(meta)
    }
}
