package com.nocturne.snow.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.nocturne.snow.media.ImageStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 整座「长夜听雪」：登记所有成员，决定此刻是谁醒着，并负责成员之间的镜像写入。
 *
 * 隔离模型：
 *  - 成员名单与全局开关放在 system.db；
 *  - 每位成员的联系人 / 会话 / 消息各自放在 member_<id>.db 与 members/<id>/media，互不共享；
 *  - 成员之间的对话是同一段对话的两侧：A 发给 B 的话，会以「B 收到」的形态写进 B 自己的库。
 */
class Vault(context: Context) {

    enum class Phase { Loading, Onboarding, Ready }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("system", Context.MODE_PRIVATE)
    private val systemDb = Room.databaseBuilder(app, SystemDatabase::class.java, "system.db").build()
    private val memberDao = systemDb.memberDao()

    /** 应用级协程作用域：离开聊天页之后还要落草稿、关数据库，都用它。 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _phase = MutableStateFlow(Phase.Loading)
    val phase: StateFlow<Phase> = _phase

    private val _active = MutableStateFlow<Member?>(null)
    val activeMember: StateFlow<Member?> = _active

    private val _store = MutableStateFlow<MemberStore?>(null)
    val store: StateFlow<MemberStore?> = _store

    val members: StateFlow<List<Member>> =
        memberDao.observeAll().stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _secure = MutableStateFlow(initialSecure())
    /** 阻止截屏与最近任务预览：默认关闭，可在「我」页里手动打开。 */
    val secure: StateFlow<Boolean> = _secure

    private val _gate = MutableStateFlow(prefs.getBoolean(KEY_GATE, false))
    /** 打开身份面板前先验证锁屏。 */
    val gate: StateFlow<Boolean> = _gate

    private val _systemName = MutableStateFlow(prefs.getString(KEY_NAME, DEFAULT_NAME) ?: DEFAULT_NAME)
    /** 空间名：整个应用共用的软件名，改了之后所有页面立即跟着变。 */
    val systemName: StateFlow<String> = _systemName

    /** 已打开的成员世界（按最近使用淘汰，当前成员永不被淘汰）。 */
    private val cache = LinkedHashMap<Long, MemberStore>(4, 0.75f, true)

    init {
        scope.launch {
            val onboarded = prefs.getBoolean(KEY_ONBOARDED, false)
            val saved = prefs.getLong(KEY_ACTIVE, -1L)
            val first = memberDao.byId(saved) ?: memberDao.all().firstOrNull()
            if (!onboarded || first == null) {
                _phase.value = Phase.Onboarding
            } else {
                activate(first)
            }
            // 让当前成员对象保持最新（改名、换外观后界面立即跟上）
            memberDao.observeAll().collect { list ->
                val current = _active.value ?: return@collect
                _active.value = list.firstOrNull { it.id == current.id } ?: current
            }
        }
    }

    private fun dbName(id: Long) = "member_$id.db"

    private fun open(member: Member): MemberStore = synchronized(cache) {
        cache[member.id]?.let { return it }
        val db = Room.databaseBuilder(app, MemberDatabase::class.java, dbName(member.id))
            .addMigrations(*MemberDatabase.MIGRATIONS)
            .build()
        val store = MemberStore(member.id, db, File(File(app.filesDir, "members/${member.id}"), "media"))
        cache[member.id] = store
        while (cache.size > 3) {
            val victim = cache.entries.firstOrNull { it.key != _active.value?.id } ?: break
            cache.remove(victim.key)
            runCatching { victim.value.close() }
        }
        store
    }

    private suspend fun activate(member: Member) {
        val store = open(member)
        store.syncContacts(memberDao.all().filter { it.id != member.id })
        prefs.edit().putLong(KEY_ACTIVE, member.id).apply()
        _active.value = member
        _store.value = store
        _phase.value = Phase.Ready
    }

    /* ------------------------------------------------------------------ 引导 */

    suspend fun completeOnboarding(spaceName: String, member: Member): Boolean {
        val name = spaceName.trim().ifEmpty { DEFAULT_NAME }
        if (member.name.isBlank()) return false
        val id = memberDao.insert(member.copy(createdAt = System.currentTimeMillis()))
        prefs.edit()
            .putBoolean(KEY_ONBOARDED, true)
            .putString(KEY_NAME, name)
            .putLong(KEY_ACTIVE, id)
            .apply()
        _systemName.value = name
        _active.value = memberDao.byId(id) ?: return false
        activate(_active.value!!)
        return true
    }

