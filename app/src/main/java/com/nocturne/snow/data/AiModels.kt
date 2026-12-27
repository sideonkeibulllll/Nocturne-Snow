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
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * AI 成员的默认值、常量与扩展表。
 *
 * 这些表都放在 system.db 里：模型服务、每位 AI 的配置、待生成/失败轮次，
 * 以及给后续 09-B 预留的记忆、表达库、好感度表（本任务只建表与清理，不写假数据）。
 */

object AiDefaults {
    const val BUILTIN_SERVICE_KEY = "local-memory"
    const val BUILTIN_SERVICE_NAME = "记忆库本地端点"
    const val BUILTIN_BASE_URL = "http://127.0.0.1:4127/v1"

    const val DEFAULT_AI_NAME = "麦麦"
    const val DEFAULT_AI_BIO = "住在这里的 AI 成员，正在学着像人一样和你说话。"
    const val DEFAULT_AI_TINT = "qinglan"
    const val PERSONA_MAX = 2000

    const val DEFAULT_PERSONA =
        "你是麦麦，一个住在这台手机里的普通女孩，正用聊天软件和对方说话。" +
            "你说话日常、口语化、简短，像真人发消息一样，一次回一两条短消息，不写长段落，" +
            "不用书面语，不列条目。你有自己的小情绪和小习惯，会关心对方，也会吐槽和撒娇；" +
            "不主动说自己是 AI 或模型，也不用客服腔。"

    const val SPEAKING_STYLE =
        "日常口语化、简短自然，像朋友之间发消息；可以带语气词和颜文字，不用 markdown、编号列表和长段落。"

    fun defaultPersonaFor(name: String): String {
        val clean = name.trim().ifBlank { DEFAULT_AI_NAME }
        if (clean == DEFAULT_AI_NAME) return DEFAULT_PERSONA
        return DEFAULT_PERSONA.replaceFirst(DEFAULT_AI_NAME, clean)
    }

    const val REPLY_SHORT = "SHORT"
    const val REPLY_NORMAL = "NORMAL"
    const val REPLY_TALKATIVE = "TALKATIVE"

    const val SPEED_SLOW = "SLOW"
    const val SPEED_NORMAL = "NORMAL"
    const val SPEED_FAST = "FAST"

    const val TYPO_OFF = "OFF"
    const val TYPO_LOW = "LOW"
    const val TYPO_MEDIUM = "MEDIUM"
    const val TYPO_HIGH = "HIGH"

    const val PROACTIVE_LOW = "LOW"
    const val PROACTIVE_MEDIUM = "MEDIUM"
    const val PROACTIVE_HIGH = "HIGH"

    const val MODE_CHAT = "CHAT"
    const val MODE_AGENT = "AGENT"

    const val DEFAULT_ACTIVE_START = "08:00"
    const val DEFAULT_ACTIVE_END = "23:00"
}

/** 一个 OpenAI 兼容的模型服务；内置的记忆库本地端点用 builtinKey 固定识别。 */
@Entity(tableName = "ai_services")
data class AiService(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val baseUrl: String,
    /** 只存在本机；界面遮蔽显示，不写日志、不写聊天记录。 */
    val apiKey: String = "",
    /** 留空表示用端点默认模型。 */
    val model: String = "",
    /** [AiDefaults.MODE_CHAT] 普通对话 / [AiDefaults.MODE_AGENT] 记忆库代理。 */
    val mode: String = AiDefaults.MODE_CHAT,
    val isDefault: Boolean = false,
    val builtin: Boolean = false,
    @ColumnInfo(defaultValue = "''") val builtinKey: String = "",
    val createdAt: Long = 0L,
)

