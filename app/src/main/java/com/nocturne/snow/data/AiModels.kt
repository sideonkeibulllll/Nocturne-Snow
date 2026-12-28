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
    /** 是否让这个 AI 真正看到聊天里发来的图片与表情（关闭后只收到文字提示）。 */
    @ColumnInfo(defaultValue = "1") val visionEnabled: Boolean = true,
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

/* ----------------------------------------------------------------------------
 * 09-B：关系状态、定时消息、群聊主动状态
 * ------------------------------------------------------------------------- */

/**
 * 每个 AI × 每位人类一份的运行时状态：记忆更新进度、表达学习进度、好感度每日计数与主动陪伴克制状态。
 * 记忆本体在 ai_memories、好感度分数在 ai_affection，这里只放计数与节奏。
 */
@Entity(
    tableName = "ai_relation_state",
    primaryKeys = ["aiMemberId", "humanMemberId"],
    indices = [Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiRelationState(
    val aiMemberId: Long,
    val humanMemberId: Long,
    /** 距上次整理记忆又聊了几轮。 */
    val roundsSinceMemory: Int = 0,
    val lastMemoryAt: Long = 0L,
    /** 距上次学表达又收了几条人类消息。 */
    val humanMessagesSinceLearn: Int = 0,
    val lastExpressionId: Long = 0L,
    /** 好感度每日计数：当天第一次聊天 / 当天聊满轮数 / 当天已回复主动 / 当天群聊被叫。 */
    val lastFirstChatDay: String = "",
    val roundDay: String = "",
    val roundCount: Int = 0,
    val lastCountedHumanMessageId: Long = 0L,
    val proactiveReplyDay: String = "",
    val groupCallDay: String = "",
    /** 主动陪伴：上次发送、当天次数、连续未回、是否等待回复、冷却中的触发理由、已评估的时段、记忆里的约定。 */
    val lastProactiveAt: Long = 0L,
    val proactiveDay: String = "",
    val proactiveTodayCount: Int = 0,
    val unansweredStreak: Int = 0,
    val awaitingReply: Boolean = false,
    val recentTriggers: String = "",
    val lastSlotKey: String = "",
    val agreements: String = "",
    val updatedAt: Long = 0L,
)

/** AI 的定时消息：到点由 AI 以自己口吻私聊发出，受「允许主动发消息」总开关控制。 */
@Entity(
    tableName = "ai_scheduled_messages",
    indices = [Index("aiMemberId"), Index("humanMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["humanMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiScheduledMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aiMemberId: Long,
    val humanMemberId: Long,
    /** HH:mm */
    val time: String,
    /** ONCE 仅一次 / DAILY 每天 */
    val repeat: String = ScheduleRules.REPEAT_ONCE,
    /** 可留空：留空由 AI 自由发挥；填了就是固定要说的话。 */
    val content: String = "",
    val enabled: Boolean = true,
    /** ACTIVE / EXPIRED（仅一次的已发或超过 24h 过期）。 */
    val status: String = ScheduleRules.STATUS_ACTIVE,
    /** 仅一次：计划发送时间。 */
    val fireAt: Long = 0L,
    /** 每天重复：最近一次处理（发出或判定错过）的日期 yyyy-MM-dd。 */
    val lastHandledDay: String = "",
    /** 因醒着的是 AI 而暂缓的应发时间；0 表示没有暂缓。 */
    val pendingDueAt: Long = 0L,
    val lastFiredAt: Long = 0L,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** 每个 AI 在每个群（按 syncKey）里的主动插话节奏：冷却与每日上限。 */
@Entity(
    tableName = "ai_group_state",
    primaryKeys = ["aiMemberId", "groupSyncKey"],
    indices = [Index("groupSyncKey")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiGroupState(
    val aiMemberId: Long,
    val groupSyncKey: String,
    val lastProactiveAt: Long = 0L,
    val day: String = "",
    val todayCount: Int = 0,
)

/** 每位 AI 独立的 MCP 应用启停状态；表里没有记录时按默认启用处理。 */
@Entity(
    tableName = "ai_mcp_settings",
    primaryKeys = ["aiMemberId", "serverId"],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiMcpSetting(
    val aiMemberId: Long,
    val serverId: String,
    val enabled: Boolean = true,
)

/** AI 工作区里一次工具调用的日志（参数与结果都只存截断摘要，不存密钥）。 */
@Entity(
    tableName = "ai_mcp_logs",
    indices = [Index("aiMemberId")],
    foreignKeys = [
        ForeignKey(entity = Member::class, parentColumns = ["id"], childColumns = ["aiMemberId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class AiMcpLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aiMemberId: Long,
    val serverId: String,
    val toolName: String,
    val argsSummary: String,
    val resultSummary: String,
    val createdAt: Long,
)

@Dao
interface AiMcpSettingDao {
    @Query("SELECT * FROM ai_mcp_settings WHERE aiMemberId = :aiMemberId")
    fun observeForAi(aiMemberId: Long): Flow<List<AiMcpSetting>>

    @Query("SELECT * FROM ai_mcp_settings WHERE aiMemberId = :aiMemberId")
    suspend fun allForAi(aiMemberId: Long): List<AiMcpSetting>

    @Query("SELECT * FROM ai_mcp_settings WHERE aiMemberId = :aiMemberId AND serverId = :serverId LIMIT 1")
    suspend fun byKey(aiMemberId: Long, serverId: String): AiMcpSetting?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(setting: AiMcpSetting)
}

@Dao
interface AiMcpLogDao {
    @Query("SELECT * FROM ai_mcp_logs WHERE aiMemberId = :aiMemberId ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeRecent(aiMemberId: Long, limit: Int = 40): Flow<List<AiMcpLog>>

    @Insert
    suspend fun insert(log: AiMcpLog): Long

    @Query(
        "DELETE FROM ai_mcp_logs WHERE aiMemberId = :aiMemberId AND id NOT IN (" +
            "SELECT id FROM ai_mcp_logs WHERE aiMemberId = :aiMemberId ORDER BY createdAt DESC, id DESC LIMIT :keep)",
    )
    suspend fun prune(aiMemberId: Long, keep: Int = 200)
}

@Dao
interface AiMemoryDao {
    @Query("SELECT * FROM ai_memories WHERE aiMemberId = :aiMemberId")
    fun observeForAi(aiMemberId: Long): Flow<List<AiMemory>>

    @Query("SELECT * FROM ai_memories WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId LIMIT 1")
    fun observeOne(aiMemberId: Long, humanMemberId: Long): Flow<AiMemory?>

    @Query("SELECT * FROM ai_memories WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId LIMIT 1")
    suspend fun byKey(aiMemberId: Long, humanMemberId: Long): AiMemory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(memory: AiMemory)

    @Query("DELETE FROM ai_memories WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId")
    suspend fun deleteOne(aiMemberId: Long, humanMemberId: Long)

    @Query("DELETE FROM ai_memories WHERE aiMemberId = :aiMemberId")
    suspend fun deleteAllForAi(aiMemberId: Long)
}

@Dao
interface AiExpressionDao {
    @Query("SELECT * FROM ai_expressions WHERE aiMemberId = :aiMemberId ORDER BY createdAt DESC, id DESC")
    fun observeForAi(aiMemberId: Long): Flow<List<AiExpression>>

    @Query("SELECT * FROM ai_expressions WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId ORDER BY id")
    suspend fun allForPair(aiMemberId: Long, humanMemberId: Long): List<AiExpression>

    @Query("SELECT COUNT(*) FROM ai_expressions WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId")
    suspend fun countForPair(aiMemberId: Long, humanMemberId: Long): Int

    @Insert
    suspend fun insert(expression: AiExpression): Long

    @Query("DELETE FROM ai_expressions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ai_expressions WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId")
    suspend fun deleteAllForPair(aiMemberId: Long, humanMemberId: Long)
}

@Dao
interface AiAffectionDao {
    @Query("SELECT * FROM ai_affection WHERE aiMemberId = :aiMemberId")
    fun observeForAi(aiMemberId: Long): Flow<List<AiAffection>>

    @Query("SELECT * FROM ai_affection WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId LIMIT 1")
    fun observeOne(aiMemberId: Long, humanMemberId: Long): Flow<AiAffection?>

    @Query("SELECT * FROM ai_affection WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId LIMIT 1")
    suspend fun byKey(aiMemberId: Long, humanMemberId: Long): AiAffection?

    @Query("SELECT * FROM ai_affection")
    suspend fun all(): List<AiAffection>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(affection: AiAffection)

    @Query("DELETE FROM ai_affection WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId")
    suspend fun deleteOne(aiMemberId: Long, humanMemberId: Long)

    @Query("DELETE FROM ai_affection_logs WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId")
    suspend fun deleteLogs(aiMemberId: Long, humanMemberId: Long)

    @Insert
    suspend fun insertLog(log: AiAffectionLog): Long

    @Query(
        "SELECT * FROM ai_affection_logs WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId " +
            "ORDER BY createdAt DESC, id DESC LIMIT :limit",
    )
    fun observeLogs(aiMemberId: Long, humanMemberId: Long, limit: Int = 20): Flow<List<AiAffectionLog>>

    @Query(
        "DELETE FROM ai_affection_logs WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId AND id NOT IN (" +
            "SELECT id FROM ai_affection_logs WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId " +
            "ORDER BY createdAt DESC, id DESC LIMIT :keep)",
    )
    suspend fun pruneLogs(aiMemberId: Long, humanMemberId: Long, keep: Int = 20)
}

@Dao
interface AiRelationStateDao {
    @Query("SELECT * FROM ai_relation_state WHERE aiMemberId = :aiMemberId AND humanMemberId = :humanMemberId LIMIT 1")
    suspend fun byKey(aiMemberId: Long, humanMemberId: Long): AiRelationState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: AiRelationState)

    @Query("SELECT * FROM ai_relation_state WHERE aiMemberId = :aiMemberId")
    suspend fun allForAi(aiMemberId: Long): List<AiRelationState>
}

@Dao
interface AiScheduledMessageDao {
    @Query("SELECT * FROM ai_scheduled_messages WHERE aiMemberId = :aiMemberId ORDER BY time, id")
    fun observeForAi(aiMemberId: Long): Flow<List<AiScheduledMessage>>

    @Query("SELECT * FROM ai_scheduled_messages WHERE aiMemberId = :aiMemberId ORDER BY time, id")
    suspend fun allForAi(aiMemberId: Long): List<AiScheduledMessage>

    @Query("SELECT * FROM ai_scheduled_messages WHERE enabled = 1 AND status = 'ACTIVE' ORDER BY id")
    suspend fun allEnabled(): List<AiScheduledMessage>

    @Query("SELECT * FROM ai_scheduled_messages WHERE id = :id")
    suspend fun byId(id: Long): AiScheduledMessage?

    @Insert
    suspend fun insert(row: AiScheduledMessage): Long

    @Update
    suspend fun update(row: AiScheduledMessage)

    @Query("DELETE FROM ai_scheduled_messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM ai_scheduled_messages WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteForMember(memberId: Long)
}

@Dao
interface AiGroupStateDao {
    @Query("SELECT * FROM ai_group_state WHERE aiMemberId = :aiMemberId AND groupSyncKey = :syncKey LIMIT 1")
    suspend fun byKey(aiMemberId: Long, syncKey: String): AiGroupState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: AiGroupState)

    @Query("DELETE FROM ai_group_state WHERE aiMemberId = :memberId")
    suspend fun deleteForMember(memberId: Long)
}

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

    @Query("DELETE FROM ai_relation_state WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteRelationStatesForMember(memberId: Long)

    @Query("DELETE FROM ai_scheduled_messages WHERE aiMemberId = :memberId OR humanMemberId = :memberId")
    suspend fun deleteScheduledForMember(memberId: Long)

    @Query("DELETE FROM ai_group_state WHERE aiMemberId = :memberId")
    suspend fun deleteGroupStatesForMember(memberId: Long)

    @Query("DELETE FROM ai_mcp_settings WHERE aiMemberId = :memberId")
    suspend fun deleteMcpSettingsForMember(memberId: Long)

    @Query("DELETE FROM ai_mcp_logs WHERE aiMemberId = :memberId")
    suspend fun deleteMcpLogsForMember(memberId: Long)
}
