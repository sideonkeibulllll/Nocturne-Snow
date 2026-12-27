package com.nocturne.snow

import com.nocturne.snow.data.AiDefaults
import com.nocturne.snow.data.AiProfile
import com.nocturne.snow.data.AiPrompt
import com.nocturne.snow.data.AiRules
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

class AiRulesTest {

    private val alwaysZeroRandom = object : Random() {
        override fun nextDouble(): Double = 0.0
    }

    @Test
    fun `markdown traces are cleaned before sending`() {
        val raw = "**你好**\n# 标题\n- 第一项\n1. 第二项\n`code`\n```\nblock\n```\n[链接](https://example.com)"
        val cleaned = AiRules.cleanMarkdown(raw)
        assertFalse(cleaned.contains("**"))
        assertFalse(cleaned.contains("#"))
        assertFalse(cleaned.contains("`"))
        assertFalse(cleaned.contains("- 第一项"))
        assertFalse(cleaned.contains("1. 第二项"))
        assertTrue(cleaned.contains("你好"))
        assertTrue(cleaned.contains("第一项"))
        assertTrue(cleaned.contains("第二项"))
        assertTrue(cleaned.contains("block"))
        assertTrue(cleaned.contains("链接"))
        assertFalse(cleaned.contains("https://"))
    }

    @Test
    fun `split bubbles follows reply length and merges overflow`() {
        val raw = "第一条\n第二条\n第三条\n第四条\n第五条\n第六条"
        assertEquals(1, AiRules.splitBubbles(raw, AiDefaults.REPLY_SHORT, true, false).size)
        val normal = AiRules.splitBubbles(raw, AiDefaults.REPLY_NORMAL, true, false)
        assertEquals(3, normal.size)
        assertTrue(normal.last().contains("第四条"))
        assertTrue(normal.last().contains("第六条"))
        assertEquals(5, AiRules.splitBubbles(raw, AiDefaults.REPLY_TALKATIVE, true, false).size)
        assertTrue(AiRules.splitBubbles("   \n\n  ", AiDefaults.REPLY_NORMAL, true, false).isEmpty())
    }

    @Test
    fun `outside active hours makes replies shorter and slower`() {
        val raw = "第一条\n第二条\n第三条\n第四条\n第五条"
        assertEquals(2, AiRules.splitBubbles(raw, AiDefaults.REPLY_TALKATIVE, true, true).size)
        assertEquals(1, AiRules.splitBubbles(raw, AiDefaults.REPLY_SHORT, true, true).size)
        val text = "今天天气不错呀"
        assertTrue(
            AiRules.typingDelayMs(text, AiDefaults.SPEED_NORMAL, true) >
                AiRules.typingDelayMs(text, AiDefaults.SPEED_NORMAL, false),
        )
    }

    @Test
    fun `emoji stripped by default but kept when persona asks for it`() {
        val stripped = AiRules.splitBubbles("好呀😀\n(｡•́︿•̀｡)", AiDefaults.REPLY_NORMAL, false, false)
        assertFalse(stripped.joinToString("").contains("😀"))
        assertTrue(stripped.joinToString("").contains("(｡•́︿•̀｡)"))
        val kept = AiRules.splitBubbles("好呀😀", AiDefaults.REPLY_NORMAL, true, false)
        assertTrue(kept.first().contains("😀"))
        assertTrue(AiRules.personaAllowsEmoji("说话可以带 emoji"))
        assertTrue(AiRules.personaAllowsEmoji("可以用表情符号"))
        assertFalse(AiRules.personaAllowsEmoji("你是麦麦"))
    }

    @Test
    fun `typos replace common chinese only and protect mentions numbers links and english`() {
        val off = AiRules.applyTypos("好的我在", AiDefaults.TYPO_OFF, alwaysZeroRandom)
        assertEquals("好的我在", off)
        val changed = AiRules.applyTypos("好的我在@小明 123 abc", AiDefaults.TYPO_HIGH, alwaysZeroRandom)
        assertTrue(changed.startsWith("好得我再"))
        assertTrue(changed.contains("@小明 123 abc"))
        val protectedOnly = AiRules.applyTypos("@在 123 abc https://x.com/在", AiDefaults.TYPO_HIGH, alwaysZeroRandom)
        assertEquals("@在 123 abc https://x.com/在", protectedOnly)
        assertEquals(0.0, AiRules.typoRate(AiDefaults.TYPO_OFF), 0.0001)
        assertEquals(0.01, AiRules.typoRate(AiDefaults.TYPO_LOW), 0.0001)
        assertEquals(0.02, AiRules.typoRate(AiDefaults.TYPO_MEDIUM), 0.0001)
        assertEquals(0.03, AiRules.typoRate(AiDefaults.TYPO_HIGH), 0.0001)
    }

    @Test
    fun `typing delay scales with speed and caps`() {
        val tenChars = "十个字的测试消息呀啊"
        assertEquals(3000L, AiRules.typingDelayMs(tenChars, AiDefaults.SPEED_NORMAL, false))
        val slow = AiRules.typingDelayMs("一".repeat(100), AiDefaults.SPEED_SLOW, false)
        val normal = AiRules.typingDelayMs("一".repeat(100), AiDefaults.SPEED_NORMAL, false)
        val fast = AiRules.typingDelayMs("一".repeat(100), AiDefaults.SPEED_FAST, false)
        assertEquals(6000L, slow)
        assertEquals(4500L, normal)
        assertEquals(2925L, fast)
        assertTrue(slow > normal && normal > fast)
        assertEquals(0L, AiRules.firstBubbleDelayMs(tenChars, AiDefaults.SPEED_NORMAL, false, 5000))
        assertEquals(1000L, AiRules.firstBubbleDelayMs(tenChars, AiDefaults.SPEED_NORMAL, false, 2000))
    }

