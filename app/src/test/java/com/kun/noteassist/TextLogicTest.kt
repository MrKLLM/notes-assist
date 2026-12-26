package com.kun.noteassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextLogicTest {

    @Test
    fun findInTexts_caseInsensitiveAndChinese() {
        val hits = TextLogic.findInTexts(listOf("小米笔记 Hello hello", "第二段 hello"), "HELLO", false)
        assertEquals(3, hits.size)
        assertEquals(TextLogic.Hit(0, 5, 10), hits[0])
        assertEquals(TextLogic.Hit(0, 11, 16), hits[1])
        assertEquals(TextLogic.Hit(1, 4, 9), hits[2])
    }

    @Test
    fun findInTexts_caseSensitive() {
        val hits = TextLogic.findInTexts(listOf("Abc abc ABC"), "abc", true)
        assertEquals(1, hits.size)
        assertEquals(TextLogic.Hit(0, 4, 7), hits[0])
    }

    @Test
    fun regexSearchReplaceAndValidation() {
        assertNull(TextLogic.validateQuery("\\d+", true))
        assertNotNull(TextLogic.validateQuery("[unclosed", true))
        assertNotNull(TextLogic.validateQuery("", false))

        val texts = listOf("订单123 金额45.6元", "CODE: ab12")
        val numHits = TextLogic.findInTexts(texts, "\\d+(?:\\.\\d+)?", false, useRegex = true)
        assertEquals(3, numHits.size)

        val replaced = TextLogic.replaceAll("Item-1, item-2, Item-3", "item-\\d", "X", false, useRegex = true)
        assertEquals("X, X, X", replaced)

        val replacedOne = TextLogic.replaceOne("a1 a2 a3", "a\\d", "Z", true, 1, useRegex = true)
        assertEquals("a1 Z a3", replacedOne)

        assertTrue(TextLogic.contains("Price: 99", "\\d+", false, useRegex = true))
        assertFalse(TextLogic.contains("No digits", "\\d+", false, useRegex = true))

        // Zero-length regex must not infinite-loop
        val zeroLen = TextLogic.findInTexts(listOf("abc"), ".*", false, useRegex = true)
        assertTrue(zeroLen.size <= 1)
        val lookahead = TextLogic.findInTexts(listOf("abc"), "(?=b)", false, useRegex = true)
        assertEquals(0, lookahead.size)
    }

    @Test
    fun replaceAll_preservesUnmatched() {
        val out = TextLogic.replaceAll("买苹果，吃苹果，Apple", "苹果", "橘子", false)
        assertEquals("买橘子，吃橘子，Apple", out)
    }

    @Test
    fun replaceOne_onlyReplacesTargetOccurrence() {
        val out = TextLogic.replaceOne("a b a b a", "a", "X", true, 1)
        assertEquals("a b X b a", out)
    }

    @Test
    fun snippetWithHighlight_exactOffsetEvenWithDuplicateWord() {
        val text = "1. 重复词 后面还有重复词 结尾"
        val secondStart = text.lastIndexOf("重复词")
        val snip = TextLogic.snippetWithHighlight(text, secondStart, secondStart + 3, radius = 10)
        assertEquals("重复词", snip.text.substring(snip.matchStart, snip.matchEnd))
    }

    @Test
    fun formatBullets_replacesOldPrefixesAndSkipsDividers() {
        val input = "1. 第一条\n${TextLogic.DIVIDER}\n- 第二条\n\n第三条"
        val expected = "• 第一条\n${TextLogic.DIVIDER}\n• 第二条\n\n• 第三条"
        assertEquals(expected, TextLogic.formatBullets(input))
    }

    @Test
    fun formatNumbered_resetsAfterDivider() {
        val input = "• 苹果\n• 香蕉\n${TextLogic.DIVIDER}\n• 牛奶\n• 面包"
        val expected = "1. 苹果\n2. 香蕉\n${TextLogic.DIVIDER}\n1. 牛奶\n2. 面包"
        assertEquals(expected, TextLogic.formatNumbered(input))
    }

    @Test
    fun smartDivider_adaptsBetween8And16() {
        assertEquals(8, TextLogic.smartDivider("短行").length)
        assertEquals(12, TextLogic.smartDivider("123456789012").length)
        assertEquals(16, TextLogic.smartDivider("123456789012345678901234567890").length)
        assertEquals(10, TextLogic.smartDivider("1234567890\n────────").length)
    }

    @Test
    fun appendDivider_handlesTrailingNewlines() {
        assertEquals("内容\n${TextLogic.DIVIDER}\n", TextLogic.appendDivider("内容\n\n"))
        assertEquals("${TextLogic.DIVIDER}\n", TextLogic.appendDivider(""))
    }

    @Test
    fun contains_respectsCaseFlag() {
        assertTrue(TextLogic.contains("Hello World", "world", false))
        assertFalse(TextLogic.contains("Hello World", "world", true))
    }
}