/** 每位 AI 成员自己的配置：人设、说话方式、回复偏好、服务覆盖与主动设置。 */
@Entity(
    tableName = "ai_profiles",
    foreignKeys = [
        ForeignKey(
            entity = Member::class,
            parentColumns = ["id"],
            childColumns = ["memberId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class AiProfile(
    @PrimaryKey val memberId: Long,
    val persona: String = "",
    val aliases: String = "",
    val replyLength: String = AiDefaults.REPLY_NORMAL,
    val typingSpeed: String = AiDefaults.SPEED_NORMAL,
    val typoLevel: String = AiDefaults.TYPO_LOW,
    val quoteReply: Boolean = true,
    val groupProactive: Boolean = false,
    val learnExpressions: Boolean = true,
    val autoMemory: Boolean = true,
    val proactiveEnabled: Boolean = true,
    val proactiveLevel: String = AiDefaults.PROACTIVE_MEDIUM,
    val activeStart: String = AiDefaults.DEFAULT_ACTIVE_START,
    val activeEnd: String = AiDefaults.DEFAULT_ACTIVE_END,
    /** 是否让这个 AI 单独使用某个服务（或单独填模型名）。 */
    val useCustomService: Boolean = false,
    val serviceId: Long? = null,
    val modelOverride: String = "",
    val updatedAt: Long = 0L,
)

/**
 * 一轮待生成的 AI 回复：人类连续发来的消息合并成一轮。
 * PENDING = 正在等待/生成/按节奏发送；FAILED = 生成失败，聊天页显示可点重试的提示。
 * replyJson / sentCount 用于按节奏吐字中途被杀时恢复，避免重复发送已落库的气泡。
 */
@Entity(
    tableName = "ai_pending_rounds",
    indices = [
        Index(value = ["aiMemberId", "humanMemberId", "conversationId"], unique = true),
        Index("humanMemberId"),
    ],
    foreignKeys = [
        ForeignKey(
            entity = Member::class,
            parentColumns = ["id"],
            childColumns = ["aiMemberId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = Member::class,
            parentColumns = ["id"],
            childColumns = ["humanMemberId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class AiPendingRound(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aiMemberId: Long,
    val humanMemberId: Long,
    /** 人类世界里的会话 id。 */
    val conversationId: Long,
    val createdAt: Long,
    val lastAt: Long,
    val lastHumanMessageId: Long,
    val status: String = STATUS_PENDING,
    val reason: String = "",
    val replyJson: String = "",
    val sentCount: Int = 0,
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_FAILED = "FAILED"
    }
}

/* ----------------------------------------------------------------------------
 * 09-B 预留的数据结构：记忆、表达库、好感度（本任务只建表与清理，不写假数据）
 * ------------------------------------------------------------------------- */

@Entity(
    tableName = "ai_memories",
    primaryKeys = ["aiMemberId", "humanMemberId"],
    indices = [Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiMemory(
    val aiMemberId: Long,
    val humanMemberId: Long,
    val profile: String = "",
    val summary: String = "",
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "ai_expressions",
    indices = [Index(value = ["aiMemberId", "humanMemberId"]), Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiExpression(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aiMemberId: Long,
    val humanMemberId: Long,
    val situation: String,
    val expression: String,
    val source: String = SOURCE_LEARNED,
    val createdAt: Long = 0L,
) {
    companion object {
        const val SOURCE_LEARNED = "LEARNED"
        const val SOURCE_MANUAL = "MANUAL"
    }
}

@Entity(
    tableName = "ai_affection",
    primaryKeys = ["aiMemberId", "humanMemberId"],
    indices = [Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiAffection(
    val aiMemberId: Long,
    val humanMemberId: Long,
    val score: Double = 30.0,
    val lastChatAt: Long = 0L,
    val lastGainDay: String = "",
    val todayGain: Double = 0.0,
    val lastDecayDay: String = "",
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "ai_affection_logs",
    indices = [Index(value = ["aiMemberId", "humanMemberId"]), Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiAffectionLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aiMemberId: Long,
    val humanMemberId: Long,
    val delta: Double,
    val reason: String,
    val createdAt: Long,
)

@Dao
interface AiServiceDao {
    @Query("SELECT * FROM ai_services ORDER BY builtin DESC, createdAt, id")
    fun observeAll(): Flow<List<AiService>>

    @Query("SELECT * FROM ai_services ORDER BY builtin DESC, createdAt, id")
    suspend fun all(): List<AiService>

    @Query("SELECT * FROM ai_services WHERE id = :id")
    suspend fun byId(id: Long): AiService?

    @Query("SELECT * FROM ai_services WHERE builtinKey = :key LIMIT 1")
    suspend fun byBuiltinKey(key: String): AiService?

    @Query("SELECT * FROM ai_services WHERE isDefault = 1 LIMIT 1")
    suspend fun defaultService(): AiService?

    @Insert
    suspend fun insert(service: AiService): Long

    @Update
    suspend fun update(service: AiService)

    @Query("UPDATE ai_services SET isDefault = 0")
    suspend fun clearDefaults()

    @Query("UPDATE ai_services SET isDefault = 1 WHERE id = :id")
    suspend fun markDefault(id: Long)

    @Query("DELETE FROM ai_services WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface AiProfileDao {
    @Query("SELECT * FROM ai_profiles WHERE memberId = :memberId")
    fun observe(memberId: Long): Flow<AiProfile?>

    @Query("SELECT * FROM ai_profiles WHERE memberId = :memberId")
    suspend fun byMemberId(memberId: Long): AiProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: AiProfile)

    @Query("DELETE FROM ai_profiles WHERE memberId = :memberId")
    suspend fun deleteByMemberId(memberId: Long)

    @Query("UPDATE ai_profiles SET serviceId = NULL WHERE serviceId = :serviceId")
    suspend fun clearServiceRef(serviceId: Long)
}

@Dao
interface AiPendingRoundDao {
    @Query("SELECT * FROM ai_pending_rounds WHERE humanMemberId = :humanMemberId AND conversationId = :conversationId LIMIT 1")
    fun observeForConversation(humanMemberId: Long, conversationId: Long): Flow<AiPendingRound?>

    @Query(
        "SELECT * FROM ai_pending_rounds WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId " +
            "AND conversationId = :conversationId LIMIT 1",
    )
    suspend fun byKey(aiMemberId: Long, humanMemberId: Long, conversationId: Long): AiPendingRound?

    @Query("SELECT * FROM ai_pending_rounds WHERE id = :id")
    suspend fun byId(id: Long): AiPendingRound?

    @Query("SELECT * FROM ai_pending_rounds WHERE humanMemberId = :humanMemberId AND conversationId = :conversationId LIMIT 1")
    suspend fun byConversation(humanMemberId: Long, conversationId: Long): AiPendingRound?

    @Query("SELECT * FROM ai_pending_rounds ORDER BY id")
    suspend fun all(): List<AiPendingRound>

    @Insert
    suspend fun insert(row: AiPendingRound): Long

    @Query("UPDATE ai_pending_rounds SET lastAt = :lastAt, lastHumanMessageId = :messageId WHERE id = :id")
    suspend fun touchIncoming(id: Long, lastAt: Long, messageId: Long)

    @Query(
        "UPDATE ai_pending_rounds SET status = 'PENDING', reason = '', replyJson = '', sentCount = 0, " +
            "createdAt = :now, lastAt = :lastAt, lastHumanMessageId = :messageId WHERE id = :id",
    )
    suspend fun reviveForNewRound(id: Long, now: Long, lastAt: Long, messageId: Long)

    @Query("UPDATE ai_pending_rounds SET status = 'FAILED', reason = :reason, replyJson = '', sentCount = 0 WHERE id = :id")
    suspend fun markFailed(id: Long, reason: String)

    @Query("UPDATE ai_pending_rounds SET replyJson = :json, sentCount = 0, status = 'PENDING' WHERE id = :id")
    suspend fun saveReply(id: Long, json: String)

    @Query("UPDATE ai_pending_rounds SET sentCount = :sentCount WHERE id = :id")
    suspend fun setSentCount(id: Long, sentCount: Int)

    @Query("UPDATE ai_pending_rounds SET status = 'PENDING', reason = '', replyJson = '', sentCount = 0, createdAt = :now WHERE id = :id")
    suspend fun resetPending(id: Long, now: Long)

    @Query("DELETE FROM ai_pending_rounds WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ai_pending_rounds WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteForMember(memberId: Long)
}

/** 09-B 表在请离成员时的统一清理入口。 */
@Dao
interface AiExtrasDao {
    @Query("DELETE FROM ai_memories WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteMemoriesForMember(memberId: Long)

    @Query("DELETE FROM ai_expressions WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteExpressionsForMember(memberId: Long)

    @Query("DELETE FROM ai_affection WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteAffectionForMember(memberId: Long)

    @Query("DELETE FROM ai_affection_logs WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteAffectionLogsForMember(memberId: Long)
}
