package com.nocturne.snow.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID

/** 把用户输入转成 LIKE 模式：转义 `%`、`_`、`\`，配合 `ESCAPE '\'` 使用。 */
internal fun likePattern(query: String): String {
    val escaped = buildString {
        query.forEach { ch ->
            when (ch) {
                '\\', '%', '_' -> {
                    append('\\')
                    append(ch)
                }
                else -> append(ch)
            }
        }
    }
    return "%$escaped%"
}

/** 一条消息搜索结果：私聊或群聊，带跳转目标、所属联系人/群与是否已封存。 */
data class SearchMessage(
    val id: Long,
    val isGroup: Boolean,
    /** 私聊是会话 id，群聊是群 id。 */
    val targetId: Long,
    val peerName: String,
    val peerTint: String,
    val peerAvatar: String = "",
    val peerIsMember: Boolean = false,
    val senderContactId: Long? = null,
    val senderName: String? = null,
    val kind: String,
    val text: String = "",
    val durationMs: Int = 0,
    val createdAt: Long,
    val archived: Boolean = false,
) {
    /** 结果里展示与匹配的片段：文字原文，图片/语音/表情/文件按会话预览文案。 */
    val previewText: String
        get() = when (kind) {
            Message.KIND_IMAGE -> "[图片]"
            Message.KIND_VIDEO -> "[视频] ${(durationMs + 999) / 1000}″"
            Message.KIND_VOICE -> "[语音] ${(durationMs + 999) / 1000}″"
            Message.KIND_STICKER -> "[表情]"
            Message.KIND_FILE -> "[文件] $text"
            else -> text
        }
}

/** 一次搜索的结果：联系人 + 消息（按时间倒序，最多 200 条）。 */
data class SearchResult(
    val contacts: List<Contact> = emptyList(),
    val messages: List<SearchMessage> = emptyList(),
    val truncated: Boolean = false,
)

/**
 * 一位成员「眼里的世界」：独立数据库 + 独立媒体目录。
 *
 * 所有读写都必须经过这里，并且只碰这位成员自己的文件——另一位成员的数据在物理上不在这个库里。
 */
