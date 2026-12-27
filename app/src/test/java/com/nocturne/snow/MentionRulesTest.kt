package com.nocturne.snow

import com.nocturne.snow.data.MentionCandidate
import com.nocturne.snow.data.MentionCodec
import com.nocturne.snow.data.MentionFlags
import com.nocturne.snow.data.MentionQuery
import com.nocturne.snow.data.MentionRecord
import com.nocturne.snow.data.MentionRules
import com.nocturne.snow.data.NotificationRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionRulesTest {

    private val nova = MentionCandidate(memberId = 1L, isAi = false, name = "Nova")
    private val mai = MentionCandidate(memberId = 2L, isAi = true, name = "麦麦")
    private val luna = MentionCandidate(memberId = null, isAi = false, name = "Luna")

    @Test
    fun `recognize prefers the longest name and keeps order`() {
        val xiao = MentionCandidate(10L, false, "小")
        val xiaoMing = MentionCandidate(11L, false, "小明")
        val xiaoMingMing = MentionCandidate(12L, false, "小明明")
        val records = MentionRules.recognize(
            "@小明明 和 @Nova 还有 @小明 还有 @小",
            listOf(xiao, xiaoMing, xiaoMingMing, nova),
        )
        assertEquals(listOf("小明明", "Nova", "小明", "小"), records.map { it.name })
        assertEquals(listOf(12L, 1L, 11L, 10L), records.map { it.memberId })
    }

    @Test
    fun `recognize dedupes repeated mentions of the same target`() {
        val records = MentionRules.recognize("@Nova 你好 @Nova 和 @Nova", listOf(nova))
        assertEquals(1, records.size)
        assertEquals("Nova", records[0].name)
    }

    @Test
    fun `recognize ignores unknown names, departed members and ascii word prefixes`() {
        val al = MentionCandidate(3L, false, "Al")
        assertTrue(MentionRules.recognize("@不存在", listOf(nova, luna)).isEmpty())
        // 只有 Al 这个候选时，@Alice 不能算 @Al
        assertTrue(MentionRules.recognize("@Alice", listOf(al)).isEmpty())
        // 中文名后面紧跟中文正文仍算有效 @
        assertEquals(listOf("麦麦"), MentionRules.recognize("@麦麦你好", listOf(mai)).map { it.name })
    }

    @Test
    fun `hand typed and inserted mentions are recognized`() {
        val hand = MentionRules.recognize("今天 @Nova 和 @Luna 一起", listOf(nova, luna))
        assertEquals(listOf("Nova", "Luna"), hand.map { it.name })
        assertEquals(listOf<Long?>(1L, null), hand.map { it.memberId })

        val inserted = MentionRules.insertMention("", 0, "Nova")
        assertEquals("@Nova ", inserted.text)
        assertEquals(6, inserted.cursor)
        assertTrue(inserted.inserted)
        assertEquals(listOf("Nova"), MentionRules.recognize(inserted.text, listOf(nova)).map { it.name })
    }

    @Test
    fun `insertMention separates from surrounding text and inserts at cursor`() {
        val start = MentionRules.insertMention("", 0, "Nova")
        assertEquals("@Nova ", start.text)
        assertEquals(6, start.cursor)

        val afterText = MentionRules.insertMention("你好", 2, "Nova")
        assertEquals("你好 @Nova ", afterText.text)
        assertEquals(9, afterText.cursor)

        val middle = MentionRules.insertMention("你好世界", 2, "Nova")
        assertEquals("你好 @Nova 世界", middle.text)
        assertEquals(9, middle.cursor)

        val spaced = MentionRules.insertMention("你好  世界", 3, "Nova")
        assertEquals("你好 @Nova 世界", spaced.text)
        assertEquals(8, spaced.cursor)

        val newline = MentionRules.insertMention("你好\n", 3, "Nova")
        assertEquals("你好\n@Nova ", newline.text)
        assertEquals(9, newline.cursor)

        val clipped = MentionRules.insertMention("abc", 99, "Nova")
        assertEquals("abc @Nova ", clipped.text)
        assertEquals(10, clipped.cursor)
    }

    @Test
    fun `insertMention does not duplicate an existing mention`() {
        val text = "hi @Nova there"
        val again = MentionRules.insertMention(text, text.length, "Nova")
        assertFalse(again.inserted)
        assertEquals(text, again.text)
        assertEquals(text.length, again.cursor)

        val noSpace = MentionRules.insertMention("@Nova2", 6, "Nova")
        assertTrue(noSpace.inserted)
        assertEquals("@Nova2 @Nova ", noSpace.text)
    }

    @Test
    fun `activeQuery finds the @ query before cursor and stops at whitespace`() {
        assertEquals(MentionQuery(0, 1, ""), MentionRules.activeQuery("@", 1))
        assertEquals(MentionQuery(2, 5, "No"), MentionRules.activeQuery("你好@No", 5))
        assertEquals(MentionQuery(3, 6, "No"), MentionRules.activeQuery("你好 @No", 6))
        assertNull(MentionRules.activeQuery("你好@No ", 6))
        assertNull(MentionRules.activeQuery("hello", 5))
        assertNull(MentionRules.activeQuery("a@b@c", 5))
        assertNull(MentionRules.activeQuery("", 0))
    }

    @Test
    fun `filterCandidates matches prefix case-insensitively`() {
        val names = listOf("Nova", "麦麦", "Novak", "alice", "Nova", " ")
        assertEquals(listOf("Nova", "麦麦", "Novak", "alice"), MentionRules.filterCandidates(names, ""))
        assertEquals(listOf("Nova", "Novak"), MentionRules.filterCandidates(names, "no"))
        assertEquals(listOf("Nova", "Novak"), MentionRules.filterCandidates(names, "No"))
        assertEquals(listOf("麦麦"), MentionRules.filterCandidates(names, "麦"))
        assertTrue(MentionRules.filterCandidates(names, "zzz").isEmpty())
    }

    @Test
    fun `applyCandidate replaces the typed query with name and trailing space`() {
        val replaced = MentionRules.applyCandidate("你好@No", 5, "Nova")
        assertTrue(replaced.inserted)
        assertEquals("你好@Nova ", replaced.text)
        assertEquals(8, replaced.cursor)

        val withTail = MentionRules.applyCandidate("你好@No 世界", 5, "Nova")
        assertEquals("你好@Nova  世界", withTail.text)
        assertEquals(8, withTail.cursor)

        val noQuery = MentionRules.applyCandidate("你好", 2, "Nova")
        assertFalse(noQuery.inserted)
        assertEquals("你好", noQuery.text)
    }

    @Test
    fun `findMentionRanges highlights longest names and ignores partial ascii words`() {
        val text = "@Nova 和 @Nova2 和 @麦麦 和 @Luna"
        val names = listOf("Nova", "Nova2", "麦麦", "Luna")
        val found = MentionRules.findMentionRanges(text, names).map { text.substring(it) }
        assertEquals(listOf("@Nova", "@Nova2", "@麦麦", "@Luna"), found)

        assertTrue(MentionRules.findMentionRanges("@Nova2", listOf("Nova")).isEmpty())
        val twice = MentionRules.findMentionRanges("@Nova @Nova", listOf("Nova"))
        assertEquals(listOf("@Nova", "@Nova"), twice.map { "@Nova @Nova".substring(it) })
    }

    @Test
    fun `codec round trips records and sanitizes separators`() {
        val records = listOf(
            MentionRecord(1L, false, "Nova"),
            MentionRecord(null, false, "Luna"),
            MentionRecord(5L, true, "麦麦"),
            MentionRecord(1L, false, "Nova"),
        )
        val raw = MentionCodec.encode(records)
        assertEquals(
            listOf(
                MentionRecord(1L, false, "Nova"),
                MentionRecord(null, false, "Luna"),
                MentionRecord(5L, true, "麦麦"),
            ),
            MentionCodec.decode(raw),
        )
        assertEquals(listOf("Nova", "Luna", "麦麦"), MentionCodec.names(raw))
        assertEquals(emptyList<MentionRecord>(), MentionCodec.decode(""))

        val dirty = MentionCodec.decode(MentionCodec.encode(listOf(MentionRecord(2L, false, "A\nB"))))
        assertEquals("A B", dirty.single().name)
    }

    @Test
    fun `flagsFor marks only mentioned non-ai member who is not the speaker`() {
        val records = listOf(
            MentionRecord(1L, false, "Nova"),
            MentionRecord(2L, true, "麦麦"),
            MentionRecord(null, false, "Luna"),
        )
        assertEquals(
            MentionFlags(mentionMe = true, mentionRead = false, mentionName = "Nova"),
            MentionRules.flagsFor(records, targetMemberId = 1L, targetIsAi = false, speakerMemberId = 9L),
        )
        // 被 @ 的是 AI：不产生 @我
        assertEquals(
            MentionFlags(false, true, ""),
            MentionRules.flagsFor(records, targetMemberId = 2L, targetIsAi = true, speakerMemberId = 9L),
        )
        // 实际发言人本人：不产生 @我
        assertEquals(
            MentionFlags(false, true, ""),
            MentionRules.flagsFor(records, targetMemberId = 1L, targetIsAi = false, speakerMemberId = 1L),
        )
        // 没被 @ 到：不算
        assertEquals(
            MentionFlags(false, true, ""),
            MentionRules.flagsFor(records, targetMemberId = 3L, targetIsAi = false, speakerMemberId = 9L),
        )
        // 普通联系人没有 memberId，不会匹配任何成员
        assertEquals(
            MentionFlags(false, true, ""),
            MentionRules.flagsFor(records, targetMemberId = 4L, targetIsAi = false, speakerMemberId = null),
        )
    }

    @Test
    fun `mention notification title and summary follow the rules`() {
        assertEquals("Nova 在「全员群」@了你", NotificationRules.mentionTitle("Nova", "全员群"))
        assertEquals("Nova 在「全员群」@了你（2 条）", NotificationRules.mentionTitle("Nova", "全员群", 2))
        assertEquals("有人 在「群聊」@了你", NotificationRules.mentionTitle("  ", ""))

        assertEquals("第一行 第二行", NotificationRules.summary("第一行\n第二行"))
        val long = "第一行\n" + "很长的消息内容".repeat(20)
        val summary = NotificationRules.summary(long)
        assertEquals(NotificationRules.SUMMARY_MAX, summary.length)
        assertTrue(summary.endsWith("…"))
        assertFalse(summary.contains("\n"))
        assertEquals("新消息", NotificationRules.summary("  \n "))
    }
}
