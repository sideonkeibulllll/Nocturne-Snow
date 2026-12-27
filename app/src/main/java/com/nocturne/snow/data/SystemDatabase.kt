package com.nocturne.snow.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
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

@Database(entities = [Member::class], version = 1, exportSchema = false)
abstract class SystemDatabase : RoomDatabase() {
    abstract fun memberDao(): MemberDao
}
