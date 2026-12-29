package com.nocturne.snow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/* ----------------------------------------------------------------------------
 * 共享朋友圈：存在 system.db 里，所有成员世界共用同一份动态、点赞与评论；
 * 图片放在 filesDir/moments/ 下，所有成员可见（私聊 / 群聊媒体仍各自隔离）。
 * ------------------------------------------------------------------------- */

@Entity(tableName = "shared_moments")
data class SharedMoment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** 作者是某位成员时填该成员 id；普通联系人作者为 null。 */
    val authorMemberId: Long? = null,
    /** 作者名字快照：成员被删或普通联系人被删时兜底。 */
    val authorName: String,
    val authorTint: String,
    @ColumnInfo(defaultValue = "''") val authorAvatar: String = "",
    /** 创建这条动态的成员世界。 */
    val ownerMemberId: Long,
    val text: String,
    /** 图片文件名（共享目录 filesDir/moments/ 下），换行分隔，最多 9 张。 */
    @ColumnInfo(defaultValue = "''") val media: String = "",
    /** 视频文件名（共享目录 filesDir/moments/ 下），空字符串表示没有视频。 */
    @ColumnInfo(defaultValue = "''") val video: String = "",
    /** 视频时长（毫秒），没有视频时为 0。 */
    @ColumnInfo(defaultValue = "0") val videoDurationMs: Int = 0,
    /** PUBLIC / SELECTED / PRIVATE。 */
    val visibility: String,
    /** 逗号分隔的标签 id，仅 SELECTED 时有效。 */
    @ColumnInfo(defaultValue = "''") val visibleTagIds: String = "",
    /** 逗号分隔的成员 id，仅 SELECTED 时有效。 */
    @ColumnInfo(defaultValue = "''") val visibleMemberIds: String = "",
    val createdAt: Long,
) {
    companion object {
        const val VISIBILITY_PUBLIC = "PUBLIC"
        const val VISIBILITY_SELECTED = "SELECTED"
        const val VISIBILITY_PRIVATE = "PRIVATE"
        const val MAX_MEDIA = 9
    }
}

