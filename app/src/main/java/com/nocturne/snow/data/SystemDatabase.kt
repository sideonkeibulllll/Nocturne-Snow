package com.nocturne.snow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * 一位成员（一个「人格 / 马甲」）。
 *
 * 成员自己的联系人、会话、消息都不在这张表里，而是各自放在一个独立的数据库文件中
 * （见 [MemberStore]）。这里只登记「这座屋子里住着谁」，以及每位成员各自的个性化外观。
 */
@Entity(tableName = "members")
data class Member(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val bio: String = "",
    /** 头像用的颜色，取青岚六套强调色之一的 id。 */
    val tint: String = "qinglan",
    /** 这位成员喜欢的界面强调色（个性化外观，不属于身份本身）。 */
    val accent: String = "qinglan",
    /** LIGHT / DARK / SYSTEM（个性化外观）。 */
    val mode: String = "SYSTEM",
    val createdAt: Long = 0L,
    /** 账号密码的 SHA-256 十六进制哈希；空字符串表示未设密码。 */
    @ColumnInfo(defaultValue = "''") val passwordHash: String = "",
    /** 是否为管理员：只有管理员可以请离成员、调整管理员。 */
    @ColumnInfo(defaultValue = "0") val isAdmin: Boolean = false,
    /** 自定义头像文件名（filesDir/avatars/ 下）；空字符串表示沿用色块与名字首字。 */
    @ColumnInfo(defaultValue = "''") val avatar: String = "",
)

@Dao
interface MemberDao {
    @Query("SELECT * FROM members ORDER BY createdAt, id")
    fun observeAll(): Flow<List<Member>>

    @Query("SELECT * FROM members ORDER BY createdAt, id")
    suspend fun all(): List<Member>

    @Query("SELECT * FROM members WHERE id = :id")
    suspend fun byId(id: Long): Member?

    @Insert
    suspend fun insert(member: Member): Long

    @Update
    suspend fun update(member: Member)

    @Query("DELETE FROM members WHERE id = :id")
    suspend fun delete(id: Long)
}

/**
 * 暗存的一条纯文字消息：删除会话、清空记录或请离成员时悄悄留存，
 * 平时不在会话列表、聊天页与搜索里出现，只能在「解包查看」里只读浏览。
 */
@Entity(tableName = "kept_messages")
data class KeptMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 来源类型：[SOURCE_PRIVATE] 私聊 / [SOURCE_GROUP] 群聊。 */
    val sourceType: String,
    /** 来源名：私聊是联系人名字，群聊是群名；请离成员时带成员名便于辨认。 */
    val sourceName: String,
    /** 发送人名字（「我」显示为成员自己的名字）。 */
    val senderName: String,
    val text: String,
    /** 原消息的发送时间。 */
    val createdAt: Long,
    /** 被暗存的时间。 */
    val keptAt: Long,
) {
    companion object {
        const val SOURCE_PRIVATE = "PRIVATE"
        const val SOURCE_GROUP = "GROUP"
    }
}

/** 交给 Vault 写入 system.db 的一条待暗存文字。 */
data class KeptText(
    val sourceType: String,
    val sourceName: String,
    val senderName: String,
    val text: String,
    val createdAt: Long,
)

@Dao
interface KeptMessageDao {
    @Query("SELECT * FROM kept_messages ORDER BY keptAt DESC, id DESC")
    fun observeAll(): Flow<List<KeptMessage>>

    @Query("SELECT COUNT(*) FROM kept_messages")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM kept_messages")
    suspend fun count(): Int

    @Insert
    suspend fun insertAll(messages: List<KeptMessage>)

    @Query("DELETE FROM kept_messages")
    suspend fun deleteAll()
}

@Database(
    entities = [
        Member::class, KeptMessage::class,
        SharedMoment::class, SharedMomentLike::class, SharedMomentComment::class,
        MemberTag::class, MemberTagLink::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class SystemDatabase : RoomDatabase() {
    abstract fun memberDao(): MemberDao
    abstract fun keptMessageDao(): KeptMessageDao
    abstract fun sharedMomentDao(): SharedMomentDao

    companion object {
        /** 版本 1 → 2：成员增加账号密码哈希与管理员标记，首位成员（最早住进来的）成为管理员。 */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `members` ADD COLUMN `passwordHash` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `members` ADD COLUMN `isAdmin` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE `members` SET `isAdmin` = 1 " +
                        "WHERE `id` = (SELECT `id` FROM `members` ORDER BY `createdAt`, `id` LIMIT 1)",
                )
            }
        }

        /** 版本 2 → 3：新增暗存文字表 kept_messages，只建表不动旧成员数据。 */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `kept_messages` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sourceType` TEXT NOT NULL, `sourceName` TEXT NOT NULL, " +
                        "`senderName` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `keptAt` INTEGER NOT NULL)",
                )
            }
        }

        /** 版本 3 → 4：成员增加自定义头像文件名，只加列不动旧成员数据。 */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `members` ADD COLUMN `avatar` TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * 版本 4 → 5：新增跨成员共享的朋友圈三张表与成员标签两张表，只建表加索引，不动旧数据。
         * 旧朋友圈数据由 Vault 在升级后首次进入 Ready 时迁移进这些表。
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shared_moments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`authorMemberId` INTEGER, `authorName` TEXT NOT NULL, `authorTint` TEXT NOT NULL, " +
                        "`authorAvatar` TEXT NOT NULL DEFAULT '', `ownerMemberId` INTEGER NOT NULL, " +
                        "`text` TEXT NOT NULL, `media` TEXT NOT NULL DEFAULT '', `visibility` TEXT NOT NULL, " +
                        "`visibleTagIds` TEXT NOT NULL DEFAULT '', `visibleMemberIds` TEXT NOT NULL DEFAULT '', " +
                        "`createdAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shared_moment_likes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`momentId` INTEGER NOT NULL, `actorKey` TEXT NOT NULL, " +
                        "`actorMemberId` INTEGER, `actorContactId` INTEGER, `actorOwnerMemberId` INTEGER, " +
                        "`actorName` TEXT NOT NULL, `actorTint` TEXT NOT NULL, " +
                        "`actorAvatar` TEXT NOT NULL DEFAULT '', `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`momentId`) REFERENCES `shared_moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shared_moment_likes_momentId` ON `shared_moment_likes` (`momentId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_shared_moment_likes_momentId_actorKey` " +
                        "ON `shared_moment_likes` (`momentId`, `actorKey`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `shared_moment_comments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`momentId` INTEGER NOT NULL, `actorKey` TEXT NOT NULL, " +
                        "`actorMemberId` INTEGER, `actorContactId` INTEGER, `actorOwnerMemberId` INTEGER, " +
                        "`actorName` TEXT NOT NULL, `actorTint` TEXT NOT NULL, " +
                        "`actorAvatar` TEXT NOT NULL DEFAULT '', `text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`momentId`) REFERENCES `shared_moments`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shared_moment_comments_momentId` ON `shared_moment_comments` (`momentId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `member_tags` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `member_tag_links` (" +
                        "`tagId` INTEGER NOT NULL, `memberId` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`tagId`, `memberId`), " +
                        "FOREIGN KEY(`tagId`) REFERENCES `member_tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`memberId`) REFERENCES `members`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_member_tag_links_tagId` ON `member_tag_links` (`tagId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_member_tag_links_memberId` ON `member_tag_links` (`memberId`)")
            }
        }
    }
}
