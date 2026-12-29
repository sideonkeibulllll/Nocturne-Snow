package com.nocturne.snow.data

import java.time.LocalTime
import java.util.Random
import kotlin.math.min

/**
 * 一条准备发出的 AI 气泡：第一条可以带一段对方原话引用。
 * 表情气泡 text 为空，带 [stickerBuiltinId]（内置）或 [stickerId]（AI 自己表情库里的自定义表情 id）。
 */
data class ReplyBubble(
    val text: String,
    val quote: String = "",
    val stickerBuiltinId: String? = null,
    val stickerId: Long? = null,
) {
    val isSticker: Boolean get() = stickerBuiltinId != null || stickerId != null
}

/**
 * 拟人回复里的纯规则：清理 markdown、分段、错别字、打字延迟、活跃时段判断等。
 * 不依赖 Android 与数据库，方便单测与调参。
 */
object AiRules {
    private const val QUOTE_PROBABILITY = 0.22
    private const val TYPO_BASE_PER_CHAR_MS = 300.0
    private const val TYPO_CAP_BASE_MS = 4500.0

    /** 常见汉字错别字替换表：只在正文里偶尔替换，不动 @名字 / 数字 / 链接 / 英文。 */
    private val TYPO_MAP: Map<Char, Char> = mapOf(
        '的' to '得',
        '得' to '的',
        '在' to '再',
        '再' to '在',
        '做' to '作',
        '作' to '做',
        '那' to '哪',
        '哪' to '那',
        '已' to '以',
        '以' to '已',
        '道' to '到',
        '到' to '道',
        '候' to '后',
        '有' to '又',
        '又' to '有',
        '吧' to '把',
        '吗' to '嘛',
        '啊' to '呀',
        '呀' to '啊',
        '啦' to '拉',
        '很' to '狠',
        '真' to '珍',
    )

    private val PROTECTED_REGEXES = listOf(
        Regex("@[^\\s，。！？、,.!?:：;；]+"),
        Regex("https?://\\S+"),
        Regex("[A-Za-z]+"),
        Regex("[0-9]+"),
        Regex("[０-９]+"),
    )

