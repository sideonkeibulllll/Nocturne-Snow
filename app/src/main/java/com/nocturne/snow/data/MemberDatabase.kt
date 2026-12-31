package com.nocturne.snow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.io.File

/*
 * 成员数据库：每位成员一个文件，彼此独立。
 * 一个成员库里只有「这位成员眼里的世界」：通讯录、会话、消息。
 */

@Entity(
    tableName = "contacts",
    indices = [Index(value = ["memberId"], unique = true)],
)
data class Contact(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 若不为空，说明这位联系人同时也是一位成员（成员之间自动互为好友）。 */
    val memberId: Long? = null,
    val name: String,
    val tint: String = "songyan",
    val bio: String = "",
    val createdAt: Long = 0L,
    /** 自定义头像文件名（filesDir/avatars/ 下）；空字符串表示沿用色块与名字首字。 */
    @ColumnInfo(defaultValue = "''") val avatar: String = "",
)

@Entity(
    tableName = "conversations",
    foreignKeys = [
        ForeignKey(
            entity = Contact::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["contactId"], unique = true)],
)
data class Conversation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactId: Long,
    val pinned: Boolean = false,
    val unread: Int = 0,
    val draft: String = "",
    /** 会话列表里显示的最后一句预览。 */
    val lastText: String = "",
    val lastAt: Long = 0L,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = Conversation::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId")],
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    /** null 表示是「我」发的；否则是对话里的那位联系人发的。 */
    val senderContactId: Long?,
    /** TEXT / IMAGE / VOICE / STICKER / FILE */
    val kind: String,
    val text: String = "",
    /** 媒体文件名（相对这位成员的媒体目录；自定义表情是 `stickers/<文件名>`）。文件消息落盘前暂存文件 Uri。 */
    val media: String? = null,
    val durationMs: Int = 0,
    val createdAt: Long,
    /** SENDING / SENT / FAILED。图片与文件在落盘期间会短暂处于 SENDING。 */
    val status: String = STATUS_SENT,
    /** AI 引用回复时，第一条气泡上方显示的对方原话摘要；空字符串表示不引用。 */
    @ColumnInfo(defaultValue = "''") val quoteText: String = "",
    /** 私聊里 @ 到的对象及当时名字快照（编码见 [MentionCodec]）；空字符串表示没有 @。 */
    @ColumnInfo(defaultValue = "''") val mentions: String = "",
    /** 跨成员世界的稳定消息标识：镜像到对方世界时原样带上，撤回时据此两边一起删。 */
    @ColumnInfo(defaultValue = "''") val syncId: String = "",
    /** 代发归属：以别人身份说话时，实际发出这条消息的账号名字快照；空字符串表示本人身份发的。 */
    @ColumnInfo(defaultValue = "''") val actorName: String = "",
    /** 代发归属：实际发出这条消息的账号成员 id；null 表示本人身份发的。 */
    val actorMemberId: Long? = null,
) {
    val fromMe: Boolean get() = senderContactId == null

    companion object {
        const val KIND_TEXT = "TEXT"
        const val KIND_IMAGE = "IMAGE"
        const val KIND_VIDEO = "VIDEO"
        const val KIND_VOICE = "VOICE"
        const val KIND_STICKER = "STICKER"
        const val KIND_FILE = "FILE"

        const val STATUS_SENDING = "SENDING"
        const val STATUS_SENT = "SENT"
        const val STATUS_FAILED = "FAILED"
    }
}

/** 会话 + 联系人信息的联查结果，供会话列表与聊天页头部使用。 */
data class ConversationRow(
    @Embedded val conversation: Conversation,
    val cName: String,
    val cTint: String,
    val cMemberId: Long?,
    val cAvatar: String = "",
)

/* ----------------------------------------------------------------------------
 * 群聊：每个成员世界里各有一份，同住成员参与的群按 syncKey 在各世界间映射同步
 * ------------------------------------------------------------------------- */

@Entity(tableName = "groups", indices = [Index("syncKey")])
data class Group(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** 群头像用的强调色 id。 */
    val tint: String = "qinglan",
    val pinned: Boolean = false,
    val unread: Int = 0,
    /** 会话列表里的最后一句预览：`发言人：内容`。 */
    val lastText: String = "",
    val lastAt: Long = 0L,
    val createdAt: Long = 0L,
    /** 跨成员世界里映射同一个群的稳定标识；默认全员群固定为 [DEFAULT_SYNC_KEY]。 */
    @ColumnInfo(defaultValue = "''") val syncKey: String = "",
    /** 是否为默认全员群（每个成员世界有且仅有一个）。 */
    @ColumnInfo(defaultValue = "0") val isDefault: Boolean = false,
) {
    companion object {
        const val DEFAULT_SYNC_KEY = "all-members"
        const val DEFAULT_NAME = "全员群"
        const val DEFAULT_TINT = "qinglan"
    }
}

@Entity(
    tableName = "group_members",
    primaryKeys = ["groupId", "contactId"],
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Contact::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId"), Index("contactId")],
)
data class GroupMember(
    val groupId: Long,
    val contactId: Long,
)

@Entity(
    tableName = "group_messages",
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId")],
)
data class GroupMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long,
    /** null 表示是「我」发的；否则是群内某位联系人发的；[EXTERNAL_SENDER] 表示镜像来的外部普通联系人。 */
    val senderContactId: Long?,
    /** TEXT / IMAGE / VOICE / STICKER / FILE */
    val kind: String,
    val text: String = "",
    val media: String? = null,
    val durationMs: Int = 0,
    val createdAt: Long,
    val status: String = Message.STATUS_SENT,
    /** 发送人名字快照：用于跨成员同步普通联系人或已离开联系人的显示。 */
    @ColumnInfo(defaultValue = "''") val senderName: String = "",
    /** 发送人头像色快照，与 [senderName] 配套。 */
    @ColumnInfo(defaultValue = "''") val senderTint: String = "",
    /** 所有被 @ 的成员/联系人及当时名字快照（编码见 [MentionCodec]）。 */
    @ColumnInfo(defaultValue = "''") val mentions: String = "",
    /** 这条消息是否 @ 到了本世界的主人（只对非 AI 成员生效）。 */
    @ColumnInfo(defaultValue = "0") val mentionMe: Boolean = false,
    /** 本世界主人是否已读这条 @我（默认已读；产生 @我 时为未读）。 */
    @ColumnInfo(defaultValue = "1") val mentionRead: Boolean = true,
    /** @ 本世界主人时的名字快照，用于「@你」标签与列表标记。 */
    @ColumnInfo(defaultValue = "''") val mentionName: String = "",
    /** 引用回复时显示的原话摘要；空字符串表示不引用。 */
    @ColumnInfo(defaultValue = "''") val quoteText: String = "",
    /** 跨成员世界的稳定消息标识：镜像到其他成员世界时原样带上（撤回 / 群精华对账用）。 */
    @ColumnInfo(defaultValue = "''") val syncId: String = "",
    /** 代发归属：以别人身份说话时，实际发出这条消息的账号名字快照；空字符串表示本人身份发的。 */
    @ColumnInfo(defaultValue = "''") val actorName: String = "",
    /** 代发归属：实际发出这条消息的账号成员 id；null 表示本人身份发的。 */
    val actorMemberId: Long? = null,
) {
    val fromMe: Boolean get() = senderContactId == null

    companion object {
        /** 镜像消息里外部普通联系人的哨兵发送人 id：当前世界通讯录里没有对应联系人。 */
        const val EXTERNAL_SENDER = -1L
    }
}

