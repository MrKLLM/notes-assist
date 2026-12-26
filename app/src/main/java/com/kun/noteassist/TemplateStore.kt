package com.kun.noteassist

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地模板仓库（使用 SharedPreferences + JSON，零第三方依赖，全程离线）。
 * 用纯文本通用符号（分割线、前点、序号）保存笔记骨架，复制粘贴或跨 App 均不丢失格式。
 */
class TemplateStore(context: Context) {

    data class NoteTemplate(
        val id: String,
        val name: String,
        val content: String
    )

    companion object {
        private const val PREFS = "note_assist_templates"
        private const val KEY_LIST = "templates_json"
        private const val KEY_SEEDED = "seeded_v1"

        fun defaultTemplates(): List<NoteTemplate> = listOf(
            NoteTemplate(
                id = "tpl_daily_bullets",
                name = "要点清单",
                content = "主题：\n${TextLogic.DIVIDER}\n• \n• \n• \n${TextLogic.DIVIDER}\n备注："
            ),
            NoteTemplate(
                id = "tpl_steps",
                name = "序号步骤",
                content = "标题：\n${TextLogic.DIVIDER}\n1. \n2. \n3. \n${TextLogic.DIVIDER}\n结论："
            ),
            NoteTemplate(
                id = "tpl_info_block",
                name = "信息分类整理",
                content = "【核心信息】\n• \n• \n${TextLogic.DIVIDER}\n【待办 / 跟进】\n1. \n2. "
            )
        )
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init {
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            writeAll(defaultTemplates())
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        }
    }

    fun list(): List<NoteTemplate> {
        val raw = prefs.getString(KEY_LIST, null) ?: return emptyList()
        val result = ArrayList<NoteTemplate>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifEmpty { "tpl_$i" }
                val name = obj.optString("name").ifEmpty { "未命名模板" }
                val content = obj.optString("content")
                if (content.isNotEmpty()) {
                    result.add(NoteTemplate(id, name, content))
                }
            }
        } catch (_: Throwable) {
        }
        return result
    }

    fun add(name: String, content: String): NoteTemplate {
        val cleanName = name.trim().ifEmpty { "模板 ${list().size + 1}" }
        val item = NoteTemplate(
            id = "tpl_${System.currentTimeMillis()}",
            name = cleanName,
            content = content
        )
        val updated = ArrayList(list())
        updated.add(0, item)
        writeAll(updated)
        return item
    }

    fun update(id: String, name: String, content: String): Boolean {
        if (content.isEmpty()) return false
        val current = ArrayList(list())
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val cleanName = name.trim().ifEmpty { current[idx].name }
        current[idx] = current[idx].copy(name = cleanName, content = content)
        writeAll(current)
        return true
    }

    fun delete(id: String) {
        val updated = list().filterNot { it.id == id }
        writeAll(updated)
    }

    fun exportJson(): String {
        val arr = JSONArray()
        for (item in list()) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("content", item.content)
            arr.put(obj)
        }
        return arr.toString(2)
    }

    /** 从 JSON 数组导入模板（合并追加，返回成功导入条数；格式错误返回 -1）。 */
    fun importJson(raw: String): Int {
        return try {
            val arr = JSONArray(raw.trim())
            val existing = ArrayList(list())
            var imported = 0
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val content = obj.optString("content")
                if (content.isEmpty()) continue
                val name = obj.optString("name").trim().ifEmpty { "导入模板 ${existing.size + 1}" }
                val dupIdx = existing.indexOfFirst { it.name == name && it.content == content }
                if (dupIdx >= 0) continue
                existing.add(
                    NoteTemplate(
                        id = "tpl_imp_${System.currentTimeMillis()}_$i",
                        name = name,
                        content = content
                    )
                )
                imported++
            }
            if (imported > 0) writeAll(existing)
            imported
        } catch (_: Throwable) {
            -1
        }
    }

    fun resetDefaults() {
        writeAll(defaultTemplates())
    }

    private fun writeAll(items: List<NoteTemplate>) {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("content", item.content)
            arr.put(obj)
        }
        prefs.edit().putString(KEY_LIST, arr.toString()).apply()
    }
}
