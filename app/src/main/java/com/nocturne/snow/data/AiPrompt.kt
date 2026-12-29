package com.nocturne.snow.data

import java.time.ZonedDateTime

/** 模型返回的一次工具调用（OpenAI function calling）。 */
data class AiToolCall(
    val id: String,
    val name: String,
    /** 模型给的原始 JSON 参数串（通常是对象）。 */
    val arguments: String,
)

/**
 * OpenAI 风格的一条对话消息。
 * [images] 非空时 content 会编码成多模态数组（文字段 + image_url data URL）；
 * [toolCalls] 用于回填带 tool_calls 的 assistant 消息；[toolCallId] 用于 role="tool" 的结果消息。
 */
data class ChatMessage(
    val role: String,
    val content: String,
    val images: List<String> = emptyList(),
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String = "",
)

/** 聊天上下文里一个可被引用/看图/收藏的附件。 */
data class ContextAttachment(
    /** img1 / img2 / vid1 / file1 …… 在本次上下文里稳定。 */
    val ref: String,
    /** Message.KIND_IMAGE / KIND_VIDEO / KIND_STICKER / KIND_FILE */
    val kind: String,
    val name: String,
    /** 相对所属成员世界 mediaDir 的路径；内置表情没有文件为 null。 */
    val media: String? = null,
    val builtinId: String? = null,
    val fromAi: Boolean = false,
)

data class ContextMessage(
    val role: String,
    val text: String,
    val attachments: List<ContextAttachment> = emptyList(),
)

/** 一次模型请求的上下文：给模型的消息 + 全部可引用附件（ref → 来源信息）。 */
data class BuiltChatContext(
    val messages: List<ContextMessage>,
    val refs: Map<String, ContextAttachment>,
)

/**
 * 把 AI 的人设、时间作息、记忆、表达、好感度与最近对话拼成发给模型的消息列表。
 * 只注入当前这位人类与当前这位 AI 的私聊内容，绝不混入其他人的上下文。
 */
object AiPrompt {
    const val HISTORY_LIMIT = 40
    const val GROUP_HISTORY_LIMIT = 30

    private val WEEKDAYS = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")

    private fun timeText(now: ZonedDateTime): String = "%d年%d月%d日 %s %02d:%02d".format(
        now.year,
        now.monthValue,
        now.dayOfMonth,
        WEEKDAYS[now.dayOfWeek.value - 1],
        now.hour,
        now.minute,
    )

    private fun memoryBlock(memory: AiMemory?, humanName: String): String = buildString {
        val profile = memory?.profile?.trim().orEmpty()
        val summary = memory?.summary?.trim().orEmpty()
        if (profile.isNotEmpty()) {
            appendLine("你对「$humanName」的了解（人物画像，只供你自然参考，不要逐条复述）：")
            appendLine(profile)
        }
        if (summary.isNotEmpty()) {
            appendLine("你们之间的共同记忆：")
            appendLine(summary)
        }
    }.trim()

    private fun relationBlock(affection: AiAffection?, today: java.time.LocalDate): String {
        val score = if (affection == null) {
            AffectionRules.INITIAL_SCORE
        } else {
            AffectionRules.decayedScore(
                affection.score,
                affection.lastChatAt,
                affection.lastDecayDay,
                today,
            )
        }
        val stage = AffectionRules.stageOf(score)
        return "你和对方的关系：${stage.label}（好感度 ${AffectionRules.displayScore(score)}）。语气倾向：${stage.tone}"
    }

    private fun expressionBlock(expression: AiExpression?): String {
        if (expression == null) return ""
        val situation = expression.situation.trim()
        val text = expression.expression.trim()
        if (situation.isEmpty() || text.isEmpty()) return ""
        return "这次可以带一点你的表达习惯（只作参考，自然融入，不要生硬照抄）：当${situation}时，可以${text}"
    }

