package com.nocturne.snow.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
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

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY (memberId IS NULL), createdAt, id")
    fun observeAll(): Flow<List<Contact>>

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

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun byId(id: Long): Message?

    @Insert
    suspend fun insert(message: Message): Long

    @Update
    suspend fun update(message: Message)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteOf(conversationId: Long)
}

@Database(
    entities = [Contact::class, Conversation::class, Message::class],
    version = 1,
    exportSchema = false,
)
abstract class MemberDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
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
