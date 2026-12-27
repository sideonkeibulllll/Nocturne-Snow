package com.nocturne.snow.data

/**
 * 09-C 的纯规则：@ 提及的识别、去重、插入、候选查询、高亮区间与镜像时的 @我 标记。
 * 不依赖 Android 与数据库，方便单测与调参。
 */

/** 一条可被 @ 的已知对象：同住成员带 memberId；普通联系人与外部快照只有名字。 */
data class MentionCandidate(
    val memberId: Long?,
    val isAi: Boolean,
    val name: String,
)

/** 识别出来并随消息保存的一条 @：带当时的名字快照。 */
data class MentionRecord(
    val memberId: Long?,
    val isAi: Boolean,
    val name: String,
)

/** 某条消息在某个成员世界里的「@我」标记。 */
data class MentionFlags(
    val mentionMe: Boolean,
    val mentionRead: Boolean,
    val mentionName: String,
)

/** 输入框里正在输入的 @ 查询：`start` 指向 `@`，`end` 是光标位置。 */
data class MentionQuery(
    val start: Int,
    val end: Int,
    val query: String,
)

data class MentionInsertResult(
    val text: String,
    val cursor: Int,
    val inserted: Boolean,
)

/** 消息里 mentions 列的编码：每行一条，字段用单元分隔符隔开（名字里的换行与分隔符会先清掉）。 */
object MentionCodec {
    private const val LINE = '\n'
    private const val FIELD = '\u001F'

    fun encode(records: List<MentionRecord>): String =
        records.filter { it.name.isNotBlank() }
            .distinctBy { key(it.memberId, it.name) }
            .joinToString(LINE.toString()) { r ->
                val id = r.memberId?.toString().orEmpty()
                val ai = if (r.isAi) "1" else "0"
                "$id$FIELD$ai$FIELD${sanitize(r.name)}"
            }

    fun decode(raw: String): List<MentionRecord> {
        if (raw.isEmpty()) return emptyList()
        val out = mutableListOf<MentionRecord>()
        val seen = mutableSetOf<String>()
        raw.split(LINE).forEach { line ->
            if (line.isEmpty()) return@forEach
            val parts = line.split(FIELD)
            if (parts.size < 3) return@forEach
            val memberId = parts[0].toLongOrNull()
            val isAi = parts[1] == "1"
            val name = parts.drop(2).joinToString(FIELD.toString()).trim()
            if (name.isEmpty()) return@forEach
            if (seen.add(key(memberId, name))) out += MentionRecord(memberId, isAi, name)
        }
        return out
    }

    fun names(raw: String): List<String> = decode(raw).map { it.name }

    private fun sanitize(name: String): String =
        name.replace(LINE, ' ').replace(FIELD, ' ').trim()

    private fun key(memberId: Long?, name: String): String =
        if (memberId != null) "m:$memberId" else "n:${name.trim()}"
}

object MentionRules {