    fun buildSystemPrompt(
        profile: AiProfile,
        aiMember: Member,
        humanMember: Member,
        now: ZonedDateTime,
        outsideActiveHours: Boolean,
        memory: AiMemory? = null,
        expression: AiExpression? = null,
        affection: AiAffection? = null,
        sceneNote: String? = null,
        visionEnabled: Boolean = false,
        mcpNote: String = "",
    ): String {
        val persona = profile.persona.trim().ifBlank { AiDefaults.defaultPersonaFor(aiMember.name) }
        val maxBubbles = AiRules.maxBubbles(profile.replyLength, outsideActiveHours)
        val minBubbles = AiRules.minBubbles(profile.replyLength, outsideActiveHours)
        val aliases = profile.aliases.trim()
        val time = timeText(now)
        return buildString {
            appendLine(persona)
            appendLine()
            if (sceneNote != null) {
                appendLine(sceneNote)
            } else {
                appendLine("你正在和「${humanMember.name}」私聊。")
            }
            if (aliases.isNotEmpty()) appendLine("别人也可能叫你：$aliases。")
            appendLine("说话风格：${AiDefaults.SPEAKING_STYLE}")
            appendLine("把回复拆成 $minBubbles～$maxBubbles 条很短的消息，每条单独占一行，每条尽量 5～30 字；不要使用 markdown、编号、列表、代码块。")
            appendLine("句末标点可以随意，可以带语气词，默认不要使用 emoji 表情字符（颜文字可以）。")
            appendLine("底线：不列 1234，不写小作文，不每轮反问，不用客服腔或模型腔，不主动说自己是 AI 或模型；如果对方认真问你是不是 AI，就坦诚承认，但不要展开技术解释。")
            if (outsideActiveHours) {
                appendLine("现在是 $time，不在你的活跃时段，你有点困，回复要更短、更慢，带一点困意，但还是要回对方。")
            } else {
                appendLine("现在是 $time，在你的活跃时段。")
            }
            if (visionEnabled) {
                appendLine("你能看到对方发来的图片、表情和视频首帧（会随消息一起发给你），可以自然地根据画面内容回应；文字里的 [对方发来一张图片#imgN]、[对方发来一个表情：名字#imgN]、[对方发来一段视频#vidN] 是引用编号，需要时可以在工具里用这些编号指代它。")
            } else {
                appendLine("对方发来图片、视频、语音或表情时，用一句自然的话回应，不要假装看到了具体内容。")
            }
            if (mcpNote.isNotBlank()) {
                appendLine()
                appendLine(mcpNote)
            }
            val mem = memoryBlock(memory, humanMember.name)
            if (mem.isNotEmpty()) {
                appendLine()
                appendLine("【关于对方与你们的记忆】")
                appendLine(mem)
            }
            appendLine()
            appendLine(relationBlock(affection, now.toLocalDate()))
            val expr = expressionBlock(expression)
            if (expr.isNotEmpty()) appendLine(expr)
        }.trim()
    }

