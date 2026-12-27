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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.util.Random

/**
 * AI 成员的配置与私聊回复编排。
 *
 *  - 模型服务、每位 AI 的人设/说话方式、待生成轮次的读写都走这里；
 *  - 人类在私聊里以「我」的身份给 AI 发消息时，[onHumanMessage] 把消息并进待生成轮次，
 *    应用级协程负责合并等待、调用模型、按节奏逐条落库并镜像到 AI 的世界；
 *  - 失败只落一条 FAILED 记录供聊天页显示可重试提示，不生成假回复，也不自动无限重试。
 */
class AiEngine(private val vault: Vault) {

    private val serviceDao get() = vault.aiServiceDao
    private val profileDao get() = vault.aiProfileDao
    private val pendingDao get() = vault.aiPendingDao
    private val extrasDao get() = vault.aiExtrasDao

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workers = mutableMapOf<RoundKey, Job>()
    private val workersLock = Any()
    private val builtinLock = Mutex()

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

    /** 请离成员前清掉所有与 TA 相关的 AI 配置、待生成记录与预留表数据。 */
    suspend fun purgeMemberData(memberId: Long) {
        cancelMemberJobs(memberId)
        runCatching { profileDao.deleteByMemberId(memberId) }
        runCatching { pendingDao.deleteForMember(memberId) }
        runCatching { extrasDao.deleteMemoriesForMember(memberId) }
        runCatching { extrasDao.deleteExpressionsForMember(memberId) }
        runCatching { extrasDao.deleteAffectionForMember(memberId) }
        runCatching { extrasDao.deleteAffectionLogsForMember(memberId) }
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
            val ok = sendBubbles(key, sending.id, plan, sending.sentCount, elapsedForFirst)
            if (!ok) return
            val after = pendingDao.byId(row.id) ?: return
            if (after.lastHumanMessageId == endMessageId) {
                pendingDao.deleteById(row.id)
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
        val chatMessages = AiPrompt.buildChatMessages(history, aiContact.id)
        if (chatMessages.isEmpty()) return GenResult.Abort
        val now = ZonedDateTime.now()
        val outside = !AiRules.isWithinActiveHours(now.toLocalTime(), profile.activeStart, profile.activeEnd)
        val system = AiPrompt.buildSystemPrompt(profile, aiMember, humanMember, now, outside)
        val messages = listOf(ChatMessage("system", system)) + chatMessages
        val started = System.currentTimeMillis()
        val raw = try {
            AiClient.chat(endpoint, messages)
        } catch (e: AiException) {
            return GenResult.Fail(e.userMessage(endpoint.mode == AiDefaults.MODE_AGENT))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return GenResult.Fail("生成回复时出了点问题，请点重试")
        }
        val elapsed = System.currentTimeMillis() - started
        val allowEmoji = AiRules.personaAllowsEmoji(profile.persona)
        val bubbles = AiRules.splitBubbles(raw, profile.replyLength, allowEmoji, outside)
        if (bubbles.isEmpty()) return GenResult.Fail("模型没有返回内容")
        val random = Random()
        val lastHumanText = AiPrompt.lastHumanText(history)
        val quoteText = if (AiRules.shouldQuote(profile.quoteReply, lastHumanText != null, random)) {
            AiRules.quoteExcerpt(lastHumanText.orEmpty())
        } else {
            ""
        }
        val finalBubbles = bubbles.mapIndexed { index, text ->
            val typo = AiRules.applyTypos(text, profile.typoLevel, random)
            ReplyBubble(text = typo.ifBlank { text }, quote = if (index == 0) quoteText else "")
        }.filter { it.text.isNotBlank() }
        if (finalBubbles.isEmpty()) return GenResult.Fail("模型没有返回内容")
        return GenResult.Ok(finalBubbles, elapsed)
    }

    private suspend fun sendBubbles(
        key: RoundKey,
        rowId: Long,
        plan: List<ReplyBubble>,
        startIndex: Int,
        elapsedForFirst: Long,
    ): Boolean {
        var index = startIndex.coerceAtLeast(0)
        val random = Random()
        while (index < plan.size) {
            val bubble = plan[index]
            if (bubble.text.isBlank()) {
                index++
                pendingDao.setSentCount(rowId, index)
                continue
            }
            val row = pendingDao.byId(rowId) ?: return false
            if (row.status != AiPendingRound.STATUS_PENDING) return false
            val aiNow = vault.memberDao.byId(key.aiId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            val humanNow = vault.memberDao.byId(key.humanId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            if (!aiNow.isAi) {
                pendingDao.deleteById(rowId)
                return false
            }
            val store = vault.openWorld(humanNow)
            val conv = store.conversation(key.convId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            val contact = store.contact(conv.contactId)
            if (contact?.memberId != key.aiId || store.message(row.lastHumanMessageId) == null) {
                pendingDao.deleteById(rowId)
                return false
            }
            val profile = profileDao.byMemberId(key.aiId) ?: ensureProfile(key.aiId)
            val outside = !AiRules.isWithinActiveHours(ZonedDateTime.now().toLocalTime(), profile.activeStart, profile.activeEnd)
            val wait = if (index == 0) {
                AiRules.firstBubbleDelayMs(bubble.text, profile.typingSpeed, outside, elapsedForFirst)
            } else {
                AiRules.bubbleGapMs(profile.typingSpeed, outside, random) +
                    AiRules.typingDelayMs(bubble.text, profile.typingSpeed, outside)
            }
            if (wait > 0) delay(wait)

            if (pendingDao.byId(rowId) == null) return false
            val aiFresh = vault.memberDao.byId(key.aiId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            val humanFresh = vault.memberDao.byId(key.humanId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            if (!aiFresh.isAi) {
                pendingDao.deleteById(rowId)
                return false
            }
            val freshStore = vault.openWorld(humanFresh)
            val freshConv = freshStore.conversation(key.convId) ?: run {
                pendingDao.deleteById(rowId)
                return false
            }
            val freshContact = freshStore.contact(freshConv.contactId)
            if (freshContact?.memberId != key.aiId || freshStore.message(row.lastHumanMessageId) == null) {
                pendingDao.deleteById(rowId)
                return false
            }
            val createdAt = System.currentTimeMillis()
            val unread = !vault.isViewingConversation(key.humanId, key.convId)
            val inserted = try {
                freshStore.insert(
                    conversationId = key.convId,
                    senderContactId = freshContact.id,
                    content = Content.Text(bubble.text),
                    createdAt = createdAt,
                    unread = unread,
                    quoteText = bubble.quote,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pendingDao.markFailed(rowId, "写入回复失败，请点重试")
                return false
            }
            runCatching { vault.mirrorMessageFrom(humanFresh, freshStore, inserted) }
                .onFailure { Log.w(TAG, "mirror ai reply failed", it) }
            index++
            pendingDao.setSentCount(rowId, index)
        }
        return true
    }

    private fun encodePlan(bubbles: List<ReplyBubble>): String {
        val arr = JSONArray()
        bubbles.forEach { bubble ->
            arr.put(JSONObject().apply {
                put("text", bubble.text)
                put("quote", bubble.quote)
            })
        }
        return arr.toString()
    }

    private fun decodePlan(json: String): List<ReplyBubble> = try {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = obj.optString("text")
            if (text.isBlank()) null else ReplyBubble(text = text, quote = obj.optString("quote"))
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun normalizeMode(mode: String): String =
        if (mode == AiDefaults.MODE_AGENT) AiDefaults.MODE_AGENT else AiDefaults.MODE_CHAT

    companion object {
        private const val TAG = "AiEngine"
        /** 连续快速消息的合并窗口：安静这么久之后才当成一轮去理解。 */
        const val MERGE_WINDOW_MS = 1200L
        /** 杀 App 后补生成的时限：超过 24 小时不再补，避免隔天回一堆。 */
        const val RECOVERY_MAX_AGE_MS = 24L * 3600 * 1000
    }
}
