package com.nocturne.snow.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Random
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 09-B 的纯规则：好感度、主动陪伴、定时消息、表达学习、记忆整理、群聊触发与通知摘要。
 * 不依赖 Android 与数据库，方便单测与调参。
 */

enum class AffectionStage(val label: String, val tone: String) {
    STRANGER("生疏", "更客气一点，回复简短克制，不要过分亲昵，也不要主动打探太多。"),
    ACQUAINTANCE("初识", "友好自然，保持一点分寸，可以适度关心。"),
    FAMILIAR("熟悉", "像熟悉的朋友一样聊天，轻松自然，可以开点小玩笑。"),
    CLOSE("亲近", "更亲近一些，称呼可以亲昵一点，愿意分享自己的小事，也会主动关心对方。"),
    DEPENDENT("依赖", "非常信任和依赖对方，说话亲昵自然，会撒娇、想念对方，也愿意主动找对方说话。"),
}

object AffectionRules {
    const val INITIAL_SCORE = 30.0
    const val MIN_SCORE = 10.0
    const val MAX_SCORE = 100.0
    const val DAILY_GAIN_CAP = 5.0
    const val ROUNDS_PER_GAIN = 5
    const val MAX_ROUND_GAINS_PER_DAY = 3
    const val FIRST_CHAT_GAIN = 1.0
    const val PROACTIVE_REPLY_GAIN = 2.0
    const val GROUP_CALL_GAIN = 1.0
    const val DECAY_AFTER_DAYS = 7L
    const val DECAY_PER_DAY = 0.5

    fun stageOf(score: Double): AffectionStage = when {
        score < 20.0 -> AffectionStage.STRANGER
        score < 40.0 -> AffectionStage.ACQUAINTANCE
        score < 60.0 -> AffectionStage.FAMILIAR
        score < 80.0 -> AffectionStage.CLOSE
        else -> AffectionStage.DEPENDENT
    }

    fun displayScore(score: Double): Int = score.roundToInt()

    fun stageLabel(score: Double): String = stageOf(score).label

    /** 人类视角资料页的「关系：熟悉 · 45」。 */
    fun relationText(score: Double): String = "关系：${stageLabel(score)} · ${displayScore(score)}"

    data class GainResult(val score: Double, val todayGain: Double, val delta: Double)

    /** 按每日总上限（+5）与总分上限（100）结算一次涨分；同一天先重置当日累计。 */
    fun applyGain(
        score: Double,
        todayGain: Double,
        lastGainDay: String,
        amount: Double,
        day: String,
    ): GainResult {
        if (amount <= 0.0) return GainResult(score, if (lastGainDay == day) todayGain else 0.0, 0.0)
        val usedToday = if (lastGainDay == day) todayGain else 0.0
        val remainingDaily = (DAILY_GAIN_CAP - usedToday).coerceAtLeast(0.0)
        val remainingScore = (MAX_SCORE - score).coerceAtLeast(0.0)
        val delta = min(amount, min(remainingDaily, remainingScore))
        if (delta <= 0.0) return GainResult(score, usedToday, 0.0)
        return GainResult((score + delta).coerceAtMost(MAX_SCORE), usedToday + delta, delta)
    }

    /** 当天聊满第 5 / 10 / 15 轮各 +1（每天最多 +3）；超过 15 轮不再涨。 */
    fun shouldRoundGain(roundCountToday: Int): Boolean =
        roundCountToday > 0 &&
            roundCountToday % ROUNDS_PER_GAIN == 0 &&
            roundCountToday <= ROUNDS_PER_GAIN * MAX_ROUND_GAINS_PER_DAY

    data class DecayResult(val score: Double, val lastDecayDay: String, val delta: Double)