/* ----------------------------------------------------------------------------
 * 群权限：群管理员按成员 id 记录，跨成员世界同步；全员群的管理员直接沿用应用管理员
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "group_admins",
    primaryKeys = ["groupId", "memberId"],
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId")],
)
data class GroupAdmin(
    val groupId: Long,
    val memberId: Long,
)

/* ----------------------------------------------------------------------------
 * 群精华：管理员标记的聊天亮点，群内跨成员世界共享；内容做快照，原消息撤回/清空后仍能展示
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "group_essence",
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId")],
)
data class GroupEssence(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long,
    /** 对应原群消息的 syncId，用于跨世界同步与移除。 */
    val syncId: String = "",
    val senderName: String = "",
    val senderTint: String = "",
    val senderAvatar: String = "",
    /** TEXT / IMAGE / VIDEO / VOICE / STICKER / FILE */
    val kind: String = Message.KIND_TEXT,
    val text: String = "",
    /** 快照媒体文件名（相对当前成员媒体目录）；图片/视频/文件落盘时复制进精华专属子目录。 */
    val media: String? = null,
    val durationMs: Int = 0,
    /** 原消息的发送时间，精华页按它倒序展示。 */
    val messageAt: Long = 0L,
    val markedAt: Long = 0L,
    /** 加精华的操作人名字快照，展示「由谁标记」用。 */
    val markedByName: String = "",
) {
    companion object {
        const val ESSENCE_MEDIA_PREFIX = "essence/"
    }
}

/** 群聊列表行：群资料 + 真实成员数 + 是否有未读的 @我。 */
data class GroupRow(
    @Embedded val group: Group,
    val memberCount: Int,
    val hasUnreadMention: Boolean = false,
)

/* ----------------------------------------------------------------------------
 * 归档封存：只属于当前成员自己的只读整理，独立小表；删会话/群聊时级联清掉
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "archived_conversations",
    foreignKeys = [
        ForeignKey(
            entity = Conversation::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArchivedConversation(
    @PrimaryKey val conversationId: Long,
    val archivedAt: Long,
)

@Entity(
    tableName = "archived_groups",
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArchivedGroup(
    @PrimaryKey val groupId: Long,
    val archivedAt: Long,
)

/** 归档列表行：私聊会话 + 联系人信息 + 封存时间。 */
data class ArchivedConversationRow(
    @Embedded val conversation: Conversation,
    val cName: String,
    val cTint: String,
    val cMemberId: Long?,
    val archivedAt: Long,
    val cAvatar: String = "",
)

/** 归档列表行：群聊 + 真实成员数 + 封存时间。 */
data class ArchivedGroupRow(
    @Embedded val group: Group,
    val memberCount: Int,
    val archivedAt: Long,
)

/* ----------------------------------------------------------------------------
 * 事项投票：只属于当前成员自己的世界，不写消息、不镜像、不跨成员共享；
 * 删会话时级联清掉投票、选项与票
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "polls",
    foreignKeys = [
        ForeignKey(
            entity = Conversation::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId")],
)
data class Poll(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val title: String,
    /** 是否多选。 */
    val multi: Boolean = false,
    /** 是否已定案（定案后不可再投）。 */
    val closed: Boolean = false,
    /** 定案的选项 id；未定案时为 null。 */
    val decidedOptionId: Long? = null,
    val createdAt: Long = 0L,
)