class MemberStore(
    val memberId: Long,
    private val db: MemberDatabase,
    val mediaDir: File,
    /** 自定义头像目录（filesDir/avatars/）；删除普通联系人时顺手清理 TA 自己的头像文件。 */
    private val avatarsDir: File? = null,
    /** 暗存回调：把删除/清空前的纯文字写进 system.db；失败不影响删除主流程。 */
    private val keepTexts: suspend (List<KeptText>) -> Unit = {},
    /** 当前成员自己的名字，用于暗存里「我」的发送人显示；改名时由 Vault 同步。 */
    var memberName: String = "",
) : Closeable {

    private val contacts = db.contactDao()
    private val conversations = db.conversationDao()
    private val messages = db.messageDao()
    private val groups = db.groupDao()
    private val polls = db.pollDao()
    private val groupPolls = db.groupPollDao()
    private val stickers = db.stickerDao()
    private val moments = db.momentDao()

    /** 跨成员世界对账用的消息稳定标识（32 位小写十六进制）。 */
    private fun newSyncId(): String = UUID.randomUUID().toString().replace("-", "")

    fun observeContacts(): Flow<List<Contact>> = contacts.observeAll()
    fun observeConversations(): Flow<List<ConversationRow>> = conversations.observeAll()
    /** 活跃会话（不含已封存）：会话列表用这个。 */
    fun observeActiveConversations(): Flow<List<ConversationRow>> = conversations.observeActive()
    /** 已封存的会话，按封存时间倒序：归档页用这个。 */
    fun observeArchivedConversations(): Flow<List<ArchivedConversationRow>> = conversations.observeArchived()
    fun observeConversation(id: Long): Flow<ConversationRow?> = conversations.observeById(id)
    fun observeMessages(conversationId: Long): Flow<List<Message>> = messages.observe(conversationId)
    fun observeUnread(): Flow<Int> = conversations.observeUnread()

    suspend fun contact(id: Long): Contact? = contacts.byId(id)
    suspend fun conversation(id: Long): Conversation? = conversations.byId(id)
    suspend fun allConversations(): List<Conversation> = conversations.all()
    suspend fun unreadTotal(): Int = conversations.unreadTotal()

    /** 自己资料页的真实统计：只查这位成员自己的库，私聊与群聊都算在当前成员的世界里。 */
    fun observeStats(): Flow<MemberStats> = combine(
        messages.observeNonEmptyConversationCount(),
        groups.observeNonEmptyGroupCount(),
        messages.observeTotalCount(),
        groups.observeTotalMessageCount(),
        contacts.observeCount(),
    ) { privateConv, groupConv, privateMsg, groupMsg, contactCount ->
        MemberStats(
            conversations = privateConv + groupConv,
            messages = privateMsg + groupMsg,
            contacts = contactCount,
        )
    }

    /** 与某位联系人的会话统计：消息条数与最近一条消息时间。 */
    suspend fun contactStats(contactId: Long): ContactStats {
        val conversation = conversations.byContactId(contactId) ?: return ContactStats()
        return ContactStats(
            messages = messages.countOf(conversation.id),
            lastAt = messages.latestAt(conversation.id),
        )
    }

    /** 成员之间自动互为好友：确保通讯录里有这位成员，且资料保持同步。 */
    private suspend fun touchContact(member: Member) {
        val existing = contacts.byMemberId(member.id)
        if (existing == null) {
            contacts.insert(
                Contact(
                    memberId = member.id,
                    name = member.name,
                    tint = member.tint,
                    bio = member.bio,
                    avatar = member.avatar,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        } else if (
            existing.name != member.name ||
            existing.tint != member.tint ||
            existing.bio != member.bio ||
            existing.avatar != member.avatar
        ) {
            contacts.update(existing.copy(name = member.name, tint = member.tint, bio = member.bio, avatar = member.avatar))
        }
    }

    suspend fun syncContacts(members: List<Member>) {
        members.forEach { touchContact(it) }
    }

    suspend fun ensureContact(member: Member): Contact {
        touchContact(member)
        return contacts.byMemberId(member.id)!!
    }

    /** 找到或创建与某位联系人的会话，返回会话 id。 */
    suspend fun conversationWith(contactId: Long): Long {
        conversations.byContactId(contactId)?.let { return it.id }
        return conversations.insert(Conversation(contactId = contactId))
    }

    suspend fun setDraft(conversationId: Long, draft: String) {
        val c = conversations.byId(conversationId) ?: return
        if (c.draft != draft) conversations.update(c.copy(draft = draft))
    }

    suspend fun markRead(conversationId: Long) {
        val c = conversations.byId(conversationId) ?: return
        if (c.unread != 0) conversations.update(c.copy(unread = 0))
    }

    suspend fun setPinned(conversationId: Long, pinned: Boolean) {
        val c = conversations.byId(conversationId) ?: return
        conversations.update(c.copy(pinned = pinned))
    }

    /** 封存一段私聊：未读清零并记下封存时间；会话与消息原样保留，只从活跃列表移出。 */
    suspend fun archiveConversation(conversationId: Long) {
        db.withTransaction {
            val c = conversations.byId(conversationId) ?: return@withTransaction
            if (c.unread != 0) conversations.update(c.copy(unread = 0))
            conversations.archive(ArchivedConversation(conversationId, System.currentTimeMillis()))
        }
    }

    /** 解封：归档记录删掉，会话按 lastAt 回到活跃列表，之后的新消息恢复正常未读规则。 */
    suspend fun unarchiveConversation(conversationId: Long) {
        db.withTransaction { conversations.unarchive(conversationId) }
    }

    /** 这段会话是否已封存（搜索结果跳转时据此保持只读档案语义）。 */
    suspend fun isConversationArchived(conversationId: Long): Boolean = conversations.isArchived(conversationId)

    suspend fun updateContact(contact: Contact) {
        val old = contacts.byId(contact.id)
        contacts.update(contact)
        // 普通联系人换头像或恢复默认后，旧头像文件不再被引用，顺手清掉；成员联系人的头像文件与成员共用，不能删
        if (old != null && old.memberId == null && old.avatar.isNotEmpty() && old.avatar != contact.avatar) {
            deleteAvatarFile(old.avatar)
        }
    }

    /** 新建一位不属于任何成员的普通联系人。 */
    suspend fun createContact(name: String, bio: String, tint: String, avatar: String = ""): Contact {
        val id = contacts.insert(
            Contact(
                name = name.trim(),
                bio = bio.trim(),
                tint = tint,
                createdAt = System.currentTimeMillis(),
                avatar = avatar,
            ),
        )
        return contacts.byId(id)!!
    }

    private fun deleteAvatarFile(name: String) {
        val dir = avatarsDir ?: return
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) return
        runCatching { File(dir, name).delete() }
    }

    /**
     * 把一条消息写进这位成员的世界。
     *
     * @param senderContactId null = 这位成员自己说的；否则是联系人说的。
     * @param unread 这条消息是否计入未读（只有「别人发来、而这位成员不在场」时才为 true）。
     */
    suspend fun insert(
        conversationId: Long,
        senderContactId: Long?,
        content: Content,
        createdAt: Long,
        unread: Boolean,
        status: String = Message.STATUS_SENT,
        quoteText: String = "",
        mentions: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Message {
        var insertedId = 0L
        db.withTransaction {
            val mediaName = mediaNameOf(content)
            insertedId = messages.insert(
                Message(
                    conversationId = conversationId,
                    senderContactId = senderContactId,
                    kind = kindOf(content),
                    text = textOf(content),
                    media = mediaName,
                    durationMs = durationOf(content),
                    createdAt = createdAt,
                    status = status,
                    quoteText = quoteText,
                    mentions = mentions,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val conv = conversations.byId(conversationId) ?: return@withTransaction
            // 已封存的会话仍在正常入库，但不计未读
            val archived = conversations.isArchived(conversationId)
            conversations.update(
                conv.copy(
                    lastText = content.preview(),
                    lastAt = createdAt,
                    unread = conv.unread + if (unread && !archived) 1 else 0,
                ),
            )
        }
        return messages.byId(insertedId)!!
    }

    /** 先登记一条「发送中」的占位消息（图片落盘期间使用），随后用 [finalize] 补全。 */
    suspend fun insertPending(
        conversationId: Long,
        senderContactId: Long?,
        kind: String,
        placeholder: String,
        createdAt: Long,
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Long {
        var id = 0L
        db.withTransaction {
            id = messages.insert(
                Message(
                    conversationId = conversationId,
                    senderContactId = senderContactId,
                    kind = kind,
                    text = placeholder,
                    createdAt = createdAt,
                    status = Message.STATUS_SENDING,
                    quoteText = quoteText,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            conversations.byId(conversationId)?.let { conversations.update(it.copy(lastText = "…", lastAt = createdAt)) }
        }
        return id
    }

    /**
     * 先登记一条「发送中」的文件占位消息，落盘后由 [finalize] 补全：
     * `text` 存原始文件名（展示与重试都要用），`media` 暂存系统文件选择器返回的 Uri 字符串。
     */
    suspend fun insertFilePending(
        conversationId: Long,
        senderContactId: Long?,
        displayName: String,
        uri: String,
        createdAt: Long,
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Long {
        var id = 0L
        db.withTransaction {
            id = messages.insert(
                Message(
                    conversationId = conversationId,
                    senderContactId = senderContactId,
                    kind = Message.KIND_FILE,
                    text = displayName,
                    media = uri,
                    createdAt = createdAt,
                    status = Message.STATUS_SENDING,
                    quoteText = quoteText,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            conversations.byId(conversationId)?.let {
                conversations.update(it.copy(lastText = "[文件] $displayName", lastAt = createdAt))
            }
        }
        return id
    }

    /** 把临时文件搬进这位成员的媒体目录，返回文件名。 */
    private fun houseFile(source: File, ext: String): String {
        mediaDir.mkdirs()
        val name = "${UUID.randomUUID()}.$ext"
        val target = File(mediaDir, name)
        if (source.absolutePath == target.absolutePath) return name
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
        return name
    }

    /**
     * 把表情图片放进这位成员的 `media/stickers/` 子目录，返回相对媒体目录的路径。
     * 已经在 stickers/ 里的图片（发送自定义表情时）直接沿用，不再复制。
     */
    private fun houseSticker(source: File): String {
        val dir = stickersDir()
        if (source.parentFile?.absolutePath == dir.absolutePath) return stickerMediaPath(source.name)
        dir.mkdirs()
        val ext = source.extension.ifEmpty { "jpg" }
        val name = "${UUID.randomUUID()}.$ext"
        val target = File(dir, name)
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
        return stickerMediaPath(name)
    }

    private fun mediaNameOf(content: Content): String? = when (content) {
        is Content.Image -> houseFile(content.file, "jpg")
        is Content.Video -> houseFile(content.file, safeFileExtension("v.${content.ext}"))
        is Content.Voice -> houseFile(content.file, "m4a")
        is Content.File -> houseFile(content.file, safeFileExtension(content.name))
        is Content.Sticker -> content.file?.let { houseSticker(it) }
        is Content.Text -> null
    }

    private fun kindOf(content: Content): String = when (content) {
        is Content.Text -> Message.KIND_TEXT
        is Content.Image -> Message.KIND_IMAGE
        is Content.Video -> Message.KIND_VIDEO
        is Content.Voice -> Message.KIND_VOICE
        is Content.File -> Message.KIND_FILE
        is Content.Sticker -> Message.KIND_STICKER
    }

    private fun textOf(content: Content): String = when (content) {
        is Content.Text -> content.text
        is Content.File -> content.name
        is Content.Sticker -> content.builtinId?.let { Content.builtinStickerText(it) } ?: ""
        else -> ""
    }

    private fun durationOf(content: Content): Int = when (content) {
        is Content.Voice -> content.durationMs
        is Content.Video -> content.durationMs
        else -> 0
    }

    /** 用已经落在自己媒体目录里的文件补全一条占位消息。 */
    suspend fun finalize(messageId: Long, content: Content, createdAt: Long) {
        val m = messages.byId(messageId) ?: return
        val mediaName = mediaNameOf(content)
        db.withTransaction {
            messages.update(
                m.copy(
                    kind = kindOf(content),
                    text = textOf(content),
                    media = mediaName,
                    durationMs = durationOf(content),
                    createdAt = createdAt,
                    status = Message.STATUS_SENT,
                ),
            )
            conversations.byId(m.conversationId)?.let { conversations.update(it.copy(lastText = content.preview(), lastAt = createdAt)) }
        }
    }

    /** 用现成的媒体文件补全占位消息（镜像写入时用：文件已经在目录里）。 */
    suspend fun finalizeWithMedia(messageId: Long, kind: String, mediaName: String, durationMs: Int, createdAt: Long) {
        val m = messages.byId(messageId) ?: return
        db.withTransaction {
            messages.update(m.copy(kind = kind, media = mediaName, durationMs = durationMs, createdAt = createdAt, status = Message.STATUS_SENT))
            val preview = when (kind) {
                Message.KIND_IMAGE -> "[图片]"
                Message.KIND_VIDEO -> "[视频] ${(durationMs + 999) / 1000}″"
                Message.KIND_VOICE -> "[语音] ${(durationMs + 999) / 1000}″"
                Message.KIND_STICKER -> "[表情]"
                Message.KIND_FILE -> "[文件] ${m.text}"
                else -> m.text
            }
            conversations.byId(m.conversationId)?.let { conversations.update(it.copy(lastText = preview, lastAt = createdAt)) }
        }
    }

    suspend fun markFailed(messageId: Long) {
        messages.byId(messageId)?.let { messages.update(it.copy(status = Message.STATUS_FAILED)) }
    }

    suspend fun message(id: Long): Message? = messages.byId(id)

    /** 当前成员世界里某段私聊的全部消息（按时间顺序），AI 上下文与待生成检查用。 */
    suspend fun allMessages(conversationId: Long): List<Message> = messages.allOf(conversationId)

    suspend fun contactByMemberId(memberId: Long): Contact? = contacts.byMemberId(memberId)

    suspend fun conversationByContact(contactId: Long): Conversation? = conversations.byContactId(contactId)

    /**
     * 镜像写入：另一位成员和我说了同一句话，这句话要出现在 TA 自己的世界里。
     * 媒体文件已经由调用方放进本目录，这里只登记。
     */
    suspend fun insertMirrored(
        conversationId: Long,
        senderContactId: Long?,
        kind: String,
        mediaName: String?,
        durationMs: Int,
        text: String,
        createdAt: Long,
        unread: Boolean,
        quoteText: String = "",
        mentions: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ) {
        db.withTransaction {
            messages.insert(
                Message(
                    conversationId = conversationId,
                    senderContactId = senderContactId,
                    kind = kind,
                    text = text,
                    media = mediaName,
                    durationMs = durationMs,
                    createdAt = createdAt,
                    quoteText = quoteText,
                    mentions = mentions,
                    syncId = syncId,
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val preview = when (kind) {
                Message.KIND_IMAGE -> "[图片]"
                Message.KIND_VIDEO -> "[视频] ${(durationMs + 999) / 1000}″"
                Message.KIND_VOICE -> "[语音] ${(durationMs + 999) / 1000}″"
                Message.KIND_STICKER -> "[表情]"
                Message.KIND_FILE -> "[文件] $text"
                else -> text
            }
            conversations.byId(conversationId)?.let {
                // 对方世界里的这段会话若已封存：镜像照常入库，但保持未读为 0（归档条目靠 lastAt > archivedAt 标记「有新消息」）
                val archived = conversations.isArchived(conversationId)
                conversations.update(
                    it.copy(
                        lastText = preview,
                        lastAt = createdAt,
                        unread = it.unread + if (unread && !archived) 1 else 0,
                    ),
                )
            }
        }
    }

    suspend fun mediaOf(conversationId: Long): List<String> = conversations.mediaOf(conversationId)

    /* ------------------------------------------------------------------ 文字暗存 */

    private fun selfLabel(): String = memberName.ifBlank { "我" }

    private fun prefixedSource(worldLabel: String, name: String): String =
        if (worldLabel.isBlank()) name else "$worldLabel · $name"

    /** 收集一段私聊里的纯文字（TEXT）消息；图片/语音/表情与媒体文件不保存。 */
    private suspend fun keptFromConversation(conversationId: Long, worldLabel: String = ""): List<KeptText> {
        val conv = conversations.byId(conversationId) ?: return emptyList()
        val contact = contacts.byId(conv.contactId)
        val peerName = contact?.name ?: "已离开的成员"
        val source = prefixedSource(worldLabel, peerName)
        return messages.allOf(conversationId)
            .filter { it.kind == Message.KIND_TEXT && it.text.isNotBlank() }
            .map { m ->
                KeptText(
                    sourceType = KeptMessage.SOURCE_PRIVATE,
                    sourceName = source,
                    senderName = if (m.senderContactId == null) selfLabel() else contact?.name ?: "已离开的成员",
                    text = m.text,
                    createdAt = m.createdAt,
                )
            }
    }

    /** 收集一个群聊里的纯文字（TEXT）消息；发送人解析不出时退回消息里的名字快照。 */
    private suspend fun keptFromGroup(groupId: Long, worldLabel: String = ""): List<KeptText> {
        val group = groups.byId(groupId) ?: return emptyList()
        val source = prefixedSource(worldLabel, group.name)
        return groups.messagesOf(groupId)
            .filter { it.kind == Message.KIND_TEXT && it.text.isNotBlank() }
            .map { m ->
                val sender = when (m.senderContactId) {
                    null -> selfLabel()
                    GroupMessage.EXTERNAL_SENDER -> m.senderName.ifBlank { "已离开的成员" }
                    else -> contacts.byId(m.senderContactId)?.name
                        ?: m.senderName.ifBlank { "已离开的成员" }
                }
                KeptText(
                    sourceType = KeptMessage.SOURCE_GROUP,
                    sourceName = source,
                    senderName = sender,
                    text = m.text,
                    createdAt = m.createdAt,
                )
            }
    }

    private suspend fun keep(items: List<KeptText>) {
        if (items.isEmpty()) return
        runCatching { keepTexts(items) }
    }

    /**
     * 把这位成员整个世界里的私聊与群聊纯文字收集暗存；请离成员前由 Vault 调用，
     * [worldLabel] 是成员自己的名字，拼在来源名前便于辨认。
     */
    suspend fun keepAllTexts(worldLabel: String = memberName) {
        val items = mutableListOf<KeptText>()
        conversations.all().forEach { conv ->
            items += keptFromConversation(conv.id, worldLabel)
        }
        groups.all().forEach { group ->
            items += keptFromGroup(group.id, worldLabel)
        }
        keep(items)
    }

    suspend fun clearMessages(conversationId: Long) {
        keep(keptFromConversation(conversationId))
        db.withTransaction {
            messages.deleteOf(conversationId)
            conversations.byId(conversationId)?.let { conversations.update(it.copy(lastText = "", lastAt = 0L, unread = 0)) }
        }
    }

    suspend fun deleteConversation(conversationId: Long) {
        keep(keptFromConversation(conversationId))
        db.withTransaction { conversations.delete(conversationId) }
    }

    suspend fun deleteContact(contactId: Long) {
        val contact = contacts.byId(contactId)
        conversations.byContactId(contactId)?.let { conv ->
            keep(keptFromConversation(conv.id))
        }
        db.withTransaction { contacts.delete(contactId) }
        // 普通联系人删除时一并删掉 TA 自己的头像文件；同住成员的头像文件与成员共用，保留
        if (contact != null && contact.memberId == null && contact.avatar.isNotEmpty()) {
            deleteAvatarFile(contact.avatar)
        }
    }

    /**
     * 删除消息用到的媒体文件。仍登记在自定义表情表里的图片会保留——
     * 清空聊天或删会话不该顺手把表情面板里的表情删掉。
     */
    suspend fun deleteMedia(names: List<String>) {
        if (names.isEmpty()) return
        val keep = stickers.all().map { stickerMediaPath(it.file) }.toSet()
        names.forEach { name ->
            if (name !in keep) File(mediaDir, name).delete()
        }
    }

    fun mediaFile(name: String): File = File(mediaDir, name)

    /* ------------------------------------------------------------------ 自定义表情 */

    fun observeStickers(): Flow<List<Sticker>> = stickers.observeAll()

    /** 自定义表情图片所在子目录：`members/<id>/media/stickers/`。 */
    fun stickersDir(): File = File(mediaDir, "stickers")

    /** 表情记录里的文件名 → 实际图片文件。 */
    fun stickerFile(name: String): File = File(stickersDir(), name)

    /** 表情记录里的文件名 → 消息 media 字段存的相对路径。 */
    fun stickerMediaPath(name: String): String = "stickers/$name"

    /** 把一张已经压好的图片收进表情目录并登记；失败返回 null。 */
    suspend fun addSticker(source: File, name: String = ""): Sticker? {
        return try {
            val dir = stickersDir()
            dir.mkdirs()
            val ext = source.extension.ifEmpty { "jpg" }
            val fileName = "${UUID.randomUUID()}.$ext"
            val target = File(dir, fileName)
            if (source.absolutePath != target.absolutePath) {
                if (!source.renameTo(target)) {
                    source.copyTo(target, overwrite = true)
                    source.delete()
                }
            }
            val sticker = Sticker(file = fileName, name = name.trim(), createdAt = System.currentTimeMillis())
            sticker.copy(id = stickers.insert(sticker))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 删除一个自定义表情：删记录并删图片文件。
     * 历史消息引用的是同一个 `stickers/<文件>` 路径，图片删掉后消息会显示占位（不会崩溃）。
     */
    suspend fun deleteSticker(id: Long) {
        val target = stickers.all().firstOrNull { it.id == id } ?: return
        db.withTransaction { stickers.delete(id) }
        stickerFile(target.file).delete()
    }

    suspend fun stickerById(id: Long): Sticker? = stickers.byId(id)

    suspend fun stickersAll(): List<Sticker> = stickers.all()

    suspend fun stickerBySourceHash(hash: String): Sticker? =
        if (hash.isBlank()) null else stickers.bySourceHash(hash)

    /**
     * 复制一张图片（不移动源文件）收进这位成员的表情目录并登记，可带描述与来源哈希。
     * 供 AI 收藏聊天图片/表情使用；失败返回 null。
     */
    suspend fun addStickerCopy(
        source: File,
        name: String = "",
        description: String = "",
        sourceHash: String = "",
    ): Sticker? {
        return try {
            if (!source.isFile) return null
            val dir = stickersDir()
            dir.mkdirs()
            val ext = source.extension.lowercase().ifEmpty { "jpg" }
            val fileName = "${UUID.randomUUID()}.$ext"
            val target = File(dir, fileName)
            source.copyTo(target, overwrite = true)
            val sticker = Sticker(
                file = fileName,
                name = name.trim().take(20),
                createdAt = System.currentTimeMillis(),
                description = description.trim().take(300),
                sourceHash = sourceHash.trim(),
            )
            sticker.copy(id = stickers.insert(sticker))
        } catch (e: Exception) {
            null
        }
    }

    /** 更新一条表情的名字/描述（AI 重复 describe_image 时用）；返回更新后的记录。 */
    suspend fun updateStickerMeta(id: Long, name: String, description: String): Sticker? {
        val existing = stickers.byId(id) ?: return null
        val updated = existing.copy(
            name = name.trim().take(20).ifEmpty { existing.name },
            description = description.trim().take(300),
        )
        stickers.update(updated)
        return updated
    }

    /* ------------------------------------------------------------------ 事项投票 */

    /** 观察某会话的全部投票（含选项、SQL 统计的真实票数与投票人），按创建时间倒序。 */
    fun observePolls(conversationId: Long): Flow<List<PollView>> =
        polls.observePollRows(conversationId).map { rows -> toPollViews(rows) }

    private fun toPollViews(rows: List<PollRow>): List<PollView> {
        val views = mutableListOf<PollView>()
        var currentPoll: Poll? = null
        val options = mutableListOf<PollOptionView>()
        val voters = mutableListOf<MutableList<PollVote>>()

        fun flush() {
            currentPoll?.let { poll ->
                views += PollView(poll, options.mapIndexed { index, option -> option.copy(voters = voters[index].toList()) })
            }
            options.clear()
            voters.clear()
        }

        rows.forEach { row ->
            if (currentPoll?.id != row.pollId) {
                flush()
                currentPoll = Poll(
                    id = row.pollId,
                    conversationId = row.conversationId,
                    title = row.title,
                    multi = row.multi,
                    closed = row.closed,
                    decidedOptionId = row.decidedOptionId,
                    createdAt = row.createdAt,
                )
            }
            val optionId = row.optionId ?: return@forEach
            if (options.lastOrNull()?.option?.id != optionId) {
                options += PollOptionView(
                    option = PollOption(optionId, row.pollId, row.optionText.orEmpty(), row.sortOrder ?: 0),
                    count = row.voteCount,
                    voters = emptyList(),
                )
                voters.add(mutableListOf())
            }
            val voteId = row.voteId ?: return@forEach
            voters.last() += PollVote(
                id = voteId,
                pollId = row.pollId,
                optionId = optionId,
                voterContactId = row.voterContactId,
                createdAt = row.voteCreatedAt ?: 0L,
            )
        }
        flush()
        return views
    }

    /**
     * 发起投票：标题必填、选项至少 2 个且每项非空。
     * @return 新投票 id；校验不通过或写入失败时返回 null。
     */
    suspend fun createPoll(conversationId: Long, title: String, options: List<String>, multi: Boolean): Long? {
        val cleanTitle = title.trim()
        val cleanOptions = options.map { it.trim() }
        if (cleanTitle.isEmpty() || cleanOptions.size < 2 || cleanOptions.any { it.isEmpty() }) return null
        var id = 0L
        db.withTransaction {
            if (conversations.byId(conversationId) == null) return@withTransaction
            id = polls.insertPoll(
                Poll(
                    conversationId = conversationId,
                    title = cleanTitle,
                    multi = multi,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            polls.insertOptions(cleanOptions.mapIndexed { index, text -> PollOption(pollId = id, text = text, sortOrder = index) })
        }
        return if (id > 0L) id else null
    }

    /**
     * 切换某身份对某选项的票。
     *  - 多选：该身份对该选项勾选 / 取消；
     *  - 单选：该身份原票取消并改投新选项，再点已投的选项 = 撤票。
     * 已定案的投票不可再投；同一身份对同一选项不会重复插入（代码判断 + 唯一索引双保险）。
     * @return true 表示投票状态已更新；false 表示投票已定案/不存在或选项不属于该投票。
     */
    suspend fun togglePollVote(pollId: Long, optionId: Long, voterContactId: Long?): Boolean {
        var ok = false
        db.withTransaction {
            val poll = polls.byId(pollId) ?: return@withTransaction
            if (poll.closed) return@withTransaction
            val option = polls.optionById(optionId) ?: return@withTransaction
            if (option.pollId != pollId) return@withTransaction
            val existing = polls.hasVote(pollId, optionId, voterContactId)
            if (existing) {
                polls.deleteVote(pollId, optionId, voterContactId)
            } else {
                if (!poll.multi) polls.deleteVoterVotes(pollId, voterContactId)
                if (!polls.hasVote(pollId, optionId, voterContactId)) {
                    polls.insertVote(
                        PollVote(
                            pollId = pollId,
                            optionId = optionId,
                            voterContactId = voterContactId,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            ok = true
        }
        return ok
    }

    /** 定案：写入 closed = true、decidedOptionId；选项必须属于这项投票。 */
    suspend fun decidePoll(pollId: Long, optionId: Long): Boolean {
        var ok = false
        db.withTransaction {
            val poll = polls.byId(pollId) ?: return@withTransaction
            val option = polls.optionById(optionId) ?: return@withTransaction
            if (option.pollId != pollId) return@withTransaction
            polls.updatePoll(poll.copy(closed = true, decidedOptionId = optionId))
            ok = true
        }
        return ok
    }

    /** 重新打开：closed = false、decidedOptionId = null，可以继续投票。 */
    suspend fun reopenPoll(pollId: Long): Boolean {
        var ok = false
        db.withTransaction {
            val poll = polls.byId(pollId) ?: return@withTransaction
            polls.updatePoll(poll.copy(closed = false, decidedOptionId = null))
            ok = true
        }
        return ok
    }

    /** 删除投票：选项与票靠外键级联一起删除。 */
    suspend fun deletePoll(pollId: Long) {
        db.withTransaction { polls.deletePoll(pollId) }
    }

    /* ------------------------------------------------------------------ 群聊事项投票 */

    /** 观察某个群聊的全部群投票（含选项、SQL 统计的真实票数与投票人），按创建时间倒序。 */
    fun observeGroupPolls(groupId: Long): Flow<List<GroupPollView>> =
        groupPolls.observePollRows(groupId).map { rows -> toGroupPollViews(rows) }

    private fun toGroupPollViews(rows: List<GroupPollRow>): List<GroupPollView> {
        val views = mutableListOf<GroupPollView>()
        var currentPoll: GroupPoll? = null
        val options = mutableListOf<GroupPollOptionView>()
        val voters = mutableListOf<MutableList<GroupPollVote>>()

        fun flush() {
            currentPoll?.let { poll ->
                views += GroupPollView(poll, options.mapIndexed { index, option -> option.copy(voters = voters[index].toList()) })
            }
            options.clear()
            voters.clear()
        }

        rows.forEach { row ->
            if (currentPoll?.id != row.pollId) {
                flush()
                currentPoll = GroupPoll(
                    id = row.pollId,
                    groupId = row.groupId,
                    title = row.title,
                    multi = row.multi,
                    closed = row.closed,
                    decidedOptionId = row.decidedOptionId,
                    targetMemberId = row.targetMemberId,
                    createdAt = row.createdAt,
                )
            }
            val optionId = row.optionId ?: return@forEach
            if (options.lastOrNull()?.option?.id != optionId) {
                options += GroupPollOptionView(
                    option = GroupPollOption(optionId, row.pollId, row.optionText.orEmpty(), row.sortOrder ?: 0),
                    count = row.voteCount,
                    voters = emptyList(),
                )
                voters.add(mutableListOf())
            }
            val voteId = row.voteId ?: return@forEach
            voters.last() += GroupPollVote(
                id = voteId,
                pollId = row.pollId,
                optionId = optionId,
                voterContactId = row.voterContactId,
                createdAt = row.voteCreatedAt ?: 0L,
            )
        }
        flush()
        return views
    }

    /**
     * 在某个群里发起投票：标题必填、选项至少 2 个且每项非空。
     * [targetMemberId] 非空表示针对某位成员的请离投票（全员群投票用）。
     * @return 新投票 id；校验不通过或写入失败时返回 null。
     */
    suspend fun createGroupPoll(
        groupId: Long,
        title: String,
        options: List<String>,
        multi: Boolean,
        targetMemberId: Long? = null,
    ): Long? {
        val cleanTitle = title.trim()
        val cleanOptions = options.map { it.trim() }
        if (cleanTitle.isEmpty() || cleanOptions.size < 2 || cleanOptions.any { it.isEmpty() }) return null
        var id = 0L
        db.withTransaction {
            if (groups.byId(groupId) == null) return@withTransaction
            id = groupPolls.insertPoll(
                GroupPoll(
                    groupId = groupId,
                    title = cleanTitle,
                    multi = multi,
                    targetMemberId = targetMemberId,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            groupPolls.insertOptions(
                cleanOptions.mapIndexed { index, text -> GroupPollOption(pollId = id, text = text, sortOrder = index) },
            )
        }
        return if (id > 0L) id else null
    }

    /**
     * 切换某身份对某群投票选项的票：多选勾选/取消；单选改票，再点已投的选项 = 撤票。
     * 已定案的投票不可再投；同一身份对同一选项不会重复插入（代码判断 + 唯一索引双保险）。
     */
    suspend fun toggleGroupPollVote(pollId: Long, optionId: Long, voterContactId: Long?): Boolean {
        var ok = false
        db.withTransaction {
            val poll = groupPolls.byId(pollId) ?: return@withTransaction
            if (poll.closed) return@withTransaction
            val option = groupPolls.optionById(optionId) ?: return@withTransaction
            if (option.pollId != pollId) return@withTransaction
            val existing = groupPolls.hasVote(pollId, optionId, voterContactId)
            if (existing) {
                groupPolls.deleteVote(pollId, optionId, voterContactId)
            } else {
                if (!poll.multi) groupPolls.deleteVoterVotes(pollId, voterContactId)
                if (!groupPolls.hasVote(pollId, optionId, voterContactId)) {
                    groupPolls.insertVote(
                        GroupPollVote(
                            pollId = pollId,
                            optionId = optionId,
                            voterContactId = voterContactId,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            ok = true
        }
        return ok
    }

    /** 定案群投票：写入 closed = true、decidedOptionId；选项必须属于这项投票。 */
    suspend fun decideGroupPoll(pollId: Long, optionId: Long): Boolean {
        var ok = false
        db.withTransaction {
            val poll = groupPolls.byId(pollId) ?: return@withTransaction
            val option = groupPolls.optionById(optionId) ?: return@withTransaction
            if (option.pollId != pollId) return@withTransaction
            groupPolls.updatePoll(poll.copy(closed = true, decidedOptionId = optionId))
            ok = true
        }
        return ok
    }

    /** 重新打开群投票：closed = false、decidedOptionId = null，可以继续投票。 */
    suspend fun reopenGroupPoll(pollId: Long): Boolean {
        var ok = false
        db.withTransaction {
            val poll = groupPolls.byId(pollId) ?: return@withTransaction
            groupPolls.updatePoll(poll.copy(closed = false, decidedOptionId = null))
            ok = true
        }
        return ok
    }

    /** 删除群投票：选项与票靠外键级联一起删除。 */
    suspend fun deleteGroupPoll(pollId: Long) {
        db.withTransaction { groupPolls.deletePoll(pollId) }
    }

    /** 当前世界的默认全员群里，是否存在针对某位成员、已定案为「同意」的请离投票。 */
    suspend fun hasApprovedRemovalPoll(targetMemberId: Long): Boolean {
        val group = groups.bySyncKey(Group.DEFAULT_SYNC_KEY) ?: return false
        return groupPolls.hasDecidedOptionText(group.id, targetMemberId, GroupPoll.APPROVE_TEXT)
    }

    /* ------------------------------------------------------------------ 群聊 */

    fun observeGroups(): Flow<List<GroupRow>> = groups.observeAll()
    /** 活跃群聊（不含已封存）：会话列表用这个。 */
    fun observeActiveGroups(): Flow<List<GroupRow>> = groups.observeActive()
    /** 已封存的群聊，按封存时间倒序：归档页用这个。 */
    fun observeArchivedGroups(): Flow<List<ArchivedGroupRow>> = groups.observeArchived()
    fun observeGroup(id: Long): Flow<Group?> = groups.observe(id)
    fun observeGroupMembers(groupId: Long): Flow<List<Contact>> = groups.observeMembers(groupId)
    fun observeGroupMessages(groupId: Long): Flow<List<GroupMessage>> = groups.observeMessages(groupId)

    suspend fun group(id: Long): Group? = groups.byId(id)
    suspend fun isGroupArchived(groupId: Long): Boolean = groups.isArchived(groupId)
    suspend fun groupBySyncKey(syncKey: String): Group? = groups.bySyncKey(syncKey)
    suspend fun defaultGroup(): Group? = groups.bySyncKey(Group.DEFAULT_SYNC_KEY)
    suspend fun allGroups(): List<Group> = groups.all()
    suspend fun groupMessage(id: Long): GroupMessage? = groups.message(id)
    suspend fun groupMessages(groupId: Long): List<GroupMessage> = groups.messagesOf(groupId)
    suspend fun groupMemberIds(groupId: Long): List<Long> = groups.memberIds(groupId)
    /** 某个群里尚未读的 @我 消息（按时间从早到晚）。 */
    suspend fun unreadMentions(groupId: Long): List<GroupMessage> = groups.unreadMentions(groupId)
    /** 进入群聊时把该群所有未读 @我 标记为已读。 */
    suspend fun markGroupMentionsRead(groupId: Long) = groups.markMentionsRead(groupId)

    /**
     * 确保这位成员世界里有且仅有一个默认全员群（syncKey = all-members），
     * 并让它的成员与通讯录里所有同住成员（memberId 非空）对齐；普通联系人不会加入。
     */
    suspend fun ensureDefaultGroup(): Group {
        var result: Group? = null
        db.withTransaction {
            val existing = groups.bySyncKey(Group.DEFAULT_SYNC_KEY)
            val group = if (existing == null) {
                val id = groups.insert(
                    Group(
                        name = Group.DEFAULT_NAME,
                        tint = Group.DEFAULT_TINT,
                        createdAt = System.currentTimeMillis(),
                        syncKey = Group.DEFAULT_SYNC_KEY,
                        isDefault = true,
                    ),
                )
                groups.byId(id)!!
            } else if (!existing.isDefault) {
                existing.copy(isDefault = true).also { groups.update(it) }
            } else {
                existing
            }
            val desired = contacts.memberContacts().map { it.id }.toSet()
            val current = groups.memberIds(group.id).toSet()
            val toAdd = desired - current
            if (toAdd.isNotEmpty()) groups.insertMembers(toAdd.map { GroupMember(group.id, it) })
            (current - desired).forEach { groups.removeMember(group.id, it) }
            result = group
        }
        return result!!
    }

    suspend fun createGroup(
        name: String,
        tint: String,
        contactIds: List<Long>,
        syncKey: String = newGroupSyncKey(),
        createdAt: Long = System.currentTimeMillis(),
        isDefault: Boolean = false,
    ): Long {
        var id = 0L
        db.withTransaction {
            id = groups.insert(
                Group(
                    name = name.trim(),
                    tint = tint,
                    createdAt = createdAt,
                    syncKey = syncKey.ifBlank { newGroupSyncKey() },
                    isDefault = isDefault,
                ),
            )
            val ids = contactIds.distinct()
            if (ids.isNotEmpty()) groups.insertMembers(ids.map { GroupMember(id, it) })
        }
        return id
    }

    suspend fun updateGroup(group: Group) = groups.update(group)

    suspend fun setGroupPinned(groupId: Long, pinned: Boolean) {
        val g = groups.byId(groupId) ?: return
        groups.update(g.copy(pinned = pinned))
    }

    /** 封存一个群聊：未读清零并记下封存时间；群聊、成员与消息原样保留，只从活跃列表移出。 */
    suspend fun archiveGroup(groupId: Long) {
        db.withTransaction {
            val g = groups.byId(groupId) ?: return@withTransaction
            if (g.unread != 0) groups.update(g.copy(unread = 0))
            groups.archive(ArchivedGroup(groupId, System.currentTimeMillis()))
        }
    }

    /** 解封群聊：归档记录删掉，群聊按 lastAt 回到活跃列表。 */
    suspend fun unarchiveGroup(groupId: Long) {
        db.withTransaction { groups.unarchive(groupId) }
    }

    /** 进入群聊时把未读清零。 */
    suspend fun markGroupRead(groupId: Long) {
        val g = groups.byId(groupId) ?: return
        if (g.unread != 0) groups.update(g.copy(unread = 0))
    }

    suspend fun addGroupMembers(groupId: Long, contactIds: List<Long>) {
        val ids = contactIds.distinct()
        if (ids.isNotEmpty()) groups.insertMembers(ids.map { GroupMember(groupId, it) })
    }

    suspend fun removeGroupMember(groupId: Long, contactId: Long) {
        groups.removeMember(groupId, contactId)
    }

    private suspend fun speakerLabel(contactId: Long?): String =
        if (contactId == null) "我" else contacts.byId(contactId)?.name ?: "已离开的成员"

    private fun groupPreview(kind: String, text: String): String = when (kind) {
        Message.KIND_IMAGE -> "[图片]"
        Message.KIND_VIDEO -> "[视频]"
        Message.KIND_VOICE -> "[语音]"
        Message.KIND_STICKER -> "[表情]"
        Message.KIND_FILE -> "[文件] $text"
        else -> text
    }

    suspend fun insertGroupMessage(
        groupId: Long,
        senderContactId: Long?,
        content: Content,
        createdAt: Long,
        status: String = Message.STATUS_SENT,
        unread: Boolean = false,
        mentions: String = "",
        mentionMe: Boolean = false,
        mentionRead: Boolean = true,
        mentionName: String = "",
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): GroupMessage {
        var insertedId = 0L
        db.withTransaction {
            val mediaName = mediaNameOf(content)
            val kind = kindOf(content)
            val text = textOf(content)
            val duration = durationOf(content)
            val sender = senderContactId?.let { contacts.byId(it) }
            insertedId = groups.insertMessage(
                GroupMessage(
                    groupId = groupId,
                    senderContactId = senderContactId,
                    kind = kind,
                    text = text,
                    media = mediaName,
                    durationMs = duration,
                    createdAt = createdAt,
                    status = status,
                    senderName = sender?.name ?: "",
                    senderTint = sender?.tint ?: "",
                    mentions = mentions,
                    mentionMe = mentionMe,
                    mentionRead = mentionRead,
                    mentionName = mentionName,
                    quoteText = quoteText,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val who = speakerLabel(senderContactId)
            val archived = groups.isArchived(groupId)
            groups.byId(groupId)?.let {
                groups.update(
                    it.copy(
                        lastText = "$who：${groupPreview(kind, text)}",
                        lastAt = createdAt,
                        unread = it.unread + if (unread && !archived) 1 else 0,
                    ),
                )
            }
        }
        return groups.message(insertedId)!!
    }

    /** 群聊图片先登记「发送中」占位，落盘后由 [finalizeGroup] 补全。 */
    suspend fun insertGroupPending(
        groupId: Long,
        senderContactId: Long?,
        kind: String,
        placeholder: String,
        createdAt: Long,
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Long {
        var id = 0L
        db.withTransaction {
            val sender = senderContactId?.let { contacts.byId(it) }
            id = groups.insertMessage(
                GroupMessage(
                    groupId = groupId,
                    senderContactId = senderContactId,
                    kind = kind,
                    text = placeholder,
                    createdAt = createdAt,
                    status = Message.STATUS_SENDING,
                    senderName = sender?.name ?: "",
                    senderTint = sender?.tint ?: "",
                    quoteText = quoteText,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val who = speakerLabel(senderContactId)
            groups.byId(groupId)?.let { groups.update(it.copy(lastText = "$who：…", lastAt = createdAt)) }
        }
        return id
    }

    /**
     * 群聊文件先登记「发送中」占位，落盘后由 [finalizeGroup] 补全：
     * `text` 存原始文件名，`media` 暂存系统文件选择器返回的 Uri 字符串；群预览为 `发言人：[文件] 名称`。
     */
    suspend fun insertGroupFilePending(
        groupId: Long,
        senderContactId: Long?,
        displayName: String,
        uri: String,
        createdAt: Long,
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Long {
        var id = 0L
        db.withTransaction {
            val sender = senderContactId?.let { contacts.byId(it) }
            id = groups.insertMessage(
                GroupMessage(
                    groupId = groupId,
                    senderContactId = senderContactId,
                    kind = Message.KIND_FILE,
                    text = displayName,
                    media = uri,
                    createdAt = createdAt,
                    status = Message.STATUS_SENDING,
                    senderName = sender?.name ?: "",
                    senderTint = sender?.tint ?: "",
                    quoteText = quoteText,
                    syncId = syncId.ifBlank { newSyncId() },
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val who = speakerLabel(senderContactId)
            groups.byId(groupId)?.let {
                groups.update(it.copy(lastText = "$who：[文件] $displayName", lastAt = createdAt))
            }
        }
        return id
    }

    /**
     * 镜像写入：另一位成员世界里的群消息写进当前成员世界。
     * 媒体文件已经由调用方放进本目录，这里只登记；未读按 [unread] 与归档状态累计。
     */
    suspend fun insertMirroredGroupMessage(
        groupId: Long,
        senderContactId: Long?,
        senderName: String,
        senderTint: String,
        kind: String,
        text: String,
        mediaName: String?,
        durationMs: Int,
        createdAt: Long,
        unread: Boolean,
        mentions: String = "",
        mentionMe: Boolean = false,
        mentionRead: Boolean = true,
        mentionName: String = "",
        quoteText: String = "",
        syncId: String = "",
        actorName: String = "",
        actorMemberId: Long? = null,
    ): Long {
        var insertedId = 0L
        db.withTransaction {
            insertedId = groups.insertMessage(
                GroupMessage(
                    groupId = groupId,
                    senderContactId = senderContactId,
                    kind = kind,
                    text = text,
                    media = mediaName,
                    durationMs = durationMs,
                    createdAt = createdAt,
                    status = Message.STATUS_SENT,
                    senderName = senderName,
                    senderTint = senderTint,
                    mentions = mentions,
                    mentionMe = mentionMe,
                    mentionRead = mentionRead,
                    mentionName = mentionName,
                    quoteText = quoteText,
                    syncId = syncId,
                    actorName = actorName,
                    actorMemberId = actorMemberId,
                ),
            )
            val who = when {
                senderContactId == null -> "我"
                senderName.isNotBlank() -> senderName
                senderContactId == GroupMessage.EXTERNAL_SENDER -> "已离开的成员"
                else -> contacts.byId(senderContactId)?.name ?: "已离开的成员"
            }
            val archived = groups.isArchived(groupId)
            groups.byId(groupId)?.let {
                groups.update(
                    it.copy(
                        lastText = "$who：${groupPreview(kind, text)}",
                        lastAt = createdAt,
                        unread = it.unread + if (unread && !archived) 1 else 0,
                    ),
                )
            }
        }
        return insertedId
    }

    suspend fun finalizeGroup(messageId: Long, content: Content, createdAt: Long) {
        val m = groups.message(messageId) ?: return
        val mediaName = mediaNameOf(content)
        val kind = kindOf(content)
        val text = textOf(content)
        val duration = durationOf(content)
        db.withTransaction {
            groups.updateMessage(
                m.copy(
                    kind = kind,
                    text = text,
                    media = mediaName,
                    durationMs = duration,
                    createdAt = createdAt,
                    status = Message.STATUS_SENT,
                ),
            )
            val who = speakerLabel(m.senderContactId)
            groups.byId(m.groupId)?.let {
                groups.update(it.copy(lastText = "$who：${groupPreview(kind, text)}", lastAt = createdAt))
            }
        }
    }

    suspend fun markGroupFailed(messageId: Long) {
        groups.message(messageId)?.let { groups.updateMessage(it.copy(status = Message.STATUS_FAILED)) }
    }

    suspend fun groupMediaOf(groupId: Long): List<String> = groups.mediaOf(groupId)

    suspend fun clearGroupMessages(groupId: Long) {
        keep(keptFromGroup(groupId))
        db.withTransaction {
            groups.deleteMessages(groupId)
            groups.byId(groupId)?.let { groups.update(it.copy(lastText = "", lastAt = 0L, unread = 0)) }
        }
    }

    suspend fun deleteGroup(groupId: Long, keepTexts: Boolean = true) {
        if (keepTexts) keep(keptFromGroup(groupId))
        db.withTransaction { groups.delete(groupId) }
    }

    /* ------------------------------------------------------------------ 消息对账、撤回与媒体清理 */

    suspend fun messageBySyncId(syncId: String): Message? = if (syncId.isBlank()) null else messages.bySyncId(syncId)

    suspend fun groupMessageBySyncId(syncId: String): GroupMessage? =
        if (syncId.isBlank()) null else groups.messageBySyncId(syncId)

    /** 给旧版本留下的、还没有 syncId 的群消息补一个对账标识（加群精华时按需补）。 */
    suspend fun setGroupMessageSyncId(messageId: Long, syncId: String) {
        if (syncId.isBlank()) return
        val m = groups.message(messageId) ?: return
        if (m.syncId != syncId) groups.updateMessage(m.copy(syncId = syncId))
    }

    /** 撤回：直接从库里删掉一条私聊消息（不进暗存），随后刷新会话预览。 */
    suspend fun deleteMessageHard(messageId: Long) {
        val m = messages.byId(messageId) ?: return
        messages.deleteById(messageId)
        refreshConversationPreview(m.conversationId)
    }

    /** 撤回：按 syncId 删掉镜像过来的私聊消息（不进暗存）。 */
    suspend fun deleteMessageBySyncId(syncId: String) {
        val m = messageBySyncId(syncId) ?: return
        messages.deleteById(m.id)
        refreshConversationPreview(m.conversationId)
    }

    /** 撤回：直接从库里删掉一条群消息（不进暗存），随后刷新群预览。 */
    suspend fun deleteGroupMessageHard(messageId: Long) {
        val m = groups.message(messageId) ?: return
        groups.deleteMessage(messageId)
        refreshGroupPreview(m.groupId)
    }

    /** 撤回：按 syncId 删掉镜像过来的群消息（不进暗存）。 */
    suspend fun deleteGroupMessageBySyncId(syncId: String) {
        if (syncId.isBlank()) return
        val m = groups.messageBySyncId(syncId) ?: return
        groups.deleteMessage(m.id)
        refreshGroupPreview(m.groupId)
    }

    /** 消息删掉后清理它的媒体文件：没有任何消息、群精华或表情再引用时才真正删盘。 */
    suspend fun cleanupMediaIfUnused(name: String?) {
        if (name.isNullOrBlank() || name.startsWith("stickers/")) return
        if (messages.firstUsingMedia(name) != null) return
        if (groups.firstMessageUsingMedia(name) != null) return
        if (groups.firstEssenceUsingMedia(name) != null) return
        File(mediaDir, name).delete()
    }

    private fun previewFor(kind: String, text: String, durationMs: Int): String = when (kind) {
        Message.KIND_IMAGE -> "[图片]"
        Message.KIND_VIDEO -> "[视频] ${(durationMs + 999) / 1000}″"
        Message.KIND_VOICE -> "[语音] ${(durationMs + 999) / 1000}″"
        Message.KIND_STICKER -> "[表情]"
        Message.KIND_FILE -> "[文件] $text"
        else -> text
    }

    private suspend fun refreshConversationPreview(conversationId: Long) {
        val last = messages.allOf(conversationId).lastOrNull()
        val preview = last?.let { previewFor(it.kind, it.text, it.durationMs) } ?: ""
        conversations.byId(conversationId)?.let {
            conversations.update(it.copy(lastText = preview, lastAt = last?.createdAt ?: 0L))
        }
    }

    private suspend fun refreshGroupPreview(groupId: Long) {
        val last = groups.messagesOf(groupId).lastOrNull()
        groups.byId(groupId)?.let { g ->
            if (last == null) {
                groups.update(g.copy(lastText = "", lastAt = 0L))
            } else {
                val who = when {
                    last.senderContactId == null -> "我"
                    last.senderContactId == GroupMessage.EXTERNAL_SENDER ->
                        last.senderName.ifBlank { "已离开的成员" }
                    else -> contacts.byId(last.senderContactId)?.name
                        ?: last.senderName.ifBlank { "已离开的成员" }
                }
                groups.update(g.copy(lastText = "$who：${groupPreview(last.kind, last.text)}", lastAt = last.createdAt))
            }
        }
    }

    /* ------------------------------------------------------------------ 群管理员 */

    fun observeGroupAdminIds(groupId: Long): Flow<List<Long>> = groups.observeAdminIds(groupId)

    suspend fun groupAdminIds(groupId: Long): List<Long> = groups.adminIds(groupId)

    /** 整体覆盖一个群的管理员成员 id 集合（当前世界里的那一份）。 */
    suspend fun setGroupAdmins(groupId: Long, memberIds: List<Long>) {
        val ids = memberIds.distinct()
        db.withTransaction {
            groups.clearAdmins(groupId)
            if (ids.isNotEmpty()) groups.insertAdmins(ids.map { GroupAdmin(groupId, it) })
        }
    }

    /**
     * 旧版本建的群没有管理员记录：打开成员世界时补一位默认管理员（当前世界的主人），
     * 让旧群也能继续管理成员；新建的群由 Vault 在建群时明确写入建群者。
     */
    suspend fun ensureLegacyGroupAdmins(ownerMemberId: Long) {
        allGroups()
            .filter { !it.isDefault && it.syncKey != Group.DEFAULT_SYNC_KEY }
            .forEach { g ->
                if (groups.adminIds(g.id).isEmpty()) {
                    groups.insertAdmins(listOf(GroupAdmin(g.id, ownerMemberId)))
                }
            }
    }

    /* ------------------------------------------------------------------ 群精华 */

    fun observeGroupEssence(groupId: Long): Flow<List<GroupEssence>> = groups.observeEssence(groupId)

    suspend fun groupEssence(groupId: Long): List<GroupEssence> = groups.essenceOf(groupId)

    suspend fun insertGroupEssence(essence: GroupEssence): Long = groups.insertEssence(essence)

    suspend fun groupEssenceBySyncId(groupId: Long, syncId: String): GroupEssence? =
        if (syncId.isBlank()) null else groups.essenceBySyncId(groupId, syncId)

    suspend fun groupEssenceById(groupId: Long, essenceId: Long): GroupEssence? = groups.essenceById(groupId, essenceId)

    suspend fun deleteGroupEssence(groupId: Long, essenceId: Long) {
        val target = groups.essenceById(groupId, essenceId) ?: return
        groups.deleteEssenceById(essenceId)
        cleanupEssenceMedia(target.media)
    }

    suspend fun deleteGroupEssenceBySyncId(groupId: Long, syncId: String) {
        if (syncId.isBlank()) return
        val target = groups.essenceBySyncId(groupId, syncId) ?: return
        groups.deleteEssenceBySyncId(groupId, syncId)
        cleanupEssenceMedia(target.media)
    }

    private suspend fun cleanupEssenceMedia(name: String?) {
        if (name.isNullOrBlank()) return
        if (groups.firstEssenceUsingMedia(name) != null) return
        File(mediaDir, name).delete()
    }

    /** 给群精华复制一份媒体副本到 `media/essence/`，返回相对媒体目录的路径；不移动源文件。 */
    fun copyEssenceMedia(source: File, ext: String): String {
        val dir = File(mediaDir, "essence")
        dir.mkdirs()
        val name = "${UUID.randomUUID()}.${ext.ifBlank { "bin" }}"
        val target = File(dir, name)
        if (!target.exists()) source.copyTo(target, overwrite = true)
        return "${GroupEssence.ESSENCE_MEDIA_PREFIX}$name"
    }

    /**
     * 把一份媒体文件复制到另一位成员的媒体目录，返回那边的相对路径。
     * [relative] 保留子目录（自定义表情是 `stickers/<文件名>`），缺省时沿用源文件名。
     */
    fun copyMediaIn(source: File, relative: String = source.name): String {
        val target = File(mediaDir, relative)
        target.parentFile?.mkdirs()
        if (!target.exists()) source.copyTo(target, overwrite = true)
        return relative
    }

    /* ------------------------------------------------------------------ 朋友圈 */

    /** 旧朋友圈数据快照（只读，不删旧表），供升级后一次性迁入共享朋友圈。 */
    suspend fun legacyMomentsSnapshot(): LegacyMomentsSnapshot =
        LegacyMomentsSnapshot(
            moments = moments.allMoments(),
            likes = moments.allLikes(),
            comments = moments.allComments(),
        )

    /** 当前成员世界里的全部联系人快照，迁移旧朋友圈时解析身份用。 */
    suspend fun allContacts(): List<Contact> = contacts.all()

    /** 观察当前成员世界里的全部动态（时间倒序），每条带按时间排列的点赞与评论。 */
    fun observeMoments(): Flow<List<MomentView>> = combine(
        moments.observeAll(),
        moments.observeLikes(),
        moments.observeComments(),
    ) { list, likes, comments ->
        val likesBy = likes.groupBy { it.momentId }
        val commentsBy = comments.groupBy { it.momentId }
        list.map { moment ->
            MomentView(
                moment = moment,
                likes = likesBy[moment.id].orEmpty(),
                comments = commentsBy[moment.id].orEmpty(),
            )
        }
    }

    /** 当前成员世界里的真实动态数。 */
    fun observeMomentCount(): Flow<Int> = moments.observeCount()

    /**
     * 发布一条动态：正文可空、图片最多 9 张；两者不能同时为空。
     * 图片从临时文件复制进当前成员的媒体目录；联系人作者必须仍在通讯录里。
     * @return 新动态 id；校验失败或写入失败时返回 null。
     */
    suspend fun publishMoment(authorContactId: Long?, text: String, imageFiles: List<File>): Long? {
        val cleanText = text.trim()
        val files = imageFiles.take(Moment.MAX_MEDIA)
        if (cleanText.isEmpty() && files.isEmpty()) return null
        val copied = mutableListOf<String>()
        var id = 0L
        try {
            db.withTransaction {
                if (authorContactId != null && contacts.byId(authorContactId) == null) return@withTransaction
                val names = files.map { source ->
                    mediaDir.mkdirs()
                    val name = "${UUID.randomUUID()}.jpg"
                    source.copyTo(File(mediaDir, name), overwrite = true)
                    copied += name
                    name
                }
                id = moments.insert(
                    Moment(
                        authorContactId = authorContactId,
                        text = cleanText,
                        media = names.joinToString("\n"),
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
        } catch (e: Exception) {
            copied.forEach { File(mediaDir, it).delete() }
            if (e is kotlinx.coroutines.CancellationException) throw e
            return null
        }
        if (id <= 0L) {
            copied.forEach { File(mediaDir, it).delete() }
            return null
        }
        return id
    }

    /** 删除一条动态：点赞与评论靠外键级联删除，关联图片文件也从媒体目录一并删掉。 */
    suspend fun deleteMoment(momentId: Long) {
        val media = moments.mediaOf(momentId)?.let { splitMomentMedia(it) } ?: emptyList()
        db.withTransaction { moments.delete(momentId) }
        deleteMedia(media)
    }

    /**
     * 切换某身份对某条动态的赞：已赞则取消，未赞则新增。
     * 「我」= null 由代码层先查再写，避免 SQLite 唯一索引对 NULL 不生效导致重复。
     * @return true 表示切换后处于已赞状态；false 表示未赞或动态已不存在。
     */
    suspend fun toggleMomentLike(momentId: Long, authorContactId: Long?): Boolean {
        var liked = false
        db.withTransaction {
            if (moments.byId(momentId) == null) return@withTransaction
            if (moments.hasLike(momentId, authorContactId)) {
                moments.deleteLike(momentId, authorContactId)
            } else {
                val rowId = moments.insertLike(
                    MomentLike(
                        momentId = momentId,
                        authorContactId = authorContactId,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                liked = rowId > 0L
            }
        }
        return liked
    }

    /** 以某身份给某条动态加评论：内容去空白后不能为空，作者联系人必须仍在。 */
    suspend fun addMomentComment(momentId: Long, authorContactId: Long?, text: String): Long? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        var id = 0L
        db.withTransaction {
            if (moments.byId(momentId) == null) return@withTransaction
            if (authorContactId != null && contacts.byId(authorContactId) == null) return@withTransaction
            id = moments.insertComment(
                MomentComment(
                    momentId = momentId,
                    authorContactId = authorContactId,
                    text = clean,
                    createdAt = System.currentTimeMillis(),
                ),
            )
        }
        return if (id > 0L) id else null
    }

    suspend fun deleteMomentComment(commentId: Long) {
        db.withTransaction { moments.deleteComment(commentId) }
    }

    /* ------------------------------------------------------------------ 消息搜索 */

    /**
     * 只搜当前成员自己的库：联系人（名字/简介）+ 私聊与群聊消息（原文或预览串，群名也纳入）。
     * 关键词为空且不限类型时不查消息，只列出全部联系人；选具体类型时列出该类型的消息。
     * 查询在 IO 线程执行，结果按时间倒序，最多 [limit] 条。
     */
    suspend fun search(rawQuery: String, kind: String? = null, limit: Int = SEARCH_LIMIT): SearchResult =
        withContext(Dispatchers.IO) {
            val query = rawQuery.trim()
            val kindFilter = kind?.takeIf { it in SEARCH_KINDS }
            val pattern = if (query.isEmpty()) null else likePattern(query)
            // 关键词为空且选了具体类型时只列该类型的消息，不再把全部联系人堆在上面
            val foundContacts = when {
                pattern != null -> contacts.search(pattern, limit)
                kindFilter == null -> contacts.list(limit)
                else -> emptyList()
            }
            val merged = if (pattern == null && kindFilter == null) {
                emptyList()
            } else {
                val privateRows = messages.search(pattern, kindFilter, limit + 1)
                val groupRows = groups.searchMessages(pattern, kindFilter, limit + 1)
                (privateRows.map { row ->
                    SearchMessage(
                        id = row.id,
                        isGroup = false,
                        targetId = row.conversationId,
                        peerName = row.cName,
                        peerTint = row.cTint,
                        peerAvatar = row.cAvatar,
                        peerIsMember = row.cMemberId != null,
                        senderContactId = row.senderContactId,
                        kind = row.kind,
                        text = row.text,
                        durationMs = row.durationMs,
                        createdAt = row.createdAt,
                        archived = row.archived,
                    )
                } + groupRows.map { row ->
                    SearchMessage(
                        id = row.id,
                        isGroup = true,
                        targetId = row.groupId,
                        peerName = row.gName,
                        peerTint = row.gTint,
                        senderContactId = row.senderContactId,
                        senderName = row.senderName,
                        kind = row.kind,
                        text = row.text,
                        durationMs = row.durationMs,
                        createdAt = row.createdAt,
                        archived = row.archived,
                    )
                }).sortedWith(
                    compareByDescending<SearchMessage> { it.createdAt }
                        .thenByDescending { it.isGroup }
                        .thenByDescending { it.id },
                )
            }
            val truncated = merged.size > limit
            SearchResult(
                contacts = foundContacts,
                messages = if (truncated) merged.take(limit) else merged,
                truncated = truncated,
            )
        }

    @Throws(IOException::class)
    override fun close() {
        db.close()
    }

    companion object {
        /** 群聊跨成员映射标识：32 位小写十六进制随机串（与迁移里的 randomblob(16) 一致）。 */
        fun newGroupSyncKey(): String = UUID.randomUUID().toString().replace("-", "")

        const val SEARCH_LIMIT = 200
        private val SEARCH_KINDS = setOf(
            Message.KIND_TEXT,
            Message.KIND_IMAGE,
            Message.KIND_VIDEO,
            Message.KIND_VOICE,
            Message.KIND_STICKER,
            Message.KIND_FILE,
        )
    }
}
