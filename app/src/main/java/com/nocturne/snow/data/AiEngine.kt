package com.nocturne.snow.data

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Random

/**
 * AI 成员的配置、私聊回复、记忆、表达学习、好感度、主动陪伴、定时消息与群聊行为编排。
 *
 *  - 模型服务、每位 AI 的人设/说话方式、待生成轮次的读写都走这里；
 *  - 人类在私聊里以「我」的身份给 AI 发消息时，[onHumanMessage] 把消息并进待生成轮次，
 *    应用级协程负责合并等待、调用模型、按节奏逐条落库并镜像到 AI 的世界；
 *  - 失败只落一条 FAILED 记录供聊天页显示可重试提示，不生成假回复，也不自动无限重试；
 *  - 记忆 / 表达 / 好感度严格按「AI × 人类」隔离，只注入当前对话这位人类的内容；
 *  - 主动陪伴与定时消息走同一套拟人发送层，受总开关、主动度、活跃时段与克制规则约束。
 */
class AiEngine(private val vault: Vault) {

    private val serviceDao get() = vault.aiServiceDao
    private val profileDao get() = vault.aiProfileDao
    private val pendingDao get() = vault.aiPendingDao
    private val extrasDao get() = vault.aiExtrasDao
    private val memoryDao get() = vault.aiMemoryDao
    private val expressionDao get() = vault.aiExpressionDao
    private val affectionDao get() = vault.aiAffectionDao
    private val relationDao get() = vault.aiRelationStateDao
    private val scheduleDao get() = vault.aiScheduledMessageDao
    private val groupStateDao get() = vault.aiGroupStateDao
    private val mcpSettingDao get() = vault.aiMcpSettingDao
    private val mcpLogDao get() = vault.aiMcpLogDao

    /** 本次进程内记住「这个端点不支持 tools / 不支持图片」，后续请求直接降级，避免每轮都撞错。 */
    private val toolsUnsupportedEndpoints = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val visionUnsupportedEndpoints = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workers = mutableMapOf<RoundKey, Job>()
    private val workersLock = Any()
    private val builtinLock = Mutex()
    private val tickLock = Mutex()
    private val groupLocks = mutableMapOf<String, Mutex>()
    private val backgroundJobs = mutableSetOf<String>()
    private val backgroundJobsLock = Any()
    private var tickerStarted = false

    private data class RoundKey(val aiId: Long, val humanId: Long, val convId: Long)

    private sealed interface GenResult {
        data class Ok(val bubbles: List<ReplyBubble>, val elapsedMs: Long) : GenResult
        data class Fail(val reason: String) : GenResult
        data object Abort : GenResult
    }

    /* ------------------------------------------------------------------ 模型服务 */

    fun observeServices(): Flow<List<AiService>> = serviceDao.observeAll()

    /** 幂等保证内置「记忆库本地端点」存在，并且全局总有一个默认服务。 */
    suspend fun ensureBuiltinService() = withContext(Dispatchers.IO) {
        builtinLock.withLock {
            val existing = serviceDao.byBuiltinKey(AiDefaults.BUILTIN_SERVICE_KEY)
            val default = serviceDao.defaultService()
            if (existing == null) {
                serviceDao.insert(
                    AiService(
                        name = AiDefaults.BUILTIN_SERVICE_NAME,
                        baseUrl = AiDefaults.BUILTIN_BASE_URL,
                        apiKey = "",
                        model = "",
                        mode = AiDefaults.MODE_CHAT,
                        isDefault = default == null,
                        builtin = true,
                        builtinKey = AiDefaults.BUILTIN_SERVICE_KEY,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            } else if (default == null) {
                serviceDao.markDefault(existing.id)
            }
        }
    }

    suspend fun addService(
        name: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        mode: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        val cleanUrl = baseUrl.trim()
        if (cleanName.isEmpty() || cleanUrl.isEmpty()) return@withContext false
        val id = serviceDao.insert(
            AiService(
                name = cleanName,
                baseUrl = cleanUrl,
                apiKey = apiKey.trim(),
                model = model.trim(),
                mode = normalizeMode(mode),
                isDefault = false,
                builtin = false,
                createdAt = System.currentTimeMillis(),
            ),
        )
        id > 0L
    }

    suspend fun updateService(service: AiService): Boolean = withContext(Dispatchers.IO) {
        val existing = serviceDao.byId(service.id) ?: return@withContext false
        val cleanName = service.name.trim()
        val cleanUrl = service.baseUrl.trim()
        if (cleanName.isEmpty() || cleanUrl.isEmpty()) return@withContext false
        serviceDao.update(
            existing.copy(
                name = cleanName,
                baseUrl = cleanUrl,
                apiKey = service.apiKey.trim(),
                model = service.model.trim(),
                mode = normalizeMode(service.mode),
            ),
        )
        true
    }

    suspend fun deleteService(id: Long): Boolean = withContext(Dispatchers.IO) {
        val existing = serviceDao.byId(id) ?: return@withContext false
        if (existing.builtin) return@withContext false
        ensureBuiltinService()
        vault.systemDb.withTransaction {
            serviceDao.delete(id)
            profileDao.clearServiceRef(id)
            if (existing.isDefault) {
                val builtin = serviceDao.byBuiltinKey(AiDefaults.BUILTIN_SERVICE_KEY)
                    ?: serviceDao.all().firstOrNull()
                if (builtin != null) {
                    serviceDao.clearDefaults()
                    serviceDao.markDefault(builtin.id)
                }
            }
        }
        true
    }

    suspend fun setDefaultService(id: Long): Boolean = withContext(Dispatchers.IO) {
        val existing = serviceDao.byId(id) ?: return@withContext false
        vault.systemDb.withTransaction {
            serviceDao.clearDefaults()
            serviceDao.markDefault(existing.id)
        }
        true
    }

    /** 按单 AI 覆盖规则解析这次请求该用的服务、模型与接入方式。 */
    private suspend fun resolveEndpoint(aiMemberId: Long): AiEndpoint? {
        ensureBuiltinService()
        val profile = profileDao.byMemberId(aiMemberId) ?: ensureProfile(aiMemberId)
        val defaultSvc = serviceDao.defaultService() ?: serviceDao.byBuiltinKey(AiDefaults.BUILTIN_SERVICE_KEY)
        val chosen = if (profile.useCustomService && profile.serviceId != null) {
            serviceDao.byId(profile.serviceId) ?: defaultSvc
        } else {
            defaultSvc
        }
        val svc = chosen ?: return null
        val model = if (profile.useCustomService && profile.modelOverride.isNotBlank()) {
            profile.modelOverride.trim()
        } else {
            svc.model
        }
        return AiEndpoint(
            baseUrl = svc.baseUrl,
            apiKey = svc.apiKey,
            model = model,
            mode = normalizeMode(svc.mode),
            builtin = svc.builtin,
        )
    }

    suspend fun testConnection(service: AiService): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            AiClient.testConnection(
                AiEndpoint(
                    baseUrl = service.baseUrl,
                    apiKey = service.apiKey,
                    model = service.model,
                    mode = normalizeMode(service.mode),
                    builtin = service.builtin,
                ),
            )
        }
    }

    /** 拉取某个服务可用的模型列表（GET {baseUrl}/models）；失败是带可读信息的 AiException。 */
    suspend fun listModels(baseUrl: String, apiKey: String, builtin: Boolean = false): Result<List<String>> =
        withContext(Dispatchers.IO) { AiClient.listModels(baseUrl, apiKey, builtin) }

    suspend fun listModels(service: AiService): Result<List<String>> =
        withContext(Dispatchers.IO) { AiClient.listModels(service) }

    /* ------------------------------------------------------------------ AI 工作区（MCP 应用与文件柜） */

    fun observeMcpSettings(aiMemberId: Long): Flow<List<AiMcpSetting>> = mcpSettingDao.observeForAi(aiMemberId)

    fun observeMcpLogs(aiMemberId: Long, limit: Int = 40): Flow<List<AiMcpLog>> = mcpLogDao.observeRecent(aiMemberId, limit)

    suspend fun setMcpServerEnabled(aiMemberId: Long, serverId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        mcpSettingDao.upsert(AiMcpSetting(aiMemberId = aiMemberId, serverId = serverId, enabled = enabled))
    }

    suspend fun isMcpServerEnabled(aiMemberId: Long, serverId: String): Boolean =
        withContext(Dispatchers.IO) { isServerEnabled(aiMemberId, serverId) }

    suspend fun listWorkspaceFiles(aiMemberId: Long): List<WorkspaceFile> = withContext(Dispatchers.IO) {
        runCatching { AiFileWorkspace.list(vault.aiWorkspaceRoot(aiMemberId)) }.getOrDefault(emptyList())
    }

    suspend fun readWorkspaceFile(aiMemberId: Long, name: String): Result<WorkspaceRead> = withContext(Dispatchers.IO) {
        AiFileWorkspace.readForPreview(vault.aiWorkspaceRoot(aiMemberId), name)
    }

    /* ------------------------------------------------------------------ 人设与配置 */

    fun observeProfile(memberId: Long): Flow<AiProfile?> = profileDao.observe(memberId)

    suspend fun ensureProfile(memberId: Long): AiProfile = withContext(Dispatchers.IO) {
        profileDao.byMemberId(memberId) ?: run {
            val name = vault.memberDao.byId(memberId)?.name.orEmpty()
            val profile = AiProfile(
                memberId = memberId,
                persona = AiDefaults.defaultPersonaFor(name),
                updatedAt = System.currentTimeMillis(),
            )
            profileDao.upsert(profile)
            profile
        }
    }

