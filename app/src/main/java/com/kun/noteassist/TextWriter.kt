package com.kun.noteassist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 统一的文本写回器：
 * - 单处写回与批量写回均走 ACTION_SET_TEXT → 失败则降级为「备份剪贴板 → 全选粘贴 → 恢复剪贴板」→ 写后读回校验；
 * - 批量顺序执行，确保剪贴板降级不会并发踩踏原剪贴板内容。
 */
class TextWriter(
    private val context: Context,
    private val mainHandler: Handler
) {

    data class WriteTask(
        val node: AccessibilityNodeInfo,
        val oldLength: Int,
        val newText: String
    )

    fun applyTextDirect(node: AccessibilityNodeInfo, newText: String): Boolean {
        node.refresh()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun applyTextAsync(
        node: AccessibilityNodeInfo,
        oldLength: Int,
        newText: String,
        onDone: (submitted: Boolean, verified: Boolean) -> Unit
    ) {
        mainHandler.postDelayed({
            if (applyTextDirect(node, newText)) {
                mainHandler.postDelayed({
                    node.refresh()
                    val actual = node.text?.toString().orEmpty()
                    onDone(true, actual == newText)
                }, 80L)
                return@postDelayed
            }

            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val savedClip = cm.primaryClip
                cm.setPrimaryClip(ClipData.newPlainText("note-assist", newText))
                node.refresh()
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                mainHandler.postDelayed({
                    val sel = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, oldLength)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                    val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    mainHandler.postDelayed({
                        try {
                            if (savedClip != null) cm.setPrimaryClip(savedClip)
                        } catch (_: Throwable) {
                        }
                        node.refresh()
                        val actual = node.text?.toString().orEmpty()
                        onDone(pasted, pasted && actual == newText)
                    }, 150L)
                }, 70L)
            } catch (_: Throwable) {
                onDone(false, false)
            }
        }, 70L)
    }

    fun applyBatchAsync(
        tasks: List<WriteTask>,
        onDone: (succeeded: Int, verified: Int, failed: Int) -> Unit
    ) {
        if (tasks.isEmpty()) {
            onDone(0, 0, 0)
            return
        }
        var idx = 0
        var succeeded = 0
        var verified = 0
        var failed = 0

        fun runNext() {
            if (idx >= tasks.size) {
                onDone(succeeded, verified, failed)
                return
            }
            val task = tasks[idx++]
            applyTextAsync(task.node, task.oldLength, task.newText) { ok, checkOk ->
                if (ok) succeeded++ else failed++
                if (checkOk) verified++
                runNext()
            }
        }

        runNext()
    }
}
