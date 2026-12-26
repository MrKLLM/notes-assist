package com.kun.noteassist

/**
 * 多步撤销栈（纯 Kotlin，不依赖 Android 类，可在 JVM 上直接单测）。
 */
class UndoStack(private val maxSize: Int = 15) {

    data class FieldBackup(
        val fieldIndex: Int,
        val oldText: String,
        val newText: String
    )

    data class UndoEntry(
        val backups: List<FieldBackup>,
        val label: String
    )

    private val entries = ArrayDeque<UndoEntry>()

    fun push(entry: UndoEntry) {
        if (entry.backups.isEmpty()) return
        if (entries.size >= maxSize) {
            entries.removeFirst()
        }
        entries.addLast(entry)
    }

    fun pop(): UndoEntry? = if (entries.isEmpty()) null else entries.removeLast()

    fun peek(): UndoEntry? = entries.lastOrNull()

    fun size(): Int = entries.size

    fun isEmpty(): Boolean = entries.isEmpty()

    fun clear() {
        entries.clear()
    }
}
