package com.nocturne.snow.data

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
    /** TEXT / IMAGE / VOICE */
    val kind: String,
    val text: String = "",
    /** 媒体文件名（相对这位成员的媒体目录）。 */
    val media: String? = null,
    val durationMs: Int = 0,
    val createdAt: Long,
    /** SENDING / SENT / FAILED。图片在落盘期间会短暂处于 SENDING。 */
    val status: String = STATUS_SENT,
) {
    val fromMe: Boolean get() = senderContactId == null

    companion object {
        const val KIND_TEXT = "TEXT"
        const val KIND_IMAGE = "IMAGE"
        const val KIND_VOICE = "VOICE"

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
)

/* ----------------------------------------------------------------------------
 * 群聊：只属于当前成员自己的世界，不镜像、不跨成员共享
 * ------------------------------------------------------------------------- */

@Entity(tableName = "groups")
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
)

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
    /** null 表示是「我」发的；否则是群内某位联系人发的。 */
    val senderContactId: Long?,
    /** TEXT / IMAGE / VOICE */
    val kind: String,
    val text: String = "",
    val media: String? = null,
    val durationMs: Int = 0,
    val createdAt: Long,
    val status: String = Message.STATUS_SENT,
) {
    val fromMe: Boolean get() = senderContactId == null
}

/** 群聊列表行：群资料 + 真实成员数。 */
data class GroupRow(
    @Embedded val group: Group,
    val memberCount: Int,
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

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY (memberId IS NULL), createdAt, id")
    fun observeAll(): Flow<List<Contact>>

    @Query("SELECT COUNT(*) FROM contacts")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM contacts WHERE id = :id")
    suspend fun byId(id: Long): Contact?

    @Query("SELECT * FROM contacts WHERE memberId = :memberId")
    suspend fun byMemberId(memberId: Long): Contact?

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
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId " +
            "ORDER BY c.pinned DESC, c.lastAt DESC, c.id DESC",
    )
    fun observeAll(): Flow<List<ConversationRow>>

    @Query(
        "SELECT c.*, ct.name AS cName, ct.tint AS cTint, ct.memberId AS cMemberId " +
            "FROM conversations c JOIN contacts ct ON ct.id = c.contactId WHERE c.id = :id",
    )
    fun observeById(id: Long): Flow<ConversationRow?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun byId(id: Long): Conversation?

    @Query("SELECT * FROM conversations WHERE contactId = :contactId")
    suspend fun byContactId(contactId: Long): Conversation?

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

    @Insert
    suspend fun insert(message: Message): Long

    @Update
    suspend fun update(message: Message)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteOf(conversationId: Long)
}

@Dao
interface GroupDao {
    @Query(
        "SELECT g.*, (SELECT COUNT(*) FROM group_members gm WHERE gm.groupId = g.id) AS memberCount " +
            "FROM groups g ORDER BY g.pinned DESC, g.lastAt DESC, g.id DESC",
    )
    fun observeAll(): Flow<List<GroupRow>>

    @Query("SELECT * FROM groups WHERE id = :id")
    fun observe(id: Long): Flow<Group?>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun byId(id: Long): Group?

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

    @Query("SELECT * FROM group_messages WHERE id = :id")
    suspend fun message(id: Long): GroupMessage?

    @Insert
    suspend fun insertMessage(message: GroupMessage): Long

    @Update
    suspend fun updateMessage(message: GroupMessage)

    @Query("DELETE FROM group_messages WHERE groupId = :groupId")
    suspend fun deleteMessages(groupId: Long)

    @Query("SELECT media FROM group_messages WHERE groupId = :groupId AND media IS NOT NULL")
    suspend fun mediaOf(groupId: Long): List<String>
}

@Database(
    entities = [Contact::class, Conversation::class, Message::class, Group::class, GroupMember::class, GroupMessage::class],
    version = 2,
    exportSchema = false,
)
abstract class MemberDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun groupDao(): GroupDao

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

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)
    }
}

/** 一次要发出去的内容；媒体文件此时还在临时目录，入库时才搬进成员自己的媒体目录。 */
sealed class Content {
    data class Text(val text: String) : Content()
    data class Image(val file: File) : Content()
    data class Voice(val file: File, val durationMs: Int) : Content()

    /** 会话列表里的预览文案。 */
    fun preview(): String = when (this) {
        is Text -> text
        is Image -> "[图片]"
        is Voice -> "[语音] ${(durationMs + 999) / 1000}″"
    }
}
