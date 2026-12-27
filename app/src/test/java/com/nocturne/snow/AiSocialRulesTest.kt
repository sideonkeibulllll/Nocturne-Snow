package com.nocturne.snow

import com.nocturne.snow.data.AffectionRules
import com.nocturne.snow.data.AffectionStage
import com.nocturne.snow.data.AiAffection
import com.nocturne.snow.data.AiDefaults
import com.nocturne.snow.data.AiExpression
import com.nocturne.snow.data.AiMemory
import com.nocturne.snow.data.AiProfile
import com.nocturne.snow.data.AiPrompt
import com.nocturne.snow.data.ExpressionRules
import com.nocturne.snow.data.GroupMessage
import com.nocturne.snow.data.GroupRules
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemoryRules
import com.nocturne.snow.data.NotificationRules
import com.nocturne.snow.data.ProactiveRules
import com.nocturne.snow.data.ScheduleRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

class AiSocialRulesTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun millis(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `affection stages cover every boundary and display rounds`() {
        assertEquals(AffectionStage.STRANGER, AffectionRules.stageOf(0.0))
        assertEquals(AffectionStage.STRANGER, AffectionRules.stageOf(19.9))
        assertEquals(AffectionStage.ACQUAINTANCE, AffectionRules.stageOf(20.0))
        assertEquals(AffectionStage.ACQUAINTANCE, AffectionRules.stageOf(39.9))
        assertEquals(AffectionStage.FAMILIAR, AffectionRules.stageOf(40.0))
        assertEquals(AffectionStage.FAMILIAR, AffectionRules.stageOf(59.9))
        assertEquals(AffectionStage.CLOSE, AffectionRules.stageOf(60.0))
        assertEquals(AffectionStage.CLOSE, AffectionRules.stageOf(79.9))
        assertEquals(AffectionStage.DEPENDENT, AffectionRules.stageOf(80.0))
        assertEquals(AffectionStage.DEPENDENT, AffectionRules.stageOf(100.0))
        assertEquals(45, AffectionRules.displayScore(45.4))
        assertEquals(46, AffectionRules.displayScore(45.5))
        assertEquals("关系：熟悉 · 45", AffectionRules.relationText(45.4))
    }

    @Test
    fun `affection gain respects daily cap and max score`() {
        val day = "2026-12-28"
        val next = "2026-12-29"
        var score = 30.0
        var todayGain = 0.0
        var lastDay = ""
        // 第一次聊天 +1
        var r = AffectionRules.applyGain(score, todayGain, lastDay, 1.0, day)
        assertEquals(1.0, r.delta, 0.0001)
        score = r.score; todayGain = r.todayGain; lastDay = day
        // 回复主动消息 +2
        r = AffectionRules.applyGain(score, todayGain, lastDay, 2.0, day)
        assertEquals(2.0, r.delta, 0.0001)
        score = r.score; todayGain = r.todayGain
        // 群聊被叫 +1
        r = AffectionRules.applyGain(score, todayGain, lastDay, 1.0, day)
        assertEquals(1.0, r.delta, 0.0001)
        score = r.score; todayGain = r.todayGain
        // 再 +2 只到每天上限 5
        r = AffectionRules.applyGain(score, todayGain, lastDay, 2.0, day)
        assertEquals(1.0, r.delta, 0.0001)
        assertEquals(5.0, r.todayGain, 0.0001)
        assertEquals(35.0, r.score, 0.0001)
        score = r.score; todayGain = r.todayGain
        // 到顶后当天不再涨
        r = AffectionRules.applyGain(score, todayGain, lastDay, 1.0, day)
        assertEquals(0.0, r.delta, 0.0001)
        assertEquals(35.0, r.score, 0.0001)
        // 跨天重置
        r = AffectionRules.applyGain(score, todayGain, lastDay, 2.0, next)
        assertEquals(2.0, r.delta, 0.0001)
        assertEquals(37.0, r.score, 0.0001)
        // 总分不超过 100
        r = AffectionRules.applyGain(99.5, 0.0, "", 5.0, next)
        assertEquals(100.0, r.score, 0.0001)
        assertEquals(0.5, r.delta, 0.0001)
        // 非法/零增量不变
        r = AffectionRules.applyGain(50.0, 2.0, day, 0.0, day)
        assertEquals(0.0, r.delta, 0.0001)
        assertEquals(50.0, r.score, 0.0001)
    }

    @Test
    fun `round gain happens every five rounds up to three times a day`() {
        assertFalse(AffectionRules.shouldRoundGain(0))
        assertFalse(AffectionRules.shouldRoundGain(1))
        assertFalse(AffectionRules.shouldRoundGain(4))
        assertTrue(AffectionRules.shouldRoundGain(5))
        assertFalse(AffectionRules.shouldRoundGain(6))
        assertTrue(AffectionRules.shouldRoundGain(10))
        assertTrue(AffectionRules.shouldRoundGain(15))
        assertFalse(AffectionRules.shouldRoundGain(20))
    }

    @Test
    fun `decay starts on the eighth day without chat and floors at ten`() {
        val lastChat = LocalDate.of(2026, 12, 1)
        // 第 1～7 天不衰减
        val day7 = AffectionRules.applyDecay(50.0, lastChat, null, LocalDate.of(2026, 12, 8))
        assertEquals(50.0, day7.score, 0.0001)
        assertEquals(0.0, day7.delta, 0.0001)
        // 第 8 天 -0.5
        val day8 = AffectionRules.applyDecay(50.0, lastChat, null, LocalDate.of(2026, 12, 9))
        assertEquals(49.5, day8.score, 0.0001)
        assertEquals(-0.5, day8.delta, 0.0001)
        assertEquals("2026-12-09", day8.lastDecayDay)
        // 已经结算到第 8 天，第 10 天只补 2 天
        val day10 = AffectionRules.applyDecay(49.5, lastChat, LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 11))
        assertEquals(48.5, day10.score, 0.0001)
        assertEquals(-1.0, day10.delta, 0.0001)
        // 同一天重复结算不重复扣
        val same = AffectionRules.applyDecay(48.5, lastChat, LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 11))
        assertEquals(48.5, same.score, 0.0001)
        assertEquals(0.0, same.delta, 0.0001)
        // 最低 10
        val floor = AffectionRules.applyDecay(11.0, lastChat, null, LocalDate.of(2026, 12, 20))
        assertEquals(10.0, floor.score, 0.0001)
        assertEquals(-1.0, floor.delta, 0.0001)
        val atFloor = AffectionRules.applyDecay(10.0, lastChat, null, LocalDate.of(2026, 12, 20))
        assertEquals(10.0, atFloor.score, 0.0001)
        assertEquals(0.0, atFloor.delta, 0.0001)
        // 从没聊过不衰减
        val never = AffectionRules.applyDecay(30.0, null, null, LocalDate.of(2026, 12, 20))
        assertEquals(30.0, never.score, 0.0001)
        // 展示分数按当前日期实时算衰减
        val lastChatAt = millis(2026, 12, 1, 12, 0)
        assertEquals(49.5, AffectionRules.decayedScore(50.0, lastChatAt, "", LocalDate.of(2026, 12, 9), zone), 0.0001)
    }

    @Test
    fun `proactive limits intervals and backoff follow level and unanswered streak`() {
        assertEquals(1, ProactiveRules.dailyLimit(AiDefaults.PROACTIVE_LOW))
        assertEquals(2, ProactiveRules.dailyLimit(AiDefaults.PROACTIVE_MEDIUM))
        assertEquals(4, ProactiveRules.dailyLimit(AiDefaults.PROACTIVE_HIGH))
        assertEquals(8 * 3600_000L, ProactiveRules.baseIntervalMs(AiDefaults.PROACTIVE_LOW))
        assertEquals(4 * 3600_000L, ProactiveRules.baseIntervalMs(AiDefaults.PROACTIVE_MEDIUM))
        assertEquals(2 * 3600_000L, ProactiveRules.baseIntervalMs(AiDefaults.PROACTIVE_HIGH))
        // 一次未回不退避；连续两次没被回后下一次翻倍；继续翻倍但最长 24h
        assertEquals(4 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_MEDIUM, 1))
        assertEquals(8 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_MEDIUM, 2))
        assertEquals(16 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_MEDIUM, 3))
        assertEquals(24 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_MEDIUM, 4))
        assertEquals(24 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_HIGH, 99))
        assertEquals(24 * 3600_000L, ProactiveRules.effectiveIntervalMs(AiDefaults.PROACTIVE_LOW, 10))
    }

    @Test
    fun `proactive probability is clamped and rises with affection and missed days`() {
        val lowStranger = ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_LOW, 0.0, 0)
        val highDependent = ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_HIGH, 95.0, 0)
        assertTrue(highDependent > lowStranger)
        val missed = ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_MEDIUM, 50.0, 5)
        val fresh = ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_MEDIUM, 50.0, 0)
        assertTrue(missed > fresh)
        assertTrue(ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_HIGH, 100.0, 99) <= 0.95)
        assertTrue(ProactiveRules.triggerProbability(AiDefaults.PROACTIVE_LOW, 0.0, 0) >= 0.05)
    }

    @Test
    fun `proactive slots cover morning noon evening night inside active hours`() {
        assertNull(ProactiveRules.slotFor(6 * 60 + 29))
        assertEquals(ProactiveRules.Slot.MORNING, ProactiveRules.slotFor(6 * 60 + 30))
        assertEquals(ProactiveRules.Slot.MORNING, ProactiveRules.slotFor(9 * 60 + 29))
        assertNull(ProactiveRules.slotFor(9 * 60 + 30))
        assertEquals(ProactiveRules.Slot.NOON, ProactiveRules.slotFor(12 * 60))
        assertNull(ProactiveRules.slotFor(15 * 60))
        assertEquals(ProactiveRules.Slot.EVENING, ProactiveRules.slotFor(18 * 60))
        assertEquals(ProactiveRules.Slot.NIGHT, ProactiveRules.slotFor(22 * 60))
        assertNull(ProactiveRules.slotFor(23 * 60))
        // 稳定伪随机：同一 key 永远一致；概率 1 / 0 恒真 / 恒假
        assertEquals(
            ProactiveRules.stableRoll("slot:1:2:2026-12-28:noon"),
            ProactiveRules.stableRoll("slot:1:2:2026-12-28:noon"),
            0.0,
        )
        assertTrue(ProactiveRules.roll("any", 1.0))
        assertFalse(ProactiveRules.roll("any", 0.0))
    }

    @Test
    fun `dated agreements are extracted from memory text`() {
        val today = LocalDate.of(2026, 12, 28) // 周一
        val text = "明天面试，后天要早起。12月30日交报告，周五聚餐，1月2号复查。"
        val list = ProactiveRules.extractAgreements(text, today)
        assertTrue(list.any { it.date == "2026-12-29" && it.label.contains("明天面试") })
        assertTrue(list.any { it.date == "2026-12-30" && it.label.contains("后天要早起") })
        assertTrue(list.any { it.date == "2026-12-30" && it.label.contains("12月30日交报告") })
        assertTrue(list.any { it.date == "2027-01-01" && it.label.contains("周五聚餐") })
        assertTrue(list.any { it.date == "2027-01-02" && it.label.contains("1月2号复查") })
        // 已过去的日期不再当约定
        assertTrue(ProactiveRules.extractAgreements("12月1日去医院", today).isEmpty())
        // 编码解码往返
        val encoded = ProactiveRules.encodeAgreements(list)
        val decoded = ProactiveRules.decodeAgreements(encoded)
        assertEquals(list.size, decoded.size)
        assertEquals(list.first(), decoded.first())
    }

    @Test
    fun `summary tail and trigger cooldown keep reasons from repeating`() {
        assertEquals("明天面试记得准备", ProactiveRules.summaryTail("聊了聊工作。\n明天面试记得准备"))
        assertEquals("第二句", ProactiveRules.summaryTail("第一句。第二句！"))
        assertNull(ProactiveRules.summaryTail("   "))
        val now = 1_000_000_000L
        var raw = ""
        assertFalse(ProactiveRules.isTriggerCoolingDown(raw, "slot:noon", now))
        raw = ProactiveRules.recordTrigger(raw, "slot:noon", now)
        assertTrue(ProactiveRules.isTriggerCoolingDown(raw, "slot:noon", now + 1000))
        assertFalse(ProactiveRules.isTriggerCoolingDown(raw, "slot:evening", now + 1000))
        assertFalse(ProactiveRules.isTriggerCoolingDown(raw, "slot:noon", now + ProactiveRules.TRIGGER_COOLDOWN_MS))
        raw = ProactiveRules.recordTrigger(raw, "slot:evening", now + 2000)
        assertTrue(ProactiveRules.isTriggerCoolingDown(raw, "slot:noon", now + 3000))
        assertTrue(ProactiveRules.isTriggerCoolingDown(raw, "slot:evening", now + 3000))
    }

    @Test
    fun `scheduled rules compute next once fire and catch up windows`() {
        val now = millis(2026, 12, 28, 10, 0)
        // 今天还没到点 → 今天
        assertEquals(millis(2026, 12, 28, 10, 2), ScheduleRules.nextOnceFireAt(now, "10:02", zone))
        // 今天已经过了 → 明天
        assertEquals(millis(2026, 12, 29, 9, 0), ScheduleRules.nextOnceFireAt(now, "09:00", zone))
        assertNull(ScheduleRules.nextOnceFireAt(now, "25:00", zone))
        assertEquals(millis(2026, 12, 28, 9, 0), ScheduleRules.todayTarget(now, "09:00", zone))
        assertEquals(millis(2026, 12, 29, 9, 0), ScheduleRules.nextDailyTargetAfter(now, "09:00", zone))
        assertEquals(millis(2026, 12, 28, 10, 2), ScheduleRules.nextDailyTargetAfter(now, "10:02", zone))
        // 24 小时内可补发一次；超过 24 小时过期
        val fireAt = millis(2026, 12, 28, 9, 0)
        assertTrue(ScheduleRules.withinCatchUp(fireAt, fireAt + 1))
        assertTrue(ScheduleRules.withinCatchUp(fireAt, fireAt + ScheduleRules.CATCH_UP_WINDOW_MS))
        assertFalse(ScheduleRules.withinCatchUp(fireAt, fireAt - 1))
        assertFalse(ScheduleRules.onceExpired(fireAt, fireAt + ScheduleRules.CATCH_UP_WINDOW_MS))
        assertTrue(ScheduleRules.onceExpired(fireAt, fireAt + ScheduleRules.CATCH_UP_WINDOW_MS + 1))
        assertEquals("仅一次", ScheduleRules.repeatLabel(ScheduleRules.REPEAT_ONCE))
        assertEquals("每天", ScheduleRules.repeatLabel(ScheduleRules.REPEAT_DAILY))
    }

    @Test
    fun `expression parser keeps at most three well formed patterns`() {
        val raw = """
            1. 当对方说累了时，可以 先安慰一句，别急着讲道理
            - 当被夸的时候，可以不好意思地转移话题
            * 当深夜聊天时，可以 说话更慢更轻一点
            当对方问吃了没时，可以反问回去
            这行不是表达习惯
        """.trimIndent()
        val learned = ExpressionRules.parseLearned(raw)
        assertEquals(3, learned.size)
        assertEquals("对方说累了" to "先安慰一句，别急着讲道理", learned[0])
        assertEquals("被夸" to "不好意思地转移话题", learned[1])
        assertEquals("深夜聊天" to "说话更慢更轻一点", learned[2])
        assertTrue(ExpressionRules.parseLearned("没有可学的").isEmpty())
        assertEquals("对方难过" to "先抱抱", ExpressionRules.normalizeManual("  对方难过 ", " 先抱抱。"))
        assertNull(ExpressionRules.normalizeManual(" ", "可以"))
        assertNull(ExpressionRules.normalizeManual("当", " "))
    }

    @Test
    fun `expression pick avoids repeating the last one`() {
        val list = listOf(
            AiExpression(id = 1, aiMemberId = 1, humanMemberId = 2, situation = "a", expression = "b"),
            AiExpression(id = 2, aiMemberId = 1, humanMemberId = 2, situation = "c", expression = "d"),
        )
        val random = Random(7)
        repeat(20) {
            val picked = ExpressionRules.pick(list, lastExpressionId = 1, random = random)
            assertNotNull(picked)
            assertEquals(2L, picked!!.id)
        }
        val single = listOf(AiExpression(id = 5, aiMemberId = 1, humanMemberId = 2, situation = "a", expression = "b"))
        assertEquals(5L, ExpressionRules.pick(single, 5, random)?.id)
        assertNull(ExpressionRules.pick(emptyList(), 0, random))
    }

    @Test
    fun `memory rules truncate and parse model sections`() {
        val longProfile = "字".repeat(700)
        val clipped = MemoryRules.truncateProfile(longProfile)
        assertEquals(MemoryRules.PROFILE_MAX, clipped.length)
        assertTrue(clipped.endsWith("…"))
        val longSummary = "记".repeat(900)
        assertEquals(MemoryRules.SUMMARY_MAX, MemoryRules.truncateSummary(longSummary).length)

        val raw = "好的，更新如下：\n【画像】\n天喵，喜欢深夜聊天，雷区是被催睡。\n【共同记忆】\n聊过周末去看雪，还没定时间。"
        val update = MemoryRules.parseUpdate(raw, "旧画像", "旧摘要")
        assertNotNull(update)
        assertEquals("天喵，喜欢深夜聊天，雷区是被催睡。", update!!.profile)
        assertEquals("聊过周末去看雪，还没定时间。", update.summary)
        // 反向顺序也能解析
        val reversed = "[共同记忆]\n新摘要\n[画像]\n新画像"
        val u2 = MemoryRules.parseUpdate(reversed, "旧", "旧")
        assertEquals("新画像", u2?.profile)
        assertEquals("新摘要", u2?.summary)
        // 只有一段时保留另一段旧值
        val partial = MemoryRules.parseUpdate("【画像】\n只有画像", "旧画像", "旧摘要")
        assertEquals("只有画像", partial?.profile)
        assertEquals("旧摘要", partial?.summary)
        // 没有段落标记时不覆盖旧记忆
        assertNull(MemoryRules.parseUpdate("模型随便说了一句", "旧画像", "旧摘要"))
        assertNull(MemoryRules.parseUpdate("   ", "旧画像", "旧摘要"))
    }

    @Test
    fun `group rules detect name calls and limit interjections`() {
        val names = GroupRules.namesFor("麦麦", "小麦、麦子, 麦")
        assertTrue(names.contains("麦麦"))
        assertTrue(names.contains("小麦"))
        assertTrue(names.contains("麦子"))
        assertTrue(GroupRules.isCalled("@麦麦 在吗", names))
        assertTrue(GroupRules.isCalled("麦麦今天怎么样", names))
        assertTrue(GroupRules.isCalled("小麦出来玩", names))
        assertFalse(GroupRules.isCalled("今天天气不错", names))
        assertFalse(GroupRules.isCalled("", names))
        assertFalse(GroupRules.isCalled("麦麦", listOf("别的人")))
        val now = 10_000_000L
        assertTrue(GroupRules.canInterject(0L, 0, now))
        assertFalse(GroupRules.canInterject(now - 1000, 0, now))
        assertTrue(GroupRules.canInterject(now - GroupRules.PROACTIVE_COOLDOWN_MS, 0, now))
        assertFalse(GroupRules.canInterject(now - GroupRules.PROACTIVE_COOLDOWN_MS, GroupRules.PROACTIVE_DAILY_LIMIT, now))
        assertTrue(GroupRules.shouldInterject("k", 1.0))
        assertFalse(GroupRules.shouldInterject("k", 0.0))
    }

    @Test
    fun `notification summary is single line and truncated`() {
        assertEquals("你好 世界", NotificationRules.summary("你好\n\n世界  "))
        val long = "字".repeat(100)
        val s = NotificationRules.summary(long)
        assertEquals(NotificationRules.SUMMARY_MAX, s.length)
        assertTrue(s.endsWith("…"))
        assertEquals("新消息", NotificationRules.summary("  \n "))
        assertFalse(NotificationRules.summary("第一行\n第二行").contains("\n"))
    }

    @Test
    fun `prompt injects only the current humans memory expression and relation`() {
        val ai = Member(id = 2, name = "麦麦", isAi = true)
        val human = Member(id = 1, name = "天喵")
        val profile = AiProfile(memberId = 2, persona = "你是麦麦。", replyLength = AiDefaults.REPLY_NORMAL)
        val now = ZonedDateTime.of(2026, 12, 28, 21, 30, 0, 0, zone)
        val memory = AiMemory(aiMemberId = 2, humanMemberId = 1, profile = "天喵喜欢喝热牛奶", summary = "聊过周末去看雪")
        val expression = AiExpression(id = 9, aiMemberId = 2, humanMemberId = 1, situation = "对方说累了", expression = "先安慰一句")
        val affection = AiAffection(aiMemberId = 2, humanMemberId = 1, score = 45.0, lastChatAt = now.toInstant().toEpochMilli())
        val system = AiPrompt.buildSystemPrompt(profile, ai, human, now, false, memory, expression, affection)
        assertTrue(system.contains("天喵喜欢喝热牛奶"))
        assertTrue(system.contains("聊过周末去看雪"))
        assertTrue(system.contains("当对方说累了时，可以先安慰一句"))
        assertTrue(system.contains("熟悉（好感度 45）"))
        assertTrue(system.contains("你是麦麦"))

        // 群聊提示词只带当前发言人的记忆卡
        val groupSystem = AiPrompt.buildGroupSystemPrompt(
            profile = profile,
            aiMember = ai,
            groupName = "全员群",
            speakerName = "天喵",
            memberNames = listOf("天喵", "Luna", "麦麦"),
            now = now,
            outsideActiveHours = false,
            memory = memory,
            expression = expression,
            affection = affection,
        )
        assertTrue(groupSystem.contains("全员群"))
        assertTrue(groupSystem.contains("天喵喜欢喝热牛奶"))
        assertTrue(groupSystem.contains("熟悉（好感度 45）"))

        // 群聊记录：AI 自己的话当 assistant，其他人的话带名字当 user
        val history = listOf(
            GroupMessage(id = 1, groupId = 1, senderContactId = null, kind = "TEXT", text = "大家好", createdAt = 1),
            GroupMessage(id = 2, groupId = 1, senderContactId = 7, kind = "TEXT", text = "麦麦在吗", createdAt = 2),
            GroupMessage(id = 3, groupId = 1, senderContactId = 8, kind = "TEXT", text = "在的", createdAt = 3),
            GroupMessage(id = 4, groupId = 1, senderContactId = 9, kind = "TEXT", text = "没发出去", createdAt = 4, status = "FAILED"),
        )
        val chat = AiPrompt.buildGroupChatMessages(history, aiContactId = 8, ownerName = "天喵", contactNames = mapOf(7L to "天喵"))
        assertEquals(3, chat.size)
        assertEquals("user", chat[0].role)
        assertEquals("天喵：大家好", chat[0].content)
        assertEquals("user", chat[1].role)
        assertEquals("天喵：麦麦在吗", chat[1].content)
        assertEquals("assistant", chat[2].role)
        assertEquals("在的", chat[2].content)
    }

    @Test
    fun `background prompts describe memory expression and proactive tasks`() {
        val ai = Member(id = 2, name = "麦麦", isAi = true)
        val human = Member(id = 1, name = "天喵")
        val memPrompt = AiPrompt.buildMemoryUpdateMessages(ai, human, "旧画像", "旧摘要", "天喵：明天面试\n麦麦：加油")
        assertEquals("system", memPrompt[0].role)
        assertTrue(memPrompt[0].content.contains("【画像】"))
        assertTrue(memPrompt[0].content.contains("【共同记忆】"))
        assertTrue(memPrompt[1].content.contains("明天面试"))
        val exprPrompt = AiPrompt.buildExpressionLearnMessages(ai, human, "天喵：好累\n麦麦：抱抱")
        assertTrue(exprPrompt[0].content.contains("当……时，可以……"))
        assertTrue(exprPrompt[1].content.contains("好累"))
        val proactive = AiPrompt.buildProactiveMessages(
            profile = AiProfile(memberId = 2, persona = "你是麦麦。"),
            aiMember = ai,
            humanMember = human,
            now = ZonedDateTime.of(2026, 12, 28, 21, 30, 0, 0, zone),
            outsideActiveHours = false,
            memory = AiMemory(aiMemberId = 2, humanMemberId = 1, profile = "对方明天面试"),
            expression = null,
            affection = AiAffection(aiMemberId = 2, humanMemberId = 1, score = 65.0),
            reason = "现在是睡前，想主动和对方说句话",
            topic = "面试",
            scheduled = false,
        )
        assertTrue(proactive[0].content.contains("主动"))
        assertTrue(proactive[0].content.contains("对方明天面试"))
        assertTrue(proactive[0].content.contains("亲近（好感度 65）"))
        assertTrue(proactive[0].content.contains("面试"))
        assertEquals("user", proactive[1].role)
    }
}