@Entity(
    tableName = "shared_moment_likes",
    foreignKeys = [
        ForeignKey(
            entity = SharedMoment::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("momentId"),
        Index(value = ["momentId", "actorKey"], unique = true),
    ],
)
data class SharedMomentLike(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val momentId: Long,
    /** 身份唯一键：成员 `m:<memberId>`，普通联系人 `c:<ownerMemberId>:<contactId>`。 */
    val actorKey: String,
    val actorMemberId: Long? = null,
    val actorContactId: Long? = null,
    val actorOwnerMemberId: Long? = null,
    val actorName: String,
    val actorTint: String,
    @ColumnInfo(defaultValue = "''") val actorAvatar: String = "",
    val createdAt: Long,
)

@Entity(
    tableName = "shared_moment_comments",
    foreignKeys = [
        ForeignKey(
            entity = SharedMoment::class,
            parentColumns = ["id"],
            childColumns = ["momentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("momentId")],
)
data class SharedMomentComment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val momentId: Long,
    /** 身份唯一键：成员 `m:<memberId>`，普通联系人 `c:<ownerMemberId>:<contactId>`。 */
    val actorKey: String,
    val actorMemberId: Long? = null,
    val actorContactId: Long? = null,
    val actorOwnerMemberId: Long? = null,
    val actorName: String,
    val actorTint: String,
    @ColumnInfo(defaultValue = "''") val actorAvatar: String = "",
    val text: String,
    val createdAt: Long,
)

/** 成员标签：所有成员共享同一套标签，用来圈定朋友圈的可见范围。 */
@Entity(tableName = "member_tags")
data class MemberTag(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(
    tableName = "member_tag_links",
    primaryKeys = ["tagId", "memberId"],
    foreignKeys = [
        ForeignKey(
            entity = MemberTag::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Member::class,
            parentColumns = ["id"],
            childColumns = ["memberId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("tagId"), Index("memberId")],
)
data class MemberTagLink(
    val tagId: Long,
    val memberId: Long,
)

/** 一条共享动态 + 它的点赞与评论（按时间顺序）。 */
data class SharedMomentView(
    val moment: SharedMoment,
    val likes: List<SharedMomentLike> = emptyList(),
    val comments: List<SharedMomentComment> = emptyList(),
) {
    val mediaNames: List<String> get() = splitSharedMomentMedia(moment.media)
    val videoName: String? get() = moment.video.takeIf { it.isNotBlank() }
}

/** 把 `shared_moments.media` 的换行分隔文件名拆回列表。 */
fun splitSharedMomentMedia(media: String): List<String> =
    media.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

/** 把逗号分隔的 id 串解析成集合；空白与非法片段忽略。 */
fun parseMomentIds(raw: String): Set<Long> =
    raw.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

/**
 * 当前成员 [viewerId] 能否看到一条动态：
 *  - 自己创建（ownerMemberId）或自己署名（authorMemberId）的动态永远可见；
 *  - PUBLIC 所有成员可见；PRIVATE 仅自己可见；
 *  - SELECTED 时，除自己外，在 visibleMemberIds 中，或属于 visibleTagIds 里任一标签（[viewerTagIds]）即可见。
 */
fun isSharedMomentVisible(moment: SharedMoment, viewerId: Long, viewerTagIds: Set<Long>): Boolean {
    if (moment.ownerMemberId == viewerId || moment.authorMemberId == viewerId) return true
    return when (moment.visibility) {
        SharedMoment.VISIBILITY_PUBLIC -> true
        SharedMoment.VISIBILITY_PRIVATE -> false
        SharedMoment.VISIBILITY_SELECTED ->
            viewerId in parseMomentIds(moment.visibleMemberIds) ||
                parseMomentIds(moment.visibleTagIds).any { it in viewerTagIds }
        else -> false
    }
}

/**
 * 当前醒着的成员 [viewerId] 能否删除这条动态：
 *  - 以某位成员身份发布（authorMemberId 非空）时，只有这位成员账号本人能删；
 *  - 以普通联系人身份发布（authorMemberId 为空）时，只有这条动态所属世界的主人能删。
 */
fun canDeleteSharedMoment(moment: SharedMoment, viewerId: Long): Boolean =
    if (moment.authorMemberId != null) {
        moment.authorMemberId == viewerId
    } else {
        moment.ownerMemberId == viewerId
    }

@Dao
interface SharedMomentDao {
    @Query("SELECT * FROM shared_moments ORDER BY createdAt DESC, id DESC")
    fun observeMoments(): Flow<List<SharedMoment>>

    @Query("SELECT * FROM shared_moment_likes ORDER BY createdAt, id")
    fun observeLikes(): Flow<List<SharedMomentLike>>

    @Query("SELECT * FROM shared_moment_comments ORDER BY createdAt, id")
    fun observeComments(): Flow<List<SharedMomentComment>>

    @Query("SELECT COUNT(*) FROM shared_moments")
    suspend fun momentCount(): Int

    @Query("SELECT * FROM shared_moments WHERE id = :id")
    suspend fun momentById(id: Long): SharedMoment?

    @Insert
    suspend fun insertMoment(moment: SharedMoment): Long

    @Query("DELETE FROM shared_moments WHERE id = :id")
    suspend fun deleteMoment(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM shared_moment_likes WHERE momentId = :momentId AND actorKey = :actorKey)")
    suspend fun hasLike(momentId: Long, actorKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLike(like: SharedMomentLike): Long

    @Query("DELETE FROM shared_moment_likes WHERE momentId = :momentId AND actorKey = :actorKey")
    suspend fun deleteLike(momentId: Long, actorKey: String)

    @Insert
    suspend fun insertComment(comment: SharedMomentComment): Long

    @Query("DELETE FROM shared_moment_comments WHERE id = :id")
    suspend fun deleteComment(id: Long)

    @Query("SELECT * FROM member_tags ORDER BY createdAt, id")
    fun observeTags(): Flow<List<MemberTag>>

    @Query("SELECT * FROM member_tags ORDER BY createdAt, id")
    suspend fun allTags(): List<MemberTag>

    @Query("SELECT * FROM member_tags WHERE id = :id")
    suspend fun tagById(id: Long): MemberTag?

    @Query("SELECT * FROM member_tags WHERE name = :name LIMIT 1")
    suspend fun tagByName(name: String): MemberTag?

    @Insert
    suspend fun insertTag(tag: MemberTag): Long

    @Query("DELETE FROM member_tags WHERE id = :id")
    suspend fun deleteTag(id: Long)

    @Query("SELECT * FROM member_tag_links")
    fun observeTagLinks(): Flow<List<MemberTagLink>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTagLink(link: MemberTagLink): Long

    @Query("DELETE FROM member_tag_links WHERE tagId = :tagId AND memberId = :memberId")
    suspend fun deleteTagLink(tagId: Long, memberId: Long)
}