    suspend fun updateProfile(profile: AiProfile) = withContext(Dispatchers.IO) {
        profileDao.upsert(
            profile.copy(
                persona = profile.persona.take(AiDefaults.PERSONA_MAX),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun setPersona(memberId: Long, persona: String): Boolean = withContext(Dispatchers.IO) {
        val member = vault.memberDao.byId(memberId) ?: return@withContext false
        if (!member.isAi) return@withContext false
        val existing = ensureProfile(memberId)
        profileDao.upsert(
            existing.copy(
                persona = persona.trim().take(AiDefaults.PERSONA_MAX),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        true
    }

    /* ------------------------------------------------------------------ 待生成轮次 */

    fun observeRound(humanMemberId: Long, conversationId: Long): Flow<AiPendingRound?> =
        pendingDao.observeForConversation(humanMemberId, conversationId)

    /** 人类在私聊里以「我」的身份发出消息（文字/图片/语音/表情）后调用；其他情况不触发。 */
    suspend fun onHumanMessage(owner: Member, store: MemberStore, message: Message) {
        if (owner.isAi) return
        if (message.senderContactId != null) return
        runCatching {
            val conversation = store.conversation(message.conversationId) ?: return
            val contact = store.contact(conversation.contactId) ?: return
            val aiMemberId = contact.memberId ?: return
            val aiMember = vault.memberDao.byId(aiMemberId) ?: return
            if (!aiMember.isAi) return
            val key = RoundKey(aiMemberId, owner.id, conversation.id)
            upsertIncoming(key, message.createdAt, message.id)
            ensureWorker(key)
            runCatching { onPrivateHumanMessage(aiMemberId, owner.id, message.createdAt) }
                .onFailure { Log.w(TAG, "private social update failed", it) }
        }.onFailure { Log.w(TAG, "onHumanMessage failed", it) }
    }

    private suspend fun upsertIncoming(key: RoundKey, lastAt: Long, messageId: Long) {
        vault.systemDb.withTransaction {
            val existing = pendingDao.byKey(key.aiId, key.humanId, key.convId)
            if (existing == null) {
                pendingDao.insert(
                    AiPendingRound(
                        aiMemberId = key.aiId,
                        humanMemberId = key.humanId,
                        conversationId = key.convId,
                        createdAt = lastAt,
                        lastAt = lastAt,
                        lastHumanMessageId = messageId,
                        status = AiPendingRound.STATUS_PENDING,
                    ),
                )
            } else if (existing.status == AiPendingRound.STATUS_FAILED) {
                pendingDao.reviveForNewRound(existing.id, lastAt, lastAt, messageId)
            } else {
                pendingDao.touchIncoming(existing.id, lastAt, messageId)
            }
        }
    }

    /** 点失败提示重试：把这一轮重新标成待生成，成功后走正常拟人发送流程。 */
    suspend fun retry(humanMemberId: Long, conversationId: Long) {
        val row = pendingDao.byConversation(humanMemberId, conversationId) ?: return
        val aiMember = vault.memberDao.byId(row.aiMemberId) ?: run {
            pendingDao.deleteById(row.id)
            return
        }
        if (!aiMember.isAi) {
            pendingDao.deleteById(row.id)
            return
        }
        if (row.status == AiPendingRound.STATUS_FAILED) {
            pendingDao.resetPending(row.id, System.currentTimeMillis())
        }
        ensureWorker(RoundKey(row.aiMemberId, row.humanMemberId, row.conversationId))
    }

    /** 清空/删除会话时清掉对应的待生成或失败提示，避免回复旧内容。 */
    suspend fun clearRoundForConversation(humanMemberId: Long, conversationId: Long) {
        val row = pendingDao.byConversation(humanMemberId, conversationId) ?: return
        cancelKey(RoundKey(row.aiMemberId, row.humanMemberId, row.conversationId))
        pendingDao.deleteById(row.id)
    }

    /** 请离成员前清掉所有与 TA 相关的 AI 配置、待生成记录与记忆/表达/好感度/定时/群状态。 */
    suspend fun purgeMemberData(memberId: Long) {
        cancelMemberJobs(memberId)
        runCatching { profileDao.deleteByMemberId(memberId) }
        runCatching { pendingDao.deleteForMember(memberId) }
        runCatching { extrasDao.deleteMemoriesForMember(memberId) }
        runCatching { extrasDao.deleteExpressionsForMember(memberId) }
        runCatching { extrasDao.deleteAffectionForMember(memberId) }
        runCatching { extrasDao.deleteAffectionLogsForMember(memberId) }
        runCatching { extrasDao.deleteRelationStatesForMember(memberId) }
        runCatching { extrasDao.deleteScheduledForMember(memberId) }
        runCatching { extrasDao.deleteGroupStatesForMember(memberId) }
        runCatching { extrasDao.deleteMcpSettingsForMember(memberId) }
        runCatching { extrasDao.deleteMcpLogsForMember(memberId) }
        runCatching { vault.aiWorkspaceRoot(memberId).deleteRecursively() }
    }

    /** 应用启动/进入 Ready 后调用：补生成被杀 App 时没来得及回的轮次（超过 24 小时不再补）。 */
    suspend fun recoverOnStartup() {
        runCatching {
            ensureBuiltinService()
            val now = System.currentTimeMillis()
            for (row in pendingDao.all()) {
                val ai = vault.memberDao.byId(row.aiMemberId)
                val human = vault.memberDao.byId(row.humanMemberId)
                if (ai == null || human == null || !ai.isAi) {
                    pendingDao.deleteById(row.id)
                    continue
                }
                // 失败提示保留，等主人点重试；不自动无限重试
                if (row.status != AiPendingRound.STATUS_PENDING) continue
                if (now - row.createdAt > RECOVERY_MAX_AGE_MS) {
                    pendingDao.deleteById(row.id)
                    continue
                }
                val store = vault.openWorld(human)
                val conv = store.conversation(row.conversationId)
                val contact = conv?.let { store.contact(it.contactId) }
                if (conv == null || contact?.memberId != row.aiMemberId || store.message(row.lastHumanMessageId) == null) {
                    pendingDao.deleteById(row.id)
                    continue
                }
                ensureWorker(RoundKey(row.aiMemberId, row.humanMemberId, row.conversationId))
            }
        }.onFailure { Log.w(TAG, "recoverOnStartup failed", it) }
    }

    /* ------------------------------------------------------------------ 协程调度 */

    private fun ensureWorker(key: RoundKey) {
        val startedAt = System.currentTimeMillis()
        synchronized(workersLock) {
            val existing = workers[key]
            if (existing != null && existing.isActive) return
            val job = scope.launch {
                try {
                    runWorker(key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "ai worker failed", e)
                    runCatching {
                        pendingDao.byKey(key.aiId, key.humanId, key.convId)?.let { row ->
                            if (row.status == AiPendingRound.STATUS_PENDING) {
                                pendingDao.markFailed(row.id, "生成回复时出了点问题，请点重试")
                            }
                        }
                    }
                }
            }
            workers[key] = job
            job.invokeOnCompletion {
                synchronized(workersLock) { if (workers[key] === job) workers.remove(key) }
                scope.launch {
                    delay(50)
                    val row = runCatching { pendingDao.byKey(key.aiId, key.humanId, key.convId) }.getOrNull()
                    if (row != null && row.status == AiPendingRound.STATUS_PENDING && row.lastAt >= startedAt) {
                        val active = synchronized(workersLock) { workers[key]?.isActive == true }
                        if (!active) ensureWorker(key)
                    }
                }
            }
        }
    }

    private fun cancelKey(key: RoundKey) {
        synchronized(workersLock) {
            workers.remove(key)?.cancel()
        }
    }

    fun cancelMemberJobs(memberId: Long) {
        val keys = synchronized(workersLock) {
            workers.keys.filter { it.aiId == memberId || it.humanId == memberId }
        }
        keys.forEach { cancelKey(it) }
    }

    private suspend fun runWorker(key: RoundKey) {
        while (currentCoroutineContext().isActive) {
            val row = pendingDao.byKey(key.aiId, key.humanId, key.convId) ?: return
            if (row.status != AiPendingRound.STATUS_PENDING) return

            val aiMember = vault.memberDao.byId(key.aiId) ?: run {
                pendingDao.deleteById(row.id)
                return
            }
            val humanMember = vault.memberDao.byId(key.humanId) ?: run {
                pendingDao.deleteById(row.id)
                return
            }
            if (!aiMember.isAi) {
                pendingDao.deleteById(row.id)
                return
            }
            val humanStore = vault.openWorld(humanMember)
            val conversation = humanStore.conversation(key.convId) ?: run {
                pendingDao.deleteById(row.id)
                return
            }
            val contact = humanStore.contact(conversation.contactId)
            if (contact?.memberId != key.aiId) {
                pendingDao.deleteById(row.id)
                return
            }
            if (humanStore.message(row.lastHumanMessageId) == null) {
                pendingDao.deleteById(row.id)
                return
            }

            var plan: List<ReplyBubble> = emptyList()
            var endMessageId: Long = row.lastHumanMessageId
            var elapsedForFirst = 0L
            val existingPlan = if (row.replyJson.isNotBlank()) decodePlan(row.replyJson) else emptyList()
            if (existingPlan.isNotEmpty()) {
                // 上次吐字中途退出：从已发送的位置继续，不重复发已经落库的气泡
                plan = existingPlan
            } else {
                // 合并等待：连续快速发来的消息当成一轮，直到安静下来才开始生成
                var latest = row
                while (true) {
                    delay(MERGE_WINDOW_MS)
                    val fresh = pendingDao.byId(row.id) ?: return
                    if (fresh.status != AiPendingRound.STATUS_PENDING) return
                    if (fresh.lastHumanMessageId != latest.lastHumanMessageId || fresh.lastAt != latest.lastAt) {
                        latest = fresh
                        continue
                    }
                    break
                }
                val freshStore = vault.openWorld(humanMember)
                if (freshStore.message(latest.lastHumanMessageId) == null) {
                    pendingDao.deleteById(row.id)
                    return
                }
                endMessageId = latest.lastHumanMessageId
                val freshContact = freshStore.contact(conversation.contactId) ?: run {
                    pendingDao.deleteById(row.id)
                    return
                }
                when (val result = generate(key, latest, aiMember, humanMember, freshStore, freshContact)) {
                    is GenResult.Abort -> {
                        pendingDao.deleteById(row.id)
                        return
                    }
                    is GenResult.Fail -> {
                        pendingDao.markFailed(row.id, result.reason)
                        return
                    }
                    is GenResult.Ok -> {
                        if (result.bubbles.isEmpty()) {
                            pendingDao.markFailed(row.id, "模型没有返回内容")
                            return
                        }
                        plan = result.bubbles
                        elapsedForFirst = result.elapsedMs
                        pendingDao.saveReply(row.id, encodePlan(plan))
                    }
                }
            }

            val sending = pendingDao.byId(row.id) ?: return
            if (sending.status != AiPendingRound.STATUS_PENDING) return
            val sentTexts = sendBubbles(key, sending.id, plan, sending.sentCount, elapsedForFirst) ?: return
            val after = pendingDao.byId(row.id) ?: return
            if (after.lastHumanMessageId == endMessageId) {
                pendingDao.deleteById(row.id)
                runCatching { onReplyRoundCompleted(key.aiId, key.humanId, endMessageId, sentTexts) }
                    .onFailure { Log.w(TAG, "onReplyRoundCompleted failed", it) }
                return
            }
            // 生成/吐字期间人类又发了新消息：这一轮已回完，再针对新消息生成下一轮
            pendingDao.resetPending(row.id, System.currentTimeMillis())
        }
    }

    private suspend fun generate(
        key: RoundKey,
        row: AiPendingRound,
        aiMember: Member,
        humanMember: Member,
        humanStore: MemberStore,
        aiContact: Contact,
    ): GenResult {
        val profile = profileDao.byMemberId(aiMember.id) ?: ensureProfile(aiMember.id)
        val endpoint = resolveEndpoint(aiMember.id)
            ?: return GenResult.Fail("还没配好模型服务。切到 AI 身份，在「我 → 设置 → AI 设置」里填好服务地址和密钥，再来找 TA。")
        val history = humanStore.allMessages(key.convId)
        val context = AiPrompt.buildPrivateContext(history, aiContact.id)
        if (context.messages.isEmpty()) return GenResult.Abort
        val now = ZonedDateTime.now()
        val outside = !AiRules.isWithinActiveHours(now.toLocalTime(), profile.activeStart, profile.activeEnd)
        val memory = runCatching { memoryDao.byKey(aiMember.id, humanMember.id) }.getOrNull()
        val affection = runCatching { affectionDao.byKey(aiMember.id, humanMember.id) }.getOrNull()
        val state = runCatching { relationDao.byKey(aiMember.id, humanMember.id) }.getOrNull()
        val expressions = runCatching { expressionDao.allForPair(aiMember.id, humanMember.id) }.getOrNull().orEmpty()
        val random = Random()
        val expression = ExpressionRules.pick(expressions, state?.lastExpressionId ?: 0L, random)
        val aiStore = vault.openWorld(aiMember)
        val enabledServers = enabledServerIds(aiMember.id)
        val tools = if (endpoint.mode == AiDefaults.MODE_AGENT) emptyList() else McpRegistry.toolDefs(enabledServers)
        val visionAllowed = profile.visionEnabled && !isVisionUnsupported(endpoint)
        val mcpNote = if (endpoint.mode == AiDefaults.MODE_AGENT) "" else AiPrompt.buildWorkspaceNote(enabledServers)
        val system = AiPrompt.buildSystemPrompt(
            profile = profile,
            aiMember = aiMember,
            humanMember = humanMember,
            now = now,
            outsideActiveHours = outside,
            memory = memory,
            expression = expression,
            affection = affection,
            visionEnabled = visionAllowed,
            mcpNote = mcpNote,
        )
        val mcpCtx = buildMcpContext(
            aiMember = aiMember,
            worldOwner = humanMember,
            aiStore = aiStore,
            worldStore = humanStore,
            conversationId = key.convId,
            groupId = null,
            refs = context.refs,
        )
        val messages = buildVisionMessages(context, humanStore, visionAllowed)
        val started = System.currentTimeMillis()
        val raw = when (val outcome = chatWithTools(endpoint, system, messages, mcpCtx, tools, maxTokens = null)) {
            is ModelOutcome.Fail -> return GenResult.Fail(outcome.reason)
            is ModelOutcome.Ok -> outcome.text
        }
        val elapsed = System.currentTimeMillis() - started
        val allowEmoji = AiRules.personaAllowsEmoji(profile.persona)
        val lastHumanText = AiPrompt.lastHumanText(history)
        val quoteText = if (AiRules.shouldQuote(profile.quoteReply, lastHumanText != null, random)) {
            AiRules.quoteExcerpt(lastHumanText.orEmpty())
        } else {
            ""
        }
        val finalBubbles = buildReplyBubbles(
            raw = raw,
            profile = profile,
            outside = outside,
            allowEmoji = allowEmoji,
            random = random,
            quoteText = quoteText,
            maxBubblesOverride = null,
            aiStore = aiStore,
        )
        if (finalBubbles.isEmpty()) return GenResult.Fail("模型没有返回内容")
        if (expression != null) {
            runCatching {
                updateState(aiMember.id, humanMember.id, System.currentTimeMillis()) { it.copy(lastExpressionId = expression.id) }
            }
        }
        return GenResult.Ok(finalBubbles, elapsed)
    }

    /* ------------------------------------------------------------------ 看图 / MCP 工具循环 / 表情标记 */

    private sealed interface ModelOutcome {
        data class Ok(val text: String) : ModelOutcome
        data class Fail(val reason: String) : ModelOutcome
    }

    private fun endpointKey(endpoint: AiEndpoint): String =
        "${endpoint.baseUrl.trim()}|${endpoint.model.trim()}|${endpoint.mode}"

    private fun isToolsUnsupported(endpoint: AiEndpoint): Boolean =
        toolsUnsupportedEndpoints.contains(endpointKey(endpoint))

    private fun isVisionUnsupported(endpoint: AiEndpoint): Boolean =
        visionUnsupportedEndpoints.contains(endpointKey(endpoint))

    private fun isToolsUnsupportedError(e: AiException): Boolean {
        if (e.kind != AiException.Kind.HTTP) return false
        val d = e.detail.lowercase()
        val mentions = d.contains("tool") || d.contains("function") ||
            d.contains("unsupported") || d.contains("not support") || d.contains("not supported") ||
            d.contains("unknown field") || d.contains("不支持")
        val statusOk = e.httpCode == 0 || e.httpCode in 400..499 || e.httpCode == 501
        return mentions && statusOk
    }

    /**
     * 判断一次 HTTP 报错是不是「端点不支持图片」。只看错误内容里有没有明确的图片相关提示，
     * 不再把任意 400/415/422/501 都当成不支持——否则一次无关报错（比如上下文太长）就会让端点一直失明。
     */
    private fun isVisionUnsupportedError(e: AiException): Boolean {
        if (e.kind != AiException.Kind.HTTP) return false
        val d = e.detail.lowercase()
        val mentions = d.contains("image") || d.contains("vision") || d.contains("multimodal") ||
            d.contains("image_url") || d.contains("不支持图片") || d.contains("不支持图像") ||
            d.contains("不支持该内容类型")
        if (!mentions) return false
        return e.httpCode == 0 || e.httpCode in 400..499 || e.httpCode == 501
    }

    /** 调模型：图片/工具不被端点支持时自动降级重试一次，并记住该端点本次进程内降级。 */
    private suspend fun callModel(
        endpoint: AiEndpoint,
        messages: List<ChatMessage>,
        tools: List<McpToolDef>,
        maxTokens: Int?,
    ): AiCompletion {
        val key = endpointKey(endpoint)
        var useTools = if (isToolsUnsupported(endpoint)) emptyList() else tools
        var vision = !isVisionUnsupported(endpoint)
        var attempt = 0
        while (true) {
            attempt++
            val sendMessages = if (vision) {
                messages
            } else {
                messages.map { if (it.images.isEmpty()) it else it.copy(images = emptyList()) }
            }
            try {
                return AiClient.complete(endpoint, sendMessages, useTools, maxTokens)
            } catch (e: AiException) {
                if (attempt <= 2 && useTools.isNotEmpty() && isToolsUnsupportedError(e)) {
                    toolsUnsupportedEndpoints.add(key)
                    useTools = emptyList()
                    continue
                }
                if (attempt <= 2 && vision && sendMessages.any { it.images.isNotEmpty() } && isVisionUnsupportedError(e)) {
                    visionUnsupportedEndpoints.add(key)
                    vision = false
                    continue
                }
                throw e
            }
        }
    }

    /**
     * 调模型并静默处理原生 tool_calls：支持一轮多个调用、最多 [MAX_TOOL_ROUNDS] 轮工具循环；
     * 工具调用过程不出现在聊天气泡里，只写调用日志；最终返回模型文本。
     */
    private suspend fun chatWithTools(
        endpoint: AiEndpoint,
        system: String,
        contextMessages: List<ChatMessage>,
        mcpCtx: McpContext?,
        tools: List<McpToolDef>,
        maxTokens: Int?,
    ): ModelOutcome {
        val messages = ArrayList<ChatMessage>()
        messages += ChatMessage("system", system)
        messages += contextMessages
        val toolsAvailable = endpoint.mode != AiDefaults.MODE_AGENT && tools.isNotEmpty() && !isToolsUnsupported(endpoint)
        var round = 0
        while (true) {
            val allowTools = toolsAvailable && round < MAX_TOOL_ROUNDS
            val reply = try {
                callModel(endpoint, messages, if (allowTools) tools else emptyList(), maxTokens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                return ModelOutcome.Fail(e.userMessage(endpoint.mode == AiDefaults.MODE_AGENT))
            } catch (e: Exception) {
                return ModelOutcome.Fail("生成回复时出了点问题，请点重试")
            }
            if (reply.toolCalls.isEmpty()) {
                if (reply.content.isBlank()) return ModelOutcome.Fail("模型没有返回内容")
                return ModelOutcome.Ok(reply.content)
            }
            if (!allowTools || mcpCtx == null) {
                return if (reply.content.isNotBlank()) {
                    ModelOutcome.Ok(reply.content)
                } else {
                    ModelOutcome.Fail("模型没有返回内容")
                }
            }
            messages += ChatMessage(role = "assistant", content = reply.content, toolCalls = reply.toolCalls)
            for (call in reply.toolCalls) {
                val result = executeToolCall(mcpCtx, call)
                messages += ChatMessage(role = "tool", content = result, toolCallId = call.id)
            }
            // 工具调出来的图片（view_chat_image / read_file 看图）附成一条图片消息，下一轮模型就能真正看到画面
            val toolImages = mcpCtx.images.toList()
            mcpCtx.images.clear()
            if (toolImages.isNotEmpty()) {
                messages += ChatMessage(
                    role = "user",
                    content = "（以下是工具调出来的图片内容，请直接看图后继续）",
                    images = toolImages.take(MAX_TOOL_IMAGES),
                )
            }
            round++
        }
    }

    private suspend fun executeToolCall(ctx: McpContext, call: AiToolCall): String {
        val mapped = McpRegistry.parseFunctionName(call.name)
            ?: return McpResult.error("未知工具：${call.name}")
        val (serverId, toolName) = mapped
        val spec = McpRegistry.findTool(serverId, toolName)
            ?: return McpResult.error("未知工具：${call.name}")
        val enabled = runCatching { isServerEnabled(ctx.aiMember.id, serverId) }.getOrDefault(false)
        if (!enabled) return McpResult.error("应用「$serverId」未启用")
        val args = try {
            McpArgs.parse(call.arguments)
        } catch (e: Exception) {
            val result = McpResult.error(e.message ?: "工具参数不合法")
            runCatching { logMcpCall(ctx.aiMember.id, serverId, toolName, call.arguments, result) }
            return result
        }
        val result = try {
            spec.execute(ctx, args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            McpResult.error("工具执行失败：${e.message ?: "未知错误"}")
        }
        runCatching { logMcpCall(ctx.aiMember.id, serverId, toolName, call.arguments, result) }
        return result
    }

    private suspend fun logMcpCall(aiId: Long, serverId: String, toolName: String, argsRaw: String, resultRaw: String) {
        mcpLogDao.insert(
            AiMcpLog(
                aiMemberId = aiId,
                serverId = serverId,
                toolName = toolName,
                argsSummary = McpArgs.summarize(argsRaw, 120),
                resultSummary = McpArgs.summarize(resultRaw, 160),
                createdAt = System.currentTimeMillis(),
            ),
        )
        mcpLogDao.prune(aiId, 200)
    }

    private suspend fun isServerEnabled(aiMemberId: Long, serverId: String): Boolean =
        mcpSettingDao.byKey(aiMemberId, serverId)?.enabled ?: true

    private suspend fun enabledServerIds(aiMemberId: Long): Set<String> {
        val rows = runCatching { mcpSettingDao.allForAi(aiMemberId) }.getOrNull().orEmpty()
            .associate { it.serverId to it.enabled }
        return McpRegistry.servers.map { it.id }.filter { rows[it] ?: true }.toSet()
    }

    private fun isVisionAttachment(kind: String): Boolean =
        kind == Message.KIND_IMAGE || kind == Message.KIND_STICKER || kind == Message.KIND_VIDEO

    /** 上下文里所有人类发来的图片、表情、视频（视频只取首帧）都带上，不再限制张数。 */
    private fun selectVisionRefs(messages: List<ContextMessage>): Set<String> {
        val selected = LinkedHashSet<String>()
        for (m in messages) {
            if (m.role != "user") continue
            m.attachments.forEach { att ->
                if (isVisionAttachment(att.kind)) selected += att.ref
            }
        }
        return selected
    }

    private fun encodeAttachment(att: ContextAttachment, store: MemberStore): String? {
        if (att.kind == Message.KIND_STICKER && att.builtinId != null) {
            val builtin = builtinSticker(att.builtinId) ?: return null
            return AiVision.encodeBuiltin(builtin)
        }
        val media = att.media ?: return null
        val file = store.mediaFile(media)
        if (att.kind == Message.KIND_VIDEO) return AiVision.firstFrame(file)
        return AiVision.encodeFile(file)
    }

    private suspend fun buildVisionMessages(
        context: BuiltChatContext,
        worldStore: MemberStore,
        visionAllowed: Boolean,
    ): List<ChatMessage> = withContext(Dispatchers.IO) {
        val selected = if (visionAllowed) selectVisionRefs(context.messages) else emptySet()
        val cache = HashMap<String, String?>()
        context.messages.map { msg ->
            var text = msg.text
            val images = if (msg.role == "user" && selected.isNotEmpty()) {
                val wanted = msg.attachments.filter { it.ref in selected && isVisionAttachment(it.kind) }
                val failed = ArrayList<String>()
                val encoded = wanted.mapNotNull { att ->
                    val data = if (cache.containsKey(att.ref)) {
                        cache[att.ref]
                    } else {
                        val value = encodeAttachment(att, worldStore)
                        cache[att.ref] = value
                        value
                    }
                    if (data == null) {
                        failed += att.ref
                        null
                    } else {
                        data
                    }
                }
                if (failed.isNotEmpty()) {
                    text = text + "\n（系统提示：${failed.joinToString("、") { "#$it" }} 的图片没能加载出来，你看不到画面内容，不要假装看到了。）"
                }
                encoded
            } else {
                emptyList()
            }
            ChatMessage(role = msg.role, content = text, images = images)
        }
    }

    private fun buildMcpContext(
        aiMember: Member,
        worldOwner: Member,
        aiStore: MemberStore,
        worldStore: MemberStore,
        conversationId: Long?,
        groupId: Long?,
        refs: Map<String, ContextAttachment>,
    ): McpContext {
        val mapped = LinkedHashMap<String, RefFile>()
        for ((ref, att) in refs) {
            if (att.kind == Message.KIND_STICKER && att.builtinId != null) {
                val builtin = builtinSticker(att.builtinId) ?: continue
                val file = AiVision.ensureBuiltinFile(builtin, vault.aiRefsCacheDir())
                if (file != null) mapped[ref] = RefFile(ref, file, builtin.name, att.kind, att.builtinId)
            } else {
                val media = att.media ?: continue
                mapped[ref] = RefFile(ref, worldStore.mediaFile(media), att.name, att.kind)
            }
        }
        return McpContext(
            aiMember = aiMember,
            worldOwner = worldOwner,
            aiStore = aiStore,
            worldStore = worldStore,
            conversationId = conversationId,
            groupId = groupId,
            refs = mapped,
            workspaceRoot = vault.aiWorkspaceRoot(aiMember.id),
        )
    }

    /**
     * 把模型输出整理成最终气泡：解析 [表情:ref] 标记，表情最多 1 个、无效 ref 忽略；
     * 文字仍走原有的 markdown 清理、分段、错别字与引用逻辑。
     */
    private suspend fun buildReplyBubbles(
        raw: String,
        profile: AiProfile,
        outside: Boolean,
        allowEmoji: Boolean,
        random: Random,
        quoteText: String,
        maxBubblesOverride: Int?,
        aiStore: MemberStore,
    ): List<ReplyBubble> {
        val maxBubbles = maxBubblesOverride ?: AiRules.maxBubbles(profile.replyLength, outside)
        val parts = StickerMarkers.extract(raw)
        val hasStickerMarker = parts.any { it is StickerPart.Sticker }
        if (!hasStickerMarker) {
            var bubbles = AiRules.splitBubbles(raw, profile.replyLength, allowEmoji, outside)
            if (maxBubblesOverride != null && bubbles.size > maxBubbles) bubbles = bubbles.take(maxBubbles)
            if (bubbles.isEmpty()) return emptyList()
            return bubbles.mapIndexed { index, text ->
                val typo = AiRules.applyTypos(text, profile.typoLevel, random)
                ReplyBubble(text = typo.ifBlank { text }, quote = if (index == 0) quoteText else "")
            }.filter { it.text.isNotBlank() }
        }
        data class Item(val bubble: ReplyBubble, val sticker: Boolean)
        val flat = ArrayList<Item>()
        var stickerUsed = false
        for (part in parts) {
            when (part) {
                is StickerPart.Text -> {
                    AiRules.splitBubbles(part.text, profile.replyLength, allowEmoji, outside).forEach { piece ->
                        flat += Item(ReplyBubble(text = piece), sticker = false)
                    }
                }
                is StickerPart.Sticker -> {
                    if (stickerUsed) continue
                    val builtin = StickerMarkers.resolveBuiltin(part.ref)
                    if (builtin != null) {
                        stickerUsed = true
                        flat += Item(ReplyBubble(text = "", stickerBuiltinId = builtin.id), sticker = true)
                    } else {
                        val id = StickerMarkers.customId(part.ref)
                        if (id != null) {
                            val sticker = runCatching { aiStore.stickerById(id) }.getOrNull()
                            if (sticker != null && aiStore.stickerFile(sticker.file).isFile) {
                                stickerUsed = true
                                flat += Item(ReplyBubble(text = "", stickerId = sticker.id), sticker = true)
                            }
                        }
                    }
                }
            }
        }
        if (flat.isEmpty()) return emptyList()
        val stickerCount = flat.count { it.sticker }
        val maxText = (maxBubbles - stickerCount).coerceAtLeast(1)
        val textIndices = flat.indices.filter { !flat[it].sticker }
        if (textIndices.size > maxText) {
            val keepIdx = textIndices[maxText - 1]
            val merged = textIndices.drop(maxText - 1).joinToString(" ") { flat[it].bubble.text }
            val tailStickers = flat.drop(keepIdx + 1).filter { it.sticker }
            while (flat.size > keepIdx) flat.removeAt(flat.size - 1)
            flat += Item(ReplyBubble(text = merged), sticker = false)
            flat += tailStickers
        }
        val out = ArrayList<ReplyBubble>()
        var quoteAssigned = false
        for (item in flat) {
            if (item.sticker) {
                val quote = if (!quoteAssigned) quoteText else ""
                quoteAssigned = true
                out += item.bubble.copy(quote = quote)
            } else {
                val text = item.bubble.text
                if (text.isBlank()) continue
                val typo = AiRules.applyTypos(text, profile.typoLevel, random).ifBlank { text }
                val quote = if (!quoteAssigned) quoteText else ""
                quoteAssigned = true
                out += ReplyBubble(text = typo, quote = quote)
            }
        }
        return out
    }

    /** @return 成功发出的气泡文字；null 表示中止/失败。 */
    private suspend fun sendBubbles(
        key: RoundKey,
        rowId: Long,
        plan: List<ReplyBubble>,
        startIndex: Int,
        elapsedForFirst: Long,
    ): List<String>? {
        var index = startIndex.coerceAtLeast(0)
        val random = Random()
        val sent = mutableListOf<String>()
        while (index < plan.size) {
            val bubble = plan[index]
            if (bubble.text.isBlank() && !bubble.isSticker) {
                index++
                pendingDao.setSentCount(rowId, index)
                continue
            }
            val row = pendingDao.byId(rowId) ?: return null
            if (row.status != AiPendingRound.STATUS_PENDING) return null
            val aiNow = vault.memberDao.byId(key.aiId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            val humanNow = vault.memberDao.byId(key.humanId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            if (!aiNow.isAi) {
                pendingDao.deleteById(rowId)
                return null
            }
            val store = vault.openWorld(humanNow)
            val conv = store.conversation(key.convId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            val contact = store.contact(conv.contactId)
            if (contact?.memberId != key.aiId || store.message(row.lastHumanMessageId) == null) {
                pendingDao.deleteById(rowId)
                return null
            }
            val profile = profileDao.byMemberId(key.aiId) ?: ensureProfile(key.aiId)
            val outside = !AiRules.isWithinActiveHours(ZonedDateTime.now().toLocalTime(), profile.activeStart, profile.activeEnd)
            val wait = if (bubble.isSticker) {
                if (index == 0) 300L else AiRules.bubbleGapMs(profile.typingSpeed, outside, random) + 300L
            } else if (index == 0) {
                AiRules.firstBubbleDelayMs(bubble.text, profile.typingSpeed, outside, elapsedForFirst)
            } else {
                AiRules.bubbleGapMs(profile.typingSpeed, outside, random) +
                    AiRules.typingDelayMs(bubble.text, profile.typingSpeed, outside)
            }
            if (wait > 0) delay(wait)

            if (pendingDao.byId(rowId) == null) return null
            val aiFresh = vault.memberDao.byId(key.aiId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            val humanFresh = vault.memberDao.byId(key.humanId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            if (!aiFresh.isAi) {
                pendingDao.deleteById(rowId)
                return null
            }
            val freshStore = vault.openWorld(humanFresh)
            val freshConv = freshStore.conversation(key.convId) ?: run {
                pendingDao.deleteById(rowId)
                return null
            }
            val freshContact = freshStore.contact(freshConv.contactId)
            if (freshContact?.memberId != key.aiId || freshStore.message(row.lastHumanMessageId) == null) {
                pendingDao.deleteById(rowId)
                return null
            }
            val createdAt = System.currentTimeMillis()
            val unread = !vault.isViewingConversation(key.humanId, key.convId)
            val content: Content = if (bubble.isSticker) {
                val builtinId = bubble.stickerBuiltinId
                if (builtinId != null) {
                    Content.Sticker(builtinId = builtinId)
                } else {
                    val stickerId = bubble.stickerId
                    val aiWorldStore = vault.openWorld(aiFresh)
                    val sticker = stickerId?.let { runCatching { aiWorldStore.stickerById(it) }.getOrNull() }
                    val source = sticker?.let { aiWorldStore.stickerFile(it.file) }
                    if (sticker == null || source == null || !source.isFile) {
                        // 表情被删掉了：跳过这一条，不影响文字
                        index++
                        pendingDao.setSentCount(rowId, index)
                        continue
                    }
                    val ext = source.extension.lowercase().ifEmpty { "jpg" }
                    val targetName = "${java.util.UUID.randomUUID()}.$ext"
                    val target = freshStore.stickerFile(targetName)
                    target.parentFile?.mkdirs()
                    runCatching { source.copyTo(target, overwrite = true) }.getOrNull()
                        ?: run {
                            index++
                            pendingDao.setSentCount(rowId, index)
                            continue
                        }
                    Content.Sticker(file = target)
                }
            } else {
                Content.Text(bubble.text)
            }
            val inserted = try {
                freshStore.insert(
                    conversationId = key.convId,
                    senderContactId = freshContact.id,
                    content = content,
                    createdAt = createdAt,
                    unread = unread,
                    quoteText = bubble.quote,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pendingDao.markFailed(rowId, "写入回复失败，请点重试")
                return null
            }
            runCatching { vault.mirrorMessageFrom(humanFresh, freshStore, inserted) }
                .onFailure { Log.w(TAG, "mirror ai reply failed", it) }
            sent += if (bubble.isSticker) "[表情]" else bubble.text
            index++
            pendingDao.setSentCount(rowId, index)
        }
        return sent
    }

    private fun encodePlan(bubbles: List<ReplyBubble>): String {
        val arr = JSONArray()
        bubbles.forEach { bubble ->
            arr.put(JSONObject().apply {
                put("text", bubble.text)
                put("quote", bubble.quote)
                bubble.stickerBuiltinId?.let { put("stickerBuiltin", it) }
                bubble.stickerId?.let { put("stickerId", it) }
            })
        }
        return arr.toString()
    }

    private fun decodePlan(json: String): List<ReplyBubble> = try {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = obj.optString("text")
            val builtin = obj.optString("stickerBuiltin").ifBlank { null }
            val stickerId = if (obj.has("stickerId")) obj.optLong("stickerId").takeIf { it > 0L } else null
            if (text.isBlank() && builtin == null && stickerId == null) {
                null
            } else {
                ReplyBubble(text = text, quote = obj.optString("quote"), stickerBuiltinId = builtin, stickerId = stickerId)
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun normalizeMode(mode: String): String =
        if (mode == AiDefaults.MODE_AGENT) AiDefaults.MODE_AGENT else AiDefaults.MODE_CHAT

    /* ------------------------------------------------------------------ 关系状态 */

    private suspend fun getState(aiId: Long, humanId: Long): AiRelationState =
        relationDao.byKey(aiId, humanId) ?: AiRelationState(aiMemberId = aiId, humanMemberId = humanId)

    private suspend fun updateState(
        aiId: Long,
        humanId: Long,
        now: Long,
        transform: (AiRelationState) -> AiRelationState,
    ): AiRelationState = vault.systemDb.withTransaction {
        val existing = relationDao.byKey(aiId, humanId) ?: AiRelationState(aiMemberId = aiId, humanMemberId = humanId)
        val next = transform(existing).copy(updatedAt = now)
        relationDao.upsert(next)
        next
    }

    /* ------------------------------------------------------------------ 记忆 */

    fun observeMemories(aiMemberId: Long): Flow<List<AiMemory>> = memoryDao.observeForAi(aiMemberId)

    fun observeMemory(aiMemberId: Long, humanMemberId: Long): Flow<AiMemory?> =
        memoryDao.observeOne(aiMemberId, humanMemberId)

    suspend fun loadMemory(aiMemberId: Long, humanMemberId: Long): AiMemory? =
        withContext(Dispatchers.IO) { memoryDao.byKey(aiMemberId, humanMemberId) }

    suspend fun saveMemory(aiMemberId: Long, humanMemberId: Long, profile: String, summary: String): Boolean =
        withContext(Dispatchers.IO) {
            val ai = vault.memberDao.byId(aiMemberId) ?: return@withContext false
            val human = vault.memberDao.byId(humanMemberId) ?: return@withContext false
            if (!ai.isAi || human.isAi) return@withContext false
            val now = System.currentTimeMillis()
            memoryDao.upsert(
                AiMemory(
                    aiMemberId = aiMemberId,
                    humanMemberId = humanMemberId,
                    profile = MemoryRules.truncateProfile(profile),
                    summary = MemoryRules.truncateSummary(summary),
                    updatedAt = now,
                ),
            )
            true
        }

    suspend fun clearMemory(aiMemberId: Long, humanMemberId: Long) = withContext(Dispatchers.IO) {
        memoryDao.deleteOne(aiMemberId, humanMemberId)
        val state = relationDao.byKey(aiMemberId, humanMemberId)
        if (state != null) relationDao.upsert(state.copy(agreements = "", updatedAt = System.currentTimeMillis()))
    }

    suspend fun clearAllMemories(aiMemberId: Long) = withContext(Dispatchers.IO) {
        memoryDao.deleteAllForAi(aiMemberId)
        relationDao.allForAi(aiMemberId).forEach { state ->
            runCatching { relationDao.upsert(state.copy(agreements = "", updatedAt = System.currentTimeMillis())) }
        }
    }

    /** 离开聊天页 / 退到后台 / 每 10 轮时静默整理画像与共同记忆摘要；失败不影响聊天。 */
    suspend fun onConversationLeft(memberId: Long, conversationId: Long) {
        runCatching {
            val me = vault.memberDao.byId(memberId) ?: return
            val store = vault.openWorld(me)
            val conv = store.conversation(conversationId) ?: return
            val contact = store.contact(conv.contactId) ?: return
            val peerId = contact.memberId ?: return
            val peer = vault.memberDao.byId(peerId) ?: return
            val (aiId, humanId) = when {
                me.isAi && !peer.isAi -> me.id to peer.id
                !me.isAi && peer.isAi -> peer.id to me.id
                else -> return
            }
            scheduleMemoryUpdate(aiId, humanId, force = false)
        }.onFailure { Log.w(TAG, "onConversationLeft failed", it) }
    }

    private fun scheduleMemoryUpdate(aiId: Long, humanId: Long, force: Boolean) {
        val key = "mem:$aiId:$humanId"
        synchronized(backgroundJobsLock) { if (!backgroundJobs.add(key)) return }
        scope.launch {
            try {
                runMemoryUpdate(aiId, humanId, force)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "memory update failed", e)
            } finally {
                synchronized(backgroundJobsLock) { backgroundJobs.remove(key) }
            }
        }
    }

    private suspend fun runMemoryUpdate(aiId: Long, humanId: Long, force: Boolean) {
        val ai = vault.memberDao.byId(aiId) ?: return
        val human = vault.memberDao.byId(humanId) ?: return
        if (!ai.isAi || human.isAi) return
        val profile = profileDao.byMemberId(aiId) ?: ensureProfile(aiId)
        if (!profile.autoMemory && !force) return
        val humanStore = vault.openWorld(human)
        val contact = humanStore.contactByMemberId(aiId) ?: return
        val convId = humanStore.conversationByContact(contact.id)?.id ?: return
        val history = humanStore.allMessages(convId)
        val latestAt = history.filter { it.status == Message.STATUS_SENT }.maxOfOrNull { it.createdAt } ?: return
        val state = getState(aiId, humanId)
        if (!force && latestAt <= state.lastMemoryAt) return
        val transcript = AiPrompt.transcript(history, contact.id, human.name, ai.name)
        if (transcript.isBlank()) return
        val old = memoryDao.byKey(aiId, humanId) ?: AiMemory(aiMemberId = aiId, humanMemberId = humanId)
        val endpoint = resolveEndpoint(aiId) ?: return
        val now = System.currentTimeMillis()
        // 记下这次整理时间并清空轮数，失败也不反复打扰
        relationDao.upsert(state.copy(roundsSinceMemory = 0, lastMemoryAt = now, updatedAt = now))
        val messages = AiPrompt.buildMemoryUpdateMessages(ai, human, old.profile, old.summary, transcript)
        val raw = try {
            AiClient.chat(endpoint, messages, maxTokens = 900, timeoutOverrideMs = 45_000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "memory model call failed: ${e.message}")
            return
        }
        val update = MemoryRules.parseUpdate(raw, old.profile, old.summary) ?: return
        if (update.profile == old.profile && update.summary == old.summary) return
        memoryDao.upsert(
            AiMemory(
                aiMemberId = aiId,
                humanMemberId = humanId,
                profile = update.profile,
                summary = update.summary,
                updatedAt = now,
            ),
        )
        val agreements = ProactiveRules.extractAgreements(
            update.profile + "\n" + update.summary,
            AffectionRules.dateOf(now),
        )
        val fresh = getState(aiId, humanId)
        relationDao.upsert(fresh.copy(agreements = ProactiveRules.encodeAgreements(agreements), updatedAt = now))
    }

    /* ------------------------------------------------------------------ 表达学习 */

    fun observeExpressions(aiMemberId: Long): Flow<List<AiExpression>> = expressionDao.observeForAi(aiMemberId)

    suspend fun addExpression(aiMemberId: Long, humanMemberId: Long, situation: String, expression: String): Boolean =
        withContext(Dispatchers.IO) {
            val ai = vault.memberDao.byId(aiMemberId) ?: return@withContext false
            val human = vault.memberDao.byId(humanMemberId) ?: return@withContext false
            if (!ai.isAi || human.isAi) return@withContext false
            val pair = ExpressionRules.normalizeManual(situation, expression) ?: return@withContext false
            expressionDao.insert(
                AiExpression(
                    aiMemberId = aiMemberId,
                    humanMemberId = humanMemberId,
                    situation = pair.first,
                    expression = pair.second,
                    source = AiExpression.SOURCE_MANUAL,
                    createdAt = System.currentTimeMillis(),
                ),
            ) > 0L
        }

    suspend fun deleteExpression(id: Long) = withContext(Dispatchers.IO) {
        expressionDao.deleteById(id)
    }

    private fun scheduleExpressionLearn(aiId: Long, humanId: Long) {
        val key = "expr:$aiId:$humanId"
        synchronized(backgroundJobsLock) { if (!backgroundJobs.add(key)) return }
        scope.launch {
            try {
                runExpressionLearn(aiId, humanId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "expression learn failed", e)
            } finally {
                synchronized(backgroundJobsLock) { backgroundJobs.remove(key) }
            }
        }
    }

    private suspend fun runExpressionLearn(aiId: Long, humanId: Long) {
        val ai = vault.memberDao.byId(aiId) ?: return
        val human = vault.memberDao.byId(humanId) ?: return
        if (!ai.isAi || human.isAi) return
        val profile = profileDao.byMemberId(aiId) ?: ensureProfile(aiId)
        if (!profile.learnExpressions) return
        val humanStore = vault.openWorld(human)
        val contact = humanStore.contactByMemberId(aiId) ?: return
        val convId = humanStore.conversationByContact(contact.id)?.id ?: return
        val history = humanStore.allMessages(convId)
        val transcript = AiPrompt.transcript(history, contact.id, human.name, ai.name)
        if (transcript.isBlank()) return
        val endpoint = resolveEndpoint(aiId) ?: return
        val raw = try {
            AiClient.chat(endpoint, AiPrompt.buildExpressionLearnMessages(ai, human, transcript), maxTokens = 300, timeoutOverrideMs = 30_000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "expression model call failed: ${e.message}")
            return
        }
        val learned = ExpressionRules.parseLearned(raw)
        if (learned.isEmpty()) return
        val existing = expressionDao.allForPair(aiId, humanId)
        var added = 0
        val now = System.currentTimeMillis()
        for ((situation, expression) in learned) {
            if (added >= ExpressionRules.MAX_NEW_PER_LEARN) break
            if (existing.any { it.situation == situation && it.expression == expression }) continue
            expressionDao.insert(
                AiExpression(
                    aiMemberId = aiId,
                    humanMemberId = humanId,
                    situation = situation,
                    expression = expression,
                    source = AiExpression.SOURCE_LEARNED,
                    createdAt = now + added,
                ),
            )
            added++
        }
    }

    /* ------------------------------------------------------------------ 好感度 */

    fun observeAffection(aiMemberId: Long, humanMemberId: Long): Flow<AiAffection?> =
        affectionDao.observeOne(aiMemberId, humanMemberId).map { row -> row?.let { decayedView(it) } }

    fun observeAllAffection(aiMemberId: Long): Flow<List<AiAffection>> =
        affectionDao.observeForAi(aiMemberId).map { list -> list.map { decayedView(it) } }

    fun observeAffectionLogs(aiMemberId: Long, humanMemberId: Long): Flow<List<AiAffectionLog>> =
        affectionDao.observeLogs(aiMemberId, humanMemberId, 20)

    private fun decayedView(row: AiAffection): AiAffection {
        val score = AffectionRules.decayedScore(row.score, row.lastChatAt, row.lastDecayDay, LocalDate.now())
        return if (score != row.score) row.copy(score = score) else row
    }

    suspend fun applyDecay(aiMemberId: Long, humanMemberId: Long, now: Long = System.currentTimeMillis()) {
        runCatching {
            val row = affectionDao.byKey(aiMemberId, humanMemberId) ?: return
            applyDecayRow(row, now)
        }
    }

    private suspend fun applyDecayRow(row: AiAffection, now: Long) {
        if (row.lastChatAt <= 0L) return
        val zone = ZoneId.systemDefault()
        val today = AffectionRules.dateOf(now, zone)
        val result = AffectionRules.applyDecay(
            row.score,
            AffectionRules.dateOf(row.lastChatAt, zone),
            AffectionRules.parseDay(row.lastDecayDay),
            today,
        )
        if (result.score == row.score && result.lastDecayDay == row.lastDecayDay) return
        vault.systemDb.withTransaction {
            affectionDao.upsert(row.copy(score = result.score, lastDecayDay = result.lastDecayDay, updatedAt = now))
            if (result.delta != 0.0) {
                affectionDao.insertLog(
                    AiAffectionLog(
                        aiMemberId = row.aiMemberId,
                        humanMemberId = row.humanMemberId,
                        delta = result.delta,
                        reason = "好几天没聊了",
                        createdAt = now,
                    ),
                )
                affectionDao.pruneLogs(row.aiMemberId, row.humanMemberId, 20)
            }
        }
    }

    private suspend fun applyAllDecay(now: Long) {
        affectionDao.all().forEach { row -> runCatching { applyDecayRow(row, now) } }
    }

    private suspend fun gainAffection(aiId: Long, humanId: Long, amount: Double, reason: String, now: Long, day: String) {
        vault.systemDb.withTransaction {
            val existing = affectionDao.byKey(aiId, humanId)
                ?: AiAffection(aiMemberId = aiId, humanMemberId = humanId, updatedAt = now)
            val result = AffectionRules.applyGain(existing.score, existing.todayGain, existing.lastGainDay, amount, day)
            if (result.delta > 0.0) {
                affectionDao.upsert(
                    existing.copy(
                        score = result.score,
                        todayGain = result.todayGain,
                        lastGainDay = day,
                        updatedAt = now,
                    ),
                )
                affectionDao.insertLog(
                    AiAffectionLog(
                        aiMemberId = aiId,
                        humanMemberId = humanId,
                        delta = result.delta,
                        reason = reason,
                        createdAt = now,
                    ),
                )
                affectionDao.pruneLogs(aiId, humanId, 20)
            }
        }
    }

    /** 重置单个关系：回到 30 并清空变化记录与每日计数。 */
    suspend fun resetAffection(aiMemberId: Long, humanMemberId: Long) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        vault.systemDb.withTransaction {
            affectionDao.upsert(
                AiAffection(
                    aiMemberId = aiMemberId,
                    humanMemberId = humanMemberId,
                    score = AffectionRules.INITIAL_SCORE,
                    lastChatAt = 0L,
                    lastGainDay = "",
                    todayGain = 0.0,
                    lastDecayDay = "",
                    updatedAt = now,
                ),
            )
            affectionDao.deleteLogs(aiMemberId, humanMemberId)
            val state = relationDao.byKey(aiMemberId, humanMemberId)
            if (state != null) {
                relationDao.upsert(
                    state.copy(
                        lastFirstChatDay = "",
                        roundDay = "",
                        roundCount = 0,
                        lastCountedHumanMessageId = 0L,
                        proactiveReplyDay = "",
                        groupCallDay = "",
                        awaitingReply = false,
                        unansweredStreak = 0,
                        updatedAt = now,
                    ),
                )
            }
        }
    }

    /** 人类在私聊里发来一条消息：当天首次聊天 +1、回复主动消息 +2、停止衰减、累计表达学习。 */
    private suspend fun onPrivateHumanMessage(aiId: Long, humanId: Long, now: Long) {
        val day = ProactiveRules.dateKey(now)
        val profile = profileDao.byMemberId(aiId) ?: ensureProfile(aiId)
        val state = getState(aiId, humanId)
        val firstChat = state.lastFirstChatDay != day
        val wasAwaiting = state.awaitingReply
        val proactiveReplyToday = wasAwaiting && state.proactiveReplyDay != day
        val learnCount = state.humanMessagesSinceLearn + 1
        updateState(aiId, humanId, now) { s ->
            s.copy(
                lastFirstChatDay = if (firstChat) day else s.lastFirstChatDay,
                awaitingReply = if (wasAwaiting) false else s.awaitingReply,
                unansweredStreak = if (wasAwaiting) 0 else s.unansweredStreak,
                proactiveReplyDay = if (proactiveReplyToday) day else s.proactiveReplyDay,
                humanMessagesSinceLearn = learnCount,
            )
        }
        vault.systemDb.withTransaction {
            val row = affectionDao.byKey(aiId, humanId)
                ?: AiAffection(aiMemberId = aiId, humanMemberId = humanId, updatedAt = now)
            affectionDao.upsert(row.copy(lastChatAt = now, lastDecayDay = "", updatedAt = now))
        }
        if (firstChat) gainAffection(aiId, humanId, AffectionRules.FIRST_CHAT_GAIN, "今天第一次聊天 +1", now, day)
        if (proactiveReplyToday) {
            gainAffection(aiId, humanId, AffectionRules.PROACTIVE_REPLY_GAIN, "回复了你的主动消息 +2", now, day)
        }
        if (learnCount >= ExpressionRules.LEARN_EVERY_MESSAGES && profile.learnExpressions) {
            updateState(aiId, humanId, now) { it.copy(humanMessagesSinceLearn = 0) }
            scheduleExpressionLearn(aiId, humanId)
        }
    }

    /** 一轮私聊回复成功发完后：累计轮数（每 5 轮 +1）、记录记忆更新轮数、必要时发系统通知。 */
    private suspend fun onReplyRoundCompleted(aiId: Long, humanId: Long, humanMessageId: Long, sentTexts: List<String>) {
        val now = System.currentTimeMillis()
        val day = ProactiveRules.dateKey(now)
        val state = getState(aiId, humanId)
        val sameDay = state.roundDay == day
        val currentCount = if (sameDay) state.roundCount else 0
        val alreadyCounted = humanMessageId > 0L && state.lastCountedHumanMessageId == humanMessageId
        var shouldRoundGain = false
        var memoryRounds = state.roundsSinceMemory
        if (!alreadyCounted) {
            val nextCount = currentCount + 1
            shouldRoundGain = AffectionRules.shouldRoundGain(nextCount)
            memoryRounds += 1
            updateState(aiId, humanId, now) {
                it.copy(
                    roundDay = day,
                    roundCount = nextCount,
                    lastCountedHumanMessageId = humanMessageId,
                    roundsSinceMemory = memoryRounds,
                )
            }
        }
        if (shouldRoundGain) gainAffection(aiId, humanId, 1.0, "聊满 5 轮 +1", now, day)
        val profile = profileDao.byMemberId(aiId) ?: ensureProfile(aiId)
        if (profile.autoMemory && memoryRounds >= MEMORY_ROUNDS) {
            scheduleMemoryUpdate(aiId, humanId, force = false)
        }
        if (sentTexts.isNotEmpty()) {
            notifyAiMessageIfBackground(humanId, aiId, sentTexts.joinToString(" "))
        }
    }

    /** 群聊里被叫到并回复成功：当天首次 +1。 */
    private suspend fun onGroupAiReplied(aiId: Long, humanId: Long, now: Long) {
        val day = ProactiveRules.dateKey(now)
        val state = getState(aiId, humanId)
        if (state.groupCallDay == day) return
        updateState(aiId, humanId, now) { it.copy(groupCallDay = day) }
        gainAffection(aiId, humanId, AffectionRules.GROUP_CALL_GAIN, "群聊里叫到你 +1", now, day)
    }

    /* ------------------------------------------------------------------ 主动陪伴 */

    private suspend fun triggerProactive(
        ai: Member,
        human: Member,
        profile: AiProfile,
        reason: String,
        topic: String?,
        triggerKey: String,
        now: Long,
        manual: Boolean,
    ): Boolean {
        if (!manual && !profile.proactiveEnabled) return false
        val generated = generateProactiveBubbles(ai, human, profile, now, reason, topic, scheduled = false) ?: return false
        val sent = deliverPrivateBubbles(ai, human, generated.first, generated.second) ?: return false
        if (sent.isEmpty()) return false
        val state = getState(ai.id, human.id)
        val day = ProactiveRules.dateKey(now)
        val todayCount = if (state.proactiveDay == day) state.proactiveTodayCount else 0
        val streak = if (state.awaitingReply) state.unansweredStreak + 1 else 1
        val triggers = if (triggerKey.isNotBlank()) ProactiveRules.recordTrigger(state.recentTriggers, triggerKey, now) else state.recentTriggers
        updateState(ai.id, human.id, now) {
            it.copy(
                lastProactiveAt = now,
                proactiveDay = day,
                proactiveTodayCount = todayCount + 1,
                unansweredStreak = streak,
                awaitingReply = true,
                recentTriggers = triggers,
            )
        }
        return true
    }

    /** 「立即试发一条主动消息」：真实走完整链路写进双方会话（不受活跃时段/上限约束，仍会记录状态）。 */
    suspend fun sendTestProactive(aiMemberId: Long, humanMemberId: Long): Result<Unit> = runCatching {
        val ai = vault.memberDao.byId(aiMemberId) ?: error("找不到这位 AI 成员")
        val human = vault.memberDao.byId(humanMemberId) ?: error("找不到这位成员")
        if (!ai.isAi || human.isAi) error("只能由 AI 发给人类成员")
        val profile = profileDao.byMemberId(aiMemberId) ?: ensureProfile(aiMemberId)
        val ok = triggerProactive(
            ai = ai,
            human = human,
            profile = profile,
            reason = "手动试发一条主动消息",
            topic = null,
            triggerKey = "manual:${System.currentTimeMillis()}",
            now = System.currentTimeMillis(),
            manual = true,
        )
        if (!ok) error("没发出去，请检查模型服务配置")
    }

    private suspend fun generateProactiveBubbles(
        ai: Member,
        human: Member,
        profile: AiProfile,
        nowMillis: Long,
        reason: String,
        topic: String?,
        scheduled: Boolean,
    ): Pair<List<String>, Long>? {
        val endpoint = resolveEndpoint(ai.id) ?: return null
        val memory = memoryDao.byKey(ai.id, human.id)
        val affection = affectionDao.byKey(ai.id, human.id)
        val state = getState(ai.id, human.id)
        val expressions = expressionDao.allForPair(ai.id, human.id)
        val random = Random()
        val expression = ExpressionRules.pick(expressions, state.lastExpressionId, random)
        val now = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault())
        val outside = !AiRules.isWithinActiveHours(now.toLocalTime(), profile.activeStart, profile.activeEnd)
        val messages = AiPrompt.buildProactiveMessages(
            profile = profile,
            aiMember = ai,
            humanMember = human,
            now = now,
            outsideActiveHours = outside,
            memory = memory,
            expression = expression,
            affection = affection,
            reason = reason,
            topic = topic,
            scheduled = scheduled,
        )
        val started = System.currentTimeMillis()
        val raw = try {
            AiClient.chat(endpoint, messages, maxTokens = 300)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "proactive generation failed: ${e.message}")
            return null
        }
        val elapsed = System.currentTimeMillis() - started
        val allowEmoji = AiRules.personaAllowsEmoji(profile.persona)
        val rawBubbles = AiRules.splitBubbles(raw, profile.replyLength, allowEmoji, outside).take(2)
        if (rawBubbles.isEmpty()) return null
        val bubbles = rawBubbles.map {
            val typo = AiRules.applyTypos(it, profile.typoLevel, random)
            typo.ifBlank { it }
        }.filter { it.isNotBlank() }
        if (bubbles.isEmpty()) return null
        if (expression != null) {
            runCatching { updateState(ai.id, human.id, nowMillis) { it.copy(lastExpressionId = expression.id) } }
        }
        return bubbles to elapsed
    }

    /** 主动 / 定时消息的统一拟人发送层：分段延迟、写人类世界、镜像 AI 世界、未读与正在输入、后台通知。 */
    private suspend fun deliverPrivateBubbles(
        ai: Member,
        human: Member,
        plan: List<String>,
        elapsedForFirst: Long,
    ): List<String>? {
        if (plan.isEmpty()) return null
        val humanStore = vault.openWorld(human)
        val contact = humanStore.contactByMemberId(ai.id) ?: return null
        val convId = humanStore.conversationWith(contact.id)
        val profile = profileDao.byMemberId(ai.id) ?: ensureProfile(ai.id)
        val random = Random()
        val sent = mutableListOf<String>()
        vault.setAiTyping(human.id, convId, true)
        try {
            for ((index, text) in plan.withIndex()) {
                val aiFresh = vault.memberDao.byId(ai.id) ?: return null
                if (!aiFresh.isAi) return null
                val humanFresh = vault.memberDao.byId(human.id) ?: return null
                val store = vault.openWorld(humanFresh)
                val freshContact = store.contactByMemberId(aiFresh.id) ?: return null
                val freshConv = store.conversationWith(freshContact.id)
                val outside = !AiRules.isWithinActiveHours(ZonedDateTime.now().toLocalTime(), profile.activeStart, profile.activeEnd)
                val wait = if (index == 0) {
                    AiRules.firstBubbleDelayMs(text, profile.typingSpeed, outside, elapsedForFirst)
                } else {
                    AiRules.bubbleGapMs(profile.typingSpeed, outside, random) +
                        AiRules.typingDelayMs(text, profile.typingSpeed, outside)
                }
                if (wait > 0) delay(wait)
                val createdAt = System.currentTimeMillis()
                val unread = !vault.isViewingConversation(humanFresh.id, freshConv)
                val inserted = try {
                    store.insert(
                        conversationId = freshConv,
                        senderContactId = freshContact.id,
                        content = Content.Text(text),
                        createdAt = createdAt,
                        unread = unread,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "insert proactive message failed", e)
                    return null
                }
                runCatching { vault.mirrorMessageFrom(humanFresh, store, inserted) }
                    .onFailure { Log.w(TAG, "mirror proactive message failed", it) }
                sent += text
            }
        } finally {
            vault.setAiTyping(human.id, convId, false)
        }
        if (sent.isNotEmpty()) {
            notifyAiMessageIfBackground(human.id, ai.id, sent.joinToString(" "))
        }
        return sent
    }

    private suspend fun notifyAiMessageIfBackground(humanId: Long, aiId: Long, text: String) {
        runCatching {
            if (AppForeground.isForeground) return
            if (!vault.notifyAiMessageEnabled.value) return
            val context = vault.appContext()
            if (!NotificationHelper.hasPermission(context)) return
            val ai = vault.memberDao.byId(aiId) ?: return
            if (!ai.isAi) return
            val human = vault.memberDao.byId(humanId) ?: return
            if (human.isAi) return
            NotificationHelper.notifyAiMessage(context, aiId, humanId, ai.name, text)
        }.onFailure { Log.w(TAG, "notify ai message failed", it) }
    }

    /* ------------------------------------------------------------------ 定时消息 */

    fun observeScheduled(aiMemberId: Long): Flow<List<AiScheduledMessage>> = scheduleDao.observeForAi(aiMemberId)

    suspend fun saveScheduled(
        id: Long?,
        aiMemberId: Long,
        humanMemberId: Long,
        time: String,
        repeat: String,
        content: String,
        enabled: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanTime = AiRules.normalizeClock(time) ?: return@withContext false
        val ai = vault.memberDao.byId(aiMemberId) ?: return@withContext false
        val human = vault.memberDao.byId(humanMemberId) ?: return@withContext false
        if (!ai.isAi || human.isAi) return@withContext false
        val now = System.currentTimeMillis()
        val rep = if (repeat == ScheduleRules.REPEAT_DAILY) ScheduleRules.REPEAT_DAILY else ScheduleRules.REPEAT_ONCE
        val cleanContent = content.trim().take(200)
        if (id == null || id <= 0L) {
            val fireAt = if (rep == ScheduleRules.REPEAT_ONCE) ScheduleRules.nextOnceFireAt(now, cleanTime) ?: 0L else 0L
            scheduleDao.insert(
                AiScheduledMessage(
                    aiMemberId = aiMemberId,
                    humanMemberId = humanMemberId,
                    time = cleanTime,
                    repeat = rep,
                    content = cleanContent,
                    enabled = enabled,
                    status = ScheduleRules.STATUS_ACTIVE,
                    fireAt = fireAt,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            val existing = scheduleDao.byId(id) ?: return@withContext false
            val sameTimeRepeat = existing.repeat == rep && existing.time == cleanTime
            val fireAt = if (rep == ScheduleRules.REPEAT_ONCE) {
                if (existing.repeat == ScheduleRules.REPEAT_ONCE && existing.time == cleanTime &&
                    existing.status == ScheduleRules.STATUS_ACTIVE && existing.fireAt > now
                ) {
                    existing.fireAt
                } else {
                    ScheduleRules.nextOnceFireAt(now, cleanTime) ?: 0L
                }
            } else {
                0L
            }
            scheduleDao.update(
                existing.copy(
                    aiMemberId = aiMemberId,
                    humanMemberId = humanMemberId,
                    time = cleanTime,
                    repeat = rep,
                    content = cleanContent,
                    enabled = enabled,
                    status = ScheduleRules.STATUS_ACTIVE,
                    fireAt = fireAt,
                    lastHandledDay = if (sameTimeRepeat) existing.lastHandledDay else "",
                    pendingDueAt = if (sameTimeRepeat) existing.pendingDueAt else 0L,
                    updatedAt = now,
                ),
            )
        }
        runCatching { scheduleNextAlarm() }
        true
    }

    suspend fun setScheduledEnabled(id: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        val existing = scheduleDao.byId(id) ?: return@withContext
        scheduleDao.update(existing.copy(enabled = enabled, updatedAt = System.currentTimeMillis()))
        runCatching { scheduleNextAlarm() }
    }

    suspend fun deleteScheduled(id: Long) = withContext(Dispatchers.IO) {
        scheduleDao.deleteById(id)
        runCatching { scheduleNextAlarm() }
    }

    /* ------------------------------------------------------------------ 调度：tick / 闹钟 / 前后台 */

    suspend fun onAppReady() {
        runCatching { ensureBuiltinService() }
        runCatching { applyAllDecay(System.currentTimeMillis()) }
        runCatching { tick(System.currentTimeMillis()) }
        startTicker()
    }

    suspend fun onAppForeground() {
        runCatching { tick(System.currentTimeMillis()) }
    }

    suspend fun onAppBackground() {
        runCatching { triggerMemoryUpdatesForActiveWorld() }
        runCatching { tick(System.currentTimeMillis()) }
    }

    suspend fun onAlarmTick() {
        Log.i(TAG, "onAlarmTick phase=${vault.phase.value}")
        runCatching { tick(System.currentTimeMillis()) }
    }

    private fun startTicker() {
        synchronized(workersLock) {
            if (tickerStarted) return
            tickerStarted = true
        }
        scope.launch {
            while (isActive) {
                delay(TICK_INTERVAL_MS)
                runCatching {
                    if (vault.phase.value == Vault.Phase.Ready) tick(System.currentTimeMillis())
                }.onFailure { Log.w(TAG, "ticker tick failed", it) }
            }
        }
    }

    private suspend fun tick(now: Long) {
        if (vault.phase.value != Vault.Phase.Ready) return
        if (!tickLock.tryLock()) return
        try {
            runCatching { applyAllDecay(now) }
            runCatching { processScheduled(now) }
            runCatching { processProactive(now) }
            runCatching { scheduleNextAlarm(now) }
        } finally {
            tickLock.unlock()
        }
    }

    private suspend fun triggerMemoryUpdatesForActiveWorld() {
        val active = vault.activeMember.value ?: return
        val store = vault.openWorld(active)
        val conversations = runCatching { store.allConversations() }.getOrDefault(emptyList())
        for (conv in conversations) {
            val contact = store.contact(conv.contactId) ?: continue
            val peerId = contact.memberId ?: continue
            val peer = vault.memberDao.byId(peerId) ?: continue
            when {
                active.isAi && !peer.isAi -> scheduleMemoryUpdate(active.id, peer.id, force = false)
                !active.isAi && peer.isAi -> scheduleMemoryUpdate(peer.id, active.id, force = false)
            }
        }
    }

    /** 预约下一次系统闹钟：定时消息时间点，或最多 30 分钟后检查主动陪伴时段。 */
    private suspend fun scheduleNextAlarm(now: Long = System.currentTimeMillis()) {
        runCatching {
            var next = now + PROACTIVE_CHECK_INTERVAL_MS
            val rows = scheduleDao.allEnabled()
            for (row in rows) {
                val target = if (row.repeat == ScheduleRules.REPEAT_ONCE) {
                    if (row.fireAt > now) row.fireAt else now + RETRY_GUARD_MS
                } else {
                    ScheduleRules.nextDailyTargetAfter(now, row.time) ?: continue
                }
                if (target <= now + 1_000L) {
                    if (now + RETRY_GUARD_MS < next) next = now + RETRY_GUARD_MS
                } else if (target < next) {
                    next = target
                }
            }
            AiAlarm.schedule(vault.appContext(), next)
        }
    }

    private suspend fun processScheduled(now: Long) {
        val rows = scheduleDao.allEnabled()
        if (rows.isEmpty()) return
        val aiAwake = vault.activeMember.value?.isAi == true
        val members = vault.memberDao.all().associateBy { it.id }
        val day = ProactiveRules.dateKey(now)
        for (row in rows) {
            val ai = members[row.aiMemberId] ?: continue
            val human = members[row.humanMemberId] ?: continue
            if (!ai.isAi || human.isAi) continue
            val profile = profileDao.byMemberId(ai.id) ?: ensureProfile(ai.id)
            runCatching { processOneScheduled(row, ai, human, profile, now, day, aiAwake) }
                .onFailure { Log.w(TAG, "scheduled message ${row.id} failed", it) }
        }
    }

    private suspend fun processOneScheduled(
        row: AiScheduledMessage,
        ai: Member,
        human: Member,
        profile: AiProfile,
        now: Long,
        day: String,
        aiAwake: Boolean,
    ) {
        if (row.repeat == ScheduleRules.REPEAT_ONCE) {
            if (row.fireAt <= 0L) return
            if (ScheduleRules.onceExpired(row.fireAt, now)) {
                scheduleDao.update(row.copy(status = ScheduleRules.STATUS_EXPIRED, updatedAt = now))
                return
            }
            if (now < row.fireAt) return
            if (!profile.proactiveEnabled) return
            if (aiAwake) return
            if (now - row.updatedAt < RETRY_GUARD_MS && row.updatedAt > row.fireAt) return
            val ok = deliverScheduled(row, ai, human, profile, now)
            if (ok) {
                scheduleDao.update(row.copy(status = ScheduleRules.STATUS_EXPIRED, lastFiredAt = now, updatedAt = now))
            } else {
                scheduleDao.update(row.copy(updatedAt = now))
            }
            return
        }
        // 每天重复
        val target = ScheduleRules.todayTarget(now, row.time) ?: return
        if (row.lastHandledDay == day) return
        if (now < target) return
        if (!profile.proactiveEnabled) {
            if (row.pendingDueAt == 0L && now - target > ScheduleRules.DAILY_GRACE_MS) {
                scheduleDao.update(row.copy(lastHandledDay = day, updatedAt = now))
            }
            return
        }
        if (aiAwake) {
            // 醒着的是 AI：暂缓，等切回其他身份再补发（24 小时内）
            if (row.pendingDueAt == 0L) {
                scheduleDao.update(row.copy(pendingDueAt = target, updatedAt = now))
            }
            return
        }
        if (row.pendingDueAt > 0L) {
            val dueAt = row.pendingDueAt
            if (now - dueAt > ScheduleRules.CATCH_UP_WINDOW_MS) {
                val stillToday = now < target + ScheduleRules.DAILY_GRACE_MS
                scheduleDao.update(
                    row.copy(
                        pendingDueAt = 0L,
                        lastHandledDay = if (stillToday) row.lastHandledDay else day,
                        updatedAt = now,
                    ),
                )
                return
            }
            if (row.updatedAt > dueAt && now - row.updatedAt < RETRY_GUARD_MS) return
            val ok = deliverScheduled(row, ai, human, profile, now)
            if (ok) {
                // 补发的是哪一天就记哪一天，避免把今天稍后还没到点的也跳过
                scheduleDao.update(
                    row.copy(
                        lastHandledDay = ProactiveRules.dateKey(dueAt),
                        pendingDueAt = 0L,
                        lastFiredAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                scheduleDao.update(row.copy(updatedAt = now))
            }
            return
        }
        if (now - target <= ScheduleRules.DAILY_GRACE_MS) {
            val ok = deliverScheduled(row, ai, human, profile, now)
            if (ok) {
                scheduleDao.update(row.copy(lastHandledDay = day, lastFiredAt = now, updatedAt = now))
            } else {
                scheduleDao.update(row.copy(lastHandledDay = day, updatedAt = now))
            }
        } else {
            // 错过的每天重复消息不补，等下一次设定时间
            scheduleDao.update(row.copy(lastHandledDay = day, updatedAt = now))
        }
    }

    private suspend fun deliverScheduled(
        row: AiScheduledMessage,
        ai: Member,
        human: Member,
        profile: AiProfile,
        now: Long,
    ): Boolean {
        val nowZoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val outside = !AiRules.isWithinActiveHours(nowZoned.toLocalTime(), profile.activeStart, profile.activeEnd)
        val allowEmoji = AiRules.personaAllowsEmoji(profile.persona)
        val content = row.content.trim()
        val plan: List<String>
        var elapsed = 0L
        if (content.isNotEmpty()) {
            val random = Random()
            plan = AiRules.splitBubbles(content, profile.replyLength, allowEmoji, outside)
                .map { val typo = AiRules.applyTypos(it, profile.typoLevel, random); typo.ifBlank { it } }
                .filter { it.isNotBlank() }
        } else {
            val generated = generateProactiveBubbles(
                ai = ai,
                human = human,
                profile = profile,
                nowMillis = now,
                reason = "定时消息",
                topic = null,
                scheduled = true,
            ) ?: return false
            plan = generated.first
            elapsed = generated.second
        }
        if (plan.isEmpty()) return false
        val sent = deliverPrivateBubbles(ai, human, plan, elapsed) ?: return false
        return sent.isNotEmpty()
    }

    private suspend fun processProactive(now: Long) {
        if (vault.activeMember.value?.isAi == true) return // 醒着的是 AI 自己：暂停主动消息
        val members = vault.memberDao.all()
        val aiMembers = members.filter { it.isAi }
        val humans = members.filter { !it.isAi }
        if (aiMembers.isEmpty() || humans.isEmpty()) return
        for (ai in aiMembers) {
            val profile = profileDao.byMemberId(ai.id) ?: ensureProfile(ai.id)
            if (!profile.proactiveEnabled) continue
            for (human in humans) {
                runCatching { maybeProactive(ai, human, profile, now) }
                    .onFailure { Log.w(TAG, "proactive check failed", it) }
            }
        }
    }

    private suspend fun maybeProactive(ai: Member, human: Member, profile: AiProfile, now: Long) {
        val nowZoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val minute = nowZoned.hour * 60 + nowZoned.minute
        if (!AiRules.isWithinActiveHours(minute, profile.activeStart, profile.activeEnd)) return
        val humanStore = vault.openWorld(human)
        val contact = humanStore.contactByMemberId(ai.id) ?: return
        val convId = humanStore.conversationWith(contact.id)
        if (humanStore.isConversationArchived(convId)) return
        if (pendingDao.byKey(ai.id, human.id, convId) != null) return
        val day = ProactiveRules.dateKey(now)
        val state = getState(ai.id, human.id)
        val todayCount = if (state.proactiveDay == day) state.proactiveTodayCount else 0
        if (todayCount >= ProactiveRules.dailyLimit(profile.proactiveLevel)) return
        if (state.lastProactiveAt > 0 &&
            now - state.lastProactiveAt < ProactiveRules.effectiveIntervalMs(profile.proactiveLevel, state.unansweredStreak)
        ) {
            return
        }
        val affectionRow = affectionDao.byKey(ai.id, human.id)
        val score = if (affectionRow == null) {
            AffectionRules.INITIAL_SCORE
        } else {
            AffectionRules.decayedScore(affectionRow.score, affectionRow.lastChatAt, affectionRow.lastDecayDay, nowZoned.toLocalDate())
        }
        val lastChatAt = affectionRow?.lastChatAt ?: 0L
        val days = ProactiveRules.daysSince(lastChatAt, now)
        // 1. 记忆里带日期的约定：当天触发一次
        val agreements = ProactiveRules.decodeAgreements(state.agreements).filter { it.date == day }
        for (ag in agreements) {
            val key = "agreement:${ag.date}:${ag.label}"
            if (!ProactiveRules.isTriggerCoolingDown(state.recentTriggers, key, now)) {
                triggerProactive(
                    ai = ai,
                    human = human,
                    profile = profile,
                    reason = "今天是你们约定好的日子：${ag.label}，主动关心一下对方",
                    topic = ag.label,
                    triggerKey = key,
                    now = now,
                    manual = false,
                )
                return
            }
        }
        // 2. 活跃时段里的几个时段点（早晨/午间/傍晚/睡前），每个时段只判定一次
        val slot = ProactiveRules.slotFor(minute) ?: return
        val slotKey = "slot:${ai.id}:${human.id}:$day:${slot.key}"
        if (state.lastSlotKey == slotKey) return
        updateState(ai.id, human.id, now) { it.copy(lastSlotKey = slotKey) }
        val probability = ProactiveRules.triggerProbability(profile.proactiveLevel, score, days)
        if (ProactiveRules.roll(slotKey, probability)) {
            val triggerKey = "slot:${slot.key}:$day"
            if (!ProactiveRules.isTriggerCoolingDown(state.recentTriggers, triggerKey, now)) {
                val reason = buildString {
                    append("现在是${slot.label}")
                    if (days >= 2) append("，你们已经 $days 天没聊了")
                    append("，想主动和对方说句话")
                }
                triggerProactive(ai, human, profile, reason, null, triggerKey, now, manual = false)
            }
            return
        }
        // 3. 上次没聊完的话题尾巴（同一时段只试一次，概率更低）
        val memory = memoryDao.byKey(ai.id, human.id)
        val tail = ProactiveRules.summaryTail(memory?.summary.orEmpty()) ?: return
        val topicKey = "topic:${ai.id}:${human.id}:$day:${slot.key}"
        val topicProbability = (probability * 0.4).coerceIn(0.05, 0.5)
        if (ProactiveRules.roll(topicKey, topicProbability)) {
            val triggerKey = "topic:${tail.hashCode()}:$day"
            if (!ProactiveRules.isTriggerCoolingDown(state.recentTriggers, triggerKey, now)) {
                triggerProactive(
                    ai = ai,
                    human = human,
                    profile = profile,
                    reason = "上次聊到「$tail」还没聊完，可以顺着问问",
                    topic = tail,
                    triggerKey = triggerKey,
                    now = now,
                    manual = false,
                )
            }
        }
    }

    /* ------------------------------------------------------------------ 群聊 AI */

    private fun groupLock(syncKey: String): Mutex = synchronized(groupLocks) {
        groupLocks.getOrPut(syncKey) { Mutex() }
    }

    /**
     * 群聊里有人发言后调用：被 @ / 叫到名字的 AI 依次回复；没被叫到时，开启「群聊主动插话」的 AI
     * 在冷却与每日上限内克制地偶尔插一句。替 AI 说话、普通联系人、已被移出群的 AI 都不触发。
     */
    suspend fun onGroupMessage(worldOwner: Member, store: MemberStore, groupId: Long, message: GroupMessage) {
        runCatching {
            val speaker: Member = if (message.senderContactId == null) {
                worldOwner
            } else {
                val contact = store.contact(message.senderContactId) ?: return
                val memberId = contact.memberId ?: return
                vault.memberDao.byId(memberId) ?: return
            }
            if (speaker.isAi) return // 替 AI 说话不触发自动回复
            val group = store.group(groupId) ?: return
            val syncKey = group.syncKey.ifEmpty { "group:${group.id}" }
            val memberIds = mutableSetOf<Long>()
            store.groupMemberIds(groupId).forEach { cid -> store.contact(cid)?.memberId?.let { memberIds += it } }
            memberIds += worldOwner.id
            if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) {
                vault.memberDao.all().forEach { memberIds += it.id }
            }
            val aiMembers = memberIds.mapNotNull { vault.memberDao.byId(it) }
                .filter { it.isAi }
                .sortedWith(compareBy({ it.createdAt }, { it.id }))
            if (aiMembers.isEmpty()) return
            val profiles = mutableMapOf<Long, AiProfile>()
            val called = mutableListOf<Member>()
            for (ai in aiMembers) {
                val p = profileDao.byMemberId(ai.id) ?: ensureProfile(ai.id)
                profiles[ai.id] = p
                if (message.kind == Message.KIND_TEXT) {
                    val names = GroupRules.namesFor(ai.name, p.aliases)
                    if (GroupRules.isCalled(message.text, names)) called += ai
                }
            }
            val lock = groupLock(syncKey)
            scope.launch {
                lock.withLock {
                    try {
                        if (called.isNotEmpty()) {
                            var index = 0
                            for (ai in called) {
                                if (index > 0) delay(1200L + Random().nextInt(1000).toLong())
                                val p = profiles[ai.id] ?: (profileDao.byMemberId(ai.id) ?: ensureProfile(ai.id))
                                replyInGroup(worldOwner, groupId, ai, speaker, p, called = true)
                                index++
                            }
                        } else {
                            for (ai in aiMembers) {
                                val p = profiles[ai.id] ?: continue
                                if (!p.groupProactive) continue
                                val now = System.currentTimeMillis()
                                val gs = groupStateDao.byKey(ai.id, syncKey) ?: AiGroupState(ai.id, syncKey)
                                val day = ProactiveRules.dateKey(now)
                                val count = if (gs.day == day) gs.todayCount else 0
                                if (!GroupRules.canInterject(gs.lastProactiveAt, count, now)) continue
                                val nowZoned = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
                                val minute = nowZoned.hour * 60 + nowZoned.minute
                                if (!AiRules.isWithinActiveHours(minute, p.activeStart, p.activeEnd)) continue
                                val key = "grp:${ai.id}:$syncKey:${message.id}"
                                if (!GroupRules.shouldInterject(key)) continue
                                replyInGroup(worldOwner, groupId, ai, speaker, p, called = false)
                                break // 一条消息最多一个 AI 插话
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "group ai worker failed", e)
                    }
                }
            }
        }.onFailure { Log.w(TAG, "onGroupMessage failed", it) }
    }

    private suspend fun replyInGroup(
        worldOwner: Member,
        groupId: Long,
        ai: Member,
        speaker: Member,
        profile: AiProfile,
        called: Boolean,
    ): Boolean {
        val aiFresh = vault.memberDao.byId(ai.id) ?: return false
        if (!aiFresh.isAi) return false
        val store = vault.openWorld(worldOwner)
        val group = store.group(groupId) ?: return false
        val contact = store.contactByMemberId(ai.id) ?: return false
        val isDefault = group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY
        if (!isDefault && contact.id !in store.groupMemberIds(groupId)) return false
        val endpoint = resolveEndpoint(ai.id) ?: return false
        val memory = memoryDao.byKey(ai.id, speaker.id)
        val affection = affectionDao.byKey(ai.id, speaker.id)
        val state = getState(ai.id, speaker.id)
        val expressions = expressionDao.allForPair(ai.id, speaker.id)
        val random = Random()
        val expression = ExpressionRules.pick(expressions, state.lastExpressionId, random)
        val history = store.groupMessages(groupId)
        val contacts = store.allContacts().associate { it.id to it.name }
        val memberContacts = store.groupMemberIds(groupId).mapNotNull { store.contact(it) }
        val memberNames = (listOf(worldOwner.name) + memberContacts.filter { it.id != contact.id }.map { it.name })
            .distinct()
            .ifEmpty { listOf(worldOwner.name) }
        val context = AiPrompt.buildGroupContext(history, contact.id, worldOwner.name, contacts, AiPrompt.GROUP_HISTORY_LIMIT)
        if (context.messages.isEmpty()) return false
        val now = ZonedDateTime.now()
        val outside = !AiRules.isWithinActiveHours(now.toLocalTime(), profile.activeStart, profile.activeEnd)
        val aiStore = vault.openWorld(aiFresh)
        val enabledServers = enabledServerIds(ai.id)
        val tools = if (endpoint.mode == AiDefaults.MODE_AGENT) emptyList() else McpRegistry.toolDefs(enabledServers)
        val visionAllowed = profile.visionEnabled && !isVisionUnsupported(endpoint)
        val mcpNote = if (endpoint.mode == AiDefaults.MODE_AGENT) "" else AiPrompt.buildWorkspaceNote(enabledServers)
        val system = buildString {
            appendLine(
                AiPrompt.buildGroupSystemPrompt(
                    profile = profile,
                    aiMember = ai,
                    groupName = group.name,
                    speakerName = speaker.name,
                    memberNames = memberNames,
                    now = now,
                    outsideActiveHours = outside,
                    memory = memory,
                    expression = expression,
                    affection = affection,
                    visionEnabled = visionAllowed,
                    mcpNote = mcpNote,
                ),
            )
            appendLine()
            if (called) {
                appendLine("有人叫到了你，自然地接一句就好，不要长篇大论。")
            } else {
                appendLine("你没有被点名，只是看到大家聊天，想克制地插一句很短的话（只发 1 条），不要抢话，不要每次说话都插嘴。")
            }
        }
        val mcpCtx = buildMcpContext(
            aiMember = aiFresh,
            worldOwner = worldOwner,
            aiStore = aiStore,
            worldStore = store,
            conversationId = null,
            groupId = groupId,
            refs = context.refs,
        )
        val messages = buildVisionMessages(context, store, visionAllowed)
        val started = System.currentTimeMillis()
        val raw = when (
            val outcome = chatWithTools(
                endpoint = endpoint,
                system = system,
                contextMessages = messages,
                mcpCtx = mcpCtx,
                tools = tools,
                maxTokens = if (tools.isNotEmpty()) 600 else 300,
            )
        ) {
            is ModelOutcome.Fail -> {
                Log.w(TAG, "group reply failed: ${outcome.reason}")
                return false
            }
            is ModelOutcome.Ok -> outcome.text
        }
        val elapsed = System.currentTimeMillis() - started
        val allowEmoji = AiRules.personaAllowsEmoji(profile.persona)
        val maxCount = if (called) 2 else 1
        val bubbles = buildReplyBubbles(
            raw = raw,
            profile = profile,
            outside = outside,
            allowEmoji = allowEmoji,
            random = random,
            quoteText = "",
            maxBubblesOverride = maxCount,
            aiStore = aiStore,
        )
        if (bubbles.isEmpty()) return false
        var sentCount = 0
        for ((index, bubble) in bubbles.withIndex()) {
            val freshStore = vault.openWorld(worldOwner)
            val freshGroup = freshStore.group(groupId) ?: break
            val freshContact = freshStore.contactByMemberId(ai.id) ?: break
            val freshDefault = freshGroup.isDefault || freshGroup.syncKey == Group.DEFAULT_SYNC_KEY
            if (!freshDefault && freshContact.id !in freshStore.groupMemberIds(groupId)) break
            val wait = if (bubble.isSticker) {
                if (index == 0) 300L else AiRules.bubbleGapMs(profile.typingSpeed, outside, random) + 300L
            } else if (index == 0) {
                AiRules.firstBubbleDelayMs(bubble.text, profile.typingSpeed, outside, elapsed)
            } else {
                AiRules.bubbleGapMs(profile.typingSpeed, outside, random) +
                    AiRules.typingDelayMs(bubble.text, profile.typingSpeed, outside)
            }
            if (wait > 0) delay(wait)
            val content: Content = if (bubble.isSticker) {
                val builtinId = bubble.stickerBuiltinId
                if (builtinId != null) {
                    Content.Sticker(builtinId = builtinId)
                } else {
                    val stickerId = bubble.stickerId
                    val sticker = stickerId?.let { runCatching { aiStore.stickerById(it) }.getOrNull() }
                    val source = sticker?.let { aiStore.stickerFile(it.file) }
                    if (sticker == null || source == null || !source.isFile) continue
                    val ext = source.extension.lowercase().ifEmpty { "jpg" }
                    val targetName = "${java.util.UUID.randomUUID()}.$ext"
                    val target = freshStore.stickerFile(targetName)
                    target.parentFile?.mkdirs()
                    if (runCatching { source.copyTo(target, overwrite = true) }.isFailure) continue
                    Content.Sticker(file = target)
                }
            } else {
                Content.Text(bubble.text)
            }
            val sent = vault.sendGroupFromWorld(worldOwner, groupId, freshContact.id, content, unread = true)
            if (sent != null) sentCount++ else break
        }
        if (sentCount == 0) return false
        val nowMillis = System.currentTimeMillis()
        if (expression != null) {
            runCatching { updateState(ai.id, speaker.id, nowMillis) { it.copy(lastExpressionId = expression.id) } }
        }
        if (called) {
            runCatching { onGroupAiReplied(ai.id, speaker.id, nowMillis) }
        } else {
            val syncKey = group.syncKey.ifEmpty { "group:${group.id}" }
            val day = ProactiveRules.dateKey(nowMillis)
            val gs = groupStateDao.byKey(ai.id, syncKey) ?: AiGroupState(ai.id, syncKey)
            val count = if (gs.day == day) gs.todayCount else 0
            runCatching {
                groupStateDao.upsert(gs.copy(lastProactiveAt = nowMillis, day = day, todayCount = count + 1))
            }
        }
        return true
    }

    companion object {
        private const val TAG = "AiEngine"
        /** 连续快速消息的合并窗口：安静这么久之后才当成一轮去理解。 */
        const val MERGE_WINDOW_MS = 1200L
        /** 杀 App 后补生成的时限：超过 24 小时不再补，避免隔天回一堆。 */
        const val RECOVERY_MAX_AGE_MS = 24L * 3600 * 1000
        /** 大约每 10 轮整理一次记忆。 */
        const val MEMORY_ROUNDS = 10
        /** 一次回复里最多连续执行多少轮工具调用（之后强制不带工具再请求一次拿最终文本）。 */
        const val MAX_TOOL_ROUNDS = 4
        /** 每轮工具调用最多附给模型多少张图片。 */
        const val MAX_TOOL_IMAGES = 4
        private const val TICK_INTERVAL_MS = 20_000L
        private const val PROACTIVE_CHECK_INTERVAL_MS = 30 * 60_000L
        private const val RETRY_GUARD_MS = 60_000L
    }
}
