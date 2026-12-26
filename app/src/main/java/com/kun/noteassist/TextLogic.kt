package com.kun.noteassist

/**
 * 纯文本查找、替换与符号化排版逻辑，不依赖任何 Android 类，可在 JVM 上直接跑单元测试。
 */
object TextLogic {

    const val MAX_MATCHES = 300
    const val DIVIDER = "────────" // 默认 8 个字符的紧凑横线，超过长度时按需延长

    /** 一处命中：第几个文本、以及在该文本中的起止下标（左闭右开） */
    data class Hit(val textIndex: Int, val start: Int, val end: Int)

    /** 带精确高亮区间的摘要片段，避免在重复词或编号前缀中错位高亮 */
    data class SnippetResult(val text: String, val matchStart: Int, val matchEnd: Int)

    fun fold(s: String): String {
        if (s.isEmpty()) return s
        val low = s.lowercase()
        return if (low.length == s.length) low else s
    }

    fun findInTexts(texts: List<String>, query: String, caseSensitive: Boolean): List<Hit> {
        if (query.isEmpty()) return emptyList()
        val needle = if (caseSensitive) query else query.lowercase()
        if (needle.isEmpty()) return emptyList()

        val result = ArrayList<Hit>()
        for ((index, raw) in texts.withIndex()) {
            if (raw.isEmpty()) continue
            val hay = if (caseSensitive) raw else fold(raw)
            var from = 0
            while (true) {
                val p = hay.indexOf(needle, from)
                if (p < 0) break
                result.add(Hit(index, p, p + needle.length))
                if (result.size >= MAX_MATCHES) return result
                from = p + needle.length
            }
        }
        return result
    }

    fun replaceAll(text: String, query: String, replacement: String, caseSensitive: Boolean): String {
        if (query.isEmpty() || text.isEmpty()) return text
        val needle = if (caseSensitive) query else query.lowercase()
        if (needle.isEmpty()) return text

        val hay = if (caseSensitive) text else fold(text)
        val sb = StringBuilder(text.length)
        var from = 0
        while (true) {
            val p = hay.indexOf(needle, from)
            if (p < 0) break
            sb.append(text, from, p)
            sb.append(replacement)
            from = p + needle.length
        }
        sb.append(text, from, text.length)
        return sb.toString()
    }

    fun replaceOne(
        text: String,
        query: String,
        replacement: String,
        caseSensitive: Boolean,
        occurrence: Int
    ): String {
        if (query.isEmpty() || text.isEmpty() || occurrence < 0) return text
        val needle = if (caseSensitive) query else query.lowercase()
        if (needle.isEmpty()) return text

        val hay = if (caseSensitive) text else fold(text)
        var count = 0
        var from = 0
        while (true) {
            val p = hay.indexOf(needle, from)
            if (p < 0) return text
            if (count == occurrence) {
                return text.substring(0, p) + replacement + text.substring(p + needle.length)
            }
            count++
            from = p + needle.length
        }
    }

    fun contains(text: String, query: String, caseSensitive: Boolean): Boolean {
        if (query.isEmpty() || text.isEmpty()) return false
        val needle = if (caseSensitive) query else query.lowercase()
        if (needle.isEmpty()) return false
        val hay = if (caseSensitive) text else fold(text)
        return hay.contains(needle)
    }

    fun snippet(text: String, start: Int, end: Int, radius: Int = 18): String =
        snippetWithHighlight(text, start, end, radius).text

    fun snippetWithHighlight(text: String, start: Int, end: Int, radius: Int = 18): SnippetResult {
        val len = text.length
        if (len == 0 || start < 0 || end < start || start >= len) {
            return SnippetResult("", 0, 0)
        }
        val safeEnd = end.coerceAtMost(len)
        val s = (start - radius).coerceAtLeast(0)
        val e = (safeEnd + radius).coerceAtMost(len)
        if (s >= e) return SnippetResult("", 0, 0)

        val head = if (s > 0) "…" else ""
        val tail = if (e < len) "…" else ""
        val body = text.substring(s, e).replace('\n', ' ')
        val highlightStart = head.length + (start - s)
        val highlightEnd = head.length + (safeEnd - s)
        return SnippetResult(head + body + tail, highlightStart, highlightEnd)
    }

    // ---------------- 符号化排版辅助 ----------------

    private val DIVIDER_REGEX = Regex("""^\s*([─━\-_=*·]{3,})\s*$""")
    private val LIST_PREFIX_REGEX = Regex("""^(\s*)(?:[•▪▸◆◇\-*]\s+|\d+[.、)）]\s*)""")

    fun isDividerLine(line: String): Boolean = DIVIDER_REGEX.matches(line)

    fun stripListPrefix(line: String): String {
        val match = LIST_PREFIX_REGEX.find(line) ?: return line
        val indent = match.groupValues[1]
        return indent + line.substring(match.range.last + 1)
    }

    fun formatBullets(text: String, prefix: String = "• "): String {
        if (text.isEmpty()) return text
        return text.split("\n").joinToString("\n") { line ->
            if (line.isBlank() || isDividerLine(line)) {
                line
            } else {
                val cleaned = stripListPrefix(line)
                val indentLen = cleaned.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                cleaned.substring(0, indentLen) + prefix + cleaned.substring(indentLen)
            }
        }
    }

    fun formatNumbered(text: String): String {
        if (text.isEmpty()) return text
        var num = 1
        return text.split("\n").joinToString("\n") { line ->
            when {
                line.isBlank() -> line
                isDividerLine(line) -> {
                    num = 1
                    line
                }
                else -> {
                    val cleaned = stripListPrefix(line)
                    val indentLen = cleaned.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    val out = cleaned.substring(0, indentLen) + "${num}. " + cleaned.substring(indentLen)
                    num++
                    out
                }
            }
        }
    }

    /**
     * 按内容自适应生成横线：默认 8 个「─」；如果上一行非空文字超过 8 个字符长度，
     * 再按比例延长（最多 16 个），避免平时横线过长显得臃肿。
     */
    fun smartDivider(text: String): String {
        val lastLine = text.lineSequence().lastOrNull { it.isNotBlank() && !isDividerLine(it) }?.trim().orEmpty()
        val targetLen = lastLine.length.coerceIn(8, 16)
        return "─".repeat(targetLen)
    }

    fun appendDivider(text: String, divider: String = smartDivider(text)): String {
        val trimmedEnd = text.trimEnd('\n')
        return if (trimmedEnd.isEmpty()) {
            "$DIVIDER\n"
        } else {
            "$trimmedEnd\n$divider\n"
        }
    }
}