    /**
     * 连续 7 天没聊，从第 8 天起每天 -0.5，最低 10。
     * [lastChatDate] 为 null 表示还没聊过，不衰减；[lastDecayDay] 记录已经结算到哪一天。
     */
    fun applyDecay(
        score: Double,
        lastChatDate: LocalDate?,
        lastDecayDay: LocalDate?,
        today: LocalDate,
    ): DecayResult {
        val keepDay = lastDecayDay?.toString().orEmpty()
        if (lastChatDate == null) return DecayResult(score, keepDay, 0.0)
        var start = lastChatDate.plusDays(DECAY_AFTER_DAYS + 1)
        if (lastDecayDay != null && !lastDecayDay.isBefore(start)) {
            start = lastDecayDay.plusDays(1)
        }
        if (today.isBefore(start)) return DecayResult(score, keepDay, 0.0)
        val days = ChronoUnit.DAYS.between(start, today) + 1
        val rawDelta = -DECAY_PER_DAY * days
        val floorDelta = MIN_SCORE - score
        val delta = if (score <= MIN_SCORE) 0.0 else maxOf(rawDelta, floorDelta)
        val newScore = (score + delta).coerceAtLeast(MIN_SCORE)
        return DecayResult(newScore, today.toString(), delta)
    }

    fun parseDay(raw: String): LocalDate? = runCatching { LocalDate.parse(raw) }.getOrNull()

    fun dateOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    /** 不落库的展示分数：按当前日期算出衰减后的真实值。 */
    fun decayedScore(
        score: Double,
        lastChatAt: Long,
        lastDecayDay: String,
        today: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Double {
        if (lastChatAt <= 0L) return score
        return applyDecay(score, dateOf(lastChatAt, zone), parseDay(lastDecayDay), today).score
    }
}

object ProactiveRules {
    private const val HOUR_MS = 3600_000L
    private const val DAY_MS = 24 * HOUR_MS
    const val TRIGGER_COOLDOWN_MS = DAY_MS

    enum class Slot(val key: String, val label: String, val startMinute: Int, val endMinute: Int) {
        MORNING("morning", "早晨", 6 * 60 + 30, 9 * 60 + 30),
        NOON("noon", "午间", 11 * 60 + 30, 13 * 60 + 30),
        EVENING("evening", "傍晚", 17 * 60 + 30, 19 * 60 + 30),
        NIGHT("night", "睡前", 21 * 60, 23 * 60),
    }

    fun dailyLimit(level: String): Int = when (level) {
        AiDefaults.PROACTIVE_LOW -> 1
        AiDefaults.PROACTIVE_HIGH -> 4
        else -> 2
    }

    fun baseIntervalMs(level: String): Long = when (level) {
        AiDefaults.PROACTIVE_LOW -> 8 * HOUR_MS
        AiDefaults.PROACTIVE_HIGH -> 2 * HOUR_MS
        else -> 4 * HOUR_MS
    }

    /** 连续 2 次主动没被回，下一次间隔翻倍；再没回继续翻倍，最长 24 小时。 */
    fun effectiveIntervalMs(level: String, unansweredStreak: Int): Long {
        val base = baseIntervalMs(level)
        val exp = (unansweredStreak - 1).coerceAtLeast(0)
        val factor = 2.0.pow(exp).coerceAtMost(DAY_MS.toDouble() / base.toDouble())
        return (base * factor).toLong().coerceAtMost(DAY_MS)
    }

    /** 主动意愿：主动度 + 好感阶段 + 几天没聊的想念值。 */
    fun triggerProbability(level: String, score: Double, daysSinceChat: Int): Double {
        val base = when (level) {
            AiDefaults.PROACTIVE_LOW -> 0.35
            AiDefaults.PROACTIVE_HIGH -> 0.75
            else -> 0.55
        }
        val stageFactor = when (AffectionRules.stageOf(score)) {
            AffectionStage.STRANGER -> 0.70
            AffectionStage.ACQUAINTANCE -> 0.85
            AffectionStage.FAMILIAR -> 1.0
            AffectionStage.CLOSE -> 1.15
            AffectionStage.DEPENDENT -> 1.30
        }
        val missBonus = (daysSinceChat.coerceAtLeast(0) * 0.08).coerceAtMost(0.30)
        return (base * stageFactor + missBonus).coerceIn(0.05, 0.95)
    }

