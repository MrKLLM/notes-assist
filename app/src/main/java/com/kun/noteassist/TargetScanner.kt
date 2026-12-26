package com.kun.noteassist

import android.view.accessibility.AccessibilityNodeInfo

/**
 * 目标窗口内的文本域采集、匹配与替换计算。
 * 采集依赖无障碍节点树，匹配与替换的纯逻辑在 [TextLogic] 里，两者分开便于测试。
 */
object TargetScanner {

    /** 一处可读写的文本域快照（备忘录正文编辑框、或只读的展示文本） */
    data class FieldSnapshot(
        val node: AccessibilityNodeInfo,
        val text: String,
        val editable: Boolean
    )

    /** 一处命中：属于第几个文本域，以及在该文本中的起止下标 */
    data class Match(val fieldIndex: Int, val start: Int, val end: Int)

    private const val MAX_DEPTH = 80

    /**
     * 采集文本域：优先编辑框（EditText / isEditable），没有编辑框时退回叶子文本节点。
     * 注意：允许采集空的可编辑框（新建空白笔记时，需要插入模板）。
     */
    fun collect(roots: List<AccessibilityNodeInfo>, includeEmptyEditable: Boolean = false): List<FieldSnapshot> {
        val editable = ArrayList<FieldSnapshot>()
        val readOnly = ArrayList<FieldSnapshot>()
        for (root in roots) {
            walk(root, editable, readOnly, 0, includeEmptyEditable)
        }
        return if (editable.isNotEmpty()) editable else readOnly
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        editable: MutableList<FieldSnapshot>,
        readOnly: MutableList<FieldSnapshot>,
        depth: Int,
        includeEmptyEditable: Boolean
    ) {
        if (depth > MAX_DEPTH) return
        val cls = node.className?.toString().orEmpty()
        val text = node.text?.toString().orEmpty()
        val isEdit = node.isEditable || cls.contains("EditText")

        if (isEdit) {
            if (includeEmptyEditable || text.isNotBlank()) {
                editable.add(FieldSnapshot(node, text, true))
            }
        } else if (node.childCount == 0 && text.isNotBlank() && text.length >= 2) {
            readOnly.add(FieldSnapshot(node, text, false))
        }

        var i = 0
        while (i < node.childCount) {
            val child = node.getChild(i)
            if (child != null) walk(child, editable, readOnly, depth + 1, includeEmptyEditable)
            i++
        }
    }

    /** 在全部文本域中查找，返回命中的起止位置。 */
    fun findMatches(
        fields: List<FieldSnapshot>,
        query: String,
        caseSensitive: Boolean,
        useRegex: Boolean = false
    ): List<Match> {
        val hits = TextLogic.findInTexts(fields.map { it.text }, query, caseSensitive, useRegex)
        return hits.map { Match(it.textIndex, it.start, it.end) }
    }

    /** 计算替换后的整段文本（保留未命中部分原样）。 */
    fun replaceAll(
        text: String,
        query: String,
        replacement: String,
        caseSensitive: Boolean,
        useRegex: Boolean = false
    ): String = TextLogic.replaceAll(text, query, replacement, caseSensitive, useRegex)

    fun contains(
        text: String,
        query: String,
        caseSensitive: Boolean,
        useRegex: Boolean = false
    ): Boolean = TextLogic.contains(text, query, caseSensitive, useRegex)

    /** 生成带上下文和精确高亮区间的摘要片段。 */
    fun snippetWithHighlight(text: String, start: Int, end: Int, radius: Int = 18): TextLogic.SnippetResult =
        TextLogic.snippetWithHighlight(text, start, end, radius)

    /** 导出当前窗口的无障碍节点树结构，便于在真机上排查小米笔记的控件与格式节点。 */
    fun dumpTree(roots: List<AccessibilityNodeInfo>, maxLines: Int = 100): String {
        val lines = ArrayList<String>()
        for (root in roots) {
            dumpNode(root, 0, lines, maxLines)
            if (lines.size >= maxLines) break
        }
        return if (lines.isEmpty()) "(未检测到窗口节点)" else lines.joinToString("\n")
    }

    private fun dumpNode(
        node: AccessibilityNodeInfo,
        depth: Int,
        out: MutableList<String>,
        maxLines: Int
    ) {
        if (depth > MAX_DEPTH || out.size >= maxLines) return
        val indent = "  ".repeat(depth.coerceAtMost(12))
        val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        val edit = if (node.isEditable) "[EDIT]" else ""
        val txt = node.text?.toString()?.replace("\n", "\\n")?.take(24).orEmpty()
        val desc = node.contentDescription?.toString()?.take(16).orEmpty()
        val idPart = if (id.isNotEmpty()) "#$id" else ""
        val txtPart = if (txt.isNotEmpty()) " text=\"$txt\"" else ""
        val descPart = if (desc.isNotEmpty()) " desc=\"$desc\"" else ""
        out.add("$indent$cls$idPart$edit$txtPart$descPart")

        var i = 0
        while (i < node.childCount && out.size < maxLines) {
            val child = node.getChild(i)
            if (child != null) dumpNode(child, depth + 1, out, maxLines)
            i++
        }
    }
}
