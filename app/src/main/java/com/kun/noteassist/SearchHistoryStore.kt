package com.kun.noteassist

import android.content.Context
import org.json.JSONArray

/**
 * 最近搜索历史（最多保留 8 条，按最近使用排序去重，离线本地存储）。
 */
class SearchHistoryStore(context: Context, private val maxSize: Int = 8) {

    companion object {
        private const val PREFS = "note_assist_history"
        private const val KEY_LIST = "recent_queries"
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(): List<String> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        val out = ArrayList<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty()) out.add(item)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun record(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        val next = ArrayList<String>()
        next.add(clean)
        for (existing in list()) {
            if (existing != clean && next.size < maxSize) {
                next.add(existing)
            }
        }
        val arr = JSONArray()
        for (item in next) arr.put(item)
        prefs.edit().putString(KEY_LIST, arr.toString()).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_LIST).apply()
    }
}
