package com.nocturne.snow.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Group
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.NotificationHelper
import com.nocturne.snow.data.Vault
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 当前醒着的这一位成员的世界：三个标签页 + 盖在上面的聊天页。 */
@Composable
fun MemberSpace(
    vault: Vault,
    member: Member,
    store: MemberStore,
    onSwitchRequest: (Member) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var chatId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastChatId by remember { mutableStateOf<Long?>(null) }
    // 聊天页是否以只读档案的形态打开（从封存档案进入）
    var chatReadOnly by rememberSaveable { mutableStateOf(false) }
    var groupChatId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastGroupId by remember { mutableStateOf<Long?>(null) }
    var groupReadOnly by rememberSaveable { mutableStateOf(false) }
    // 封存档案页（全屏，从会话页顶栏滑入）
    var archiveOpen by rememberSaveable { mutableStateOf(false) }
    // 搜索页（全屏，从会话页顶栏滑入）
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    // 从搜索结果跳进聊天页时要定位并短暂高亮的消息 id；聊天页消费后清空，避免重复高亮
    var pendingChatHighlight by remember { mutableStateOf<Long?>(null) }
    var pendingGroupHighlight by remember { mutableStateOf<Long?>(null) }
    // 从「请离投票」流程进入全员群时，进群后自动打开群事项面板；群聊页消费后清空
    var pendingGroupPolls by remember { mutableStateOf(false) }
    var selfProfile by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    // AI 设置（全屏，从 AI 身份的「我」页或设置页滑入）
    var aiSettingsOpen by rememberSaveable { mutableStateOf(false) }
    // AI 工作区（全屏，从 AI 设置页滑入）
    var aiWorkspaceOpen by rememberSaveable { mutableStateOf(false) }
    // 解包查看已删除的文字（全屏，从设置页滑入）
    var keptOpen by rememberSaveable { mutableStateOf(false) }
    // 关于 · 特殊机制（从设置页滑入，盖在设置页之上）
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    var contactProfileId by rememberSaveable { mutableStateOf<Long?>(null) }
    var lastContactProfileId by remember { mutableStateOf<Long?>(null) }
    var panel by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<EditorRequest?>(null) }
    var saving by remember { mutableStateOf(false) }
    var groupCreating by remember { mutableStateOf(false) }
    var creatingGroup by remember { mutableStateOf(false) }
    LaunchedEffect(editor) { saving = false }
    val gate by vault.gate.collectAsStateWithLifecycle()
    val members by vault.members.collectAsStateWithLifecycle()
    // 外部分享进来的图片：选好收件人之前一直挂着，盖在所有页面之上
    val pendingShare by vault.pendingShare.collectAsStateWithLifecycle()
    // 点击 AI 通知后的跳转目标：只有当前醒着的是接收者才直接进这段聊天，否则只打开应用
    val pendingOpenChat by vault.pendingOpenChat.collectAsStateWithLifecycle()
    // 点击被@提醒后的跳转目标：当前醒着就是被 @ 的成员才直接进群定位，否则只打开身份面板
    val pendingOpenMention by vault.pendingOpenMention.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val toast = LocalToast.current

    // 首次真正需要发通知时请求一次系统通知权限；拒绝后不再反复弹
    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && vault.shouldRequestNotificationPermission()) {
            vault.markNotificationPermissionAsked()
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(pendingOpenChat, member.id) {
        val target = pendingOpenChat ?: return@LaunchedEffect
        vault.consumeOpenAiChat()
        if (member.isAi || target.humanMemberId != member.id) return@LaunchedEffect
        // 点完通知清掉这条通知（即使聊天页本来就开着）
        com.nocturne.snow.data.NotificationHelper.cancelAiMessage(context, target.aiMemberId, target.humanMemberId)
        archiveOpen = false
        searchOpen = false
        selfProfile = false
        settingsOpen = false
        aiSettingsOpen = false
        aiWorkspaceOpen = false
        keptOpen = false
        aboutOpen = false
        contactProfileId = null
        groupChatId = null
        pendingGroupHighlight = null
        pendingGroupPolls = false
        panel = false
        groupCreating = false
        editor = null
        tab = 0
        vault.launch {
            val contact = runCatching { store.contactByMemberId(target.aiMemberId) }.getOrNull()
            val convId = contact?.let { runCatching { store.conversationWith(it.id) }.getOrNull() } ?: -1L
            val archived = if (convId > 0) runCatching { store.isConversationArchived(convId) }.getOrDefault(false) else false
            withContext(Dispatchers.Main) {
                if (convId > 0) {
                    pendingChatHighlight = null
                    chatReadOnly = archived
                    chatId = convId
                } else {
                    toast("没能打开这段对话")
                }
            }
        }
    }

    // 有外部分享进来时先收起正在编辑的弹窗，让「发给谁」浮在最上面
    LaunchedEffect(pendingShare) {
        if (pendingShare != null) editor = null
    }

    SideEffect {
        if (chatId != null) lastChatId = chatId
        if (groupChatId != null) lastGroupId = groupChatId
        if (contactProfileId != null) lastContactProfileId = contactProfileId
    }

    val gateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) panel = true
        else toast("没有通过验证，身份面板没有打开")
    }

    // 打开身份面板要经过一道门：按设置先验证锁屏。真正切换还要在面板里「按住」。
    fun requestPanel() {
        if (!gate) {
            panel = true
            return
        }
        val manager = context.getSystemService(KeyguardManager::class.java)
        if (manager == null || !manager.isKeyguardSecure) {
            toast("手机还没有设置锁屏，暂时无法验证。可以到「我」里关掉「切换身份前验证锁屏」")
            return
        }
        val intent = manager.createConfirmDeviceCredentialIntent("确认是你", "换一个身份之前，先验证一下锁屏")
        if (intent != null) gateLauncher.launch(intent) else panel = true
    }

    // 点击被@提醒：当前醒着的就是被 @ 的成员时直接进群并定位高亮那条消息；
    // 否则只打开身份面板（gate 开启时先走锁屏验证），由主人自己按住切过去，绝不自动换身份。
    LaunchedEffect(pendingOpenMention, member.id) {
        val target = pendingOpenMention ?: return@LaunchedEffect
        vault.consumeOpenMention()
        runCatching {
            NotificationHelper.cancelMention(
                context,
                NotificationHelper.mentionTag(target.targetMemberId, target.groupSyncKey, target.groupId),
            )
        }
        if (member.isAi || target.targetMemberId != member.id) {
            requestPanel()
            return@LaunchedEffect
        }
        archiveOpen = false
        searchOpen = false
        selfProfile = false
        settingsOpen = false
        aiSettingsOpen = false
        aiWorkspaceOpen = false
        keptOpen = false
        aboutOpen = false
        contactProfileId = null
        chatId = null
        pendingChatHighlight = null
        pendingGroupPolls = false
        panel = false
        groupCreating = false
        editor = null
        tab = 0
        vault.launch {
            val gid = runCatching {
                val bySync = if (target.groupSyncKey.isNotBlank()) {
                    store.groupBySyncKey(target.groupSyncKey)?.id
                } else {
                    null
                }
                bySync ?: target.groupId.takeIf { it > 0 && store.group(it) != null }
            }.getOrNull() ?: 0L
            val archived = if (gid > 0) runCatching { store.isGroupArchived(gid) }.getOrDefault(false) else false
            withContext(Dispatchers.Main) {
                if (gid > 0) {
                    pendingGroupHighlight = target.messageId
                    groupReadOnly = archived
                    groupChatId = gid
                } else {
                    toast("没能打开这个群聊")
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(tween(220, easing = QEase.standard)) togetherWith fadeOut(tween(140, easing = QEase.accel)) },
                label = "tab",
            ) { current ->
                when (current) {
                    0 -> ConversationsTab(
                        member = member,
                        store = store,
                        onOpenPanel = { requestPanel() },
                        onOpenChat = {
                            pendingChatHighlight = null
                            chatReadOnly = false
                            chatId = it
                        },
                        onOpenGroup = {
                            pendingGroupHighlight = null
                            pendingGroupPolls = false
                            groupReadOnly = false
                            groupChatId = it
                        },
                        onOpenArchive = { archiveOpen = true },
                        onOpenSearch = { searchOpen = true },
                        onGoContacts = { tab = 1 },
                        onNewGroup = { groupCreating = true },
                        vault = vault,
                    )
                    1 -> ContactsTab(
                        store = store,
                        vault = vault,
                        onOpenChat = {
                            pendingChatHighlight = null
                            chatReadOnly = false
                            chatId = it
                        },
                        onNewContact = { editor = EditorRequest.NewContact },
                        onEditContact = { editor = EditorRequest.EditContact(it) },
                    )
                    2 -> MomentsTab(
                        vault = vault,
                        member = member,
                        members = members,
                        store = store,
                    )
                    else -> SelfTab(
                        vault = vault,
                        member = member,
                        members = members,
                        store = store,
                        onOpenPanel = { requestPanel() },
                        onOpenProfile = { selfProfile = true },
                        onEditSelf = { editor = EditorRequest.EditMember(member) },
                        onNewMember = { editor = EditorRequest.NewMember },
                        onNewAiMember = { editor = EditorRequest.NewAiMember },
                        onOpenSettings = { settingsOpen = true },
                        onOpenAiSettings = { aiSettingsOpen = true },
                        onOpenMoments = { tab = 2 },
                    )
                }
            }
        }
        BottomBar(tab, onSelect = { tab = it })
    }

    // 封存档案页：从会话页顶栏滑入，盖住标签页；只读聊天页再盖在它上面
    // （写在聊天页之前，这样只读聊天页的返回键优先于档案页）
    AnimatedVisibility(
        visible = archiveOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        ArchiveScreen(
            vault = vault,
            member = member,
            store = store,
            onBack = { archiveOpen = false },
            onOpenChat = {
                pendingChatHighlight = null
                chatReadOnly = true
                chatId = it
            },
            onOpenGroup = {
                pendingGroupHighlight = null
                pendingGroupPolls = false
                groupReadOnly = true
                groupChatId = it
            },
        )
    }

    // 搜索页：从会话页顶栏滑入，盖住标签页；点击结果后收起并打开对应会话
    AnimatedVisibility(
        visible = searchOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        SearchScreen(
            member = member,
            store = store,
            onBack = { searchOpen = false },
            onOpenContact = { contact ->
                searchOpen = false
                pendingChatHighlight = null
                vault.launch {
                    val id = runCatching { store.conversationWith(contact.id) }.getOrNull()
                    // 与这位联系人的会话若已封存，仍以只读档案形态打开
                    val archived = id?.let { runCatching { store.isConversationArchived(it) }.getOrDefault(false) } ?: false
                    withContext(Dispatchers.Main) {
                        if (id != null && id > 0) {
                            chatReadOnly = archived
                            chatId = id
                        } else {
                            toast("没能打开与「${contact.name}」的对话")
                        }
                    }
                }
            },
            onOpenMessage = { message ->
                searchOpen = false
                if (message.isGroup) {
                    pendingGroupHighlight = message.id
                    pendingGroupPolls = false
                    groupReadOnly = message.archived
                    groupChatId = message.targetId
                } else {
                    pendingChatHighlight = message.id
                    chatReadOnly = message.archived
                    chatId = message.targetId
                }
            },
        )
    }

    // 聊天页从右侧滑入，盖住标签页；从归档进入时是只读档案形态
    AnimatedVisibility(
        visible = chatId != null,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val id = chatId ?: lastChatId
        if (id != null) {
            ChatScreen(
                vault = vault,
                me = member,
                store = store,
                conversationId = id,
                onBack = {
                    chatId = null
                    pendingChatHighlight = null
                },
                onOpenProfile = { contactProfileId = it },
                readOnly = chatReadOnly,
                // 只读页里解封：档案页收起、聊天页原地恢复可写，退出聊天页回到活跃会话列表
                onUnarchive = {
                    archiveOpen = false
                    chatReadOnly = false
                },
                // 只读页里彻底删除：收起聊天页，露出下面的归档页
                onDeleted = {
                    chatId = null
                    pendingChatHighlight = null
                },
                highlightMessageId = pendingChatHighlight,
                onHighlightConsumed = { pendingChatHighlight = null },
            )
        }
    }

    // 群聊页同样从右侧滑入，盖住标签页；从归档进入时是只读档案形态
    AnimatedVisibility(
        visible = groupChatId != null,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val gid = groupChatId ?: lastGroupId
        if (gid != null) {
            GroupChatScreen(
                vault = vault,
                me = member,
                store = store,
                groupId = gid,
                onBack = {
                    groupChatId = null
                    pendingGroupHighlight = null
                    pendingGroupPolls = false
                },
                readOnly = groupReadOnly,
                onUnarchive = {
                    archiveOpen = false
                    groupReadOnly = false
                },
                onDeleted = {
                    groupChatId = null
                    pendingGroupHighlight = null
                    pendingGroupPolls = false
                },
                highlightMessageId = pendingGroupHighlight,
                onHighlightConsumed = { pendingGroupHighlight = null },
                openPolls = pendingGroupPolls,
                onOpenPollsConsumed = { pendingGroupPolls = false },
                onOpenProfile = { contactProfileId = it },
            )
        }
    }

    // 自己的资料页：从「我」页资料卡滑入
    AnimatedVisibility(
        visible = selfProfile,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        SelfProfileScreen(
            vault = vault,
            member = member,
            store = store,
            onBack = { selfProfile = false },
            onEdit = { editor = EditorRequest.EditMember(member) },
            // 不直接切换：走与「我」页相同的 requestPanel()（锁屏验证 + 身份面板长按 + 雪幕）
            onSwitchIdentity = { requestPanel() },
        )
    }

    // 设置页：从「我」页滑入，盖住标签页
    AnimatedVisibility(
        visible = settingsOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        SettingsScreen(
            vault = vault,
            member = member,
            onBack = { settingsOpen = false },
            onOpenKept = { if (member.isAdmin) keptOpen = true },
            onOpenAiSettings = { aiSettingsOpen = true },
            onOpenAbout = { aboutOpen = true },
        )
    }

    // 关于 · 特殊机制：从设置页的「关于」滑入，盖在设置页之上；返回键回到设置页
    AnimatedVisibility(
        visible = aboutOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        AboutScreen(
            vault = vault,
            onBack = { aboutOpen = false },
        )
    }

    // AI 设置：从 AI 身份的「我」页或设置页滑入，盖在它们之上；返回键回到上一层
    AnimatedVisibility(
        visible = aiSettingsOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        AiSettingsScreen(
            vault = vault,
            member = member,
            onBack = { aiSettingsOpen = false },
            onOpenWorkspace = { aiWorkspaceOpen = true },
        )
    }

    // AI 工作区：从 AI 设置页滑入，盖在 AI 设置之上；返回键回到 AI 设置
    AnimatedVisibility(
        visible = aiWorkspaceOpen,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        AiWorkspaceScreen(
            vault = vault,
            member = member,
            onBack = { aiWorkspaceOpen = false },
        )
    }

    // 已删除的文字：从设置页解包进入，盖在设置页之上；返回键回到设置页（仅管理员可进）
    AnimatedVisibility(
        visible = keptOpen && member.isAdmin,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        KeptScreen(
            vault = vault,
            onBack = { keptOpen = false },
        )
    }

    // 联系人资料页：从聊天页顶栏滑入，盖在聊天页之上
    AnimatedVisibility(
        visible = contactProfileId != null,
        enter = slideInHorizontally(tween(380, easing = QEase.emphasized)) { it } + fadeIn(tween(200)),
        exit = slideOutHorizontally(tween(220, easing = QEase.accel)) { it } + fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val cid = contactProfileId ?: lastContactProfileId
        if (cid != null) {
            ContactProfileScreen(
                store = store,
                contactId = cid,
                members = members,
                vault = vault,
                onBack = { contactProfileId = null },
                onGone = { contactProfileId = null },
                onMessage = { contact ->
                    contactProfileId = null
                    pendingChatHighlight = null
                    vault.launch {
                        val id = runCatching { store.conversationWith(contact.id) }.getOrNull()
                        withContext(Dispatchers.Main) {
                            if (id != null && id > 0) {
                                chatReadOnly = false
                                chatId = id
                            }
                        }
                    }
                },
                onEdit = { contact -> editor = EditorRequest.EditContact(contact) },
                onDelete = { contact ->
                    vault.launch {
                        val conv = store.conversationByContact(contact.id)
                        val media = conv?.let { store.mediaOf(it.id) } ?: emptyList()
                        store.deleteContact(contact.id)
                        store.deleteMedia(media)
                        withContext(Dispatchers.Main) {
                            contactProfileId = null
                            chatId = null
                            toast("联系人「${contact.name}」已删除")
                        }
                    }
                },
            )
        }
    }

    if (groupCreating) {
        GroupCreateSheet(
            store = store,
            onDismiss = { if (!creatingGroup) groupCreating = false },
            busy = creatingGroup,
            onCreate = { name, tint, contactIds ->
                if (!creatingGroup) {
                    creatingGroup = true
                    val trimmed = name.trim()
                    vault.launch {
                        val id = runCatching { vault.createGroupSynced(trimmed, tint, contactIds) }.getOrNull()
                        withContext(Dispatchers.Main) {
                            creatingGroup = false
                            if (id != null && id > 0) {
                                groupCreating = false
                                pendingGroupHighlight = null
                                groupReadOnly = false
                                groupChatId = id
                                toast("群聊「$trimmed」建好了")
                            } else {
                                toast("没能建群，名字不能为空或写入失败")
                            }
                        }
                    }
                }
            },
        )
    }

    if (panel) {
        IdentityPanel(
            vault = vault,
            current = member,
            onDismiss = { panel = false },
            onSwitch = { target ->
                panel = false
                onSwitchRequest(target)
            },
            onEditMember = { editor = EditorRequest.EditMember(it) },
            onOpenDefaultGroup = {
                panel = false
                vault.launch {
                    val gid = runCatching {
                        store.groupBySyncKey(Group.DEFAULT_SYNC_KEY)?.id ?: store.ensureDefaultGroup().id
                    }.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (gid != null && gid > 0) {
                            pendingGroupHighlight = null
                            groupReadOnly = false
                            pendingGroupPolls = true
                            groupChatId = gid
                        } else {
                            toast("没能打开全员群")
                        }
                    }
                }
            },
        )
    }

    /** 保存编辑器内容：保存中禁止重复提交，成功后关闭面板并提示，失败留在原地说明原因。 */
    fun submitEditor(action: suspend () -> Boolean, success: String, failure: String) {
        if (saving) return
        saving = true
        vault.launch {
            val ok = runCatching { action() }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                saving = false
                if (ok) {
                    editor = null
                    toast(success)
                } else {
                    toast(failure)
                }
            }
        }
    }

    when (val request = editor) {
        null -> Unit
        EditorRequest.NewMember -> MemberEditor(
            title = "请一位新成员住进来",
            confirmText = "住进来",
            initial = null,
            onDismiss = { editor = null },
            busy = saving,
            onSave = { name, bio, tint, accent, mode, pickedAvatar, _ ->
                val trimmed = name.trim()
                submitEditor(
                    action = {
                        if (trimmed.isBlank()) {
                            false
                        } else {
                            val avatar = pickedAvatar?.let { ImageStore.storeAvatar(context, it) }.orEmpty()
                            val ok = vault.createMember(trimmed, bio, tint, accent, mode, avatar)
                            if (!ok && avatar.isNotEmpty()) ImageStore.deleteAvatar(context, avatar)
                            ok
                        }
                    },
                    success = "「$trimmed」住进来了",
                    failure = "没能请进来，名字不能为空或写入失败",
                )
            },
        )
        EditorRequest.NewAiMember -> AiMemberEditor(
            onDismiss = { editor = null },
            busy = saving,
            onSave = { name, bio, tint, persona ->
                val trimmed = name.trim()
                submitEditor(
                    action = {
                        if (trimmed.isBlank()) {
                            false
                        } else {
                            vault.createAiMember(trimmed, bio, tint, persona = persona)
                        }
                    },
                    success = "「$trimmed」住进来了",
                    failure = "没能请进来，名字不能为空或写入失败",
                )
            },
        )
        is EditorRequest.EditMember -> MemberEditor(
            title = "编辑资料",
            confirmText = "保存",
            initial = request.member,
            onDismiss = { editor = null },
            busy = saving,
            onSave = { name, bio, tint, accent, mode, pickedAvatar, clearAvatar ->
                val target = request.member
                submitEditor(
                    action = {
                        if (name.isBlank()) {
                            false
                        } else {
                            // 选了新图就先收进头像目录；恢复默认传空字符串；什么都没动就保持原头像
                            val avatar = when {
                                pickedAvatar != null -> ImageStore.storeAvatar(context, pickedAvatar)
                                clearAvatar -> ""
                                else -> target.avatar
                            }
                            vault.updateMember(
                                target.copy(name = name.trim(), bio = bio, tint = tint, accent = accent, mode = mode, avatar = avatar),
                            )
                            true
                        }
                    },
                    success = "资料已保存",
                    failure = "名字不能为空或保存失败",
                )
            },
        )
        is EditorRequest.NewContact -> ContactEditor(
            title = "新建联系人",
            initial = null,
            onDismiss = { editor = null },
            busy = saving,
            onSave = { name, bio, tint, pickedAvatar, _ ->
                val trimmed = name.trim()
                submitEditor(
                    action = {
                        if (trimmed.isBlank()) {
                            false
                        } else {
                            val avatar = pickedAvatar?.let { ImageStore.storeAvatar(context, it) }.orEmpty()
                            try {
                                store.createContact(trimmed, bio, tint, avatar)
                                true
                            } catch (e: Exception) {
                                if (avatar.isNotEmpty()) ImageStore.deleteAvatar(context, avatar)
                                throw e
                            }
                        }
                    },
                    success = "已添加联系人「$trimmed」",
                    failure = "没能添加联系人，名字不能为空或写入失败",
                )
            },
        )
        is EditorRequest.EditContact -> ContactEditor(
            title = "编辑联系人",
            initial = request.contact,
            onDismiss = { editor = null },
            busy = saving,
            onSave = { name, bio, tint, pickedAvatar, clearAvatar ->
                submitEditor(
                    action = {
                        if (name.isBlank()) {
                            false
                        } else {
                            val old = request.contact
                            val avatar = when {
                                pickedAvatar != null -> ImageStore.storeAvatar(context, pickedAvatar)
                                clearAvatar -> ""
                                else -> old.avatar
                            }
                            try {
                                store.updateContact(old.copy(name = name.trim(), bio = bio, tint = tint, avatar = avatar))
                                true
                            } catch (e: Exception) {
                                if (avatar.isNotEmpty() && avatar != old.avatar) ImageStore.deleteAvatar(context, avatar)
                                throw e
                            }
                        }
                    },
                    success = "联系人资料已保存",
                    failure = "名字不能为空或保存失败",
                )
            },
        )
    }

    // 外部分享：先选收件人，再以当前醒着的成员身份发送图片，随后收起所有覆盖页并打开与 TA 的聊天
    pendingShare?.let { shareUri ->
        key(shareUri) {
            SharePickSheet(
                vault = vault,
                member = member,
                store = store,
                uri = shareUri,
                onCancel = { vault.setPendingShare(null) },
                onSent = { contact, conversationId, ok ->
                    vault.setPendingShare(null)
                    archiveOpen = false
                    searchOpen = false
                    selfProfile = false
                    settingsOpen = false
                    aiSettingsOpen = false
                    aiWorkspaceOpen = false
                    keptOpen = false
                    aboutOpen = false
                    contactProfileId = null
                    groupChatId = null
                    pendingChatHighlight = null
                    panel = false
                    groupCreating = false
                    editor = null
                    tab = 0
                    vault.launch {
                        val archived = runCatching { store.isConversationArchived(conversationId) }.getOrDefault(false)
                        withContext(Dispatchers.Main) {
                            chatReadOnly = archived
                            chatId = conversationId
                            if (ok) {
                                toast("已发给「${contact.name}」")
                            } else {
                                val gone = runCatching { vault.isContactDeparted(conversationId) }.getOrDefault(false)
                                toast(
                                    if (gone) {
                                        "TA 已经离开，消息发不出去"
                                    } else {
                                        "这张图片没有发出去，可以点气泡上的「重发」再试一次"
                                    },
                                )
                            }
                        }
                    }
                },
            )
        }
    }
}

sealed interface EditorRequest {
    data object NewMember : EditorRequest
    data object NewAiMember : EditorRequest
    data class EditMember(val member: Member) : EditorRequest
    data object NewContact : EditorRequest
    data class EditContact(val contact: Contact) : EditorRequest
}

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val q = LocalQ.current
    val items = listOf(
        "会话" to QIcons.message,
        "通讯录" to QIcons.person,
        "朋友圈" to QIcons.moments,
        "我" to QIcons.moon,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(q.surface.copy(alpha = 0.96f))
            .navigationBarsPadding()
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { index, (label, icon) ->
            val on = index == selected
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickable { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            ) {
                TabIcon(icon, label, on)
            }
        }
    }
}

@Composable
private fun TabIcon(icon: ImageVector, label: String, on: Boolean) {
    val q = LocalQ.current
    val color = if (on) q.primary else q.inkFaint
    Row(
        Modifier
            .clip(CircleShape)
            .background(if (on) q.soft else androidx.compose.ui.graphics.Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(19.dp))
        Text(label, style = QType.label, color = color)
    }
}