    fun slotFor(minuteOfDay: Int): Slot? =
        Slot.entries.firstOrNull { minuteOfDay >= it.startMinute && minuteOfDay < it.endMinute }

    /**
     * 用字符串做种子的稳定伪随机（splitmix64 充分混合），保证同一时段多次 tick 只做一次一致的判定，
     * 且相邻的消息 id / 日期不会落在相近的数值上。
     */
    fun stableRoll(key: String): Double {
        val c1 = 0x9E3779B97F4A7C15uL.toLong()
        val c2 = 0xBF58476D1CE4E5B9uL.toLong()
        val c3 = 0x94D049BB133111EBuL.toLong()
        var z = c1
        for (ch in key) {
            z = z xor ch.code.toLong()
            z += c1
            z = (z xor (z ushr 30)) * c2
            z = (z xor (z ushr 27)) * c3
            z = z xor (z ushr 31)
        }
        return ((z ushr 11).toDouble() / (1L shl 53).toDouble()).coerceIn(0.0, 1.0)
    }

    fun roll(key: String, probability: Double): Boolean = stableRoll(key) < probability.coerceIn(0.0, 1.0)

    data class Agreement(val date: String, val label: String)

    private val RELATIVE = Regex("(今天|明天|后天|大后天)([^，。！？；,.;!?\\n\\s]{1,12})")
    private val MONTH_DAY = Regex("(\\d{1,2})月(\\d{1,2})[日号]([^，。！？；,.;!?\\n\\s]{0,10})")
    private val WEEKDAY = Regex("(?:周|星期|礼拜)([一二三四五六日天])([^，。！？；,.;!?\\n\\s]{0,10})")

    /** 从记忆文本里找出带日期的约定：今天/明天/后天、X月X日、周X，解析成具体日期。 */
    fun extractAgreements(text: String, today: LocalDate): List<Agreement> {
        if (text.isBlank()) return emptyList()
        val found = LinkedHashMap<String, Agreement>()
        fun add(date: LocalDate, label: String) {
            val clean = label.trim().trimEnd('，', ',', '。', '.', '、')
            if (clean.isEmpty()) return
            val key = date.toString() + "|" + clean
            if (found.size < 8) found.putIfAbsent(key, Agreement(date.toString(), clean))
        }
        RELATIVE.findAll(text).forEach { m ->
            val offset = when (m.groupValues[1]) {
                "今天" -> 0L
                "明天" -> 1L
                "后天" -> 2L
                else -> 3L
            }
            add(today.plusDays(offset), m.value)
        }
        MONTH_DAY.findAll(text).forEach { m ->
            val month = m.groupValues[1].toIntOrNull() ?: return@forEach
            val day = m.groupValues[2].toIntOrNull() ?: return@forEach
            val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return@forEach
            val date = if (!thisYear.isBefore(today)) {
                thisYear
            } else {
                // 已经过去的日期：只有跨年很近（例如 12 月底记「1月2号」）才算下一次约定
                val nextYear = thisYear.plusYears(1)
                if (ChronoUnit.DAYS.between(today, nextYear) <= 180) nextYear else return@forEach
            }
            add(date, m.value)
        }
        WEEKDAY.findAll(text).forEach { m ->
            val target = when (m.groupValues[1]) {
                "一" -> DayOfWeek.MONDAY
                "二" -> DayOfWeek.TUESDAY
                "三" -> DayOfWeek.WEDNESDAY
                "四" -> DayOfWeek.THURSDAY
                "五" -> DayOfWeek.FRIDAY
                "六" -> DayOfWeek.SATURDAY
                else -> DayOfWeek.SUNDAY
            }
            var days = (target.value - today.dayOfWeek.value + 7) % 7
            if (days == 0) days = 0 // 今天就是周X
            add(today.plusDays(days.toLong()), m.value)
        }
        return found.values.toList()
    }