@Entity(
    tableName = "poll_options",
    foreignKeys = [
        ForeignKey(
            entity = Poll::class,
            parentColumns = ["id"],
            childColumns = ["pollId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("pollId")],
)
data class PollOption(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val text: String,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "poll_votes",
    foreignKeys = [
        ForeignKey(
            entity = Poll::class,
            parentColumns = ["id"],
            childColumns = ["pollId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = PollOption::class,
            parentColumns = ["id"],
            childColumns = ["optionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("pollId"),
        Index("optionId"),
        Index(value = ["pollId", "optionId", "voterContactId"], unique = true),
    ],
)
data class PollVote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val optionId: Long,
    /** null 表示是「我」投的；否则是会话对端联系人的 id。 */
    val voterContactId: Long? = null,
    val createdAt: Long = 0L,
)

/** 一位成员视角下的一件事项投票：投票本身 + 按顺序排列的选项（含 SQL 统计的票数与投票人）。 */
data class PollView(
    val poll: Poll,
    val options: List<PollOptionView>,
) {
    val totalVotes: Int get() = options.sumOf { it.count }
}

data class PollOptionView(
    val option: PollOption,
    val count: Int,
    val voters: List<PollVote>,
)

/**
 * 某会话里所有投票的扁平查询行：每一行是一个（投票, 选项, 票）组合，
 * 票数由 SQL 子查询 COUNT(*) 真实统计；LEFT JOIN 保证 0 票的选项也会出现。
 */
data class PollRow(
    val pollId: Long,
    val conversationId: Long,
    val title: String,
    val multi: Boolean,
    val closed: Boolean,
    val decidedOptionId: Long?,
    val createdAt: Long,
    val optionId: Long?,
    val optionText: String?,
    val sortOrder: Int?,
    val voteCount: Int,
    val voteId: Long?,
    val voterContactId: Long?,
    val voteCreatedAt: Long?,
)

/* ----------------------------------------------------------------------------
 * 群聊事项投票：只属于当前成员自己的世界，不写消息、不镜像、不跨成员共享；
 * 删群聊时级联清掉群投票、选项与票；targetMemberId 非空表示「请离某位成员」的全员群投票
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "group_polls",
    foreignKeys = [
        ForeignKey(
            entity = Group::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId")],
)
data class GroupPoll(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long,
    val title: String,
    /** 是否多选。 */
    val multi: Boolean = false,
    /** 是否已定案（定案后不可再投）。 */
    val closed: Boolean = false,
    /** 定案的选项 id；未定案时为 null。 */
    val decidedOptionId: Long? = null,
    /** 被请离的成员 id；普通群投票为 null。 */
    val targetMemberId: Long? = null,
    val createdAt: Long = 0L,
) {
    companion object {
        const val APPROVE_TEXT = "同意"
        const val REJECT_TEXT = "反对"
    }
}

@Entity(
    tableName = "group_poll_options",
    foreignKeys = [
        ForeignKey(
            entity = GroupPoll::class,
            parentColumns = ["id"],
            childColumns = ["pollId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("pollId")],
)
data class GroupPollOption(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val text: String,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "group_poll_votes",
    foreignKeys = [
        ForeignKey(
            entity = GroupPoll::class,
            parentColumns = ["id"],
            childColumns = ["pollId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GroupPollOption::class,
            parentColumns = ["id"],
            childColumns = ["optionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("pollId"),
        Index("optionId"),
        Index(value = ["pollId", "optionId", "voterContactId"], unique = true),
    ],
)
data class GroupPollVote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pollId: Long,
    val optionId: Long,
    /** null 表示是「我」投的；否则是群内联系人的 id。 */
    val voterContactId: Long? = null,
    val createdAt: Long = 0L,
)

/** 一个群聊里的一件事项投票：投票本身 + 按顺序排列的选项（含 SQL 统计的票数与投票人）。 */
data class GroupPollView(
    val poll: GroupPoll,
    val options: List<GroupPollOptionView>,
) {
    val totalVotes: Int get() = options.sumOf { it.count }
}

data class GroupPollOptionView(
    val option: GroupPollOption,
    val count: Int,
    val voters: List<GroupPollVote>,
)

/** 某群聊里所有群投票的扁平查询行：每一行是一个（投票, 选项, 票）组合。 */
data class GroupPollRow(
    val pollId: Long,
    val groupId: Long,
    val title: String,
    val multi: Boolean,
    val closed: Boolean,
    val decidedOptionId: Long?,
    val targetMemberId: Long?,
    val createdAt: Long,
    val optionId: Long?,
    val optionText: String?,
    val sortOrder: Int?,
    val voteCount: Int,
    val voteId: Long?,
    val voterContactId: Long?,
    val voteCreatedAt: Long?,
)

/* ----------------------------------------------------------------------------
 * 自定义表情：只属于当前成员自己的世界，图片放在 members/<id>/media/stickers/ 下，
 * 不写 system.db、不跨成员共享；删会话/清空聊天不会删掉仍登记在表情表里的图片
 * ------------------------------------------------------------------------- */

@Entity(tableName = "stickers")
data class Sticker(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 文件名（相对这位成员媒体目录下的 stickers/ 子目录）。 */
    val file: String,
    val name: String = "",
    val createdAt: Long = 0L,
    /** AI 收藏表情时写的描述（普通手动添加的表情为空）。 */
    @ColumnInfo(defaultValue = "''") val description: String = "",
    /** 来源图片内容哈希（SHA-256 十六进制），用于 AI 收藏表情时去重；手动添加为空。 */
    @ColumnInfo(defaultValue = "''") val sourceHash: String = "",
)

/** 自己资料页的真实统计：当前成员世界里的非空会话数、消息总数、联系人数量。 */
data class MemberStats(
    val conversations: Int = 0,
    val messages: Int = 0,
    val contacts: Int = 0,
)

/** 与某位联系人的会话统计：消息条数与最近一条消息时间（没有消息时 lastAt 为 null）。 */
data class ContactStats(
    val messages: Int = 0,
    val lastAt: Long? = null,
)

/* ----------------------------------------------------------------------------
 * 消息搜索：只读查询当前成员自己的库，不新增表、不改表结构
 * ------------------------------------------------------------------------- */

/** 私聊消息搜索结果行：消息 + 所属联系人 + 会话是否已封存。 */
data class PrivateMessageSearchRow(
    val id: Long,
    val conversationId: Long,
    val cName: String,
    val cTint: String,
    val cMemberId: Long?,
    val senderContactId: Long?,
    val cAvatar: String = "",
    val kind: String,
    val text: String,
    val media: String?,
    val durationMs: Int,
    val createdAt: Long,
    val status: String,
    val archived: Boolean,
)

/** 群消息搜索结果行：群消息 + 群名/头像色 + 发言人名字 + 群聊是否已封存。 */
data class GroupMessageSearchRow(
    val id: Long,
    val groupId: Long,
    val gName: String,
    val gTint: String,
    val senderContactId: Long?,
    val senderName: String?,
    val kind: String,
    val text: String,
    val media: String?,
    val durationMs: Int,
    val createdAt: Long,
    val status: String,
    val archived: Boolean,
)

/* ----------------------------------------------------------------------------
 * 朋友圈：只属于当前成员自己的世界，不跨成员共享、不写 system.db；
 * 图片存在当前成员媒体目录，删动态时把关联图片一并删除
 * ------------------------------------------------------------------------- */

@Entity(tableName = "moments")
data class Moment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** null 表示是「我」发的；否则是当前成员通讯录里某位联系人的 id。 */
    val authorContactId: Long? = null,
    val text: String = "",
    /** 图片文件名（相对这位成员的媒体目录），多图用换行分隔，最多 9 张。 */
    val media: String = "",
    val createdAt: Long = 0L,
) {
    companion object {
        const val MAX_MEDIA = 9
    }
}

@Entity(
    tableName = "moment_likes",
    foreignKeys = [
        ForeignKey(
            entity = Moment::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("momentId"),
        Index(value = ["momentId", "authorContactId"], unique = true),
    ],
)
data class MomentLike(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val momentId: Long,
    /** null 表示是「我」赞的；否则是通讯录里某位联系人的 id。 */
    val authorContactId: Long? = null,
    val createdAt: Long = 0L,
)

@Entity(
    tableName = "moment_comments",
    foreignKeys = [
        ForeignKey(
            entity = Moment::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("momentId")],
)
data class MomentComment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val momentId: Long,
    /** null 表示是「我」评论的；否则是通讯录里某位联系人的 id。 */
    val authorContactId: Long? = null,
    val text: String = "",
    val createdAt: Long = 0L,
)

/** 一条动态 + 它的点赞与评论（按时间顺序），供朋友圈卡片流使用。 */
data class MomentView(
    val moment: Moment,
    val likes: List<MomentLike> = emptyList(),
    val comments: List<MomentComment> = emptyList(),
) {
    val mediaNames: List<String> get() = splitMomentMedia(moment.media)
}

/** 把 `moments.media` 的换行分隔文件名拆回列表。 */
internal fun splitMomentMedia(media: String): List<String> =
    media.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

/** 旧朋友圈数据的一次性快照，升级后由 Vault 迁入 system.db 的共享朋友圈表。 */
data class LegacyMomentsSnapshot(
    val moments: List<Moment> = emptyList(),
    val likes: List<MomentLike> = emptyList(),
    val comments: List<MomentComment> = emptyList(),
) {
    val isEmpty: Boolean get() = moments.isEmpty() && likes.isEmpty() && comments.isEmpty()
}

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY (memberId IS NULL), createdAt, id")
    fun observeAll(): Flow<List<Contact>>

    /** 搜索联系人：名字或简介命中；pattern 已由调用方转义并包上 %。 */
    @Query(
        "SELECT * FROM contacts WHERE name LIKE :pattern ESCAPE '\\' OR bio LIKE :pattern ESCAPE '\\' " +
            "ORDER BY (memberId IS NULL), createdAt, id LIMIT :limit",
    )
    suspend fun search(pattern: String, limit: Int): List<Contact>

    /** 关键词为空时展示全部联系人。 */
    @Query("SELECT * FROM contacts ORDER BY (memberId IS NULL), createdAt, id LIMIT :limit")
    suspend fun list(limit: Int): List<Contact>

    @Query("SELECT COUNT(*) FROM contacts")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM contacts WHERE id = :id")
    suspend fun byId(id: Long): Contact?

    @Query("SELECT * FROM contacts WHERE memberId = :memberId")
    suspend fun byMemberId(memberId: Long): Contact?

    @Query("SELECT * FROM contacts ORDER BY id")
    suspend fun all(): List<Contact>

    /** 通讯录里所有同住成员（memberId 非空），默认全员群的成员来源。 */
    @Query("SELECT * FROM contacts WHERE memberId IS NOT NULL ORDER BY id")
    suspend fun memberContacts(): List<Contact>

    @Insert
    suspend fun insert(contact: Contact): Long

    @Update
    suspend fun update(contact: Contact)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ConversationDao {
    @Query(
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId, ct.avatar AS cAvatar " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId " +
            "ORDER BY c.pinned DESC, c.lastAt DESC, c.id DESC",
    )
    fun observeAll(): Flow<List<ConversationRow>>

    /** 活跃会话：过滤掉已封存的，按置顶与最近活动排序。 */
    @Query(
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId, ct.avatar AS cAvatar " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId " +
            "WHERE c.id NOT IN (SELECT conversationId FROM archived_conversations) " +
            "ORDER BY c.pinned DESC, c.lastAt DESC, c.id DESC",
    )
    fun observeActive(): Flow<List<ConversationRow>>

    /** 归档会话：按封存时间倒序。 */
    @Query(
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId, ct.avatar AS cAvatar, " +
            "a.archivedAt AS archivedAt " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId " +
            "JOIN archived_conversations a ON a.conversationId = c.id " +
            "ORDER BY a.archivedAt DESC, c.id DESC",
    )
    fun observeArchived(): Flow<List<ArchivedConversationRow>>

    @Query(
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId, ct.avatar AS cAvatar " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId WHERE c.id = :id",
    )
    fun observeById(id: Long): Flow<ConversationRow?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun archive(entry: ArchivedConversation)

    @Query("DELETE FROM archived_conversations WHERE conversationId = :conversationId")
    suspend fun unarchive(conversationId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM archived_conversations WHERE conversationId = :conversationId)")
    suspend fun isArchived(conversationId: Long): Boolean

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun byId(id: Long): Conversation?

    @Query("SELECT * FROM conversations WHERE contactId = :contactId")
    suspend fun byContactId(contactId: Long): Conversation?

    @Query("SELECT * FROM conversations ORDER BY id")
    suspend fun all(): List<Conversation>

    @Insert
    suspend fun insert(conversation: Conversation): Long

    @Update
    suspend fun update(conversation: Conversation)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COALESCE(SUM(unread), 0) FROM conversations")
    fun observeUnread(): Flow<Int>

    @Query("SELECT COALESCE(SUM(unread), 0) FROM conversations")
    suspend fun unreadTotal(): Int

    @Query("SELECT media FROM messages WHERE conversationId = :conversationId AND media IS NOT NULL")
    suspend fun mediaOf(conversationId: Long): List<String>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt, id")
    fun observe(conversationId: Long): Flow<List<Message>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt, id")
    suspend fun allOf(conversationId: Long): List<Message>

    @Query("SELECT COUNT(*) FROM messages")
    fun observeTotalCount(): Flow<Int>

    @Query("SELECT COUNT(DISTINCT conversationId) FROM messages")
    fun observeNonEmptyConversationCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId")
    suspend fun countOf(conversationId: Long): Int

    @Query("SELECT MAX(createdAt) FROM messages WHERE conversationId = :conversationId")
    suspend fun latestAt(conversationId: Long): Long?

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun byId(id: Long): Message?

    /**
     * 搜索当前成员世界里的私聊消息：按 kind 匹配原文或预览串（[图片] / [语音] N″ / [表情]），
     * 排除表情落库时的 builtin: 前缀（STICKER 只匹配 [表情]）。
     * pattern 为 null 表示只按类型筛选；kind 为 null 表示不限类型。
     */
    @Query(
        "SELECT m.id AS id, m.conversationId AS conversationId, ct.name AS cName, ct.tint AS cTint, " +
            "ct.memberId AS cMemberId, ct.avatar AS cAvatar, m.senderContactId AS senderContactId, m.kind AS kind, m.text AS text, " +
            "m.media AS media, m.durationMs AS durationMs, m.createdAt AS createdAt, m.status AS status, " +
            "EXISTS(SELECT 1 FROM archived_conversations a WHERE a.conversationId = m.conversationId) AS archived " +
            "FROM messages m JOIN conversations c ON c.id = m.conversationId JOIN contacts ct ON ct.id = c.contactId " +
            "WHERE (:kind IS NULL OR m.kind = :kind) AND (:pattern IS NULL OR " +
            "(m.kind = 'TEXT' AND m.text LIKE :pattern ESCAPE '\\') OR " +
            "(m.kind = 'IMAGE' AND '[图片]' LIKE :pattern ESCAPE '\\') OR " +
            "(m.kind = 'VOICE' AND ('[语音] ' || ((m.durationMs + 999) / 1000) || '″') LIKE :pattern ESCAPE '\\') OR " +
            "(m.kind = 'STICKER' AND '[表情]' LIKE :pattern ESCAPE '\\') OR " +
            "(m.kind = 'FILE' AND ('[文件] ' || m.text) LIKE :pattern ESCAPE '\\')) " +
            "ORDER BY m.createdAt DESC, m.id DESC LIMIT :limit",
    )
    suspend fun search(pattern: String?, kind: String?, limit: Int): List<PrivateMessageSearchRow>

    @Insert
    suspend fun insert(message: Message): Long

    @Update
    suspend fun update(message: Message)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteOf(conversationId: Long)

    @Query("SELECT * FROM messages WHERE syncId = :syncId AND syncId != '' LIMIT 1")
    suspend fun bySyncId(syncId: String): Message?

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM messages WHERE media = :media LIMIT 1")
    suspend fun firstUsingMedia(media: String): Message?
}

@Dao
interface GroupDao {
    @Query(
        "SELECT g.*, (SELECT COUNT(*) FROM group_members gm WHERE gm.groupId = g.id) AS memberCount, " +
            "EXISTS(SELECT 1 FROM group_messages gmsg WHERE gmsg.groupId = g.id AND gmsg.mentionMe = 1 AND gmsg.mentionRead = 0) AS hasUnreadMention " +
            "FROM groups g ORDER BY g.pinned DESC, g.lastAt DESC, g.id DESC",
    )
    fun observeAll(): Flow<List<GroupRow>>

    /** 活跃群聊：过滤掉已封存的。 */
    @Query(
        "SELECT g.*, (SELECT COUNT(*) FROM group_members gm WHERE gm.groupId = g.id) AS memberCount, " +
            "EXISTS(SELECT 1 FROM group_messages gmsg WHERE gmsg.groupId = g.id AND gmsg.mentionMe = 1 AND gmsg.mentionRead = 0) AS hasUnreadMention " +
            "FROM groups g WHERE g.id NOT IN (SELECT groupId FROM archived_groups) " +
            "ORDER BY g.pinned DESC, g.lastAt DESC, g.id DESC",
    )
    fun observeActive(): Flow<List<GroupRow>>

    /** 归档群聊：按封存时间倒序。 */
    @Query(
        "SELECT g.*, (SELECT COUNT(*) FROM group_members gm WHERE gm.groupId = g.id) AS memberCount, a.archivedAt AS archivedAt " +
            "FROM groups g JOIN archived_groups a ON a.groupId = g.id " +
            "ORDER BY a.archivedAt DESC, g.id DESC",
    )
    fun observeArchived(): Flow<List<ArchivedGroupRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun archive(entry: ArchivedGroup)

    @Query("DELETE FROM archived_groups WHERE groupId = :groupId")
    suspend fun unarchive(groupId: Long)

    @Query("SELECT * FROM groups WHERE id = :id")
    fun observe(id: Long): Flow<Group?>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun byId(id: Long): Group?

    @Query("SELECT * FROM groups WHERE syncKey = :syncKey LIMIT 1")
    suspend fun bySyncKey(syncKey: String): Group?

    @Query("SELECT EXISTS(SELECT 1 FROM archived_groups WHERE groupId = :groupId)")
    suspend fun isArchived(groupId: Long): Boolean

    @Query("SELECT * FROM groups ORDER BY id")
    suspend fun all(): List<Group>

    @Query("SELECT COUNT(*) FROM group_messages")
    fun observeTotalMessageCount(): Flow<Int>

    @Query("SELECT COUNT(DISTINCT groupId) FROM group_messages")
    fun observeNonEmptyGroupCount(): Flow<Int>

    @Insert
    suspend fun insert(group: Group): Long

    @Update
    suspend fun update(group: Group)

    @Query("DELETE FROM groups WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembers(members: List<GroupMember>)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND contactId = :contactId")
    suspend fun removeMember(groupId: Long, contactId: Long)

    @Query(
        "SELECT c.* FROM contacts c INNER JOIN group_members gm ON gm.contactId = c.id " +
            "WHERE gm.groupId = :groupId ORDER BY gm.rowid",
    )
    fun observeMembers(groupId: Long): Flow<List<Contact>>

    @Query(
        "SELECT c.id FROM contacts c INNER JOIN group_members gm ON gm.contactId = c.id WHERE gm.groupId = :groupId",
    )
    suspend fun memberIds(groupId: Long): List<Long>

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId ORDER BY createdAt, id")
    fun observeMessages(groupId: Long): Flow<List<GroupMessage>>

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId ORDER BY createdAt, id")
    suspend fun messagesOf(groupId: Long): List<GroupMessage>

    @Query("SELECT * FROM group_messages WHERE id = :id")
    suspend fun message(id: Long): GroupMessage?

    /** 某个群里尚未读的 @我 消息，按时间从早到晚。 */
    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND mentionMe = 1 AND mentionRead = 0 ORDER BY createdAt, id")
    suspend fun unreadMentions(groupId: Long): List<GroupMessage>

    /** 进入群聊时把该群所有未读 @我 标记为已读。 */
    @Query("UPDATE group_messages SET mentionRead = 1 WHERE groupId = :groupId AND mentionMe = 1 AND mentionRead = 0")
    suspend fun markMentionsRead(groupId: Long)

    /**
     * 搜索当前成员世界里的群消息：内容按 kind 匹配原文或预览串，群名也纳入匹配；
     * pattern 为 null 表示只按类型筛选；kind 为 null 表示不限类型。
     */
    @Query(
        "SELECT gm.id AS id, gm.groupId AS groupId, g.name AS gName, g.tint AS gTint, " +
            "gm.senderContactId AS senderContactId, COALESCE(ct.name, NULLIF(gm.senderName, '')) AS senderName, " +
            "gm.kind AS kind, gm.text AS text, " +
            "gm.media AS media, gm.durationMs AS durationMs, gm.createdAt AS createdAt, gm.status AS status, " +
            "EXISTS(SELECT 1 FROM archived_groups a WHERE a.groupId = gm.groupId) AS archived " +
            "FROM group_messages gm JOIN groups g ON g.id = gm.groupId " +
            "LEFT JOIN contacts ct ON ct.id = gm.senderContactId " +
            "WHERE (:kind IS NULL OR gm.kind = :kind) AND (:pattern IS NULL OR " +
            "(g.name LIKE :pattern ESCAPE '\\') OR " +
            "(gm.kind = 'TEXT' AND gm.text LIKE :pattern ESCAPE '\\') OR " +
            "(gm.kind = 'IMAGE' AND '[图片]' LIKE :pattern ESCAPE '\\') OR " +
            "(gm.kind = 'VOICE' AND ('[语音] ' || ((gm.durationMs + 999) / 1000) || '″') LIKE :pattern ESCAPE '\\') OR " +
            "(gm.kind = 'STICKER' AND '[表情]' LIKE :pattern ESCAPE '\\') OR " +
            "(gm.kind = 'FILE' AND ('[文件] ' || gm.text) LIKE :pattern ESCAPE '\\')) " +
            "ORDER BY gm.createdAt DESC, gm.id DESC LIMIT :limit",
    )
    suspend fun searchMessages(pattern: String?, kind: String?, limit: Int): List<GroupMessageSearchRow>

    @Insert
    suspend fun insertMessage(message: GroupMessage): Long

    @Update
    suspend fun updateMessage(message: GroupMessage)

    @Query("DELETE FROM group_messages WHERE groupId = :groupId")
    suspend fun deleteMessages(groupId: Long)

    @Query("SELECT media FROM group_messages WHERE groupId = :groupId AND media IS NOT NULL")
    suspend fun mediaOf(groupId: Long): List<String>

    @Query("SELECT * FROM group_messages WHERE syncId = :syncId AND syncId != '' LIMIT 1")
    suspend fun messageBySyncId(syncId: String): GroupMessage?

    @Query("DELETE FROM group_messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("DELETE FROM group_messages WHERE syncId = :syncId AND syncId != ''")
    suspend fun deleteMessagesBySyncId(syncId: String)

    @Query("SELECT * FROM group_messages WHERE media = :media LIMIT 1")
    suspend fun firstMessageUsingMedia(media: String): GroupMessage?

    /* ---------------- 群管理员 ---------------- */

    @Query("SELECT memberId FROM group_admins WHERE groupId = :groupId")
    fun observeAdminIds(groupId: Long): Flow<List<Long>>

    @Query("SELECT memberId FROM group_admins WHERE groupId = :groupId")
    suspend fun adminIds(groupId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAdmins(admins: List<GroupAdmin>)

    @Query("DELETE FROM group_admins WHERE groupId = :groupId AND memberId = :memberId")
    suspend fun deleteAdmin(groupId: Long, memberId: Long)

    @Query("DELETE FROM group_admins WHERE groupId = :groupId")
    suspend fun clearAdmins(groupId: Long)

    /* ---------------- 群精华 ---------------- */

    @Query("SELECT * FROM group_essence WHERE groupId = :groupId ORDER BY messageAt DESC, id DESC")
    fun observeEssence(groupId: Long): Flow<List<GroupEssence>>

    @Query("SELECT * FROM group_essence WHERE groupId = :groupId ORDER BY messageAt DESC, id DESC")
    suspend fun essenceOf(groupId: Long): List<GroupEssence>

    @Query("SELECT * FROM group_essence WHERE groupId = :groupId AND syncId = :syncId LIMIT 1")
    suspend fun essenceBySyncId(groupId: Long, syncId: String): GroupEssence?

    @Query("SELECT * FROM group_essence WHERE groupId = :groupId AND id = :id LIMIT 1")
    suspend fun essenceById(groupId: Long, id: Long): GroupEssence?

    @Insert
    suspend fun insertEssence(essence: GroupEssence): Long

    @Query("DELETE FROM group_essence WHERE id = :id")
    suspend fun deleteEssenceById(id: Long)

    @Query("DELETE FROM group_essence WHERE groupId = :groupId AND syncId = :syncId AND syncId != ''")
    suspend fun deleteEssenceBySyncId(groupId: Long, syncId: String)

    @Query("SELECT * FROM group_essence WHERE media = :media LIMIT 1")
    suspend fun firstEssenceUsingMedia(media: String): GroupEssence?
}

@Dao
interface PollDao {
    /**
     * 观察某会话的全部投票：一条 SQL 同时带出投票、选项、SQL 统计的票数与每张票的投票人，
     * 结果按投票创建时间倒序、选项顺序、投票时间排序。
     */
    @Query(
        "SELECT p.id AS pollId, p.conversationId AS conversationId, p.title AS title, " +
            "p.multi AS multi, p.closed AS closed, p.decidedOptionId AS decidedOptionId, p.createdAt AS createdAt, " +
            "o.id AS optionId, o.text AS optionText, o.sortOrder AS sortOrder, " +
            "(SELECT COUNT(*) FROM poll_votes c WHERE c.pollId = p.id AND c.optionId = o.id) AS voteCount, " +
            "v.id AS voteId, v.voterContactId AS voterContactId, v.createdAt AS voteCreatedAt " +
            "FROM polls p " +
            "LEFT JOIN poll_options o ON o.pollId = p.id " +
            "LEFT JOIN poll_votes v ON v.optionId = o.id " +
            "WHERE p.conversationId = :conversationId " +
            "ORDER BY p.createdAt DESC, p.id DESC, o.sortOrder, o.id, v.createdAt, v.id",
    )
    fun observePollRows(conversationId: Long): Flow<List<PollRow>>

    @Query("SELECT * FROM polls WHERE id = :id")
    suspend fun byId(id: Long): Poll?

    @Query("SELECT * FROM poll_options WHERE id = :id")
    suspend fun optionById(id: Long): PollOption?

    @Insert
    suspend fun insertPoll(poll: Poll): Long

    @Insert
    suspend fun insertOptions(options: List<PollOption>)

    @Update
    suspend fun updatePoll(poll: Poll)

    @Query("DELETE FROM polls WHERE id = :id")
    suspend fun deletePoll(id: Long)

    /** 同一身份对同一选项是否已有票（NULL 安全比较）。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM poll_votes WHERE pollId = :pollId AND optionId = :optionId " +
            "AND voterContactId IS :voterContactId)",
    )
    suspend fun hasVote(pollId: Long, optionId: Long, voterContactId: Long?): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVote(vote: PollVote): Long

    @Query(
        "DELETE FROM poll_votes WHERE pollId = :pollId AND optionId = :optionId " +
            "AND voterContactId IS :voterContactId",
    )
    suspend fun deleteVote(pollId: Long, optionId: Long, voterContactId: Long?)

    @Query("DELETE FROM poll_votes WHERE pollId = :pollId AND voterContactId IS :voterContactId")
    suspend fun deleteVoterVotes(pollId: Long, voterContactId: Long?)
}

@Dao
interface GroupPollDao {
    /**
     * 观察某个群聊的全部群投票：一条 SQL 同时带出投票、选项、SQL 统计的票数与每张票的投票人，
     * 结果按投票创建时间倒序、选项顺序、投票时间排序。
     */
    @Query(
        "SELECT p.id AS pollId, p.groupId AS groupId, p.title AS title, " +
            "p.multi AS multi, p.closed AS closed, p.decidedOptionId AS decidedOptionId, " +
            "p.targetMemberId AS targetMemberId, p.createdAt AS createdAt, " +
            "o.id AS optionId, o.text AS optionText, o.sortOrder AS sortOrder, " +
            "(SELECT COUNT(*) FROM group_poll_votes c WHERE c.pollId = p.id AND c.optionId = o.id) AS voteCount, " +
            "v.id AS voteId, v.voterContactId AS voterContactId, v.createdAt AS voteCreatedAt " +
            "FROM group_polls p " +
            "LEFT JOIN group_poll_options o ON o.pollId = p.id " +
            "LEFT JOIN group_poll_votes v ON v.optionId = o.id " +
            "WHERE p.groupId = :groupId " +
            "ORDER BY p.createdAt DESC, p.id DESC, o.sortOrder, o.id, v.createdAt, v.id",
    )
    fun observePollRows(groupId: Long): Flow<List<GroupPollRow>>

    @Query("SELECT * FROM group_polls WHERE id = :id")
    suspend fun byId(id: Long): GroupPoll?

    @Query("SELECT * FROM group_poll_options WHERE id = :id")
    suspend fun optionById(id: Long): GroupPollOption?

    @Insert
    suspend fun insertPoll(poll: GroupPoll): Long

    @Insert
    suspend fun insertOptions(options: List<GroupPollOption>)

    @Update
    suspend fun updatePoll(poll: GroupPoll)

    @Query("DELETE FROM group_polls WHERE id = :id")
    suspend fun deletePoll(id: Long)

    /** 同一身份对同一选项是否已有票（NULL 安全比较）。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM group_poll_votes WHERE pollId = :pollId AND optionId = :optionId " +
            "AND voterContactId IS :voterContactId)",
    )
    suspend fun hasVote(pollId: Long, optionId: Long, voterContactId: Long?): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVote(vote: GroupPollVote): Long

    @Query(
        "DELETE FROM group_poll_votes WHERE pollId = :pollId AND optionId = :optionId " +
            "AND voterContactId IS :voterContactId",
    )
    suspend fun deleteVote(pollId: Long, optionId: Long, voterContactId: Long?)

    @Query("DELETE FROM group_poll_votes WHERE pollId = :pollId AND voterContactId IS :voterContactId")
    suspend fun deleteVoterVotes(pollId: Long, voterContactId: Long?)

    /** 某群里是否存在针对某位成员、已定案且定案选项文字为 [optionText] 的群投票。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM group_polls p JOIN group_poll_options o ON o.id = p.decidedOptionId " +
            "WHERE p.groupId = :groupId AND p.targetMemberId = :targetMemberId AND p.closed = 1 AND o.text = :optionText)",
    )
    suspend fun hasDecidedOptionText(groupId: Long, targetMemberId: Long, optionText: String): Boolean
}

@Dao
interface StickerDao {
    @Query("SELECT * FROM stickers ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<Sticker>>

    @Query("SELECT * FROM stickers ORDER BY createdAt DESC, id DESC")
    suspend fun all(): List<Sticker>

    @Query("SELECT * FROM stickers WHERE id = :id")
    suspend fun byId(id: Long): Sticker?

    @Query("SELECT * FROM stickers WHERE sourceHash = :hash AND sourceHash != '' LIMIT 1")
    suspend fun bySourceHash(hash: String): Sticker?

    @Insert
    suspend fun insert(sticker: Sticker): Long

    @Update
    suspend fun update(sticker: Sticker)

    @Query("DELETE FROM stickers WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface MomentDao {
    @Query("SELECT * FROM moments ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<Moment>>

    @Query("SELECT * FROM moment_likes ORDER BY createdAt, id")
    fun observeLikes(): Flow<List<MomentLike>>

    @Query("SELECT * FROM moment_comments ORDER BY createdAt, id")
    fun observeComments(): Flow<List<MomentComment>>

    @Query("SELECT COUNT(*) FROM moments")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM moments ORDER BY createdAt, id")
    suspend fun allMoments(): List<Moment>

    @Query("SELECT * FROM moment_likes ORDER BY createdAt, id")
    suspend fun allLikes(): List<MomentLike>

    @Query("SELECT * FROM moment_comments ORDER BY createdAt, id")
    suspend fun allComments(): List<MomentComment>

    @Query("SELECT * FROM moments WHERE id = :id")
    suspend fun byId(id: Long): Moment?

    @Query("SELECT media FROM moments WHERE id = :id")
    suspend fun mediaOf(id: Long): String?

    @Insert
    suspend fun insert(moment: Moment): Long

    @Query("DELETE FROM moments WHERE id = :id")
    suspend fun delete(id: Long)

    /** 同一身份对同一动态是否已赞（NULL 安全比较，「我」= null 不会重复）。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM moment_likes WHERE momentId = :momentId " +
            "AND authorContactId IS :authorContactId)",
    )
    suspend fun hasLike(momentId: Long, authorContactId: Long?): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLike(like: MomentLike): Long

    @Query("DELETE FROM moment_likes WHERE momentId = :momentId AND authorContactId IS :authorContactId")
    suspend fun deleteLike(momentId: Long, authorContactId: Long?)

    @Insert
    suspend fun insertComment(comment: MomentComment): Long

    @Query("DELETE FROM moment_comments WHERE id = :id")
    suspend fun deleteComment(id: Long)
}

@Database(
    entities = [
        Contact::class, Conversation::class, Message::class,
        Group::class, GroupMember::class, GroupMessage::class,
        ArchivedConversation::class, ArchivedGroup::class,
        Poll::class, PollOption::class, PollVote::class,
        GroupPoll::class, GroupPollOption::class, GroupPollVote::class,
        Sticker::class,
        Moment::class, MomentLike::class, MomentComment::class,
        GroupAdmin::class, GroupEssence::class,
    ],
    version = 13,
    exportSchema = false,
)
abstract class MemberDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun groupDao(): GroupDao
    abstract fun pollDao(): PollDao
    abstract fun groupPollDao(): GroupPollDao
    abstract fun stickerDao(): StickerDao
    abstract fun momentDao(): MomentDao

    companion object {
        /** 版本 1 → 2：新增群聊三张表，只建表不动旧数据。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `groups` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `tint` TEXT NOT NULL, " +
                        "`pinned` INTEGER NOT NULL, `unread` INTEGER NOT NULL, " +
                        "`lastText` TEXT NOT NULL, `lastAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_members` (" +
                        "`groupId` INTEGER NOT NULL, `contactId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`groupId`, `contactId`), " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`contactId`) REFERENCES `contacts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_members_groupId` ON `group_members` (`groupId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_members_contactId` ON `group_members` (`contactId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_messages` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`groupId` INTEGER NOT NULL, `senderContactId` INTEGER, " +
                        "`kind` TEXT NOT NULL, `text` TEXT NOT NULL, `media` TEXT, " +
                        "`durationMs` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_messages_groupId` ON `group_messages` (`groupId`)")
            }
        }

        /** 版本 2 → 3：新增归档封存两张小表，只建表不动旧数据；删会话/群聊时级联清掉归档记录。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `archived_conversations` (" +
                        "`conversationId` INTEGER NOT NULL, `archivedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`conversationId`), " +
                        "FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `archived_groups` (" +
                        "`groupId` INTEGER NOT NULL, `archivedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`groupId`), " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
            }
        }

        /** 版本 3 → 4：新增事项投票三张表，只建表不动旧数据；删会话时级联清掉投票。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `polls` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`conversationId` INTEGER NOT NULL, `title` TEXT NOT NULL, " +
                        "`multi` INTEGER NOT NULL, `closed` INTEGER NOT NULL, " +
                        "`decidedOptionId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_polls_conversationId` ON `polls` (`conversationId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `poll_options` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pollId` INTEGER NOT NULL, `text` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`pollId`) REFERENCES `polls`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_poll_options_pollId` ON `poll_options` (`pollId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `poll_votes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pollId` INTEGER NOT NULL, `optionId` INTEGER NOT NULL, " +
                        "`voterContactId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`pollId`) REFERENCES `polls`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`optionId`) REFERENCES `poll_options`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_poll_votes_pollId` ON `poll_votes` (`pollId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_poll_votes_optionId` ON `poll_votes` (`optionId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_poll_votes_pollId_optionId_voterContactId` " +
                        "ON `poll_votes` (`pollId`, `optionId`, `voterContactId`)",
                )
            }
        }

        /** 版本 4 → 5：新增自定义表情一张小表，只建表不动旧数据。 */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `stickers` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`file` TEXT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
            }
        }

        /** 版本 5 → 6：新增朋友圈三张表，只建表不动旧数据；删动态时级联清掉点赞与评论。 */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `moments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`authorContactId` INTEGER, `text` TEXT NOT NULL, " +
                        "`media` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `moment_likes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`momentId` INTEGER NOT NULL, `authorContactId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`momentId`) REFERENCES `moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_likes_momentId` ON `moment_likes` (`momentId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_moment_likes_momentId_authorContactId` " +
                        "ON `moment_likes` (`momentId`, `authorContactId`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `moment_comments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`momentId` INTEGER NOT NULL, `authorContactId` INTEGER, " +
                        "`text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`momentId`) REFERENCES `moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_moment_comments_momentId` ON `moment_comments` (`momentId`)")
            }
        }

        /**
         * 版本 6 → 7：群聊增加跨成员映射标识与默认全员群；群消息增加发送人快照。
         * 只加列、加索引、补默认全员群，不动旧群与旧消息数据。
         */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `syncKey` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `groups` ADD COLUMN `isDefault` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `senderName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `senderTint` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_groups_syncKey` ON `groups` (`syncKey`)")
                // 旧群补一个随机 syncKey，供各成员世界映射同一个群
                db.execSQL("UPDATE `groups` SET `syncKey` = lower(hex(randomblob(16))) WHERE `syncKey` = ''")
                // 为这个成员世界建默认全员群（每个成员库一份）
                db.execSQL(
                    "INSERT INTO `groups` (`name`, `tint`, `pinned`, `unread`, `lastText`, `lastAt`, `createdAt`, `syncKey`, `isDefault`) " +
                        "SELECT ?, ?, 0, 0, '', 0, ?, ?, 1 " +
                        "WHERE NOT EXISTS (SELECT 1 FROM `groups` WHERE `syncKey` = ?)",
                    arrayOf<Any>(
                        Group.DEFAULT_NAME,
                        Group.DEFAULT_TINT,
                        System.currentTimeMillis(),
                        Group.DEFAULT_SYNC_KEY,
                        Group.DEFAULT_SYNC_KEY,
                    ),
                )
                // 通讯录里所有同住成员（memberId 非空）都加入默认全员群；普通联系人不加入
                db.execSQL(
                    "INSERT OR IGNORE INTO `group_members` (`groupId`, `contactId`) " +
                        "SELECT g.id, c.id FROM `groups` g, `contacts` c " +
                        "WHERE g.syncKey = ? AND c.memberId IS NOT NULL",
                    arrayOf<Any>(Group.DEFAULT_SYNC_KEY),
                )
            }
        }

        /** 版本 7 → 8：新增群聊事项投票三张表，只建表不动旧数据；删群聊时级联清掉群投票。 */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_polls` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`groupId` INTEGER NOT NULL, `title` TEXT NOT NULL, " +
                        "`multi` INTEGER NOT NULL, `closed` INTEGER NOT NULL, " +
                        "`decidedOptionId` INTEGER, `targetMemberId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_polls_groupId` ON `group_polls` (`groupId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_poll_options` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pollId` INTEGER NOT NULL, `text` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`pollId`) REFERENCES `group_polls`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_poll_options_pollId` ON `group_poll_options` (`pollId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_poll_votes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pollId` INTEGER NOT NULL, `optionId` INTEGER NOT NULL, " +
                        "`voterContactId` INTEGER, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`pollId`) REFERENCES `group_polls`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`optionId`) REFERENCES `group_poll_options`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_poll_votes_pollId` ON `group_poll_votes` (`pollId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_poll_votes_optionId` ON `group_poll_votes` (`optionId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_group_poll_votes_pollId_optionId_voterContactId` " +
                        "ON `group_poll_votes` (`pollId`, `optionId`, `voterContactId`)",
                )
            }
        }

        /** 版本 8 → 9：联系人增加自定义头像文件名，只加列不动旧数据。 */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `contacts` ADD COLUMN `avatar` TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 版本 9 → 10：消息增加引用回复摘要列，只加列不动旧消息数据。 */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `quoteText` TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * 版本 10 → 11：@ 提及。私聊消息保存 mentions 名字快照；群消息保存 mentions 与
         * 本世界主人的 mentionMe / mentionRead / mentionName。只加列，不动旧数据。
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `mentions` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `mentions` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `mentionMe` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `mentionRead` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `mentionName` TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * 版本 11 → 12：自定义表情增加 AI 写的描述与来源哈希（去重/检索用）。
         * 只加列，不动旧表情与旧消息。
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `stickers` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `stickers` ADD COLUMN `sourceHash` TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * 版本 12 → 13：代发归属、跨世界消息对账 id、群消息引用摘要，以及群管理员与群精华两张表。
         * 只加列、建表，不动旧消息与旧群；旧群的初始管理员由 Vault 打开成员世界时补。
         */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `actorName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `messages` ADD COLUMN `actorMemberId` INTEGER")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `quoteText` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `syncId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `actorName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `group_messages` ADD COLUMN `actorMemberId` INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_admins` (" +
                        "`groupId` INTEGER NOT NULL, `memberId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`groupId`, `memberId`), " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_admins_groupId` ON `group_admins` (`groupId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_essence` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`groupId` INTEGER NOT NULL, `syncId` TEXT NOT NULL, " +
                        "`senderName` TEXT NOT NULL, `senderTint` TEXT NOT NULL, `senderAvatar` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `text` TEXT NOT NULL, `media` TEXT, `durationMs` INTEGER NOT NULL, " +
                        "`messageAt` INTEGER NOT NULL, `markedAt` INTEGER NOT NULL, `markedByName` TEXT NOT NULL, " +
                        "FOREIGN KEY(`groupId`) REFERENCES `groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_essence_groupId` ON `group_essence` (`groupId`)")
            }
        }

        val MIGRATIONS: Array<Migration> =
            arrayOf(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
                MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
            )
    }
}

/** 一次要发出去的内容；媒体文件此时还在临时目录，入库时才搬进成员自己的媒体目录。 */
sealed class Content {
    data class Text(val text: String) : Content()
    data class Image(val file: java.io.File) : Content()

    /**
     * 视频：原样复制进成员媒体目录（不转码），落库时 `media = <uuid>.<ext>`、`durationMs = 时长`。
     * 气泡显示首帧缩略图，AI 只收到首帧。
     */
    data class Video(val file: java.io.File, val durationMs: Int, val ext: String = "mp4") : Content()
    data class Voice(val file: java.io.File, val durationMs: Int) : Content()

    /**
     * 任意文件：落库时 `text = 原始文件名`、`media = 成员媒体目录里的文件名`。
     * 文件名只用于展示，落盘文件名是随机 UUID + 从 [name] 清洗出的扩展名。
     */
    data class File(val file: java.io.File, val name: String) : Content()

    /**
     * 表情：内置表情只带 [builtinId]（落库为 `text = "builtin:<id>"`、`media = null`）；
     * 自定义表情带 [file]（成员媒体目录 stickers/ 下的图片，落库为 `media = "stickers/<文件名>"`、`text = ""`）。
     */
    data class Sticker(val builtinId: String? = null, val file: java.io.File? = null) : Content()

    /** 会话列表里的预览文案。 */
    fun preview(): String = when (this) {
        is Text -> text
        is Image -> "[图片]"
        is Video -> "[视频] ${(durationMs + 999) / 1000}″"
        is Voice -> "[语音] ${(durationMs + 999) / 1000}″"
        is File -> "[文件] $name"
        is Sticker -> "[表情]"
    }

    companion object {
        const val STICKER_BUILTIN_PREFIX = "builtin:"

        fun builtinStickerText(id: String): String = STICKER_BUILTIN_PREFIX + id

        /** 从表情消息的 text 里取回内置表情 id；不是内置表情时返回 null。 */
        fun builtinStickerId(text: String): String? {
            if (!text.startsWith(STICKER_BUILTIN_PREFIX)) return null
            return text.removePrefix(STICKER_BUILTIN_PREFIX).ifEmpty { null }
        }
    }
}

/**
 * 从原始文件名里取出可安全用作落盘扩展名的部分：只保留 ASCII 字母数字并转小写，
 * 最多 10 位；没有可用扩展名时退回 `bin`。
 */
fun safeFileExtension(name: String): String {
    val raw = name.substringAfterLast('.', "")
    val cleaned = buildString {
        raw.forEach { ch ->
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9') append(ch.lowercaseChar())
        }
    }
    return cleaned.take(10).ifEmpty { "bin" }
}