    private val LIST_MARKER = Regex("^\\s{0,3}(?:[-*+•]\\s+|\\d{1,2}\\s*[.、)）]\\s*)")
    private val HEADING_MARKER = Regex("^\\s{0,3}#{1,6}\\s*")
    private val QUOTE_MARKER = Regex("^\\s{0,3}>\\s?")
    private val LINK = Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)")
    private val HR_LINE = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val CLOCK = Regex("^(\\d{1,2}):(\\d{2})$")

    /** 清理模型输出里的 markdown 痕迹，得到可以直接当聊天内容看的纯文本。 */
    fun cleanMarkdown(raw: String): String {
        var s = raw.replace("\r\n", "\n").replace('\r', '\n')
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = LINK.replace(s) { it.groupValues[1] }
        s = s.replace("```", "")
        s = s.replace("`", "")
        s = s.replace("**", "")
        s = s.replace("__", "")
        s = s.replace("~~", "")
        s = s.replace("*", "")
        val lines = s.split('\n').map { line ->
            var l = line
            if (HR_LINE.matches(l)) return@map ""
            l = HEADING_MARKER.replace(l, "")
            l = QUOTE_MARKER.replace(l, "")
            l = LIST_MARKER.replace(l, "")
            l.trim()
        }
        return lines.joinToString("\n").trim()
    }

    /** 默认不用 emoji 表情字符（颜文字由普通标点组成，不受影响）。 */
    fun stripEmoji(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            if (!isEmojiCodePoint(cp)) sb.appendCodePoint(cp)
            i += count
        }
        return sb.toString().replace(Regex("[ \\t]{2,}"), " ").trim()
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0xFE00..0xFE0F ||
            cp == 0x200D ||
            cp == 0x20E3

    /** 人设里明确要求 emoji 时才保留 emoji 字符。 */
    fun personaAllowsEmoji(persona: String): Boolean =
        persona.contains("emoji", ignoreCase = true) || persona.contains("表情符号")

    fun typoRate(level: String): Double = when (level) {
        AiDefaults.TYPO_OFF -> 0.0
        AiDefaults.TYPO_MEDIUM -> 0.02
        AiDefaults.TYPO_HIGH -> 0.03
        else -> 0.01
    }

    /** 只替换正文里的常见汉字；@名字、数字、链接、英文都跳过。 */
    fun applyTypos(text: String, level: String, random: Random): String {
        val rate = typoRate(level)
        if (rate <= 0.0 || text.isEmpty()) return text
        val protected = BooleanArray(text.length)
        PROTECTED_REGEXES.forEach { regex ->
            regex.findAll(text).forEach { m ->
                for (idx in m.range) {
                    if (idx in text.indices) protected[idx] = true
                }
            }
        }
        val sb = StringBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            val replacement = TYPO_MAP[ch]
            if (replacement != null && !protected[i] && random.nextDouble() < rate) {
                sb.append(replacement)
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun maxBubbles(replyLength: String, outsideActiveHours: Boolean): Int {
        val base = when (replyLength) {
            AiDefaults.REPLY_SHORT -> 1
            AiDefaults.REPLY_TALKATIVE -> 5
            else -> 3
        }
        return if (outsideActiveHours) min(base, 2) else base
    }

    fun minBubbles(replyLength: String, outsideActiveHours: Boolean): Int =
        if (!outsideActiveHours && replyLength == AiDefaults.REPLY_TALKATIVE) 2 else 1

    /**
     * 把模型输出拆成 1～N 条短气泡：先清 markdown，再按换行与过长句切分，
     * 超出条数上限的内容并进最后一条；空内容丢弃。
     */
    fun splitBubbles(
        raw: String,
        replyLength: String,
        allowEmoji: Boolean,
        outsideActiveHours: Boolean,
    ): List<String> {
        val cleaned = cleanMarkdown(raw)
        if (cleaned.isEmpty()) return emptyList()
        val pieces = mutableListOf<String>()
        cleaned.split('\n').forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (line.length > 60) {
                pieces += splitLongLine(line)
            } else {
                pieces += line
            }
        }
        val normalized = pieces.map { if (allowEmoji) it.trim() else stripEmoji(it) }.filter { it.isNotEmpty() }
        if (normalized.isEmpty()) return emptyList()
        val max = maxBubbles(replyLength, outsideActiveHours)
        val limited = if (normalized.size <= max) {
            normalized
        } else {
            normalized.take(max - 1) + normalized.drop(max - 1).joinToString(" ")
        }
        return limited.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun splitLongLine(line: String): List<String> {
        val bySentence = mutableListOf<String>()
        val buf = StringBuilder()
        for (ch in line) {
            buf.append(ch)
            if (ch in "。！？!?；;") {
                val s = buf.toString().trim()
                if (s.isNotEmpty()) bySentence += s
                buf.clear()
            }
        }
        if (buf.isNotBlank()) bySentence += buf.toString().trim()
        if (bySentence.size > 1) return bySentence
        // 没有句末标点但很长：按逗号切成尽量短的几段
        val byComma = mutableListOf<String>()
        val b = StringBuilder()
        for (ch in line) {
            b.append(ch)
            if (ch in "，,、") {
                val s = b.toString().trim()
                if (s.isNotEmpty()) byComma += s
                b.clear()
            }
        }
        if (b.isNotBlank()) byComma += b.toString().trim()
        if (byComma.size > 1) {
            val merged = mutableListOf<String>()
            val acc = StringBuilder()
            for (part in byComma) {
                if (acc.isNotEmpty() && acc.length + part.length > 40) {
                    merged += acc.toString()
                    acc.clear()
                }
                acc.append(part)
            }
            if (acc.isNotEmpty()) merged += acc.toString()
            return merged
        }
        return listOf(line)
    }

    /** 按字数算的单条打字延迟：中文约 0.3 秒/字，单条封顶 4～6 秒，速度与困意按比例缩放。 */
    fun typingDelayMs(text: String, speed: String, outsideActiveHours: Boolean): Long {
        val speedScale = when (speed) {
            AiDefaults.SPEED_SLOW -> 1.4
            AiDefaults.SPEED_FAST -> 0.65
            else -> 1.0
        }
        val sleepy = if (outsideActiveHours) 1.25 else 1.0
        val chars = text.count { !it.isWhitespace() }
        val raw = chars * TYPO_BASE_PER_CHAR_MS * speedScale * sleepy
        val cap = min(6000.0, TYPO_CAP_BASE_MS * speedScale * sleepy)
        return raw.coerceAtMost(cap).toLong()
    }

    /** 第一条气泡的额外等待：模型生成本身耗掉的时间可以抵扣一部分延迟。 */
    fun firstBubbleDelayMs(
        text: String,
        speed: String,
        outsideActiveHours: Boolean,
        modelElapsedMs: Long,
    ): Long = (typingDelayMs(text, speed, outsideActiveHours) - modelElapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** 两条气泡之间的间隔：约 0.5～2 秒，随速度与困意缩放。 */
    fun bubbleGapMs(speed: String, outsideActiveHours: Boolean, random: Random): Long {
        val speedScale = when (speed) {
            AiDefaults.SPEED_SLOW -> 1.2
            AiDefaults.SPEED_FAST -> 0.65
            else -> 1.0
        }
        val sleepy = if (outsideActiveHours) 1.15 else 1.0
        val base = 500.0 + random.nextDouble() * 1300.0
        return (base * speedScale * sleepy).toLong().coerceIn(300L, 2200L)
    }

    fun parseClockMinutes(raw: String): Int? {
        val m = CLOCK.matchEntire(raw.trim()) ?: return null
        val hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    fun normalizeClock(raw: String): String? {
        val minutes = parseClockMinutes(raw) ?: return null
        return "%02d:%02d".format(minutes / 60, minutes % 60)
    }

    /** 活跃时段判断；结束时间不包含（08:00–23:00 时 23:00 已算时段外）；支持跨午夜。 */
    fun isWithinActiveHours(minuteOfDay: Int, start: String, end: String): Boolean {
        val s = parseClockMinutes(start) ?: parseClockMinutes(AiDefaults.DEFAULT_ACTIVE_START)!!
        val e = parseClockMinutes(end) ?: parseClockMinutes(AiDefaults.DEFAULT_ACTIVE_END)!!
        val m = minuteOfDay.coerceIn(0, 1439)
        return when {
            s == e -> true
            s < e -> m in s until e
            else -> m >= s || m < e
        }
    }

    fun isWithinActiveHours(time: LocalTime, start: String, end: String): Boolean =
        isWithinActiveHours(time.hour * 60 + time.minute, start, end)

    /** 人类发来的非文字消息在提示词里的文字说明。 */
    fun incomingPlaceholder(kind: String): String? = when (kind) {
        Message.KIND_IMAGE -> "[对方发来一张图片]"
        Message.KIND_VIDEO -> "[对方发来一段视频]"
        Message.KIND_VOICE -> "[对方发来一条语音]"
        Message.KIND_STICKER -> "[对方发来一个表情]"
        else -> null
    }

    /** AI 自己（手动替 TA 说的）非文字消息在上下文里的说明。 */
    fun outgoingPlaceholder(kind: String): String? = when (kind) {
        Message.KIND_IMAGE -> "[你发了一张图片]"
        Message.KIND_VIDEO -> "[你发了一段视频]"
        Message.KIND_VOICE -> "[你发了一条语音]"
        Message.KIND_STICKER -> "[你发了一个表情]"
        else -> null
    }

    /** 引用条里对方原话的摘要：压成一行、约 30 字、超出加省略号。 */
    fun quoteExcerpt(text: String, maxChars: Int = 30): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars).trimEnd() + "…"
    }

    fun shouldQuote(enabled: Boolean, hasPreviousHumanText: Boolean, random: Random): Boolean =
        enabled && hasPreviousHumanText && random.nextDouble() < QUOTE_PROBABILITY
}