    fun encodeAgreements(list: List<Agreement>): String =
        list.joinToString("\n") { "${it.date}\t${it.label.replace("\t", " ").replace("\n", " ")}" }

    fun decodeAgreements(raw: String): List<Agreement> =
        raw.split('\n').mapNotNull { line ->
            val idx = line.indexOf('\t')
            if (idx <= 0 || idx >= line.length - 1) return@mapNotNull null
            Agreement(line.substring(0, idx).trim(), line.substring(idx + 1).trim())
        }.filter { it.date.isNotBlank() && it.label.isNotBlank() }

    /** 上次没聊完的话题尾巴：共同记忆里最后一句。 */
    fun summaryTail(summary: String): String? {
        val lastLine = summary.split('\n').map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: return null
        val sentence = lastLine.split('。', '！', '？', '!', '?', ';', '；')
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() } ?: lastLine
        return sentence.take(40).trim().ifEmpty { null }
    }

    /** 同一个触发理由/话题 24 小时内不重复：记录格式每行 `key\ttimestamp`。 */
    fun isTriggerCoolingDown(raw: String, key: String, now: Long): Boolean =
        raw.split('\n').any { line ->
            val idx = line.lastIndexOf('\t')
            if (idx <= 0) return@any false
            line.substring(0, idx) == key && now - (line.substring(idx + 1).toLongOrNull() ?: 0L) < TRIGGER_COOLDOWN_MS
        }

    fun recordTrigger(raw: String, key: String, now: Long): String {
        val kept = raw.split('\n').filter { line ->
            val idx = line.lastIndexOf('\t')
            if (idx <= 0) return@filter false
            val ts = line.substring(idx + 1).toLongOrNull() ?: return@filter false
            now - ts < TRIGGER_COOLDOWN_MS && line.substring(0, idx) != key
        }
        return (kept + "$key\t$now").takeLast(12).joinToString("\n")
    }

    fun daysSince(lastChatAt: Long, now: Long): Int {
        if (lastChatAt <= 0L) return 0
        val zone = ZoneId.systemDefault()
        val from = AffectionRules.dateOf(lastChatAt, zone)
        val to = AffectionRules.dateOf(now, zone)
        return ChronoUnit.DAYS.between(from, to).coerceAtLeast(0).toInt()
    }

    fun dateKey(now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        AffectionRules.dateOf(now, zone).toString()
}

object ScheduleRules {
    const val REPEAT_ONCE = "ONCE"
    const val REPEAT_DAILY = "DAILY"
    const val STATUS_ACTIVE = "ACTIVE"
    const val STATUS_EXPIRED = "EXPIRED"

    const val CATCH_UP_WINDOW_MS = 24 * 3600_000L
    /** 每天重复的消息只在这个宽限窗口内按时发；超过就当作今天错过、不补发。 */
    const val DAILY_GRACE_MS = 10 * 60_000L

    /** 仅一次：创建时取下一个设定时间点（今天已过则明天）。 */
    fun nextOnceFireAt(now: Long, time: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val minutes = AiRules.parseClockMinutes(time) ?: return null
        val nowZoned = java.time.Instant.ofEpochMilli(now).atZone(zone)
        val targetToday = nowZoned.toLocalDate().atTime(LocalTime.of(minutes / 60, minutes % 60))
        val chosen = if (targetToday.isAfter(nowZoned.toLocalDateTime())) targetToday else targetToday.plusDays(1)
        return chosen.atZone(zone).toInstant().toEpochMilli()
    }