    /** 从文本里识别有效的 @：名字长的优先匹配，同一个对象只保留一条，对不上的不算。 */
    fun recognize(text: String, candidates: List<MentionCandidate>): List<MentionRecord> {
        if (text.isEmpty()) return emptyList()
        val sorted = candidates
            .map { it.copy(name = it.name.trim()) }
            .filter { it.name.isNotEmpty() }
            .distinctBy { key(it.memberId, it.name) }
            .sortedByDescending { it.name.length }
        if (sorted.isEmpty()) return emptyList()
        val out = mutableListOf<MentionRecord>()
        val seen = mutableSetOf<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '@') {
                val hit = sorted.firstOrNull { matchesAt(text, i + 1, it.name) }
                if (hit != null) {
                    if (seen.add(key(hit.memberId, hit.name))) {
                        out += MentionRecord(hit.memberId, hit.isAi, hit.name)
                    }
                    i += 1 + hit.name.length
                    continue
                }
            }
            i++
        }
        return out
    }

    /**
     * 长按头像插入「@名字 」：在光标位置插入；前后用空格或换行隔开，不跟已有文字粘连。
     * 文本里已经有这个人的 @ 时不再重复插入。
     */
    fun insertMention(text: String, cursor: Int, name: String): MentionInsertResult {
        val clean = name.trim()
        val pos = cursor.coerceIn(0, text.length)
        if (clean.isEmpty()) return MentionInsertResult(text, pos, false)
        if (findMentionRanges(text, listOf(clean)).isNotEmpty()) {
            return MentionInsertResult(text, pos, false)
        }
        val before = text.substring(0, pos)
        val after = text.substring(pos)
        val lead = if (before.isEmpty() || before.last().isWhitespace()) "" else " "
        val trail = if (after.isEmpty() || !after.first().isWhitespace()) " " else ""
        val token = "$lead@$clean$trail"
        return MentionInsertResult(before + token + after, pos + token.length, true)
    }

    /** 光标前是否正在输入一个 @ 查询（@ 到光标之间没有空白）。 */
    fun activeQuery(text: String, cursor: Int): MentionQuery? {
        val end = cursor.coerceIn(0, text.length)
        if (end == 0) return null
        var i = end - 1
        while (i >= 0) {
            val ch = text[i]
            if (ch == '@') {
                val prev = text.getOrNull(i - 1)
                if (prev != null && isAsciiAlnum(prev)) return null
                return MentionQuery(i, end, text.substring(i + 1, end))
            }
            if (ch.isWhitespace() || ch == '@') return null
            i--
        }
        return null
    }

    /** 候选条过滤：按 @ 后面已经输入的字做前缀匹配（不区分英文大小写）。 */
    fun filterCandidates(names: List<String>, query: String): List<String> {
        val q = query.trim()
        return names.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { q.isEmpty() || it.startsWith(q, ignoreCase = true) }
    }

    /** 点选候选：把「@已输入的字」替换成「@名字 」（末尾带一个空格）。 */
    fun applyCandidate(text: String, cursor: Int, name: String): MentionInsertResult {
        val clean = name.trim()
        val pos = cursor.coerceIn(0, text.length)
        if (clean.isEmpty()) return MentionInsertResult(text, pos, false)
        val query = activeQuery(text, pos) ?: return MentionInsertResult(text, pos, false)
        val before = text.substring(0, query.start)
        val after = text.substring(pos)
        val token = "@$clean "
        return MentionInsertResult(before + token + after, query.start + token.length, true)
    }

    /** 文本里所有「@名字」的高亮区间（含 @），名字长的优先匹配。 */
    fun findMentionRanges(text: String, names: List<String>): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val sorted = names.map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
        if (sorted.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '@') {
                val hit = sorted.firstOrNull { matchesAt(text, i + 1, it) }
                if (hit != null) {
                    ranges += i..(i + hit.length)
                    i += 1 + hit.length
                    continue
                }
            }
            i++
        }
        return ranges
    }

    /**
     * 计算某条消息在目标成员世界里的 @我 标记：
     * 目标是被 @ 的非 AI 成员、且不是实际发言人，才算未读 @我；AI 成员不产生 @我。
     */
    fun flagsFor(
        records: List<MentionRecord>,
        targetMemberId: Long,
        targetIsAi: Boolean,
        speakerMemberId: Long?,
    ): MentionFlags {
        if (targetIsAi || targetMemberId == speakerMemberId) return MentionFlags(false, true, "")
        val hit = records.firstOrNull { it.memberId == targetMemberId } ?: return MentionFlags(false, true, "")
        return MentionFlags(true, false, hit.name)
    }

    private fun matchesAt(text: String, start: Int, name: String): Boolean {
        if (name.isEmpty() || start < 0 || start + name.length > text.length) return false
        if (!text.startsWith(name, start)) return false
        val end = start + name.length
        if (end >= text.length) return true
        // 英文/数字名字后面紧跟英文/数字时，视为更长的词（如候选 Al 不应匹配 @Alice）
        if (isAsciiAlnum(text[end]) && isAsciiAlnum(name.last())) return false
        return true
    }

    private fun isAsciiAlnum(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'

    private fun key(memberId: Long?, name: String): String =
        if (memberId != null) "m:$memberId" else "n:${name.trim()}"
}