    @Test
    fun `bubble gap stays in a human range`() {
        val random = Random(42)
        repeat(100) {
            val gap = AiRules.bubbleGapMs(AiDefaults.SPEED_NORMAL, false, random)
            assertTrue(gap in 300L..2200L)
        }
    }

    @Test
    fun `active hours handle day boundaries and cross midnight`() {
        assertTrue(AiRules.isWithinActiveHours(8 * 60, "08:00", "23:00"))
        assertTrue(AiRules.isWithinActiveHours(22 * 60 + 59, "08:00", "23:00"))
        assertFalse(AiRules.isWithinActiveHours(23 * 60, "08:00", "23:00"))
        assertFalse(AiRules.isWithinActiveHours(7 * 60 + 59, "08:00", "23:00"))
        assertTrue(AiRules.isWithinActiveHours(23 * 60, "23:00", "08:00"))
        assertTrue(AiRules.isWithinActiveHours(2 * 60, "23:00", "08:00"))
        assertFalse(AiRules.isWithinActiveHours(12 * 60, "23:00", "08:00"))
        // 非法时间退回默认 08:00–23:00
        assertTrue(AiRules.isWithinActiveHours(12 * 60, "bad", "bad"))
        assertFalse(AiRules.isWithinActiveHours(23 * 60 + 30, "bad", "bad"))
        assertEquals("08:05", AiRules.normalizeClock("8:05"))
        assertEquals("23:00", AiRules.normalizeClock(" 23:00 "))
        assertNull(AiRules.normalizeClock("24:00"))
        assertNull(AiRules.normalizeClock("08:60"))
        assertNull(AiRules.normalizeClock("八点"))
    }

    @Test
    fun `non text messages become readable placeholders`() {
        assertEquals("[对方发来一张图片]", AiRules.incomingPlaceholder(Message.KIND_IMAGE))
        assertEquals("[对方发来一条语音]", AiRules.incomingPlaceholder(Message.KIND_VOICE))
        assertEquals("[对方发来一个表情]", AiRules.incomingPlaceholder(Message.KIND_STICKER))
        assertNull(AiRules.incomingPlaceholder(Message.KIND_TEXT))
        assertEquals("[你发了一张图片]", AiRules.outgoingPlaceholder(Message.KIND_IMAGE))
    }

    @Test
    fun `quote excerpt is single line and truncated`() {
        assertEquals("一二三…", AiRules.quoteExcerpt("一二三四", 3))
        assertEquals("a b c", AiRules.quoteExcerpt("a\n  b\tc"))
        assertTrue(AiRules.shouldQuote(true, true, alwaysZeroRandom))
        assertFalse(AiRules.shouldQuote(false, true, alwaysZeroRandom))
        assertFalse(AiRules.shouldQuote(true, false, alwaysZeroRandom))
    }

    @Test
    fun `prompt keeps persona time and hard boundaries and converts history`() {
        val ai = Member(id = 2, name = "麦麦", isAi = true)
        val human = Member(id = 1, name = "天喵")
        val profile = AiProfile(memberId = 2, persona = "你是麦麦。")
        val now = ZonedDateTime.of(2026, 12, 28, 21, 30, 0, 0, ZoneId.of("Asia/Shanghai"))
        val system = AiPrompt.buildSystemPrompt(profile, ai, human, now, false)
        assertTrue(system.contains("你是麦麦"))
        assertTrue(system.contains("天喵"))
        assertTrue(system.contains("21:30"))
        assertTrue(system.contains("底线"))
        assertTrue(system.contains("不列 1234"))
        assertFalse(system.contains("你有点困"))
        val sleepy = AiPrompt.buildSystemPrompt(profile, ai, human, now, true)
        assertTrue(sleepy.contains("你有点困"))

        val history = listOf(
            Message(id = 1, conversationId = 1, senderContactId = null, kind = Message.KIND_IMAGE, createdAt = 1),
            Message(id = 2, conversationId = 1, senderContactId = null, kind = Message.KIND_TEXT, text = "在吗", createdAt = 2),
            Message(id = 3, conversationId = 1, senderContactId = 5, kind = Message.KIND_TEXT, text = "在的", createdAt = 3),
            Message(id = 4, conversationId = 1, senderContactId = null, kind = Message.KIND_STICKER, text = "builtin:x", createdAt = 4),
            Message(
                id = 5,
                conversationId = 1,
                senderContactId = null,
                kind = Message.KIND_TEXT,
                text = "没发出去",
                createdAt = 5,
                status = Message.STATUS_FAILED,
            ),
        )
        val messages = AiPrompt.buildChatMessages(history, aiContactId = 5)
        assertEquals(
            listOf(
                "user" to "[对方发来一张图片]",
                "user" to "在吗",
                "assistant" to "在的",
                "user" to "[对方发来一个表情]",
            ),
            messages.map { it.role to it.content },
        )
        assertEquals("在吗", AiPrompt.lastHumanText(history))
    }
}