    /** 每天重复：今天设定时间的毫秒时间戳。 */
    fun todayTarget(now: Long, time: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val minutes = AiRules.parseClockMinutes(time) ?: return null
        val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return LocalDateTime.of(date, LocalTime.of(minutes / 60, minutes % 60))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
    }

    fun nextDailyTargetAfter(now: Long, time: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val today = todayTarget(now, time, zone) ?: return null
        return if (today > now) today else today + CATCH_UP_WINDOW_MS
    }

    fun withinCatchUp(fireAt: Long, now: Long): Boolean = fireAt > 0L && now >= fireAt && now - fireAt <= CATCH_UP_WINDOW_MS

    fun onceExpired(fireAt: Long, now: Long): Boolean = fireAt > 0L && now - fireAt > CATCH_UP_WINDOW_MS

    fun repeatLabel(repeat: String): String = if (repeat == REPEAT_DAILY) "每天" else "仅一次"
}

object ExpressionRules {
    const val LEARN_EVERY_MESSAGES = 20
    const val MAX_NEW_PER_LEARN = 3
    const val SITUATION_MAX = 40
    const val EXPRESSION_MAX = 60

    private val LINE_PREFIX = Regex("^\\s*(?:[-*+•]|\\d{1,2}\\s*[.、)）])\\s*")
    private val QUOTES = Regex("^[\"'“”‘’「」『』]+|[\"'“”‘’「」『』]+$")
    private val PATTERN = Regex("当\\s*(.{1,40}?)\\s*(?:的时候|时)\\s*[，,：:]?\\s*(?:可以|就|会|要)?\\s*(.{1,60})")

    /** 解析模型学到的表达：「当……时，可以……」每条一行，最多 [max] 条。 */
    fun parseLearned(raw: String, max: Int = MAX_NEW_PER_LEARN): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        for (rawLine in raw.replace("\r\n", "\n").split('\n')) {
            var line = rawLine.replace("`", "").replace("**", "").trim()
            if (line.isEmpty()) continue
            line = LINE_PREFIX.replace(line, "").trim()
            val m = PATTERN.find(line) ?: continue
            val situation = m.groupValues[1].trim().trimEnd('，', ',', '。', '.', '、', '：', ':')
            var expression = m.groupValues[2].trim().trimEnd('。', '.', '；', ';')
            expression = QUOTES.replace(expression, "").trim()
            if (situation.isEmpty() || expression.isEmpty()) continue
            val pair = situation.take(SITUATION_MAX) to expression.take(EXPRESSION_MAX)
            if (result.none { it.first == pair.first && it.second == pair.second }) {
                result += pair
                if (result.size >= max) break
            }
        }
        return result
    }

    fun normalizeManual(situation: String, expression: String): Pair<String, String>? {
        val s = situation.trim().trimEnd('，', ',', '。', '.', '、', '：', ':')
        val e = expression.trim().trimEnd('。', '.', '；', ';')
        if (s.isEmpty() || e.isEmpty()) return null
        return s.take(SITUATION_MAX) to e.take(EXPRESSION_MAX)
    }

    /** 挑选一条表达：不连续两轮用同一条（只有一条时也只能用它）。 */
    fun pick(expressions: List<AiExpression>, lastExpressionId: Long, random: Random): AiExpression? {
        if (expressions.isEmpty()) return null
        if (expressions.size == 1) return expressions.first()
        val candidates = expressions.filter { it.id != lastExpressionId }.ifEmpty { expressions }
        return candidates[random.nextInt(candidates.size)]
    }
}

object MemoryRules {
    const val PROFILE_MAX = 600
    const val SUMMARY_MAX = 800

    data class Update(val profile: String, val summary: String)

    fun clip(raw: String, max: Int): String {
        val clean = raw.trim()
        if (clean.length <= max) return clean
        return clean.take((max - 1).coerceAtLeast(0)).trimEnd() + "…"
    }

    fun truncateProfile(raw: String): String = clip(raw, PROFILE_MAX)

