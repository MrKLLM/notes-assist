package com.kun.noteassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoStackTest {

    @Test
    fun pushAndPop_lifoOrder() {
        val stack = UndoStack(maxSize = 5)
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "a", "b")), "step1"))
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "b", "c")), "step2"))
        assertEquals(2, stack.size())
        assertEquals("step2", stack.pop()?.label)
        assertEquals("step1", stack.pop()?.label)
        assertNull(stack.pop())
        assertTrue(stack.isEmpty())
    }

    @Test
    fun push_evictsOldestWhenFull() {
        val stack = UndoStack(maxSize = 2)
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "0", "1")), "s1"))
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "1", "2")), "s2"))
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "2", "3")), "s3"))
        assertEquals(2, stack.size())
        assertEquals("s3", stack.pop()?.label)
        assertEquals("s2", stack.pop()?.label)
        assertNull(stack.pop())
    }

    @Test
    fun pushEmptyEntry_isIgnoredAndClearWorks() {
        val stack = UndoStack(maxSize = 3)
        stack.push(UndoStack.UndoEntry(emptyList(), "empty"))
        assertTrue(stack.isEmpty())
        stack.push(UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, "x", "y")), "s1"))
        stack.clear()
        assertTrue(stack.isEmpty())
    }
}