    /* ------------------------------------------------------------------ 成员 */

    suspend fun createMember(name: String, bio: String, tint: String, accent: String, mode: String): Boolean {
        if (name.isBlank()) return false
        val id = memberDao.insert(
            Member(
                name = name.trim(),
                bio = bio.trim(),
                tint = tint,
                accent = accent,
                mode = mode,
                createdAt = System.currentTimeMillis(),
            ),
        )
        // 新成员自动成为所有人的好友：直接写进每一位成员的通讯录
        val created = memberDao.byId(id) ?: return false
        memberDao.all().filter { it.id != id }.forEach { open(it).syncContacts(listOf(created)) }
        return true
    }

    suspend fun updateMember(member: Member) {
        if (member.name.isBlank()) return
        memberDao.update(member)
        memberDao.all().filter { it.id != member.id }.forEach { open(it).syncContacts(listOf(member)) }
    }

    /** 只有不是当前醒着的成员才能被请走；TA 在其他人世界里的身影与对话一并清除。 */
    suspend fun deleteMember(id: Long): Boolean {
        if (id == _active.value?.id) return false
        val others = memberDao.all().filter { it.id != id }
        if (others.isEmpty()) return false
        others.forEach { m ->
            val store = open(m)
            val contact = store.contactByMemberId(id) ?: return@forEach
            val media = store.conversationByContact(contact.id)?.let { store.mediaOf(it.id) } ?: emptyList()
            store.deleteContact(contact.id)
            store.deleteMedia(media)
        }
        synchronized(cache) { cache.remove(id)?.let { runCatching { it.close() } } }
        memberDao.delete(id)
        app.deleteDatabase(dbName(id))
        File(app.filesDir, "members/$id").deleteRecursively()
        return true
    }

    /** 换身份：关掉旧的视野，打开新的。 */
    suspend fun switchTo(id: Long) {
        val member = memberDao.byId(id) ?: return
        activate(member)
    }

    suspend fun unreadCounts(): Map<Long, Int> =
        memberDao.all().associate { it.id to open(it).unreadTotal() }

    suspend fun openConversation(contactId: Long): Long =
        _store.value?.conversationWith(contactId) ?: -1L

    /** 打开（不切换到）某位成员的世界，用于跨成员读取，例如未读统计与自检探针。 */
    suspend fun storeFor(memberId: Long): MemberStore? = memberDao.byId(memberId)?.let { open(it) }

    /* ------------------------------------------------------------------ 发送 */

