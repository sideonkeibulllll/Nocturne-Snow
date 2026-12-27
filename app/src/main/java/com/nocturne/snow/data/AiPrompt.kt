package com.nocturne.snow.data

import java.time.ZonedDateTime

/** OpenAI 风格的一条对话消息。 */
data class ChatMessage(val role: String, val content: String)

/**
 * 把 AI 的人设、时间作息与最近对话拼成发给模型的消息列表。
 * 只注入当前这位人类与当前这位 AI 的私聊内容，绝不混入其他人的上下文。
 */
object AiPrompt {
    const val HISTORY_LIMIT = 40

    private val WEEKDAYS = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

    fun buildSystemPrompt(
        profile: AiProfile,
        aiMember: Member,
        humanMember: Member,
        now: ZonedDateTime,
        outsideActiveHours: Boolean,
    ): String {
        val persona = profile.persona.trim().ifBlank { AiDefaults.defaultPersonaFor(aiMember.name) }
        val maxBubbles = AiRules.maxBubbles(profile.replyLength, outsideActiveHours)
        val minBubbles = AiRules.minBubbles(profile.replyLength, outsideActiveHours)
        val aliases = profile.aliases.trim()
        val timeText = "%d年%d月%d日 %s %02d:%02d".format(
            now.year,
            now.monthValue,
            now.dayOfMonth,
            WEEKDAYS[now.dayOfWeek.value - 1],
            now.hour,
            now.minute,
        )
        return buildString {
            appendLine(persona)
            appendLine()
            appendLine("你正在和「${humanMember.name}」私聊。")
            if (aliases.isNotEmpty()) appendLine("别人也可能叫你：$aliases。")
            appendLine("说话风格：${AiDefaults.SPEAKING_STYLE}")
            appendLine("把回复拆成 $minBubbles～$maxBubbles 条很短的消息，每条单独占一行，每条尽量 5～30 字；不要使用 markdown、编号、列表、代码块。")
            appendLine("句末标点可以随意，可以带语气词，默认不要使用 emoji 表情字符（颜文字可以）。")
            appendLine("底线：不列 1234，不写小作文，不每轮反问，不用客服腔或模型腔，不主动说自己是 AI 或模型；如果对方认真问你是不是 AI，就坦诚承认，但不要展开技术解释。")
            if (outsideActiveHours) {
                appendLine("现在是 $timeText，不在你的活跃时段，你有点困，回复要更短、更慢，带一点困意，但还是要回对方。")
            } else {
                appendLine("现在是 $timeText，在你的活跃时段。")
            }
            appendLine("对方发来图片、语音或表情时，用一句自然的话回应，不要假装看到了具体内容。")
        }.trim()
    }

    /** 单条消息在上下文里的文字内容；不支持的发送人返回 null（跳过）。 */
    fun messageText(message: Message, aiContactId: Long): Pair<String, String>? {
        val fromHuman = message.senderContactId == null
        val fromAi = message.senderContactId == aiContactId
        if (!fromHuman && !fromAi) return null
        val role = if (fromHuman) "user" else "assistant"
        val content = when (message.kind) {
            Message.KIND_TEXT -> message.text.trim()
            else -> {
                val placeholder = if (fromHuman) {
                    AiRules.incomingPlaceholder(message.kind)
                } else {
                    AiRules.outgoingPlaceholder(message.kind)
                } ?: return null
                placeholder
            }
        }
        if (content.isEmpty()) return null
        return role to content
    }

    /** 最近约 40 条已发出的消息，按时间顺序转成模型消息；失败的图片/消息不进上下文。 */
    fun buildChatMessages(
        history: List<Message>,
        aiContactId: Long,
        limit: Int = HISTORY_LIMIT,
    ): List<ChatMessage> {
        val result = ArrayList<ChatMessage>(limit)
        for (message in history) {
            if (message.status != Message.STATUS_SENT) continue
            val (role, content) = messageText(message, aiContactId) ?: continue
            result += ChatMessage(role, content)
        }
        return if (result.size > limit) result.takeLast(limit) else result
    }

    /** 上一句人类发来的文字消息，用于低概率引用回复。 */
    fun lastHumanText(history: List<Message>): String? {
        for (i in history.indices.reversed()) {
            val m = history[i]
            if (m.status != Message.STATUS_SENT) continue
            if (m.senderContactId == null && m.kind == Message.KIND_TEXT && m.text.isNotBlank()) return m.text
        }
        return null
    }
}