    /** 群聊系统提示：只带当前发言人的记忆卡与关系，绝不带其他人类的私聊记忆。 */
    fun buildGroupSystemPrompt(
        profile: AiProfile,
        aiMember: Member,
        groupName: String,
        speakerName: String,
        memberNames: List<String>,
        now: ZonedDateTime,
        outsideActiveHours: Boolean,
        memory: AiMemory? = null,
        expression: AiExpression? = null,
        affection: AiAffection? = null,
        visionEnabled: Boolean = false,
        mcpNote: String = "",
    ): String {
        val persona = profile.persona.trim().ifBlank { AiDefaults.defaultPersonaFor(aiMember.name) }
        val aliases = profile.aliases.trim()
        val time = timeText(now)
        return buildString {
            appendLine(persona)
            appendLine()
            appendLine("你正在群聊「$groupName」里，群里的人有：${memberNames.joinToString("、")}。")
            appendLine("现在是 $speakerName 在说话。你只回应群里的话题，不替别人说话，也不要把私聊里的内容搬进群里。")
            if (aliases.isNotEmpty()) appendLine("别人也可能叫你：$aliases。")
            appendLine("说话风格：${AiDefaults.SPEAKING_STYLE}")
            appendLine("群聊里回复更简短克制，一次 1～2 条短消息，每条尽量 5～25 字，单独占一行；不要使用 markdown、编号、列表、代码块。")
            appendLine("句末标点可以随意，可以带语气词，默认不要使用 emoji 表情字符（颜文字可以）。")
            appendLine("底线：不列 1234，不写小作文，不每轮反问，不用客服腔或模型腔，不主动说自己是 AI 或模型。")
            if (outsideActiveHours) {
                appendLine("现在是 $time，不在你的活跃时段，你有点困，回复要更短、更慢，带一点困意。")
            } else {
                appendLine("现在是 $time，在你的活跃时段。")
            }
            if (visionEnabled) {
                appendLine("群里有人发图片、表情或视频时你能看到画面（视频只看首帧），可以自然地回应；文字里的 #imgN、#vidN 是引用编号。")
            } else {
                appendLine("群里有人发图片、视频、语音或表情时，用一句自然的话回应，不要假装看到了具体内容。")
            }
            if (mcpNote.isNotBlank()) {
                appendLine()
                appendLine(mcpNote)
            }
            val mem = memoryBlock(memory, speakerName)
            if (mem.isNotEmpty()) {
                appendLine()
                appendLine("【关于当前发言人「$speakerName」的记忆（只用于自然理解 TA，不要在群里复述）】")
                appendLine(mem)
            }
            appendLine()
            appendLine(relationBlock(affection, now.toLocalDate()))
            val expr = expressionBlock(expression)
            if (expr.isNotEmpty()) appendLine(expr)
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

    /** 群聊最近记录转成模型消息：AI 自己发的当 assistant，其他人发言统一带名字前缀当 user。 */
    fun buildGroupChatMessages(
        messages: List<GroupMessage>,
        aiContactId: Long,
        ownerName: String,
        contactNames: Map<Long, String>,
        limit: Int = GROUP_HISTORY_LIMIT,
    ): List<ChatMessage> {
        val result = ArrayList<ChatMessage>(limit)
        for (message in messages) {
            if (message.status != Message.STATUS_SENT) continue
            val fromAi = message.senderContactId == aiContactId
            val content = when (message.kind) {
                Message.KIND_TEXT -> message.text.trim()
                else -> {
                    val placeholder = if (fromAi) {
                        AiRules.outgoingPlaceholder(message.kind)
                    } else {
                        AiRules.incomingPlaceholder(message.kind)
                    } ?: continue
                    placeholder
                }
            }
            if (content.isEmpty()) continue
            if (fromAi) {
                result += ChatMessage("assistant", content)
            } else {
                val name = when {
                    message.senderContactId == null -> ownerName
                    message.senderContactId == GroupMessage.EXTERNAL_SENDER -> message.senderName.ifBlank { "群成员" }
                    else -> contactNames[message.senderContactId] ?: message.senderName.ifBlank { "群成员" }
                }
                result += ChatMessage("user", "$name：$content")
            }
        }
        return if (result.size > limit) result.takeLast(limit) else result
    }

    /* ------------------------------------------------------------------ 看图 / 引用编号上下文 */

    private class RefCounter {
        var img = 0
        var vid = 0
        var file = 0
    }

    private data class NonText(val text: String, val attachment: ContextAttachment?)

    private fun describeNonText(
        kind: String,
        text: String,
        media: String?,
        fromHuman: Boolean,
        counter: RefCounter,
    ): NonText? = when (kind) {
        Message.KIND_VOICE -> {
            val placeholder = if (fromHuman) AiRules.incomingPlaceholder(kind) else AiRules.outgoingPlaceholder(kind)
            placeholder?.let { NonText(it, null) }
        }
        Message.KIND_IMAGE -> {
            val ref = "img${++counter.img}"
            val label = if (fromHuman) "对方发来一张图片" else "你发了一张图片"
            val attachment = ContextAttachment(ref, kind, "图片", media, fromAi = !fromHuman)
            NonText("[$label#$ref]", attachment)
        }
        Message.KIND_VIDEO -> {
            val ref = "vid${++counter.vid}"
            val label = if (fromHuman) "对方发来一段视频" else "你发了一段视频"
            val attachment = ContextAttachment(ref, kind, "视频", media, fromAi = !fromHuman)
            NonText("[$label#$ref]", attachment)
        }
        Message.KIND_STICKER -> {
            val ref = "img${++counter.img}"
            val builtin = builtinSticker(Content.builtinStickerId(text))
            if (builtin != null) {
                val label = if (fromHuman) "对方发来一个表情：${builtin.name}" else "你发了一个表情：${builtin.name}"
                val attachment = ContextAttachment(ref, kind, builtin.name, null, builtinId = builtin.id, fromAi = !fromHuman)
                NonText("[$label#$ref]", attachment)
            } else {
                val label = if (fromHuman) "对方发来一个表情" else "你发了一个表情"
                val attachment = ContextAttachment(ref, kind, "表情", media, fromAi = !fromHuman)
                NonText("[$label#$ref]", attachment)
            }
        }
        Message.KIND_FILE -> {
            val ref = "file${++counter.file}"
            val fileName = text.ifBlank { "文件" }
            val label = if (fromHuman) "对方发来一个文件#$ref：$fileName" else "你发来一个文件#$ref：$fileName"
            val attachment = ContextAttachment(ref, kind, fileName, media, fromAi = !fromHuman)
            NonText("[$label]", attachment)
        }
        else -> null
    }

    private fun groupSenderName(message: GroupMessage, ownerName: String, contactNames: Map<Long, String>): String =
        when {
            message.senderContactId == null -> ownerName
            message.senderContactId == GroupMessage.EXTERNAL_SENDER -> message.senderName.ifBlank { "群成员" }
            else -> contactNames[message.senderContactId] ?: message.senderName.ifBlank { "群成员" }
        }

    /**
     * 私聊上下文（给模型 + 给 MCP 工具引用）：
     * 非文字消息带上 #imgN / #fileN 引用编号与附件信息；内置表情文本带名字。
     */
    fun buildPrivateContext(
        history: List<Message>,
        aiContactId: Long,
        limit: Int = HISTORY_LIMIT,
    ): BuiltChatContext {
        val selected = ArrayList<Pair<Boolean, Message>>()
        for (m in history) {
            if (m.status != Message.STATUS_SENT) continue
            val fromHuman = m.senderContactId == null
            val fromAi = m.senderContactId == aiContactId
            if (!fromHuman && !fromAi) continue
            when (m.kind) {
                Message.KIND_TEXT -> if (m.text.trim().isEmpty()) continue
                Message.KIND_IMAGE, Message.KIND_VIDEO, Message.KIND_VOICE, Message.KIND_STICKER, Message.KIND_FILE -> Unit
                else -> continue
            }
            selected += fromHuman to m
        }
        val slice = if (selected.size > limit) selected.takeLast(limit) else selected
        val counter = RefCounter()
        val out = ArrayList<ContextMessage>(slice.size)
        val refs = LinkedHashMap<String, ContextAttachment>()
        for ((fromHuman, m) in slice) {
            val role = if (fromHuman) "user" else "assistant"
            if (m.kind == Message.KIND_TEXT) {
                val text = m.text.trim()
                if (text.isEmpty()) continue
                out += ContextMessage(role, text)
            } else {
                val nt = describeNonText(m.kind, m.text, m.media, fromHuman, counter) ?: continue
                out += ContextMessage(role, nt.text, listOfNotNull(nt.attachment))
                nt.attachment?.let { refs[it.ref] = it }
            }
        }
        return BuiltChatContext(out, refs)
    }

    /** 群聊上下文（带引用编号与附件）：AI 自己的消息当 assistant，其他人带名字前缀当 user。 */
    fun buildGroupContext(
        messages: List<GroupMessage>,
        aiContactId: Long,
        ownerName: String,
        contactNames: Map<Long, String>,
        limit: Int = GROUP_HISTORY_LIMIT,
    ): BuiltChatContext {
        val selected = messages.filter { it.status == Message.STATUS_SENT }
        val slice = if (selected.size > limit) selected.takeLast(limit) else selected
        val counter = RefCounter()
        val out = ArrayList<ContextMessage>(slice.size)
        val refs = LinkedHashMap<String, ContextAttachment>()
        for (m in slice) {
            val fromAi = m.senderContactId == aiContactId
            if (m.kind == Message.KIND_TEXT) {
                val text = m.text.trim()
                if (text.isEmpty()) continue
                if (fromAi) {
                    out += ContextMessage("assistant", text)
                } else {
                    out += ContextMessage("user", "${groupSenderName(m, ownerName, contactNames)}：$text")
                }
            } else {
                val nt = describeNonText(m.kind, m.text, m.media, fromHuman = !fromAi, counter) ?: continue
                if (fromAi) {
                    out += ContextMessage("assistant", nt.text, listOfNotNull(nt.attachment))
                } else {
                    val name = groupSenderName(m, ownerName, contactNames)
                    out += ContextMessage("user", "$name：${nt.text}", listOfNotNull(nt.attachment))
                }
                nt.attachment?.let { refs[it.ref] = it }
            }
        }
        return BuiltChatContext(out, refs)
    }

    /** 工具可用时注入系统提示的「AI 工作区」说明；只写已启用应用的规则。 */
    fun buildWorkspaceNote(enabledServerIds: Set<String>): String {
        if (enabledServerIds.isEmpty()) return ""
        val sb = StringBuilder()
        sb.appendLine("【AI 工作区与工具】")
        sb.appendLine("你可以调用下面的工具，工具调用过程对用户完全不可见：不要在回复里提工具名、参数、JSON 或「我调用了工具」，只把结果自然用在聊天里。")
        if (McpRegistry.SERVER_STICKERS in enabledServerIds) {
            sb.appendLine("- 表情应用：search_stickers 按关键词搜索内置表情和你自己收藏的表情（返回 ref、名字、描述）；describe_image 把聊天里的图片/表情（用引用如 img1）收进你的表情库并写描述；view_chat_image 可以把聊天上下文里任意一张图片、表情或视频首帧（用引用如 img1、vid1）调出来直接看画面——当轮对方刚发来的图片会自动附给你，想翻看更早的图或确认内容时用它。")
            sb.appendLine("想发表情时：先调用 search_stickers 找到合适的表情，再在回复文字里单独写一个标记 [表情:<ref>]（例如 [表情:builtin:night]、[表情:custom:12] 或 [表情:晚安]）；每轮最多发 1 个表情，不要刷屏，不要解释或复述标记，不要编造不存在的 ref。")
            sb.appendLine("内置表情有：${BuiltinStickers.joinToString("、") { it.name }}；不确定用哪个时先搜索。")
        }
        if (McpRegistry.SERVER_FILES in enabledServerIds) {
            sb.appendLine("- 文件柜应用：list_files / create_file / write_file（append 可追加）/ read_file（读文本文件，图片文件会直接给你看画面）/ rename_file / delete_file / copy_chat_file（把聊天里引用如 img1、vid1、file1 的文件复制进你的文件柜）。文件名只能是单个名字，不能带路径分隔符。")
        }
        return sb.toString().trim()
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

    /** 把最近对话压成文字记录，供后台整理记忆 / 学习表达使用。 */
    fun transcript(history: List<Message>, aiContactId: Long, humanName: String, aiName: String): String {
        val lines = mutableListOf<String>()
        for (message in history) {
            if (message.status != Message.STATUS_SENT) continue
            val (role, content) = messageText(message, aiContactId) ?: continue
            val who = if (role == "user") humanName else aiName
            lines += "$who：$content"
        }
        return lines.takeLast(HISTORY_LIMIT).joinToString("\n")
    }

    fun buildMemoryUpdateMessages(
        aiMember: Member,
        humanMember: Member,
        oldProfile: String,
        oldSummary: String,
        transcript: String,
    ): List<ChatMessage> {
        val system = buildString {
            appendLine("你是一个只负责整理聊天记忆的助手，不参与聊天。")
            appendLine("根据下面的对话，更新「${aiMember.name}」对「${humanMember.name}」的人物画像和你们的共同记忆摘要。")
            appendLine("人物画像不超过 ${MemoryRules.PROFILE_MAX} 字：对方希望被怎么称呼、身份信息、喜好、雷区、重要日期、约定、关系备注；不要记流水账，没有新信息就保留旧内容。")
            appendLine("共同记忆摘要：简短回顾最近几段聊天和还没聊完的事，不要超过 ${MemoryRules.SUMMARY_MAX} 字。")
            appendLine("只输出下面两段，不要输出其他内容：")
            appendLine("【画像】")
            appendLine("……")
            appendLine("【共同记忆】")
            appendLine("……")
        }
        val user = buildString {
            appendLine("已有画像：")
            appendLine(oldProfile.ifBlank { "（暂无）" })
            appendLine()
            appendLine("已有共同记忆：")
            appendLine(oldSummary.ifBlank { "（暂无）" })
            appendLine()
            appendLine("最近的对话：")
            appendLine(transcript.ifBlank { "（暂无）" })
            appendLine()
            appendLine("请输出更新后的【画像】和【共同记忆】。")
        }
        return listOf(ChatMessage("system", system), ChatMessage("user", user))
    }

    fun buildExpressionLearnMessages(
        aiMember: Member,
        humanMember: Member,
        transcript: String,
    ): List<ChatMessage> {
        val system = buildString {
            appendLine("你是一个只负责整理表达习惯的助手。")
            appendLine("从下面「${humanMember.name}」和「${aiMember.name}」的聊天里，总结 ${aiMember.name} 可以学的口癖或表达习惯，最多 ${ExpressionRules.MAX_NEW_PER_LEARN} 条。")
            appendLine("每条必须单独一行，格式严格为：当……时，可以……")
            appendLine("只总结说话方式、语气、口头禅，不要记录具体事实或隐私；不要编号，不要解释，没有可学的就输出「无」。")
        }
        val user = "聊天记录：\n${transcript.ifBlank { "（暂无）" }}\n\n请输出学到的表达习惯。"
        return listOf(ChatMessage("system", system), ChatMessage("user", user))
    }

    fun buildProactiveMessages(
        profile: AiProfile,
        aiMember: Member,
        humanMember: Member,
        now: ZonedDateTime,
        outsideActiveHours: Boolean,
        memory: AiMemory?,
        expression: AiExpression?,
        affection: AiAffection?,
        reason: String,
        topic: String?,
        scheduled: Boolean,
    ): List<ChatMessage> {
        val system = buildString {
            appendLine(
                buildSystemPrompt(
                    profile = profile,
                    aiMember = aiMember,
                    humanMember = humanMember,
                    now = now,
                    outsideActiveHours = outsideActiveHours,
                    memory = memory,
                    expression = expression,
                    affection = affection,
                ),
            )
            appendLine()
            appendLine("现在是你主动找「${humanMember.name}」说话，不是对方先发消息。")
            appendLine("结合现在的时间、你对对方的了解、你们的关系，用你自己的口吻主动发 1～2 条很短的消息，每条单独占一行。")
            appendLine("不要解释你为什么突然发消息，不要提你是 AI，不要用客服腔，不要重复以前说过的原话。")
            if (scheduled) appendLine("这是一条你之前设定好要主动发的消息，按约定自然说出来就好。")
            if (reason.isNotBlank()) appendLine("触发理由（只作参考，不要照搬）：$reason")
            if (!topic.isNullOrBlank()) appendLine("可以围绕这个约定或话题自然开口：$topic")
        }
        return listOf(ChatMessage("system", system), ChatMessage("user", "（现在主动发一条消息给对方）"))
    }
}