    suspend fun send(conversationId: Long, speakAs: Long?, content: Content): Result<Message> =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext Result.failure(IllegalStateException("没有醒着的成员"))
            runCatching {
                val now = System.currentTimeMillis()
                val message = store.insert(conversationId, speakAs, content, now, unread = false)
                mirror(store, message)
                message
            }
        }

    /**
     * 发送图片：先登记一条「发送中」，落盘成功后补全并镜像；失败则留下一条可重发的失败消息。
     * @return true 表示图片已成功发出。
     */
    suspend fun sendImage(conversationId: Long, speakAs: Long?, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val now = System.currentTimeMillis()
            val pending = store.insertPending(conversationId, speakAs, Message.KIND_IMAGE, uri.toString(), now)
            finishImage(store, pending)
        }

    /** 重发一条失败的图片消息。 */
    suspend fun retryImage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishImage(store, messageId)
    }

    private suspend fun finishImage(store: MemberStore, messageId: Long): Boolean {
        return try {
            val pending = store.message(messageId) ?: return false
            val file = ImageStore.import(app, Uri.parse(pending.text))
            store.finalize(messageId, Content.Image(file), System.currentTimeMillis())
            val sent = store.message(messageId) ?: return false
            mirror(store, sent)
            true
        } catch (e: Exception) {
            store.markFailed(messageId)
            false
        }
    }

    /* ------------------------------------------------------------------ 自定义表情 */

    /**
     * 从相册选一张图加进当前成员的自定义表情：压成 JPEG 后收进 `members/<id>/media/stickers/`，
     * 并写当前成员库的 stickers 表。失败返回 false。
     */
    suspend fun addSticker(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        try {
            val file = ImageStore.import(app, uri)
            store.addSticker(file) != null
        } catch (e: Exception) {
            false
        }
    }

    /* ------------------------------------------------------------------ 群聊发送 */

    /** 群聊只属于当前成员自己的世界，不镜像给其他成员。 */
    suspend fun sendGroup(groupId: Long, speakAs: Long?, content: Content): Result<GroupMessage> =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext Result.failure(IllegalStateException("没有醒着的成员"))
            runCatching {
                store.insertGroupMessage(groupId, speakAs, content, System.currentTimeMillis())
            }
        }

    suspend fun sendGroupImage(groupId: Long, speakAs: Long?, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val pending = store.insertGroupPending(
                groupId,
                speakAs,
                Message.KIND_IMAGE,
                uri.toString(),
                System.currentTimeMillis(),
            )
            finishGroupImage(store, pending)
        }

    suspend fun retryGroupImage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishGroupImage(store, messageId)
    }

    private suspend fun finishGroupImage(store: MemberStore, messageId: Long): Boolean {
        return try {
            val pending = store.groupMessage(messageId) ?: return false
            val file = ImageStore.import(app, Uri.parse(pending.text))
            store.finalizeGroup(messageId, Content.Image(file), System.currentTimeMillis())
            true
        } catch (e: Exception) {
            store.markGroupFailed(messageId)
            false
        }
    }

    /**
     * 把「我这边」的一条消息写到对话另一端的成员世界里。
     * 对方看到的永远是同一句话，只是左右方向相反。
     */
    private suspend fun mirror(store: MemberStore, message: Message) {
        val me = _active.value ?: return
        val conversation = store.conversation(message.conversationId) ?: return
        val contact = store.contact(conversation.contactId) ?: return
        val targetId = contact.memberId ?: return
        if (targetId == me.id) return
        val target = memberDao.byId(targetId) ?: return
        val targetStore = open(target)
        val targetContact = targetStore.ensureContact(me)
        val targetConversation = targetStore.conversationWith(targetContact.id)
        val fromContact = message.senderContactId == null
        var mediaName: String? = null
        if (message.media != null) {
            // 保留相对路径：自定义表情是 stickers/<文件名>，对端也放进自己的 stickers/ 子目录
            mediaName = targetStore.copyMediaIn(store.mediaFile(message.media), message.media)
        }
        targetStore.insertMirrored(
            conversationId = targetConversation,
            senderContactId = if (fromContact) targetContact.id else null,
            kind = message.kind,
            mediaName = mediaName,
            durationMs = message.durationMs,
            text = message.text,
            createdAt = message.createdAt,
            unread = fromContact,
        )
    }

    /* ------------------------------------------------------------------ 开关 */

    /** 旧版本默认开启截屏限制；升级后强制关闭一次，之后仍可由主人在「我」页里自行打开。 */
    private fun initialSecure(): Boolean {
        if (!prefs.getBoolean(KEY_SECURE_RESET, false)) {
            prefs.edit()
                .putBoolean(KEY_SECURE, false)
                .putBoolean(KEY_SECURE_RESET, true)
                .apply()
            return false
        }
        return prefs.getBoolean(KEY_SECURE, false)
    }

    fun setSecure(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SECURE, enabled).apply()
        _secure.value = enabled
    }

    fun setGate(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GATE, enabled).apply()
        _gate.value = enabled
    }

    /** 修改空间名：空白不接受，成功写入后所有页面立即更新。 */
    fun setSystemName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        prefs.edit().putString(KEY_NAME, trimmed).apply()
        _systemName.value = trimmed
        return true
    }

    fun launch(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    companion object {
        const val DEFAULT_NAME = "长夜听雪"
        private const val KEY_ONBOARDED = "onboarded"
        private const val KEY_NAME = "space_name"
        private const val KEY_ACTIVE = "active_member"
        private const val KEY_SECURE = "secure_screen"
        private const val KEY_SECURE_RESET = "secure_screen_reset_once"
        private const val KEY_GATE = "gate_before_switch"
    }
}