    fun truncateSummary(raw: String): String = clip(raw, SUMMARY_MAX)

    private val PROFILE_MARK = Regex("(?:【|\\[)\\s*(?:人物)?画像\\s*(?:】|\\])|^\\s*(?:人物)?画像\\s*[:：]\\s*$", RegexOption.MULTILINE)
    private val SUMMARY_MARK = Regex("(?:【|\\[)\\s*(?:共同记忆(?:摘要)?|共同记忆)\\s*(?:】|\\])|^\\s*共同记忆(?:摘要)?\\s*[:：]\\s*$", RegexOption.MULTILINE)

    /**
     * 解析后台整理模型返回的「【画像】…【共同记忆】…」。
     * 两个段落都没有时返回 null（宁可不更新，也不要用模型胡话覆盖旧记忆）。
     */
    fun parseUpdate(raw: String, oldProfile: String, oldSummary: String): Update? {
        val text = raw.replace("\r\n", "\n").replace("```", "").trim()
        if (text.isEmpty()) return null
        val pMark = PROFILE_MARK.find(text)
        val sMark = SUMMARY_MARK.find(text)
        if (pMark == null && sMark == null) return null
        var profile = oldProfile
        var summary = oldSummary
        if (pMark != null) {
            val start = pMark.range.last + 1
            val end = if (sMark != null && sMark.range.first > start) sMark.range.first else text.length
            profile = truncateProfile(text.substring(start, end))
        }
        if (sMark != null) {
            val start = sMark.range.last + 1
            val end = if (pMark != null && pMark.range.first > start) pMark.range.first else text.length
            summary = truncateSummary(text.substring(start, end))
        }
        return Update(profile, summary)
    }
}

object GroupRules {
    const val PROACTIVE_COOLDOWN_MS = 30 * 60_000L
    const val PROACTIVE_DAILY_LIMIT = 3
    const val PROACTIVE_PROBABILITY = 0.12

    private val SPLIT = Regex("[、,，;；\\s]+")

    fun splitAliases(raw: String): List<String> =
        raw.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }

    fun namesFor(aiName: String, aliases: String): List<String> {
        val list = mutableListOf<String>()
        val n = aiName.trim()
        if (n.isNotEmpty()) list += n
        list += splitAliases(aliases)
        return list.distinct()
    }

    /** 群里这条消息有没有 @ 到 AI，或者直接叫了 AI 的名字 / 别名。 */
    fun isCalled(text: String, names: List<String>): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        for (name in names) {
            if (name.isEmpty()) continue
            if (clean.contains("@$name")) return true
            if (clean.contains(name)) return true
        }
        return false
    }

    fun canInterject(lastProactiveAt: Long, todayCount: Int, now: Long): Boolean =
        now - lastProactiveAt >= PROACTIVE_COOLDOWN_MS && todayCount < PROACTIVE_DAILY_LIMIT

    fun shouldInterject(key: String, probability: Double = PROACTIVE_PROBABILITY): Boolean =
        ProactiveRules.roll(key, probability)
}

object NotificationRules {
    const val SUMMARY_MAX = 60

    /** 通知正文摘要：去掉换行、压成一行、截断约 60 字。 */
    fun summary(text: String, max: Int = SUMMARY_MAX): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return "新消息"
        if (clean.length <= max) return clean
        return clean.take((max - 1).coerceAtLeast(0)).trimEnd() + "…"
    }

    /** 被@提醒的标题：「天喵 在「全员群」@了你」；同一群同一人累计多条时带上条数。 */
    fun mentionTitle(senderName: String, groupName: String, count: Int = 1): String {
        val sender = senderName.trim().ifEmpty { "有人" }
        val group = groupName.trim().ifEmpty { "群聊" }
        val base = "$sender 在「$group」@了你"
        return if (count > 1) "$base（$count 条）" else base
    }
}
