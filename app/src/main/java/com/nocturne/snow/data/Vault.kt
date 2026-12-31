package com.nocturne.snow.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.media.VideoStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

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
    internal val systemDb = Room.databaseBuilder(app, SystemDatabase::class.java, "system.db")
        .addMigrations(
            SystemDatabase.MIGRATION_1_2,
            SystemDatabase.MIGRATION_2_3,
            SystemDatabase.MIGRATION_3_4,
            SystemDatabase.MIGRATION_4_5,
            SystemDatabase.MIGRATION_5_6,
            SystemDatabase.MIGRATION_6_7,
            SystemDatabase.MIGRATION_7_8,
            SystemDatabase.MIGRATION_8_9,
        )
        .build()
    internal val memberDao = systemDb.memberDao()
    private val keptDao = systemDb.keptMessageDao()
    private val sharedDao = systemDb.sharedMomentDao()
    internal val aiServiceDao = systemDb.aiServiceDao()
    internal val aiProfileDao = systemDb.aiProfileDao()
    internal val aiPendingDao = systemDb.aiPendingRoundDao()
    internal val aiExtrasDao = systemDb.aiExtrasDao()
    internal val aiMemoryDao = systemDb.aiMemoryDao()
    internal val aiExpressionDao = systemDb.aiExpressionDao()
    internal val aiAffectionDao = systemDb.aiAffectionDao()
    internal val aiRelationStateDao = systemDb.aiRelationStateDao()
    internal val aiScheduledMessageDao = systemDb.aiScheduledMessageDao()
    internal val aiGroupStateDao = systemDb.aiGroupStateDao()
    internal val aiMcpSettingDao = systemDb.aiMcpSettingDao()
    internal val aiMcpLogDao = systemDb.aiMcpLogDao()
    private val momentMigrationLock = Mutex()
    private val aiCreateLock = Mutex()

    /** 应用级协程作用域：离开聊天页之后还要落草稿、关数据库，都用它。 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** AI 成员的配置与私聊回复编排。 */
    val ai: AiEngine = AiEngine(this)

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

    private val _pendingShare = MutableStateFlow<Uri?>(null)
    /** 外部分享进来、还没选好收件人的图片 Uri；null 表示没有待处理的分享。 */
    val pendingShare: StateFlow<Uri?> = _pendingShare

    /** 记下待发送的外部分享图片；传 null 表示取消或已处理完。 */
    fun setPendingShare(uri: Uri?) {
        _pendingShare.value = uri
    }

    /* ------------------------------------------------------------------ AI 通知与跳转 */

    private val _notifyMention = MutableStateFlow(prefs.getBoolean(KEY_NOTIFY_MENTION, true))
    /** 「被@时发送系统通知」开关，默认开。 */
    val notifyMentionEnabled: StateFlow<Boolean> = _notifyMention

    private val _notifyAiMessage = MutableStateFlow(prefs.getBoolean(KEY_NOTIFY_AI_MESSAGE, true))
    /** 「后台收到 AI 消息时发送系统通知」开关，默认开。 */
    val notifyAiMessageEnabled: StateFlow<Boolean> = _notifyAiMessage

    fun setNotifyMention(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_MENTION, enabled).apply()
        _notifyMention.value = enabled
    }

    fun setNotifyAiMessage(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_AI_MESSAGE, enabled).apply()
        _notifyAiMessage.value = enabled
    }

    private val _showAttribution = MutableStateFlow(prefs.getBoolean(KEY_SHOW_ATTRIBUTION, false))
    /** 是否在消息下方显示「代发归属」小字；默认关闭，归属记录本身始终秘密保存。 */
    val showAttribution: StateFlow<Boolean> = _showAttribution

    fun setShowAttribution(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_ATTRIBUTION, enabled).apply()
        _showAttribution.value = enabled
    }

    /** 系统通知权限是否已经请求过（拒绝后不反复弹）。 */
    fun shouldRequestNotificationPermission(): Boolean =
        !NotificationHelper.hasPermission(app) && !prefs.getBoolean(KEY_NOTIFY_PERM_ASKED, false)

    fun markNotificationPermissionAsked() {
        prefs.edit().putBoolean(KEY_NOTIFY_PERM_ASKED, true).apply()
    }

    /** 点击 AI 通知后要打开的私聊目标；由 MemberSpace 消费。 */
    data class AiChatTarget(val humanMemberId: Long, val aiMemberId: Long)

    private val _pendingOpenChat = MutableStateFlow<AiChatTarget?>(null)
    val pendingOpenChat: StateFlow<AiChatTarget?> = _pendingOpenChat

    fun requestOpenAiChat(humanMemberId: Long, aiMemberId: Long) {
        _pendingOpenChat.value = AiChatTarget(humanMemberId, aiMemberId)
    }

    fun consumeOpenAiChat() {
        _pendingOpenChat.value = null
    }

    /** 点击被@提醒后要打开的群聊目标；由 MemberSpace 消费。 */
    private val _pendingOpenMention = MutableStateFlow<NotificationHelper.MentionTarget?>(null)
    val pendingOpenMention: StateFlow<NotificationHelper.MentionTarget?> = _pendingOpenMention

    fun requestOpenMention(target: NotificationHelper.MentionTarget) {
        _pendingOpenMention.value = target
    }

    fun consumeOpenMention() {
        _pendingOpenMention.value = null
    }

    private val _aiTyping = MutableStateFlow<Set<Pair<Long, Long>>>(emptySet())
    /** 正在按节奏发主动/定时消息的私聊（人类成员 id 对 会话 id）：聊天页据此显示「正在输入…」。 */
    val aiTyping: StateFlow<Set<Pair<Long, Long>>> = _aiTyping

    fun setAiTyping(humanMemberId: Long, conversationId: Long, typing: Boolean) {
        val key = humanMemberId to conversationId
        _aiTyping.value = if (typing) _aiTyping.value + key else _aiTyping.value - key
    }

    internal fun appContext(): Context = app

    /** AI 专属文件柜根目录：filesDir/ai_workspace/<aiMemberId>/。 */
    fun aiWorkspaceRoot(memberId: Long): File = AiFileWorkspace.root(app.filesDir, memberId)

    /** AI 表情引用/看图用的临时目录（cacheDir/ai_refs）。 */
    internal fun aiRefsCacheDir(): File = File(app.cacheDir, "ai_refs").apply { mkdirs() }

    suspend fun awaitReadyOrNull(): Boolean = withTimeoutOrNull(9000L) {
        phase.first { it != Phase.Loading }
        phase.value == Phase.Ready
    } ?: false

    fun onAppForeground() {
        scope.launch { runCatching { ai.onAppForeground() } }
    }

    fun onAppBackground() {
        scope.launch { runCatching { ai.onAppBackground() } }
    }

    private val viewingLock = Any()
    private val _viewing = MutableStateFlow<Map<Long, Long>>(emptyMap())

    /** 界面登记「当前正打开着哪位成员的哪段私聊」：AI 回复落库时据此决定是否计未读。 */
    fun setViewingConversation(memberId: Long, conversationId: Long) {
        synchronized(viewingLock) {
            _viewing.value = _viewing.value + (memberId to conversationId)
        }
    }

    fun clearViewingConversation(memberId: Long, conversationId: Long) {
        synchronized(viewingLock) {
            val current = _viewing.value
            if (current[memberId] == conversationId) _viewing.value = current - memberId
        }
    }

    fun isViewingConversation(memberId: Long, conversationId: Long): Boolean =
        _viewing.value[memberId] == conversationId

    /** 已打开的成员世界（按最近使用淘汰，当前成员永不被淘汰）。 */
    private val cache = LinkedHashMap<Long, MemberStore>(4, 0.75f, true)

    init {
        runCatching { NotificationHelper.ensureChannels(app) }
        scope.launch {
            runCatching { ensureAdminExists() }
            runCatching { ai.ensureBuiltinService() }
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
        cache[member.id]?.let {
            it.memberName = member.name
            return it
        }
        val db = Room.databaseBuilder(app, MemberDatabase::class.java, dbName(member.id))
            .addMigrations(*MemberDatabase.MIGRATIONS)
            .build()
        val store = MemberStore(
            memberId = member.id,
            db = db,
            mediaDir = File(File(app.filesDir, "members/${member.id}"), "media"),
            avatarsDir = File(app.filesDir, "avatars"),
            keepTexts = { items -> writeKeptTexts(items) },
            memberName = member.name,
        )
        cache[member.id] = store
        // 旧版本建的群没有管理员记录：补一位当前世界的主人当默认管理员，不影响新群
        scope.launch { runCatching { store.ensureLegacyGroupAdmins(member.id) } }
        while (cache.size > 3) {
            val victim = cache.entries.firstOrNull { it.key != _active.value?.id } ?: break
            cache.remove(victim.key)
            runCatching { victim.value.close() }
        }
        store
    }

    /* ------------------------------------------------------------------ 暗存的文字 */

    /** 所有被暗存的纯文字（删除会话、清空记录、请离成员时留存），只读查看用。 */
    fun observeKeptMessages(): Flow<List<KeptMessage>> = keptDao.observeAll()

    /** 暗存文字的实时条数，设置页入口显示用。 */
    fun observeKeptCount(): Flow<Int> = keptDao.observeCount()

    suspend fun clearKeptMessages() {
        keptDao.deleteAll()
    }

    private suspend fun writeKeptTexts(items: List<KeptText>) {
        if (items.isEmpty()) return
        val now = System.currentTimeMillis()
        keptDao.insertAll(
            items.map {
                KeptMessage(
                    sourceType = it.sourceType,
                    sourceName = it.sourceName,
                    senderName = it.senderName,
                    text = it.text,
                    createdAt = it.createdAt,
                    keptAt = now,
                )
            },
        )
    }

    /* ------------------------------------------------------------------ 共享朋友圈与成员标签 */

    private fun momentsDir(): File = File(app.filesDir, "moments")

    /** 共享朋友圈图片目录下的文件；名字非法（含路径分隔符或 ..）时返回 null。 */
    fun sharedMomentFile(name: String): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        return File(momentsDir(), name)
    }

    private fun deleteSharedMomentFiles(names: List<String>) {
        names.forEach { name -> runCatching { sharedMomentFile(name)?.delete() } }
    }

    /** 当前成员 [viewerId] 可见的共享朋友圈动态（时间倒序），每条带点赞与评论。 */
    fun observeMomentFeed(viewerId: Long): Flow<List<SharedMomentView>> = combine(
        sharedDao.observeMoments(),
        sharedDao.observeLikes(),
        sharedDao.observeComments(),
        sharedDao.observeTagLinks(),
    ) { moments, likes, comments, links ->
        val viewerTags = links.filter { it.memberId == viewerId }.map { it.tagId }.toSet()
        val likesBy = likes.groupBy { it.momentId }
        val commentsBy = comments.groupBy { it.momentId }
        moments.filter { isSharedMomentVisible(it, viewerId, viewerTags) }.map { moment ->
            SharedMomentView(
                moment = moment,
                likes = likesBy[moment.id].orEmpty(),
                comments = commentsBy[moment.id].orEmpty(),
            )
        }
    }

    /** 当前成员可见的真实动态数，供「我」页入口显示。 */
    fun observeMomentCount(viewerId: Long): Flow<Int> =
        observeMomentFeed(viewerId).map { it.size }.distinctUntilChanged()

    /** 所有成员共享的标签。 */
    fun observeMemberTags(): Flow<List<MemberTag>> = sharedDao.observeTags()

    /** 所有标签与成员的关联。 */
    fun observeMemberTagLinks(): Flow<List<MemberTagLink>> = sharedDao.observeTagLinks()

    /** 发布 / 点赞 / 评论时解析出的共享身份。 */
    private data class MomentActor(
        val memberId: Long?,
        val contactId: Long?,
        val ownerMemberId: Long,
        val key: String,
        val name: String,
        val tint: String,
        val avatar: String,
    )

    /** 把当前世界里的一个身份（null = 我，否则通讯录联系人）解析成共享记录里保存的身份。 */
    private suspend fun resolveMomentActor(store: MemberStore, owner: Member, contactId: Long?): MomentActor? {
        if (contactId == null) {
            val live = memberDao.byId(owner.id) ?: owner
            return MomentActor(
                memberId = live.id,
                contactId = null,
                ownerMemberId = owner.id,
                key = "m:${live.id}",
                name = live.name,
                tint = live.tint,
                avatar = live.avatar,
            )
        }
        val contact = store.contact(contactId) ?: return null
        val memberId = contact.memberId
        if (memberId != null) {
            val live = memberDao.byId(memberId)
            return MomentActor(
                memberId = memberId,
                contactId = contact.id,
                ownerMemberId = owner.id,
                key = "m:$memberId",
                name = live?.name ?: contact.name,
                tint = live?.tint ?: contact.tint,
                avatar = live?.avatar ?: contact.avatar,
            )
        }
        return MomentActor(
            memberId = null,
            contactId = contact.id,
            ownerMemberId = owner.id,
            key = "c:${owner.id}:${contact.id}",
            name = contact.name,
            tint = contact.tint,
            avatar = contact.avatar,
        )
    }

    /**
     * 以当前醒着的成员身份发布一条共享动态：作者可选「我」或当前世界通讯录里的任一联系人。
     * 可以只发文字、最多 9 张图片和 / 或 1 段视频；三者不能同时为空。
     * SELECTED 时 visibleTagIds 与 visibleMemberIds 至少选一个，否则视为无效。
     * @return 新动态 id；校验失败或写入失败返回 null。
     */
    suspend fun publishSharedMoment(
        authorContactId: Long?,
        text: String,
        imageFiles: List<File>,
        visibility: String,
        visibleTagIds: List<Long>,
        visibleMemberIds: List<Long>,
        videoFile: File? = null,
        videoDurationMs: Int = 0,
    ): Long? = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext null
        val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext null
        val cleanText = text.trim()
        val files = imageFiles.take(SharedMoment.MAX_MEDIA)
        if (cleanText.isEmpty() && files.isEmpty() && videoFile == null) return@withContext null
        val author = resolveMomentActor(store, owner, authorContactId) ?: return@withContext null
        val vis = when (visibility) {
            SharedMoment.VISIBILITY_SELECTED, SharedMoment.VISIBILITY_PRIVATE -> visibility
            else -> SharedMoment.VISIBILITY_PUBLIC
        }
        val tagIds: List<Long>
        val memberIds: List<Long>
        if (vis == SharedMoment.VISIBILITY_SELECTED) {
            val allTags = sharedDao.allTags().map { it.id }.toSet()
            val allMembers = memberDao.all().map { it.id }.toSet()
            tagIds = visibleTagIds.distinct().filter { it in allTags }
            memberIds = visibleMemberIds.distinct().filter { it in allMembers }
            if (tagIds.isEmpty() && memberIds.isEmpty()) return@withContext null
        } else {
            tagIds = emptyList()
            memberIds = emptyList()
        }
        val dir = momentsDir()
        if ((files.isNotEmpty() || videoFile != null) && !dir.exists() && !dir.mkdirs()) return@withContext null
        val copied = mutableListOf<String>()
        try {
            val names = files.map { source ->
                val name = "${UUID.randomUUID()}.jpg"
                source.copyTo(File(dir, name), overwrite = true)
                copied += name
                name
            }
            var videoName = ""
            if (videoFile != null) {
                val ext = videoFile.extension.lowercase()
                    .takeIf { it.isNotBlank() && it.all { c -> c in 'a'..'z' || c in '0'..'9' } }
                    ?: "mp4"
                videoName = "${UUID.randomUUID()}.$ext"
                copied += videoName
                videoFile.copyTo(File(dir, videoName), overwrite = true)
            }
            val id = sharedDao.insertMoment(
                SharedMoment(
                    authorMemberId = author.memberId,
                    authorName = author.name,
                    authorTint = author.tint,
                    authorAvatar = author.avatar,
                    ownerMemberId = owner.id,
                    text = cleanText,
                    media = names.joinToString("\n"),
                    video = videoName,
                    videoDurationMs = if (videoName.isEmpty()) 0 else videoDurationMs.coerceAtLeast(0),
                    visibility = vis,
                    visibleTagIds = tagIds.joinToString(","),
                    visibleMemberIds = memberIds.joinToString(","),
                    createdAt = System.currentTimeMillis(),
                ),
            )
            if (id <= 0L) {
                copied.forEach { runCatching { File(dir, it).delete() } }
                return@withContext null
            }
            id
        } catch (e: Exception) {
            copied.forEach { runCatching { File(dir, it).delete() } }
            if (e is CancellationException) throw e
            null
        }
    }

    /**
     * 删除一条共享动态：只有发布者本人能删（以成员身份发的是该成员账号，以普通联系人发的是世界主人）；
     * 点赞与评论靠外键级联删除，共享图片与视频文件也一并删掉。
     */
    suspend fun deleteSharedMoment(momentId: Long): Boolean = withContext(Dispatchers.IO) {
        val caller = _active.value ?: return@withContext false
        val moment = sharedDao.momentById(momentId) ?: return@withContext false
        if (!canDeleteSharedMoment(moment, caller.id)) return@withContext false
        sharedDao.deleteMoment(momentId)
        val files = splitSharedMomentMedia(moment.media) +
            listOfNotNull(moment.video.takeIf { it.isNotBlank() })
        deleteSharedMomentFiles(files)
        true
    }

    /** 切换某身份对某条共享动态的赞：同一身份（actorKey）只能有一个赞，重复点赞由代码防重。 */
    suspend fun toggleSharedMomentLike(momentId: Long, actorContactId: Long?): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val actor = resolveMomentActor(store, owner, actorContactId) ?: return@withContext false
            var liked = false
            systemDb.withTransaction {
                if (sharedDao.momentById(momentId) == null) return@withTransaction
                if (sharedDao.hasLike(momentId, actor.key)) {
                    sharedDao.deleteLike(momentId, actor.key)
                } else {
                    liked = sharedDao.insertLike(
                        SharedMomentLike(
                            momentId = momentId,
                            actorKey = actor.key,
                            actorMemberId = actor.memberId,
                            actorContactId = actor.contactId,
                            actorOwnerMemberId = actor.ownerMemberId,
                            actorName = actor.name,
                            actorTint = actor.tint,
                            actorAvatar = actor.avatar,
                            createdAt = System.currentTimeMillis(),
                        ),
                    ) > 0L
                }
            }
            liked
        }

    /** 以某身份给共享动态加评论；内容去空白后不能为空。返回评论 id，失败返回 null。 */
    suspend fun addSharedMomentComment(momentId: Long, actorContactId: Long?, text: String): Long? =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext null
            val store = _store.value ?: return@withContext null
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext null
            val actor = resolveMomentActor(store, owner, actorContactId) ?: return@withContext null
            var id = 0L
            systemDb.withTransaction {
                if (sharedDao.momentById(momentId) == null) return@withTransaction
                id = sharedDao.insertComment(
                    SharedMomentComment(
                        momentId = momentId,
                        actorKey = actor.key,
                        actorMemberId = actor.memberId,
                        actorContactId = actor.contactId,
                        actorOwnerMemberId = actor.ownerMemberId,
                        actorName = actor.name,
                        actorTint = actor.tint,
                        actorAvatar = actor.avatar,
                        text = clean,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
            if (id > 0L) id else null
        }

    suspend fun deleteSharedMomentComment(commentId: Long) {
        withContext(Dispatchers.IO) { sharedDao.deleteComment(commentId) }
    }

    /** 新建一个共享标签：名称去空白后不能为空、不能重名。返回标签 id，失败返回 null。 */
    suspend fun createMemberTag(rawName: String): Long? = withContext(Dispatchers.IO) {
        val name = rawName.trim()
        if (name.isEmpty()) return@withContext null
        if (sharedDao.tagByName(name) != null) return@withContext null
        val id = sharedDao.insertTag(MemberTag(name = name, createdAt = System.currentTimeMillis()))
        if (id > 0L) id else null
    }

    /** 删除标签：成员本身不受影响，标签与成员的关联靠外键级联清掉。 */
    suspend fun deleteMemberTag(tagId: Long) {
        withContext(Dispatchers.IO) { sharedDao.deleteTag(tagId) }
    }

    /** 勾选 / 取消某位成员的某个标签，实时落库。 */
    suspend fun setMemberTag(tagId: Long, memberId: Long, linked: Boolean) {
        withContext(Dispatchers.IO) {
            if (linked) {
                if (sharedDao.tagById(tagId) != null && memberDao.byId(memberId) != null) {
                    sharedDao.insertTagLink(MemberTagLink(tagId, memberId))
                }
            } else {
                sharedDao.deleteTagLink(tagId, memberId)
            }
        }
    }

    /**
     * 升级后首次进入 Ready 时，把所有成员库里的旧朋友圈迁入共享表：
     * 作者与点赞 / 评论身份按「成员 → 成员 id，普通联系人 → 快照」映射；旧动态一律 PUBLIC；
     * 图片复制进 filesDir/moments/（旧文件保留不删）；旧表保留。
     * 失败只记日志、不设标记，下次进入 Ready 再试。
     */
    private suspend fun migrateLegacyMomentsIfNeeded() = withContext(Dispatchers.IO) {
        momentMigrationLock.withLock {
            if (prefs.getBoolean(KEY_MOMENTS_MIGRATED, false)) return@withLock
            val snapshots = mutableListOf<Triple<Member, MemberStore, LegacyMomentsSnapshot>>()
            for (m in memberDao.all()) {
                val store = open(m)
                val snap = runCatching { store.legacyMomentsSnapshot() }.getOrNull() ?: continue
                if (!snap.isEmpty) snapshots += Triple(m, store, snap)
            }
            val dir = momentsDir()
            val copiedFiles = mutableListOf<File>()
            try {
                systemDb.withTransaction {
                    for ((member, store, snap) in snapshots) {
                        val owner = memberDao.byId(member.id) ?: member
                        val contacts = store.allContacts().associateBy { it.id }
                        val idMap = mutableMapOf<Long, Long>()
                        for (old in snap.moments) {
                            val author = legacyActor(owner, contacts[old.authorContactId], old.authorContactId)
                            val mediaNames = splitMomentMedia(old.media).mapNotNull { name ->
                                val src = store.mediaFile(name)
                                if (!src.isFile) return@mapNotNull null
                                if (!dir.exists() && !dir.mkdirs()) return@mapNotNull null
                                val targetName = "${UUID.randomUUID()}.jpg"
                                val dst = File(dir, targetName)
                                if (runCatching { src.copyTo(dst, overwrite = true) }.isSuccess) {
                                    copiedFiles += dst
                                    targetName
                                } else {
                                    null
                                }
                            }
                            val newId = sharedDao.insertMoment(
                                SharedMoment(
                                    authorMemberId = author.memberId,
                                    authorName = author.name,
                                    authorTint = author.tint,
                                    authorAvatar = author.avatar,
                                    ownerMemberId = owner.id,
                                    text = old.text,
                                    media = mediaNames.joinToString("\n"),
                                    visibility = SharedMoment.VISIBILITY_PUBLIC,
                                    createdAt = old.createdAt,
                                ),
                            )
                            if (newId > 0L) idMap[old.id] = newId
                        }
                        for (like in snap.likes) {
                            val newMomentId = idMap[like.momentId] ?: continue
                            val actor = legacyActor(owner, contacts[like.authorContactId], like.authorContactId)
                            sharedDao.insertLike(
                                SharedMomentLike(
                                    momentId = newMomentId,
                                    actorKey = actor.key,
                                    actorMemberId = actor.memberId,
                                    actorContactId = actor.contactId,
                                    actorOwnerMemberId = actor.ownerMemberId,
                                    actorName = actor.name,
                                    actorTint = actor.tint,
                                    actorAvatar = actor.avatar,
                                    createdAt = like.createdAt,
                                ),
                            )
                        }
                        for (comment in snap.comments) {
                            val newMomentId = idMap[comment.momentId] ?: continue
                            val actor = legacyActor(owner, contacts[comment.authorContactId], comment.authorContactId)
                            sharedDao.insertComment(
                                SharedMomentComment(
                                    momentId = newMomentId,
                                    actorKey = actor.key,
                                    actorMemberId = actor.memberId,
                                    actorContactId = actor.contactId,
                                    actorOwnerMemberId = actor.ownerMemberId,
                                    actorName = actor.name,
                                    actorTint = actor.tint,
                                    actorAvatar = actor.avatar,
                                    text = comment.text,
                                    createdAt = comment.createdAt,
                                ),
                            )
                        }
                    }
                }
                prefs.edit().putBoolean(KEY_MOMENTS_MIGRATED, true).apply()
            } catch (e: Exception) {
                copiedFiles.forEach { runCatching { it.delete() } }
                if (e is CancellationException) throw e
                Log.w(TAG, "migrate legacy moments failed", e)
            }
        }
    }

    /** 旧朋友圈里的一个身份：null 表示该世界的「我」，否则按联系人映射到成员或普通联系人快照。 */
    private suspend fun legacyActor(owner: Member, contact: Contact?, rawContactId: Long?): MomentActor {
        if (rawContactId == null) {
            return MomentActor(
                memberId = owner.id,
                contactId = null,
                ownerMemberId = owner.id,
                key = "m:${owner.id}",
                name = owner.name,
                tint = owner.tint,
                avatar = owner.avatar,
            )
        }
        if (contact == null) {
            return MomentActor(
                memberId = null,
                contactId = null,
                ownerMemberId = owner.id,
                key = "c:${owner.id}:missing:$rawContactId",
                name = "已离开的成员",
                tint = "songyan",
                avatar = "",
            )
        }
        val memberId = contact.memberId
        if (memberId != null) {
            val live = memberDao.byId(memberId)
            return MomentActor(
                memberId = memberId,
                contactId = contact.id,
                ownerMemberId = owner.id,
                key = "m:$memberId",
                name = live?.name ?: contact.name,
                tint = live?.tint ?: contact.tint,
                avatar = live?.avatar ?: contact.avatar,
            )
        }
        return MomentActor(
            memberId = null,
            contactId = contact.id,
            ownerMemberId = owner.id,
            key = "c:${owner.id}:${contact.id}",
            name = contact.name,
            tint = contact.tint,
            avatar = contact.avatar,
        )
    }

    private suspend fun activate(member: Member) {
        val store = open(member)
        prefs.edit().putLong(KEY_ACTIVE, member.id).apply()
        // 先登记醒着的成员，保证后续跨成员同步时缓存不会把当前世界淘汰掉
        _active.value = member
        _store.value = store
        ensureWorldContacts(store)
        store.ensureDefaultGroup()
        // 升级前的旧群幂等补齐到各成员参与者世界（默认全员群不在这里逐个打开）
        runCatching { backfillLegacyGroups(store) }.onFailure { Log.w(TAG, "backfill legacy groups failed", it) }
        // 升级后首次进入 Ready：把旧的朋友圈数据迁入共享表（失败不影响启动，下次再试）
        runCatching { migrateLegacyMomentsIfNeeded() }.onFailure { Log.w(TAG, "migrate legacy moments failed", it) }
        // 默认 AI 成员「麦麦」只自动入住一次；之后被请走不会自动重建
        runCatching { ensureDefaultAiIfNeeded() }.onFailure { Log.w(TAG, "ensure default ai failed", it) }
        _phase.value = Phase.Ready
        // 上次杀 App 时没来得及回复的 AI 轮次：24 小时内补生成一次
        runCatching { ai.recoverOnStartup() }.onFailure { Log.w(TAG, "recover ai rounds failed", it) }
        // 记忆衰减、主动陪伴与定时消息检查、系统闹钟预约
        runCatching { ai.onAppReady() }.onFailure { Log.w(TAG, "ai onAppReady failed", it) }
    }

    /** 让某位成员世界的通讯录与 system.db 里的全部同住成员保持一致。 */
    private suspend fun ensureWorldContacts(store: MemberStore) {
        store.syncContacts(memberDao.all().filter { it.id != store.memberId })
    }

    /* ------------------------------------------------------------------ 引导 */

    suspend fun completeOnboarding(spaceName: String, member: Member): Boolean {
        val name = spaceName.trim().ifEmpty { DEFAULT_NAME }
        if (member.name.isBlank()) return false
        val id = memberDao.insert(member.copy(createdAt = System.currentTimeMillis(), isAdmin = true, avatar = ""))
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

    suspend fun createMember(
        name: String,
        bio: String,
        tint: String,
        accent: String,
        mode: String,
        avatar: String = "",
    ): Boolean {
        if (name.isBlank()) return false
        val id = memberDao.insert(
            Member(
                name = name.trim(),
                bio = bio.trim(),
                tint = tint,
                accent = accent,
                mode = mode,
                createdAt = System.currentTimeMillis(),
                isAdmin = false,
                avatar = avatar,
            ),
        )
        if (id <= 0L) return false
        // 新成员自动成为所有人的好友，并自动加入所有人的全员群；新成员自己的世界也初始化好联系人与全员群
        syncAllWorldsDefaults()
        return true
    }

    /**
     * 请一位 AI 成员住进来：和普通成员一样同步通讯录与全员群，同时写入独立的 AI 配置。
     * [persona] 留空时用默认人设模板（把模板里的名字换成新成员的名字）。
     */
    suspend fun createAiMember(
        name: String,
        bio: String,
        tint: String,
        accent: String = "qinglan",
        mode: String = "SYSTEM",
        avatar: String = "",
        persona: String = "",
    ): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return false
        val now = System.currentTimeMillis()
        val id = memberDao.insert(
            Member(
                name = cleanName,
                bio = bio.trim(),
                tint = tint,
                accent = accent,
                mode = mode,
                createdAt = now,
                isAdmin = false,
                avatar = avatar,
                isAi = true,
            ),
        )
        if (id <= 0L) return false
        aiProfileDao.upsert(
            AiProfile(
                memberId = id,
                persona = persona.trim().ifEmpty { AiDefaults.defaultPersonaFor(cleanName) },
                updatedAt = now,
            ),
        )
        syncAllWorldsDefaults()
        return true
    }

    /** 新用户完成引导后 / 老版本升级后第一次进入 Ready 时自动请「麦麦」入住；只做一次。 */
    private suspend fun ensureDefaultAiIfNeeded() = aiCreateLock.withLock {
        if (prefs.getBoolean(KEY_DEFAULT_AI_CREATED, false)) return@withLock
        if (memberDao.all().any { it.isAi }) {
            prefs.edit().putBoolean(KEY_DEFAULT_AI_CREATED, true).apply()
            return@withLock
        }
        val ok = createAiMember(
            name = AiDefaults.DEFAULT_AI_NAME,
            bio = AiDefaults.DEFAULT_AI_BIO,
            tint = AiDefaults.DEFAULT_AI_TINT,
            accent = "qinglan",
            mode = "SYSTEM",
            avatar = "",
            persona = AiDefaults.DEFAULT_PERSONA,
        )
        if (ok) prefs.edit().putBoolean(KEY_DEFAULT_AI_CREATED, true).apply()
    }

    suspend fun updateMember(member: Member) {
        if (member.name.isBlank()) return
        // 密码与管理员身份只走各自的专用方法，避免旧界面副本把新改的值覆盖回去
        val existing = memberDao.byId(member.id) ?: member
        val oldAvatar = existing.avatar
        val merged = member.copy(passwordHash = existing.passwordHash, isAdmin = existing.isAdmin)
        memberDao.update(merged)
        synchronized(cache) { cache[merged.id]?.memberName = merged.name }
        memberDao.all().forEach { m ->
            if (m.id == merged.id) return@forEach
            runCatching {
                val store = open(m)
                store.syncContacts(listOf(merged))
                store.ensureDefaultGroup()
            }.onFailure { Log.w(TAG, "update member ${merged.id} in world ${m.id} failed", it) }
        }
        // 换了头像或恢复默认：旧头像文件不再被任何成员引用时清掉（通讯录同步已指向新头像）
        if (oldAvatar.isNotEmpty() && oldAvatar != merged.avatar && memberDao.all().none { it.avatar == oldAvatar }) {
            ImageStore.deleteAvatar(app, oldAvatar)
        }
    }

    /** 请离成员的结果：区分失败原因，供界面给出对应提示。 */
    enum class DeleteMemberResult { OK, NOT_FOUND, SELF, LAST_MEMBER, NOT_ADMIN, NEEDS_VOTE }

    /**
     * 请离某位成员：
     *  - 只有当前醒着的管理员可以请离；
     *  - 不能请离自己，也不能请离最后一位成员；
     *  - 被请离的成员存在超过 7 天时，必须在当前世界的全员群里有已定案为「同意」的请离投票
     *    （[viaVote] = true 表示由该决议执行）；否则拒绝直接删除。
     * TA 自己的世界（通讯录、对话、图片与录音）会被删除，其中纯文字先暗存；
     * 其他人世界里的联系人、对话与历史消息保留，之后给 TA 发消息会显示发送失败。
     */
    suspend fun deleteMemberResult(id: Long, viaVote: Boolean = false): DeleteMemberResult {
        val caller = _active.value ?: return DeleteMemberResult.NOT_ADMIN
        val freshCaller = memberDao.byId(caller.id) ?: return DeleteMemberResult.NOT_ADMIN
        if (!freshCaller.isAdmin) return DeleteMemberResult.NOT_ADMIN
        if (id == caller.id) return DeleteMemberResult.SELF
        val target = memberDao.byId(id) ?: return DeleteMemberResult.NOT_FOUND
        val others = memberDao.all().filter { it.id != id }
        if (others.isEmpty()) return DeleteMemberResult.LAST_MEMBER
        if (System.currentTimeMillis() - target.createdAt > REMOVAL_VOTE_AGE_MS) {
            val approved = viaVote && runCatching {
                _store.value?.hasApprovedRemovalPoll(id) ?: false
            }.getOrDefault(false)
            if (!approved) return DeleteMemberResult.NEEDS_VOTE
        }
        // 清掉与 TA 相关的 AI 配置、待生成/失败记录、记忆/表达/好感度与未完成回复
        runCatching { ai.purgeMemberData(id) }.onFailure { Log.w(TAG, "purge ai data of member $id failed", it) }
        // 删除前先打开 TA 自己的世界，把其中所有私聊与群聊的纯文字暗存；失败不影响删除主流程
        runCatching {
            val targetStore = open(target)
            targetStore.keepAllTexts(target.name)
        }.onFailure { Log.w(TAG, "keep texts of member $id failed", it) }
        // 被请离的成员不再担任任何群的群管理员；某个群只剩 TA 一位管理员时，交给该世界的主人
        for (m in others) {
            runCatching {
                val s = open(m)
                s.allGroups().forEach { g ->
                    if (g.isDefault || g.syncKey == Group.DEFAULT_SYNC_KEY) return@forEach
                    val admins = s.groupAdminIds(g.id)
                    if (id in admins) {
                        s.setGroupAdmins(g.id, (admins - id).ifEmpty { listOf(m.id) })
                    }
                }
            }.onFailure { Log.w(TAG, "cleanup group admins of member $id in world ${m.id} failed", it) }
        }
        synchronized(cache) { cache.remove(id)?.let { runCatching { it.close() } } }
        memberDao.delete(id)
        app.deleteDatabase(dbName(id))
        File(app.filesDir, "members/$id").deleteRecursively()
        return DeleteMemberResult.OK
    }

    suspend fun deleteMember(id: Long, viaVote: Boolean = false): Boolean =
        deleteMemberResult(id, viaVote) == DeleteMemberResult.OK

    /* ------------------------------------------------------------------ 账号安全 */

    /** 设置或清除某位成员的账号密码：留空（或全空白）表示不设密码。 */
    suspend fun setPassword(memberId: Long, password: String): Boolean {
        val target = memberDao.byId(memberId) ?: return false
        val clean = password.trim()
        val hash = if (clean.isEmpty()) "" else hashPassword(clean)
        memberDao.update(target.copy(passwordHash = hash))
        return true
    }

    /** 校验账号密码：成员未设密码时直接通过。 */
    fun verifyPassword(member: Member, input: String): Boolean {
        if (member.passwordHash.isEmpty()) return true
        return hashPassword(input.trim()) == member.passwordHash
    }

    /** 调整成员的管理员身份：只有当前醒着的管理员能操作，且至少保留一位管理员。 */
    suspend fun setAdmin(memberId: Long, admin: Boolean): Boolean {
        val caller = _active.value ?: return false
        val freshCaller = memberDao.byId(caller.id) ?: return false
        if (!freshCaller.isAdmin) return false
        val target = memberDao.byId(memberId) ?: return false
        if (target.isAdmin == admin) return true
        if (!admin) {
            val adminCount = memberDao.all().count { it.isAdmin }
            if (adminCount <= 1) return false
        }
        memberDao.update(target.copy(isAdmin = admin))
        return true
    }

    /** 保证至少有一位管理员：旧库/异常情况下没有管理员时，让最早住进来的成员担任。 */
    private suspend fun ensureAdminExists() {
        val all = memberDao.all()
        if (all.isNotEmpty() && all.none { it.isAdmin }) {
            memberDao.update(all.first().copy(isAdmin = true))
        }
    }

    /** 在当前成员世界的全员群发起「请某位成员离开」的单选投票（同意 / 反对）。 */
    suspend fun createRemovalPoll(target: Member): Long? = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext null
        val caller = _active.value ?: return@withContext null
        val freshCaller = memberDao.byId(caller.id) ?: return@withContext null
        if (!freshCaller.isAdmin) return@withContext null
        if (target.id == caller.id) return@withContext null
        if (memberDao.byId(target.id) == null) return@withContext null
        val group = runCatching { store.ensureDefaultGroup() }.getOrNull() ?: return@withContext null
        store.createGroupPoll(
            groupId = group.id,
            title = "请「${target.name}」离开",
            options = listOf(GroupPoll.APPROVE_TEXT, GroupPoll.REJECT_TEXT),
            multi = false,
            targetMemberId = target.id,
        )
    }

    /**
     * 让所有成员世界的全员群保持一致：每个世界都有全员群，成员 = 该世界通讯录里的全部同住成员，
     * 名字与头像色沿用当前醒着成员世界里的全员群（可能已被改名/换色）。
     */
    private suspend fun syncAllWorldsDefaults() {
        val all = memberDao.all()
        if (all.isEmpty()) return
        val canonicalMember = _active.value?.let { a -> all.firstOrNull { it.id == a.id } } ?: all.first()
        val canonical = runCatching { open(canonicalMember).ensureDefaultGroup() }.getOrNull()
        val name = canonical?.name ?: Group.DEFAULT_NAME
        val tint = canonical?.tint ?: Group.DEFAULT_TINT
        for (m in all) {
            runCatching {
                val store = open(m)
                store.syncContacts(all.filter { it.id != m.id })
                val g = store.ensureDefaultGroup()
                if (g.name != name || g.tint != tint || !g.isDefault) {
                    store.updateGroup(g.copy(name = name, tint = tint, isDefault = true))
                }
            }.onFailure { Log.w(TAG, "sync default group for world ${m.id} failed", it) }
        }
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

    /** 打开（不切换到）某位成员的世界，用于跨成员读取，例如未读统计与自检探针；顺手保证全员群存在。 */
    suspend fun storeFor(memberId: Long): MemberStore? {
        val member = memberDao.byId(memberId) ?: return null
        val store = open(member)
        runCatching { store.ensureDefaultGroup() }.onFailure { Log.w(TAG, "ensure default group for $memberId failed", it) }
        return store
    }

    /* ------------------------------------------------------------------ 发送 */

    /** 对方成员已经被请离：消息可以留在本地，但发不出去。 */
    class ContactGoneException : Exception("TA 已经离开")

    /** 这段私聊的对方是不是已经被请离的成员（memberId 指向已不存在的成员）。 */
    private suspend fun isDepartedConversation(store: MemberStore, conversationId: Long): Boolean {
        val conversation = store.conversation(conversationId) ?: return false
        val contact = store.contact(conversation.contactId) ?: return false
        val memberId = contact.memberId ?: return false
        return memberDao.byId(memberId) == null
    }

    /** 供界面判断：给已离开的成员发消息失败时给出更准确的提示。 */
    suspend fun isContactDeparted(conversationId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        isDepartedConversation(store, conversationId)
    }

    /** 跨成员世界对账用的消息稳定标识（32 位小写十六进制）。 */
    private fun newSyncId(): String = UUID.randomUUID().toString().replace("-", "")

    /** 代发归属：以别人身份说话时，记下此刻醒着的真实账号；本人身份发的返回 null。 */
    private fun actorFor(speakAs: Long?): Member? = if (speakAs == null) null else _active.value

    suspend fun send(
        conversationId: Long,
        speakAs: Long?,
        content: Content,
        quoteText: String = "",
    ): Result<Message> =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext Result.failure(IllegalStateException("没有醒着的成员"))
            runCatching {
                val now = System.currentTimeMillis()
                val departed = isDepartedConversation(store, conversationId)
                val mentions = if (content is Content.Text) privateMentions(store, conversationId, content.text) else ""
                val actor = actorFor(speakAs)
                val message = store.insert(
                    conversationId = conversationId,
                    senderContactId = speakAs,
                    content = content,
                    createdAt = now,
                    unread = false,
                    status = if (departed) Message.STATUS_FAILED else Message.STATUS_SENT,
                    quoteText = quoteText,
                    mentions = mentions,
                    syncId = newSyncId(),
                    actorName = actor?.name.orEmpty(),
                    actorMemberId = actor?.id,
                )
                if (departed) throw ContactGoneException()
                mirror(store, message)
                // 人类以「我」的身份给 AI 成员发消息：交给 AI 回复编排（文字/图片/语音/表情都会走这里）
                if (speakAs == null) {
                    memberDao.byId(store.memberId)?.let { owner -> ai.onHumanMessage(owner, store, message) }
                }
                message
            }
        }

    /**
     * 发送图片：先登记一条「发送中」，落盘成功后补全并镜像；失败则留下一条可重发的失败消息。
     * 对方成员已被请离时只留下失败消息，不镜像、不成功返回。
     * @return true 表示图片已成功发出。
     */
    suspend fun sendImage(
        conversationId: Long,
        speakAs: Long?,
        uri: Uri,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val now = System.currentTimeMillis()
            val actor = actorFor(speakAs)
            val pending = store.insertPending(
                conversationId,
                speakAs,
                Message.KIND_IMAGE,
                uri.toString(),
                now,
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
            )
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
            if (isDepartedConversation(store, pending.conversationId)) {
                store.markFailed(messageId)
                return false
            }
            val file = ImageStore.import(app, Uri.parse(pending.text))
            store.finalize(messageId, Content.Image(file), System.currentTimeMillis())
            val sent = store.message(messageId) ?: return false
            mirror(store, sent)
            if (sent.senderContactId == null) {
                memberDao.byId(store.memberId)?.let { owner -> ai.onHumanMessage(owner, store, sent) }
            }
            true
        } catch (e: Exception) {
            store.markFailed(messageId)
            false
        }
    }

    /**
     * 发送视频：先登记一条「发送中」占位（text 暂存 Uri），再把视频原样复制进成员媒体目录、
     * 读出时长并补全镜像；失败留下可重发的失败消息。对方已被请离时只留下失败消息。
     * @return true 表示视频已成功发出。
     */
    suspend fun sendVideo(
        conversationId: Long,
        speakAs: Long?,
        uri: Uri,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val now = System.currentTimeMillis()
            val actor = actorFor(speakAs)
            val pending = store.insertPending(
                conversationId,
                speakAs,
                Message.KIND_VIDEO,
                uri.toString(),
                now,
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
            )
            finishVideo(store, pending)
        }

    /** 重发一条失败的视频消息。 */
    suspend fun retryVideo(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishVideo(store, messageId)
    }

    private suspend fun finishVideo(store: MemberStore, messageId: Long): Boolean {
        var temp: File? = null
        return try {
            val pending = store.message(messageId) ?: return false
            if (isDepartedConversation(store, pending.conversationId)) {
                store.markFailed(messageId)
                return false
            }
            val uri = Uri.parse(pending.text)
            val file = VideoStore.import(app, uri)
            temp = file
            val duration = VideoStore.durationMs(file)
            val ext = file.extension.ifBlank { "mp4" }
            store.finalize(messageId, Content.Video(file, duration, ext), System.currentTimeMillis())
            val sent = store.message(messageId) ?: return false
            mirror(store, sent)
            if (sent.senderContactId == null) {
                memberDao.byId(store.memberId)?.let { owner -> ai.onHumanMessage(owner, store, sent) }
            }
            true
        } catch (e: Exception) {
            runCatching { temp?.delete() }
            store.markFailed(messageId)
            false
        }
    }

    /**
     * 发送任意文件：先登记一条「发送中」占位（text 存原始文件名、media 暂存 Uri），
     * 再把系统文件选择器返回的内容流式复制进成员媒体目录、补全并镜像；失败留下可重发的失败消息。
     * 对方成员已被请离时只留下失败消息，不镜像、不成功返回。
     * @return true 表示文件已成功发出。
     */
    suspend fun sendFile(
        conversationId: Long,
        speakAs: Long?,
        uri: Uri,
        displayName: String,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val now = System.currentTimeMillis()
            val name = cleanFileName(displayName)
            val actor = actorFor(speakAs)
            val pending = store.insertFilePending(
                conversationId,
                speakAs,
                name,
                uri.toString(),
                now,
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
            )
            finishFile(store, pending)
        }

    /** 重发一条失败的文件消息：沿用消息里保存的 Uri 与原始文件名重新复制落盘。 */
    suspend fun retryFile(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishFile(store, messageId)
    }

    private suspend fun finishFile(store: MemberStore, messageId: Long): Boolean {
        var temp: File? = null
        return try {
            val pending = store.message(messageId) ?: return false
            if (isDepartedConversation(store, pending.conversationId)) {
                store.markFailed(messageId)
                return false
            }
            val uri = Uri.parse(pending.media ?: throw IOException("缺少文件地址"))
            val name = pending.text.ifBlank { "文件" }
            val copied = copyUriToTemp(uri)
            temp = copied
            store.finalize(messageId, Content.File(copied, name), System.currentTimeMillis())
            val sent = store.message(messageId) ?: return false
            mirror(store, sent)
            if (sent.senderContactId == null) {
                memberDao.byId(store.memberId)?.let { owner -> ai.onHumanMessage(owner, store, sent) }
            }
            true
        } catch (e: Exception) {
            runCatching { temp?.delete() }
            store.markFailed(messageId)
            false
        }
    }

    /** 把文件 Uri 的内容流式复制到 cacheDir 临时文件（256KB 缓冲）；失败时清理临时文件。 */
    private fun copyUriToTemp(uri: Uri): File {
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("无法读取这个文件")
        val temp = File(app.cacheDir, "file_${UUID.randomUUID()}.tmp")
        try {
            input.use { src ->
                FileOutputStream(temp).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { temp.delete() }
            throw e
        }
        return temp
    }

    private fun cleanFileName(displayName: String): String = displayName.trim().ifBlank { "文件" }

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

    /* ------------------------------------------------------------------ 群聊发送与跨成员镜像 */

    /** 发送一条群消息：写入当前成员世界后，镜像到群内其他同住成员参与者的世界。 */
    suspend fun sendGroup(
        groupId: Long,
        speakAs: Long?,
        content: Content,
        quoteText: String = "",
    ): Result<GroupMessage> =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext Result.failure(IllegalStateException("没有醒着的成员"))
            runCatching {
                val plan = computeGroupMentionPlan(store, groupId, speakAs, content)
                val actor = actorFor(speakAs)
                val message = store.insertGroupMessage(
                    groupId = groupId,
                    senderContactId = speakAs,
                    content = content,
                    createdAt = System.currentTimeMillis(),
                    mentions = plan.mentions,
                    mentionMe = plan.flags.mentionMe,
                    mentionRead = plan.flags.mentionRead,
                    mentionName = plan.flags.mentionName,
                    quoteText = quoteText,
                    syncId = newSyncId(),
                    actorName = actor?.name.orEmpty(),
                    actorMemberId = actor?.id,
                )
                runCatching { mirrorGroupMessage(store, groupId, message) }
                    .onFailure { Log.w(TAG, "mirror group message failed", it) }
                if (plan.flags.mentionMe) {
                    store.group(groupId)?.let { group ->
                        notifyMentionForWorld(
                            targetMemberId = store.memberId,
                            syncKey = group.syncKey,
                            groupId = groupId,
                            messageId = message.id,
                            groupName = group.name,
                            senderName = plan.senderName,
                            body = groupMessagePreview(message.kind, message.text),
                        )
                    }
                }
                // 群聊里的 AI 行为：被 @ / 叫名字时回复，开启主动插话时克制地偶尔插一句
                val owner = _active.value ?: memberDao.byId(store.memberId)
                if (owner != null) {
                    runCatching { ai.onGroupMessage(owner, store, groupId, message) }
                        .onFailure { Log.w(TAG, "ai onGroupMessage failed", it) }
                }
                message
            }
        }

    /**
     * 以某位成员世界的身份写一条群消息并镜像到其他参与者（AI 群聊回复使用）：
     * 源世界按 [unread] 计未读，镜像规则与普通群消息完全一致。
     */
    internal suspend fun sendGroupFromWorld(
        worldOwner: Member,
        groupId: Long,
        senderContactId: Long?,
        content: Content,
        unread: Boolean,
    ): GroupMessage? = withContext(Dispatchers.IO) {
        runCatching {
            val store = open(worldOwner)
            val plan = computeGroupMentionPlan(store, groupId, senderContactId, content)
            val message = store.insertGroupMessage(
                groupId = groupId,
                senderContactId = senderContactId,
                content = content,
                createdAt = System.currentTimeMillis(),
                unread = unread,
                mentions = plan.mentions,
                mentionMe = plan.flags.mentionMe,
                mentionRead = plan.flags.mentionRead,
                mentionName = plan.flags.mentionName,
            )
            runCatching { mirrorGroupMessage(store, groupId, message) }
                .onFailure { Log.w(TAG, "mirror ai group message failed", it) }
            if (plan.flags.mentionMe) {
                store.group(groupId)?.let { group ->
                    notifyMentionForWorld(
                        targetMemberId = store.memberId,
                        syncKey = group.syncKey,
                        groupId = groupId,
                        messageId = message.id,
                        groupName = group.name,
                        senderName = plan.senderName,
                        body = groupMessagePreview(message.kind, message.text),
                    )
                }
            }
            message
        }.getOrNull()
    }

    suspend fun sendGroupImage(
        groupId: Long,
        speakAs: Long?,
        uri: Uri,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val actor = actorFor(speakAs)
            val pending = store.insertGroupPending(
                groupId,
                speakAs,
                Message.KIND_IMAGE,
                uri.toString(),
                System.currentTimeMillis(),
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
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
            val sent = store.groupMessage(messageId) ?: return false
            runCatching { mirrorGroupMessage(store, pending.groupId, sent) }
                .onFailure { Log.w(TAG, "mirror group image failed", it) }
            val owner = _active.value ?: memberDao.byId(store.memberId)
            if (owner != null) {
                runCatching { ai.onGroupMessage(owner, store, pending.groupId, sent) }
                    .onFailure { Log.w(TAG, "ai onGroupMessage image failed", it) }
            }
            true
        } catch (e: Exception) {
            store.markGroupFailed(messageId)
            false
        }
    }

    /** 群聊发送视频：占位 → 原样复制落盘并读时长 → finalizeGroup → 跨成员镜像，并触发群 AI 钩子。 */
    suspend fun sendGroupVideo(
        groupId: Long,
        speakAs: Long?,
        uri: Uri,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val actor = actorFor(speakAs)
            val pending = store.insertGroupPending(
                groupId,
                speakAs,
                Message.KIND_VIDEO,
                uri.toString(),
                System.currentTimeMillis(),
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
            )
            finishGroupVideo(store, pending)
        }

    /** 重发一条失败的群视频消息。 */
    suspend fun retryGroupVideo(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishGroupVideo(store, messageId)
    }

    private suspend fun finishGroupVideo(store: MemberStore, messageId: Long): Boolean {
        var temp: File? = null
        return try {
            val pending = store.groupMessage(messageId) ?: return false
            val uri = Uri.parse(pending.text)
            val file = VideoStore.import(app, uri)
            temp = file
            val duration = VideoStore.durationMs(file)
            val ext = file.extension.ifBlank { "mp4" }
            store.finalizeGroup(messageId, Content.Video(file, duration, ext), System.currentTimeMillis())
            val sent = store.groupMessage(messageId) ?: return false
            runCatching { mirrorGroupMessage(store, pending.groupId, sent) }
                .onFailure { Log.w(TAG, "mirror group video failed", it) }
            val owner = _active.value ?: memberDao.byId(store.memberId)
            if (owner != null) {
                runCatching { ai.onGroupMessage(owner, store, pending.groupId, sent) }
                    .onFailure { Log.w(TAG, "ai onGroupMessage video failed", it) }
            }
            true
        } catch (e: Exception) {
            runCatching { temp?.delete() }
            store.markGroupFailed(messageId)
            false
        }
    }

    /** 群聊发送任意文件：占位 → 流式复制落盘 → finalizeGroup → 跨成员镜像，并触发群 AI 钩子。 */
    suspend fun sendGroupFile(
        groupId: Long,
        speakAs: Long?,
        uri: Uri,
        displayName: String,
        quoteText: String = "",
    ): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val name = cleanFileName(displayName)
            val actor = actorFor(speakAs)
            val pending = store.insertGroupFilePending(
                groupId,
                speakAs,
                name,
                uri.toString(),
                System.currentTimeMillis(),
                quoteText = quoteText,
                syncId = newSyncId(),
                actorName = actor?.name.orEmpty(),
                actorMemberId = actor?.id,
            )
            finishGroupFile(store, pending)
        }

    /** 重发一条失败的群文件消息。 */
    suspend fun retryGroupFile(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        finishGroupFile(store, messageId)
    }

    private suspend fun finishGroupFile(store: MemberStore, messageId: Long): Boolean {
        var temp: File? = null
        return try {
            val pending = store.groupMessage(messageId) ?: return false
            val uri = Uri.parse(pending.media ?: throw IOException("缺少文件地址"))
            val name = pending.text.ifBlank { "文件" }
            val copied = copyUriToTemp(uri)
            temp = copied
            store.finalizeGroup(messageId, Content.File(copied, name), System.currentTimeMillis())
            val sent = store.groupMessage(messageId) ?: return false
            runCatching { mirrorGroupMessage(store, pending.groupId, sent) }
                .onFailure { Log.w(TAG, "mirror group file failed", it) }
            val owner = _active.value ?: memberDao.byId(store.memberId)
            if (owner != null) {
                runCatching { ai.onGroupMessage(owner, store, pending.groupId, sent) }
                    .onFailure { Log.w(TAG, "ai onGroupMessage file failed", it) }
            }
            true
        } catch (e: Exception) {
            runCatching { temp?.delete() }
            store.markGroupFailed(messageId)
            false
        }
    }

    /* ------------------------------------------------------------------ 群聊跨成员同步 */

    /**
     * 建群：在当前成员世界创建群，并按 syncKey 镜像到所选同住成员参与者的世界；
     * 普通联系人只存在于当前世界。返回当前世界里的新群 id，失败返回 -1。
     */
    suspend fun createGroupSynced(name: String, tint: String, contactIds: List<Long>): Long =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext -1L
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext -1L
            val cleanName = name.trim()
            if (cleanName.isEmpty()) return@withContext -1L
            val id = store.createGroup(
                name = cleanName,
                tint = tint,
                contactIds = contactIds,
                syncKey = MemberStore.newGroupSyncKey(),
                createdAt = System.currentTimeMillis(),
            )
            // 建群者默认是群管理员；之后镜像到各成员世界时管理员集合跟着 syncKey 同步
            store.setGroupAdmins(id, listOf(owner.id))
            val group = store.group(id) ?: return@withContext id
            val participants = groupParticipants(store, group)
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == owner.id) continue
                val target = allMembers[mid] ?: continue
                runCatching {
                    val targetStore = open(target)
                    ensureWorldContacts(targetStore)
                    ensureMirrorGroup(targetStore, target, store, group, participants)
                }.onFailure { Log.w(TAG, "mirror new group to member ${target.id} failed", it) }
            }
            id
        }

    /**
     * 拉人进群：普通联系人只加当前世界；同住成员 C 还会在自己的世界建好（或补好）镜像群，
     * 并出现在所有其他成员参与者的镜像群里。默认全员群不能手动加人。
     */
    suspend fun addGroupMembersSynced(groupId: Long, contactIds: List<Long>): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val group = store.group(groupId) ?: return@withContext false
            if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) return@withContext false
            val ids = contactIds.distinct()
            val added = ids.mapNotNull { store.contact(it) }
            store.addGroupMembers(groupId, ids)
            val updated = store.group(groupId) ?: group
            val participants = groupParticipants(store, updated)
            val addedMemberIds = added.mapNotNull { it.memberId }.filter { it != owner.id }
            if (addedMemberIds.isEmpty()) return@withContext true
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == owner.id) continue
                val target = allMembers[mid] ?: continue
                runCatching {
                    val targetStore = open(target)
                    ensureWorldContacts(targetStore)
                    ensureMirrorGroup(targetStore, target, store, updated, participants)
                }.onFailure { Log.w(TAG, "sync group ${updated.id} add to member ${target.id} failed", it) }
            }
            true
        }

    /**
     * 移出群成员：普通联系人只移当前世界；同住成员 C 在自己的世界删掉镜像群（含媒体），
     * 其他成员参与者的镜像群把 C 的联系人移出。默认全员群不能手动移人。
     */
    suspend fun removeGroupMemberSynced(groupId: Long, contactId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val group = store.group(groupId) ?: return@withContext false
            if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) return@withContext false
            // 仅群管理员可以移出群成员
            if (!isGroupAdmin(store, group, owner.id)) return@withContext false
            val contact = store.contact(contactId)
            val participantsBefore = groupParticipants(store, group)
            store.removeGroupMember(groupId, contactId)
            val removedMemberId = contact?.memberId
            // 被移出的人不再保留群管理员身份
            if (removedMemberId != null) {
                val admins = store.groupAdminIds(groupId).filter { it != removedMemberId }
                store.setGroupAdmins(groupId, admins)
            }
            if (removedMemberId == null || removedMemberId == owner.id) return@withContext true
            val allMembers = memberDao.all().associateBy { it.id }
            // C 自己的世界：这个群对 TA 不再存在，连同镜像群媒体一并删除
            allMembers[removedMemberId]?.let { c ->
                runCatching {
                    val cStore = open(c)
                    val mirror = cStore.groupBySyncKey(group.syncKey)
                    if (mirror != null) {
                        val media = cStore.groupMediaOf(mirror.id)
                        val essenceMedia = cStore.groupEssence(mirror.id).mapNotNull { it.media }
                        cStore.deleteGroup(mirror.id)
                        cStore.deleteMedia(media + essenceMedia)
                    }
                }.onFailure { Log.w(TAG, "delete mirror group in member ${c.id} failed", it) }
            }
            // 其他成员参与者：把 C 的联系人从镜像群移出，并同步剩下的管理员集合
            val admins = store.groupAdminIds(groupId)
            for (mid in participantsBefore) {
                if (mid == owner.id || mid == removedMemberId) continue
                val t = allMembers[mid] ?: continue
                runCatching {
                    val tStore = open(t)
                    val mirror = tStore.groupBySyncKey(group.syncKey) ?: return@runCatching
                    val cContact = tStore.contactByMemberId(removedMemberId)
                    if (cContact != null) tStore.removeGroupMember(mirror.id, cContact.id)
                    tStore.setGroupAdmins(mirror.id, admins)
                }.onFailure { Log.w(TAG, "remove member $removedMemberId from world ${t.id} group failed", it) }
            }
            true
        }

    /** 某个群在当前醒着的成员眼里是不是「群管理员」：全员群沿用应用管理员，其余看群管理员表。 */
    internal suspend fun isGroupAdmin(store: MemberStore, group: Group, memberId: Long): Boolean {
        if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) {
            return memberDao.byId(memberId)?.isAdmin == true
        }
        return memberId in store.groupAdminIds(group.id)
    }

    /** 供界面查询：当前醒着的成员是否是某个群的管理员。 */
    suspend fun isGroupAdmin(groupId: Long, memberId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        val group = store.group(groupId) ?: return@withContext false
        isGroupAdmin(store, group, memberId)
    }

    /**
     * 任命 / 取消群管理员：只有群管理员能操作，目标必须是群内的同住成员；
     * 至少要留一位群管理员；变更同步到群内所有参与者的镜像群。全员群沿用应用管理员，不能单独调整。
     */
    suspend fun setGroupAdminSynced(groupId: Long, targetMemberId: Long, admin: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val group = store.group(groupId) ?: return@withContext false
            if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) return@withContext false
            if (!isGroupAdmin(store, group, owner.id)) return@withContext false
            // 目标必须是群里的同住成员：要么是这个世界的主人，要么是群内某位成员联系人
            val targetInGroup = targetMemberId == store.memberId ||
                store.groupMemberIds(groupId)
                    .mapNotNull { store.contact(it)?.memberId }
                    .contains(targetMemberId)
            if (!targetInGroup) return@withContext false
            val next = store.groupAdminIds(groupId).toMutableSet()
            if (admin) next += targetMemberId else next -= targetMemberId
            if (next.isEmpty()) return@withContext false
            store.setGroupAdmins(groupId, next.toList())
            // 同步到所有参与者的镜像群
            val participants = groupParticipants(store, group)
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == owner.id) continue
                val t = allMembers[mid] ?: continue
                runCatching {
                    val tStore = open(t)
                    val mirror = tStore.groupBySyncKey(group.syncKey) ?: return@runCatching
                    tStore.setGroupAdmins(mirror.id, next.toList())
                }.onFailure { Log.w(TAG, "sync group admins of ${group.id} to world ${t.id} failed", it) }
            }
            true
        }

    /**
     * 改群名 / 换群色：同步到所有成员参与者世界里同 syncKey 的群；
     * 默认全员群同步到所有成员世界。置顶、未读、归档状态各世界保持独立。
     */
    suspend fun updateGroupSynced(group: Group): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val current = store.group(group.id) ?: return@withContext false
            val cleanName = group.name.trim().ifEmpty { current.name }
            store.updateGroup(current.copy(name = cleanName, tint = group.tint))
            val updated = store.group(group.id) ?: return@withContext false
            val allMembers = memberDao.all()
            if (current.isDefault || current.syncKey == Group.DEFAULT_SYNC_KEY) {
                for (m in allMembers) {
                    if (m.id == owner.id) continue
                    runCatching {
                        val s = open(m)
                        ensureWorldContacts(s)
                        val g = s.ensureDefaultGroup()
                        if (g.name != updated.name || g.tint != updated.tint || !g.isDefault) {
                            s.updateGroup(g.copy(name = updated.name, tint = updated.tint, isDefault = true))
                        }
                    }.onFailure { Log.w(TAG, "sync default group identity to ${m.id} failed", it) }
                }
            } else {
                val participants = groupParticipants(store, updated)
                val byId = allMembers.associateBy { it.id }
                for (mid in participants) {
                    if (mid == owner.id) continue
                    val t = byId[mid] ?: continue
                    runCatching {
                        val tStore = open(t)
                        ensureWorldContacts(tStore)
                        val mirrorId = ensureMirrorGroup(tStore, t, store, updated, participants)
                        val mirror = tStore.group(mirrorId) ?: return@runCatching
                        if (mirror.name != updated.name || mirror.tint != updated.tint) {
                            tStore.updateGroup(mirror.copy(name = updated.name, tint = updated.tint))
                        }
                    }.onFailure { Log.w(TAG, "sync group ${updated.id} update to ${t.id} failed", it) }
                }
            }
            true
        }

    /**
     * 删除群聊：删除当前世界的群与媒体，并删除所有同住成员参与者世界里同 syncKey 的镜像群与媒体。
     * 默认全员群不能删除。返回 false 表示被保护或群不存在。
     */
    suspend fun deleteGroupSynced(groupId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val owner = _active.value ?: memberDao.byId(store.memberId) ?: return@withContext false
            val group = store.group(groupId) ?: return@withContext false
            if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) return@withContext false
            val participants = groupParticipants(store, group)
            val media = store.groupMediaOf(groupId)
            val essenceMedia = store.groupEssence(groupId).mapNotNull { it.media }
            store.deleteGroup(groupId)
            store.deleteMedia(media + essenceMedia)
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == owner.id) continue
                val t = allMembers[mid] ?: continue
                runCatching {
                    val tStore = open(t)
                    val mirror = tStore.groupBySyncKey(group.syncKey) ?: return@runCatching
                    val mirrorMedia = tStore.groupMediaOf(mirror.id)
                    val mirrorEssence = tStore.groupEssence(mirror.id).mapNotNull { it.media }
                    // 镜像群只是同一段群聊在另一位成员世界里的副本，暗存只留当前世界这一份
                    tStore.deleteGroup(mirror.id, keepTexts = false)
                    tStore.deleteMedia(mirrorMedia + mirrorEssence)
                }.onFailure { Log.w(TAG, "delete mirror group in world ${t.id} failed", it) }
            }
            true
        }

    /* ------------------------------------------------------------------ 撤回 */

    /**
     * 能不能撤回：只允许撤回「此刻醒着的账号」发出的消息（本人身份发的，或本人以别人身份代发的），
     * 且距离发送不超过 5 分钟；AI 或其他账号发出的消息不能撤回。
     */
    private fun canRecall(fromMe: Boolean, actorMemberId: Long?, activeId: Long, createdAt: Long): Boolean {
        if (createdAt <= 0L) return false
        if (System.currentTimeMillis() - createdAt > RECALL_WINDOW_MS) return false
        val realSender = actorMemberId ?: if (fromMe) activeId else -1L
        return realSender == activeId
    }

    /** 撤回一条私聊消息：本世界与镜像过去的对方世界一起彻底删除（不进暗存），并清理不再被引用的媒体。 */
    suspend fun recallMessage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        val active = _active.value ?: return@withContext false
        val m = store.message(messageId) ?: return@withContext false
        if (!canRecall(m.fromMe, m.actorMemberId, active.id, m.createdAt)) return@withContext false
        val sync = m.syncId
        val media = m.media
        store.deleteMessageHard(m.id)
        store.cleanupMediaIfUnused(media)
        if (sync.isNotBlank()) {
            val conversation = store.conversation(m.conversationId)
            val contact = conversation?.let { store.contact(it.contactId) }
            val targetId = contact?.memberId
            if (targetId != null && targetId != active.id) {
                memberDao.byId(targetId)?.let { target ->
                    runCatching {
                        val ts = open(target)
                        ts.deleteMessageBySyncId(sync)
                        ts.cleanupMediaIfUnused(media)
                    }.onFailure { Log.w(TAG, "recall mirrored message $sync in world $targetId failed", it) }
                }
            }
        }
        true
    }

    /** 撤回一条群消息：当前世界与所有同住成员参与者世界的镜像消息一起彻底删除，并清理媒体。 */
    suspend fun recallGroupMessage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        val active = _active.value ?: return@withContext false
        val m = store.groupMessage(messageId) ?: return@withContext false
        if (!canRecall(m.fromMe, m.actorMemberId, active.id, m.createdAt)) return@withContext false
        val group = store.group(m.groupId) ?: return@withContext false
        val sync = m.syncId
        val media = m.media
        val participants = groupParticipants(store, group)
        store.deleteGroupMessageHard(m.id)
        store.cleanupMediaIfUnused(media)
        if (sync.isNotBlank()) {
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == active.id) continue
                val t = allMembers[mid] ?: continue
                runCatching {
                    val ts = open(t)
                    ts.deleteGroupMessageBySyncId(sync)
                    ts.cleanupMediaIfUnused(media)
                }.onFailure { Log.w(TAG, "recall mirrored group message $sync in world ${t.id} failed", it) }
            }
        }
        true
    }

    /* ------------------------------------------------------------------ 转发 */

    /** 转发一条私聊消息到指定的私聊会话或群聊（以当前醒着的成员身份发出）。 */
    suspend fun forwardPrivateMessage(messageId: Long, toGroup: Boolean, targetId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val m = store.message(messageId) ?: return@withContext false
            deliverForward(store, m.kind, m.text, m.media, m.durationMs, toGroup, targetId)
        }

    /** 转发一条群消息到指定的私聊会话或群聊（以当前醒着的成员身份发出）。 */
    suspend fun forwardGroupMessage(messageId: Long, toGroup: Boolean, targetId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val store = _store.value ?: return@withContext false
            val m = store.groupMessage(messageId) ?: return@withContext false
            deliverForward(store, m.kind, m.text, m.media, m.durationMs, toGroup, targetId)
        }

    private suspend fun deliverForward(
        sourceStore: MemberStore,
        kind: String,
        text: String,
        media: String?,
        durationMs: Int,
        toGroup: Boolean,
        targetId: Long,
    ): Boolean {
        val content = buildForwardContent(sourceStore, kind, text, media, durationMs) ?: return false
        return runCatching {
            if (toGroup) sendGroup(targetId, null, content).isSuccess else send(targetId, null, content).isSuccess
        }.getOrDefault(false)
    }

    /** 把原消息内容复制成一份临时文件，交给正常的发送流程；内容无法复制时返回 null。 */
    private fun buildForwardContent(
        sourceStore: MemberStore,
        kind: String,
        text: String,
        media: String?,
        durationMs: Int,
    ): Content? = when (kind) {
        Message.KIND_TEXT -> Content.Text(text)
        Message.KIND_IMAGE -> media?.let { sourceStore.mediaFile(it) }?.takeIf { it.exists() }
            ?.let { Content.Image(copyFileToCache(it)) }
        Message.KIND_VIDEO -> media?.let { sourceStore.mediaFile(it) }?.takeIf { it.exists() }?.let { file ->
            val temp = copyFileToCache(file)
            Content.Video(temp, durationMs, temp.extension.ifBlank { "mp4" })
        }
        Message.KIND_VOICE -> media?.let { sourceStore.mediaFile(it) }?.takeIf { it.exists() }
            ?.let { Content.Voice(copyFileToCache(it), durationMs) }
        Message.KIND_FILE -> media?.let { sourceStore.mediaFile(it) }?.takeIf { it.exists() }
            ?.let { Content.File(copyFileToCache(it), text.ifBlank { "文件" }) }
        Message.KIND_STICKER -> {
            val custom = media?.let { sourceStore.mediaFile(it) }?.takeIf { it.exists() }
            if (custom != null) {
                Content.Sticker(file = copyFileToCache(custom))
            } else {
                Content.builtinStickerId(text)?.let { Content.Sticker(builtinId = it) }
            }
        }
        else -> Content.Text(text)
    }

    private fun copyFileToCache(source: File): File {
        val temp = File(app.cacheDir, "fwd_${UUID.randomUUID()}.${source.extension.ifBlank { "bin" }}")
        source.copyTo(temp, overwrite = true)
        return temp
    }

    /* ------------------------------------------------------------------ 群精华 */

    /**
     * 把一条群消息加入群精华：只有群管理员可以操作；快照发送人与内容（媒体复制到精华子目录），
     * 并同步到群内所有同住成员参与者世界的镜像群。已加过精华时直接返回 true。
     */
    suspend fun addGroupEssence(groupId: Long, messageId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        val owner = _active.value ?: return@withContext false
        val group = store.group(groupId) ?: return@withContext false
        if (!isGroupAdmin(store, group, owner.id)) return@withContext false
        val raw = store.groupMessage(messageId) ?: return@withContext false
        if (raw.status != Message.STATUS_SENT) return@withContext false
        // 旧版本消息没有 syncId：按需补一个，方便去重、跨世界同步与后续撤回对账
        val m = if (raw.syncId.isBlank()) {
            val assigned = raw.copy(syncId = newSyncId())
            store.setGroupMessageSyncId(raw.id, assigned.syncId)
            assigned
        } else {
            raw
        }
        if (store.groupEssenceBySyncId(groupId, m.syncId) != null) return@withContext true
        val senderContact = m.senderContactId
            ?.takeIf { it != GroupMessage.EXTERNAL_SENDER }
            ?.let { store.contact(it) }
        val senderName = if (m.fromMe) owner.name else senderContact?.name ?: m.senderName.ifBlank { "已离开的成员" }
        val senderTint = if (m.fromMe) owner.tint else senderContact?.tint ?: m.senderTint.ifBlank { "songyan" }
        val senderAvatar = if (m.fromMe) owner.avatar else senderContact?.avatar.orEmpty()
        val essence = GroupEssence(
            groupId = groupId,
            syncId = m.syncId,
            senderName = senderName,
            senderTint = senderTint,
            senderAvatar = senderAvatar,
            kind = m.kind,
            text = m.text,
            media = snapshotEssenceMedia(store, m.kind, m.media),
            durationMs = m.durationMs,
            messageAt = m.createdAt,
            markedAt = System.currentTimeMillis(),
            markedByName = owner.name,
        )
        store.insertGroupEssence(essence)
        mirrorEssenceToParticipants(store, group, essence, owner.id)
        true
    }

    /** 把一条群精华移出：只有群管理员可以操作；同步清理所有参与者世界里的同一份精华。 */
    suspend fun removeGroupEssence(groupId: Long, essenceId: Long): Boolean = withContext(Dispatchers.IO) {
        val store = _store.value ?: return@withContext false
        val owner = _active.value ?: return@withContext false
        val group = store.group(groupId) ?: return@withContext false
        if (!isGroupAdmin(store, group, owner.id)) return@withContext false
        val target = store.groupEssenceById(groupId, essenceId) ?: return@withContext false
        val sync = target.syncId
        val participants = groupParticipants(store, group)
        store.deleteGroupEssence(groupId, essenceId)
        if (sync.isNotBlank()) {
            val allMembers = memberDao.all().associateBy { it.id }
            for (mid in participants) {
                if (mid == owner.id) continue
                val t = allMembers[mid] ?: continue
                runCatching {
                    val ts = open(t)
                    val mirror = ts.groupBySyncKey(group.syncKey) ?: return@runCatching
                    ts.deleteGroupEssenceBySyncId(mirror.id, sync)
                }.onFailure { Log.w(TAG, "remove essence $sync from world ${t.id} failed", it) }
            }
        }
        true
    }

    /** 精华显示用的媒体：图片/视频/语音/文件/自定义表情都复制一份到 `essence/` 子目录留底。 */
    private fun snapshotEssenceMedia(store: MemberStore, kind: String, media: String?): String? {
        if (kind == Message.KIND_TEXT || media.isNullOrBlank()) return null
        val src = store.mediaFile(media)
        if (!src.exists()) return null
        return runCatching { store.copyEssenceMedia(src, src.extension.ifBlank { "bin" }) }.getOrNull()
    }

    private suspend fun mirrorEssenceToParticipants(
        sourceStore: MemberStore,
        group: Group,
        essence: GroupEssence,
        sourceOwnerId: Long,
    ) {
        val participants = groupParticipants(sourceStore, group)
        val allMembers = memberDao.all().associateBy { it.id }
        val sourceFile = essence.media?.let { sourceStore.mediaFile(it) }
        for (mid in participants) {
            if (mid == sourceOwnerId) continue
            val t = allMembers[mid] ?: continue
            runCatching {
                val ts = open(t)
                val mirror = ts.groupBySyncKey(group.syncKey) ?: return@runCatching
                if (ts.groupEssenceBySyncId(mirror.id, essence.syncId) != null) return@runCatching
                val media = if (sourceFile != null && sourceFile.exists()) {
                    ts.copyEssenceMedia(sourceFile, sourceFile.extension.ifBlank { "bin" })
                } else {
                    null
                }
                ts.insertGroupEssence(essence.copy(id = 0, groupId = mirror.id, media = media))
            }.onFailure { Log.w(TAG, "mirror essence ${essence.syncId} to world ${t.id} failed", it) }
        }
    }

    /** 群参与者 = 当前世界成员本人 + 群内对应同住成员（contacts.memberId 非空）的联系人；默认全员群恒为全部成员。 */
    private suspend fun groupParticipants(store: MemberStore, group: Group): Set<Long> {
        val ids = store.groupMemberIds(group.id).mapNotNull { store.contact(it)?.memberId }.toMutableSet()
        ids += store.memberId
        if (group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) {
            ids += memberDao.all().map { it.id }
        }
        return ids
    }

    /* ------------------------------------------------------------------ @ 提及 */

    /** 私聊发送时的 @ 识别：只按对端联系人名字匹配，保存名字快照供高亮。 */
    private suspend fun privateMentions(store: MemberStore, conversationId: Long, text: String): String {
        if (text.isEmpty()) return ""
        val conversation = store.conversation(conversationId) ?: return ""
        val contact = store.contact(conversation.contactId) ?: return ""
        val member = contact.memberId?.let { memberDao.byId(it) }
        val candidate = MentionCandidate(
            memberId = if (member != null) contact.memberId else null,
            isAi = member?.isAi ?: false,
            name = contact.name,
        )
        return MentionCodec.encode(MentionRules.recognize(text, listOf(candidate)))
    }

    private data class GroupMentionPlan(
        val mentions: String,
        val flags: MentionFlags,
        val senderName: String,
    )

    /**
     * 群聊发送时的 @ 识别与源世界 @我 计算：
     * 已知名字 = 群内联系人（不含已离开的成员）+ 当前成员自己 + 镜像来的外部联系人快照。
     */
    private suspend fun computeGroupMentionPlan(
        store: MemberStore,
        groupId: Long,
        senderContactId: Long?,
        content: Content,
    ): GroupMentionPlan {
        val owner = memberDao.byId(store.memberId)
        val ownerName = owner?.name?.takeIf { it.isNotBlank() } ?: store.memberName
        val senderContact = senderContactId
            ?.takeIf { it != GroupMessage.EXTERNAL_SENDER }
            ?.let { store.contact(it) }
        val speakerMemberId = when {
            senderContactId == null -> store.memberId
            senderContact != null -> senderContact.memberId
            else -> null
        }
        val senderName = when {
            senderContactId == null -> ownerName
            senderContact != null -> senderContact.name
            else -> "已离开的成员"
        }
        if (content !is Content.Text) {
            return GroupMentionPlan("", MentionFlags(false, true, ""), senderName)
        }
        val members = memberDao.all().associateBy { it.id }
        val candidates = mutableListOf<MentionCandidate>()
        store.groupMemberIds(groupId).mapNotNull { store.contact(it) }.forEach { c ->
            val mid = c.memberId
            if (mid != null) {
                val m = members[mid] ?: return@forEach // 已离开的成员不算
                candidates += MentionCandidate(m.id, m.isAi, c.name)
            } else {
                candidates += MentionCandidate(null, false, c.name)
            }
        }
        if (owner != null) candidates += MentionCandidate(owner.id, owner.isAi, ownerName)
        store.groupMessages(groupId)
            .filter { it.senderContactId == GroupMessage.EXTERNAL_SENDER && it.senderName.isNotBlank() }
            .forEach { candidates += MentionCandidate(null, false, it.senderName) }
        val records = MentionRules.recognize(content.text, candidates)
        val flags = MentionRules.flagsFor(records, store.memberId, owner?.isAi ?: false, speakerMemberId)
        return GroupMentionPlan(MentionCodec.encode(records), flags, senderName)
    }

    private fun groupMessagePreview(kind: String, text: String): String = when (kind) {
        Message.KIND_IMAGE -> "[图片]"
        Message.KIND_VIDEO -> "[视频]"
        Message.KIND_VOICE -> "[语音]"
        Message.KIND_STICKER -> "[表情]"
        Message.KIND_FILE -> "[文件] $text"
        else -> text
    }

    /** 发一条被@提醒：只给非 AI 成员；遵守「被@时发送系统通知」开关与系统通知权限。 */
    private suspend fun notifyMentionForWorld(
        targetMemberId: Long,
        syncKey: String,
        groupId: Long,
        messageId: Long,
        groupName: String,
        senderName: String,
        body: String,
    ) {
        runCatching {
            if (!_notifyMention.value) return@runCatching
            val target = memberDao.byId(targetMemberId) ?: return@runCatching
            if (target.isAi) return@runCatching
            val context = app
            if (!NotificationHelper.hasPermission(context)) return@runCatching
            val tag = NotificationHelper.mentionTag(targetMemberId, syncKey, groupId)
            val intent = NotificationHelper.openMentionIntent(
                context,
                NotificationHelper.MentionTarget(targetMemberId, syncKey, groupId, messageId),
            )
            NotificationHelper.notifyMention(context, tag, senderName, groupName, body, intent)
        }.onFailure { Log.w(TAG, "notify mention failed", it) }
    }

    /** 发送人身份：同住成员（memberId 非空）或普通联系人（只带名字与头像色快照）。 */
    private data class GroupSender(
        val memberId: Long?,
        val name: String,
        val tint: String,
    )

    private suspend fun resolveGroupSender(sourceStore: MemberStore, sourceOwner: Member, message: GroupMessage): GroupSender {
        val contactId = message.senderContactId
        if (contactId == null) return GroupSender(sourceOwner.id, sourceOwner.name, sourceOwner.tint)
        if (contactId == GroupMessage.EXTERNAL_SENDER) {
            return GroupSender(
                memberId = null,
                name = message.senderName.ifBlank { "已离开的成员" },
                tint = message.senderTint.ifBlank { "songyan" },
            )
        }
        val contact = sourceStore.contact(contactId)
        val memberId = contact?.memberId
        if (contact != null && memberId != null && memberDao.byId(memberId) != null) {
            return GroupSender(memberId, contact.name, contact.tint)
        }
        return GroupSender(
            memberId = null,
            name = message.senderName.ifBlank { contact?.name ?: "已离开的成员" },
            tint = message.senderTint.ifBlank { contact?.tint ?: "songyan" },
        )
    }

    /**
     * 在目标成员世界里按 syncKey 找到（没有则创建）镜像群，并补齐参与者里的同住成员联系人（不含目标成员自己）。
     * 新建镜像群且 [backfill] 为 true 时，把源群已有消息按顺序镜像过去（跳过 [skipSourceMessageId]）。
     */
    private suspend fun ensureMirrorGroup(
        targetStore: MemberStore,
        target: Member,
        sourceStore: MemberStore,
        sourceGroup: Group,
        participantMemberIds: Set<Long>,
        backfill: Boolean = true,
        skipSourceMessageId: Long? = null,
    ): Long {
        val existing = targetStore.groupBySyncKey(sourceGroup.syncKey)
        val groupId: Long
        val created: Boolean
        if (existing == null) {
            groupId = targetStore.createGroup(
                name = sourceGroup.name,
                tint = sourceGroup.tint,
                contactIds = emptyList(),
                syncKey = sourceGroup.syncKey,
                createdAt = sourceGroup.createdAt,
                isDefault = sourceGroup.isDefault,
            )
            created = true
        } else {
            groupId = existing.id
            created = false
        }
        val contactIds = mutableListOf<Long>()
        for (mid in participantMemberIds) {
            if (mid == target.id) continue
            val m = memberDao.byId(mid) ?: continue
            contactIds += targetStore.ensureContact(m).id
        }
        if (contactIds.isNotEmpty()) targetStore.addGroupMembers(groupId, contactIds)
        // 群管理员跟着 syncKey 同步：目标世界里这一份群与源群保持同一组管理员
        runCatching {
            val sourceAdmins = sourceStore.groupAdminIds(sourceGroup.id)
            if (targetStore.groupAdminIds(groupId) != sourceAdmins) {
                targetStore.setGroupAdmins(groupId, sourceAdmins)
            }
        }
        if (created && backfill && sourceGroup.syncKey.isNotEmpty()) {
            val sourceOwner = memberDao.byId(sourceStore.memberId)
            if (sourceOwner != null) {
                sourceStore.groupMessages(sourceGroup.id)
                    .filter { it.status == Message.STATUS_SENT && it.id != skipSourceMessageId }
                    .forEach { m ->
                        runCatching {
                            val sender = resolveGroupSender(sourceStore, sourceOwner, m)
                            mirrorOneMessageTo(targetStore, target, sourceStore, groupId, m, sender, notify = false)
                        }.onFailure { Log.w(TAG, "backfill group message ${m.id} failed", it) }
                    }
                copyEssenceToMirror(sourceStore, sourceGroup.id, targetStore, groupId)
            }
        }
        return groupId
    }

    /** 把源群已有的精华（含媒体副本）补到新建的镜像群里，避免新加入的成员看不到旧精华。 */
    private suspend fun copyEssenceToMirror(sourceStore: MemberStore, sourceGroupId: Long, targetStore: MemberStore, targetGroupId: Long) {
        sourceStore.groupEssence(sourceGroupId).forEach { e ->
            runCatching {
                if (targetStore.groupEssenceBySyncId(targetGroupId, e.syncId) != null) return@runCatching
                val src = e.media?.let { sourceStore.mediaFile(it) }
                val media = if (src != null && src.exists()) {
                    targetStore.copyEssenceMedia(src, src.extension.ifBlank { "bin" })
                } else {
                    null
                }
                targetStore.insertGroupEssence(e.copy(id = 0, groupId = targetGroupId, media = media))
            }.onFailure { Log.w(TAG, "copy essence ${e.syncId} to world ${targetStore.memberId} failed", it) }
        }
    }

    /**
     * 把当前世界的一条群消息镜像到群内其他同住成员参与者的世界。
     * 单个目标失败只记日志，不影响源世界的发送结果。
     */
    private suspend fun mirrorGroupMessage(sourceStore: MemberStore, groupId: Long, message: GroupMessage) {
        val sourceOwner = memberDao.byId(sourceStore.memberId) ?: return
        val group = sourceStore.group(groupId) ?: return
        if (group.syncKey.isEmpty()) return
        val sender = resolveGroupSender(sourceStore, sourceOwner, message)
        val participants = groupParticipants(sourceStore, group)
        val allMembers = memberDao.all().associateBy { it.id }
        for (mid in participants) {
            if (mid == sourceOwner.id) continue
            val target = allMembers[mid] ?: continue
            runCatching {
                val targetStore = open(target)
                ensureWorldContacts(targetStore)
                val targetGroupId = ensureMirrorGroup(
                    targetStore = targetStore,
                    target = target,
                    sourceStore = sourceStore,
                    sourceGroup = group,
                    participantMemberIds = participants,
                    backfill = true,
                    skipSourceMessageId = message.id,
                )
                mirrorOneMessageTo(targetStore, target, sourceStore, targetGroupId, message, sender)
            }.onFailure { Log.w(TAG, "mirror group message to member ${target.id} failed", it) }
        }
    }

    /** 把一条群消息写进目标成员世界的镜像群：映射发送人、复制媒体、按规则累计未读与预览。 */
    private suspend fun mirrorOneMessageTo(
        targetStore: MemberStore,
        target: Member,
        sourceStore: MemberStore,
        targetGroupId: Long,
        message: GroupMessage,
        sender: GroupSender,
        notify: Boolean = true,
    ) {
        val senderContactId: Long?
        val senderName: String
        val senderTint: String
        val unread: Boolean
        if (sender.memberId != null) {
            if (sender.memberId == target.id) {
                // 发送人就是目标世界的主人：在 TA 自己这边显示为「我」发的，不计未读
                senderContactId = null
                senderName = ""
                senderTint = ""
                unread = false
            } else {
                val m = memberDao.byId(sender.memberId) ?: return
                val contact = targetStore.ensureContact(m)
                senderContactId = contact.id
                senderName = sender.name
                senderTint = sender.tint
                unread = true
            }
        } else {
            // 普通联系人只存在于源世界：目标世界用哨兵 id + 快照名字/头像色展示
            senderContactId = GroupMessage.EXTERNAL_SENDER
            senderName = sender.name
            senderTint = sender.tint
            unread = true
        }
        var mediaName: String? = null
        val media = message.media
        if (media != null) {
            val sourceFile = sourceStore.mediaFile(media)
            mediaName = if (sourceFile.exists()) {
                runCatching { targetStore.copyMediaIn(sourceFile, media) }.getOrElse { media }
            } else {
                media
            }
        }
        // 镜像到目标世界时重新计算 @我：目标成员被 @、不是 AI、且不是实际发言人
        val records = MentionCodec.decode(message.mentions)
        val flags = MentionRules.flagsFor(records, target.id, target.isAi, sender.memberId)
        val insertedId = targetStore.insertMirroredGroupMessage(
            groupId = targetGroupId,
            senderContactId = senderContactId,
            senderName = senderName,
            senderTint = senderTint,
            kind = message.kind,
            text = message.text,
            mediaName = mediaName,
            durationMs = message.durationMs,
            createdAt = message.createdAt,
            unread = unread,
            mentions = message.mentions,
            mentionMe = flags.mentionMe,
            mentionRead = flags.mentionRead,
            mentionName = flags.mentionName,
            quoteText = message.quoteText,
            syncId = message.syncId,
            actorName = message.actorName,
            actorMemberId = message.actorMemberId,
        )
        if (notify && flags.mentionMe) {
            val targetGroup = targetStore.group(targetGroupId)
            notifyMentionForWorld(
                targetMemberId = target.id,
                syncKey = targetGroup?.syncKey.orEmpty(),
                groupId = targetGroupId,
                messageId = insertedId,
                groupName = targetGroup?.name.orEmpty(),
                senderName = sender.name,
                body = groupMessagePreview(message.kind, message.text),
            )
        }
    }

    /**
     * 升级前建的旧群（带同住成员参与者）幂等补齐到各参与者世界：
     * 目标世界没有同 syncKey 的群就创建并回填历史消息；已有则只补齐参与者联系人。
     * 默认全员群由迁移与 ensureDefaultGroup 保证，不在这里逐个打开其他世界。
     */
    private suspend fun backfillLegacyGroups(store: MemberStore) {
        val owner = memberDao.byId(store.memberId) ?: return
        val groups = store.allGroups()
        if (groups.isEmpty()) return
        val allMembers = memberDao.all().associateBy { it.id }
        for (group in groups) {
            if (group.syncKey.isEmpty() || group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY) continue
            val participants = groupParticipants(store, group)
            for (mid in participants) {
                if (mid == owner.id) continue
                val target = allMembers[mid] ?: continue
                runCatching {
                    val targetStore = open(target)
                    ensureWorldContacts(targetStore)
                    ensureMirrorGroup(targetStore, target, store, group, participants)
                }.onFailure { Log.w(TAG, "backfill legacy group ${group.id} to member ${target.id} failed", it) }
            }
        }
    }

    /**
     * 把「我这边」的一条消息写到对话另一端的成员世界里。
     * 对方看到的永远是同一句话，只是左右方向相反。
     */
    private suspend fun mirror(store: MemberStore, message: Message) {
        val me = _active.value ?: return
        mirrorWith(me, store, message)
    }

    /** 打开某位成员的世界（供 AI 回复编排在后台写入与镜像使用）。 */
    internal fun openWorld(member: Member): MemberStore = open(member)

    /** 明确指定来源成员世界，把一条消息镜像到对端成员世界（不依赖此刻谁醒着）。 */
    internal suspend fun mirrorMessageFrom(owner: Member, store: MemberStore, message: Message) {
        mirrorWith(owner, store, message)
    }

    private suspend fun mirrorWith(me: Member, store: MemberStore, message: Message) {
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
            quoteText = message.quoteText,
            mentions = message.mentions,
            syncId = message.syncId,
            actorName = message.actorName,
            actorMemberId = message.actorMemberId,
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
        private const val TAG = "Vault"
        const val DEFAULT_NAME = "长夜听雪"
        /** 成员住满这么久（7 天）之后，请离必须先在全员群投票定案为同意。 */
        const val REMOVAL_VOTE_AGE_MS = 7L * 24 * 3600 * 1000

        /** 长按消息可撤回的时间窗口：发送后 5 分钟内。 */
        const val RECALL_WINDOW_MS = 5L * 60 * 1000

        /** 账号密码的存储形式：SHA-256 十六进制小写字符串。 */
        fun hashPassword(password: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(password.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        }

        private const val KEY_ONBOARDED = "onboarded"
        private const val KEY_NAME = "space_name"
        private const val KEY_ACTIVE = "active_member"
        private const val KEY_SECURE = "secure_screen"
        private const val KEY_SECURE_RESET = "secure_screen_reset_once"
        private const val KEY_GATE = "gate_before_switch"
        private const val KEY_MOMENTS_MIGRATED = "moments_migrated_v1"
        private const val KEY_DEFAULT_AI_CREATED = "default_ai_created"
        private const val KEY_NOTIFY_MENTION = "notify_mention"
        private const val KEY_NOTIFY_AI_MESSAGE = "notify_ai_message"
        private const val KEY_NOTIFY_PERM_ASKED = "notify_perm_asked"
        private const val KEY_SHOW_ATTRIBUTION = "show_attribution_line"
    }
}
