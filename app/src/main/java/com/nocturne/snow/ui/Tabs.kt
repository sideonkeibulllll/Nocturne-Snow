package com.nocturne.snow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.ConversationRow
import com.nocturne.snow.data.Group
import com.nocturne.snow.data.GroupRow
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* ----------------------------------------------------------------------------
 * 会话
 * ------------------------------------------------------------------------- */

@Composable
fun ConversationsTab(
    vault: Vault,
    member: Member,
    store: MemberStore,
    onOpenPanel: () -> Unit,
    onOpenChat: (Long) -> Unit,
    onOpenGroup: (Long) -> Unit,
    onOpenArchive: () -> Unit,
    onOpenSearch: () -> Unit,
    onGoContacts: () -> Unit,
    onNewMember: () -> Unit,
    onNewGroup: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val systemName by vault.systemName.collectAsStateWithLifecycle()
    // 活跃列表：已封存的会话与群聊不在这里出现
    val rows by store.observeActiveConversations().collectAsStateWithLifecycle(initialValue = emptyList())
    val groups by store.observeActiveGroups().collectAsStateWithLifecycle(initialValue = emptyList())
    val entries = remember(rows, groups) {
        (rows.map { ChatEntry.Private(it) } + groups.map { ChatEntry.GroupChat(it) })
            .sortedWith(compareByDescending<ChatEntry> { it.pinned }.thenByDescending { it.lastAt })
    }
    var actionsFor by remember { mutableStateOf<ChatEntry?>(null) }
    var confirmArchive by remember { mutableStateOf<ChatEntry?>(null) }
    var confirmDelete by remember { mutableStateOf<ChatEntry?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 顶栏上的身份胶囊：点开的是身份面板，不是直接切换（限宽，给右侧的图标按钮留位置）
            Row(
                Modifier
                    .widthIn(max = 112.dp)
                    .clip(CircleShape)
                    .background(q.surface)
                    .border(1.dp, q.lineSoft, CircleShape)
                    .clickable(onClick = onOpenPanel)
                    .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Avatar(member.name, member.tint, 24.dp, avatar = member.avatar)
                Text(
                    member.name,
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(QIcons.chevronDown, contentDescription = "打开身份面板", tint = q.inkFaint, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.weight(1f))
            QIconButton(QIcons.search, onOpenSearch, contentDescription = "搜索", filled = true, size = 40.dp, iconSize = 18.dp)
            Spacer(Modifier.width(4.dp))
            QIconButton(QIcons.archive, onOpenArchive, contentDescription = "封存档案", filled = true, size = 40.dp, iconSize = 18.dp)
            Spacer(Modifier.width(4.dp))
            QIconButton(QIcons.group, onNewGroup, contentDescription = "新建群聊", filled = true, size = 40.dp, iconSize = 18.dp)
            Spacer(Modifier.width(4.dp))
            QButton("新成员", onNewMember, variant = BtnVariant.Tonal, size = BtnSize.Sm, icon = QIcons.plus)
        }
        Text(
            systemName,
            style = QType.over,
            color = q.inkFaint,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
        )

        if (entries.isEmpty()) {
            EmptyState(
                modifier = Modifier.weight(1f),
                icon = QIcons.message,
                title = "还没有人和${member.name}说过话",
                desc = "通讯录里已经有同住的成员。去找一位聊聊，第一句话由你来说。",
                action = "去通讯录",
                onAction = onGoContacts,
            )
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(entries, key = { it.key }) { entry ->
                    ConversationItem(
                        entry = entry,
                        onClick = {
                            when (entry) {
                                is ChatEntry.Private -> onOpenChat(entry.row.conversation.id)
                                is ChatEntry.GroupChat -> onOpenGroup(entry.row.group.id)
                            }
                        },
                        onLongPress = { actionsFor = entry },
                    )
                    Box(
                        Modifier
                            .padding(start = 76.dp)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(q.lineSoft),
                    )
                }
            }
        }
    }

    actionsFor?.let { target ->
        QSheet(onDismiss = { actionsFor = null }, title = target.name, subtitle = target.preview.ifBlank { "还没有消息" }) {
            QButton(
                text = if (target.pinned) "取消置顶" else "置顶这段对话",
                onClick = {
                    when (target) {
                        is ChatEntry.Private -> vault.launch { store.setPinned(target.row.conversation.id, !target.pinned) }
                        is ChatEntry.GroupChat -> vault.launch { store.setGroupPinned(target.row.group.id, !target.pinned) }
                    }
                    actionsFor = null
                },
                variant = BtnVariant.Tonal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                text = if (target is ChatEntry.GroupChat) "封存这个群聊" else "封存这段对话",
                onClick = {
                    actionsFor = null
                    confirmArchive = target
                },
                variant = BtnVariant.Tonal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                text = if (target is ChatEntry.GroupChat) "删除这个群聊" else "删除这段对话",
                onClick = {
                    actionsFor = null
                    if (target is ChatEntry.GroupChat && target.isDefault) {
                        toast("全员群包含所有成员，不能删除")
                    } else {
                        confirmDelete = target
                    }
                },
                variant = BtnVariant.Outlined,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    confirmArchive?.let { target ->
        when (target) {
            is ChatEntry.Private -> {
                val id = target.row.conversation.id
                ConfirmDialog(
                    title = "封存这段对话？",
                    body = "封存后这段会话会从会话列表移到归档，只能只读查看，随时可以解封。",
                    confirmText = "封存",
                    danger = false,
                    onConfirm = {
                        vault.launch { store.archiveConversation(id) }
                    },
                    onDismiss = { confirmArchive = null },
                )
            }
            is ChatEntry.GroupChat -> {
                val id = target.row.group.id
                ConfirmDialog(
                    title = "封存群聊「${target.name}」？",
                    body = "封存后这个群聊会从会话列表移到归档，只能只读查看，随时可以解封。",
                    confirmText = "封存",
                    danger = false,
                    onConfirm = {
                        vault.launch { store.archiveGroup(id) }
                    },
                    onDismiss = { confirmArchive = null },
                )
            }
        }
    }

    confirmDelete?.let { target ->
        when (target) {
            is ChatEntry.Private -> {
                val id = target.row.conversation.id
                ConfirmDialog(
                    title = "删除这段对话？",
                    body = "只会从${member.name}的世界里消失，对方那边的记录不受影响。图片与录音会一起删除，无法恢复。",
                    confirmText = "删除",
                    onConfirm = {
                        vault.launch {
                            vault.ai.clearRoundForConversation(member.id, id)
                            val media = store.mediaOf(id)
                            store.deleteConversation(id)
                            store.deleteMedia(media)
                        }
                    },
                    onDismiss = { confirmDelete = null },
                )
            }
            is ChatEntry.GroupChat -> {
                val id = target.row.group.id
                ConfirmDialog(
                    title = "删除群聊「${target.name}」？",
                    body = "群聊、其中的消息、图片与录音都会一并删除，无法恢复。",
                    confirmText = "删除",
                    onConfirm = {
                        vault.launch {
                            if (!vault.deleteGroupSynced(id)) {
                                withContext(Dispatchers.Main) { toast("全员群包含所有成员，不能删除") }
                            }
                        }
                    },
                    onDismiss = { confirmDelete = null },
                )
            }
        }
    }
}

/** 会话列表里的一行：私聊或群聊，按最近活动时间混排。 */
private sealed interface ChatEntry {
    val key: String
    val pinned: Boolean
    val lastAt: Long
    val name: String
    val tint: String
    val avatar: String
    val preview: String
    val unread: Int
    /** 群聊里是否有未读的 @我：预览前加「[有人@我]」，进入群聊后清除。 */
    val hasUnreadMention: Boolean get() = false

    data class Private(val row: ConversationRow) : ChatEntry {
        override val key: String get() = "p:${row.conversation.id}"
        override val pinned: Boolean get() = row.conversation.pinned
        override val lastAt: Long get() = row.conversation.lastAt
        override val name: String get() = row.cName
        override val tint: String get() = row.cTint
        override val avatar: String get() = row.cAvatar
        override val preview: String get() = row.conversation.lastText
        override val unread: Int get() = row.conversation.unread
    }

    data class GroupChat(val row: GroupRow) : ChatEntry {
        override val key: String get() = "g:${row.group.id}"
        override val pinned: Boolean get() = row.group.pinned
        override val lastAt: Long get() = row.group.lastAt
        override val name: String get() = row.group.name
        override val tint: String get() = row.group.tint
        override val avatar: String get() = ""
        override val preview: String get() = row.group.lastText
        override val unread: Int get() = row.group.unread
        override val hasUnreadMention: Boolean get() = row.hasUnreadMention
        val isDefault: Boolean get() = row.group.isDefault || row.group.syncKey == Group.DEFAULT_SYNC_KEY
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationItem(entry: ChatEntry, onClick: () -> Unit, onLongPress: () -> Unit) {
    val q = LocalQ.current
    val now = remember { System.currentTimeMillis() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Avatar(entry.name, entry.tint, 44.dp, avatar = entry.avatar)
            if (entry.pinned) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(q.primary)
                        .border(2.dp, q.bg, CircleShape),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.name,
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (entry.lastAt > 0L) {
                    Text(
                        TimeText.listLabel(entry.lastAt, now),
                        style = QType.monoSmall,
                        color = q.inkFaint,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                val previewText = remember(entry.preview, entry.hasUnreadMention, q.primary) {
                    if (!entry.hasUnreadMention) {
                        AnnotatedString(entry.preview)
                    } else {
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = q.primary, fontWeight = FontWeight.SemiBold)) {
                                append("[有人@我]")
                            }
                            append(" ")
                            append(entry.preview)
                        }
                    }
                }
                Text(
                    previewText,
                    style = QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (entry.unread > 0) {
                    UnreadBadge(entry.unread)
                }
            }
        }
    }
}

@Composable
private fun UnreadBadge(count: Int) {
    val q = LocalQ.current
    Box(
        Modifier
            .padding(start = 8.dp)
            .heightIn(min = 18.dp)
            .clip(CircleShape)
            .background(q.error)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/* ----------------------------------------------------------------------------
 * 通讯录
 * ------------------------------------------------------------------------- */

@Composable
fun ContactsTab(
    store: MemberStore,
    vault: Vault,
    onOpenChat: (Long) -> Unit,
    onNewContact: () -> Unit,
    onEditContact: (Contact) -> Unit,
) {
    val q = LocalQ.current
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val vaultMembers by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    var actionsFor by remember { mutableStateOf<Contact?>(null) }
    var deleteTarget by remember { mutableStateOf<Contact?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    fun open(contact: Contact) {
        scope.launch {
            val id = store.conversationWith(contact.id)
            onOpenChat(id)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("通讯录", style = QType.h2, color = q.ink, modifier = Modifier.weight(1f))
            QIconButton(QIcons.plus, onNewContact, contentDescription = "新建联系人", filled = true)
        }
        val members = contacts.filter { it.memberId != null }
        val others = contacts.filter { it.memberId == null }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                InfoBanner(
                    "成员之间自动互为好友。新成员住进来时，所有人的通讯录里都会多出 TA。",
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
            if (contacts.isEmpty()) {
                item {
                    EmptyState(
                        modifier = Modifier.fillMaxWidth(),
                        icon = QIcons.moon,
                        title = "这里还只有你一个人",
                        desc = "在「我」里新建一位成员，TA 会自动出现在所有人的通讯录里。",
                        action = null,
                        onAction = {},
                    )
                }
            }
            if (members.isNotEmpty()) {
                item { SectionTitle("同住的成员") }
                items(members, key = { it.id }) { contact ->
                    val live = vaultMembers.firstOrNull { it.id == contact.memberId }
                    val departed = contact.memberId != null &&
                        vaultMembers.isNotEmpty() &&
                        live == null
                    val isAi = !departed && live?.isAi == true
                    ContactRow(
                        contact,
                        when {
                            departed -> "已离开的成员"
                            isAi -> "AI 成员"
                            else -> "同住的成员"
                        },
                        isAi = isAi,
                        onClick = { open(contact) },
                    )
                }
            }
            if (others.isNotEmpty()) {
                item { SectionTitle("其他联系人") }
                items(others, key = { it.id }) { contact ->
                    ContactRow(
                        contact,
                        contact.bio.ifBlank { "长按可编辑或删除" },
                        onClick = { open(contact) },
                        onLongPress = { actionsFor = contact },
                    )
                }
            }
        }
    }

    actionsFor?.let { target ->
        QSheet(onDismiss = { actionsFor = null }, title = target.name, subtitle = target.bio.ifBlank { "其他联系人" }) {
            QButton(
                "编辑资料",
                {
                    actionsFor = null
                    onEditContact(target)
                },
                variant = BtnVariant.Tonal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                "删除联系人",
                {
                    actionsFor = null
                    deleteTarget = target
                },
                variant = BtnVariant.Outlined,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    deleteTarget?.let { target ->
        ConfirmDialog(
            title = "删除「${target.name}」？",
            body = "与 TA 的对话、图片与录音会一起删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                vault.launch {
                    val conv = store.conversationByContact(target.id)
                    val media = conv?.let { store.mediaOf(it.id) } ?: emptyList()
                    store.deleteContact(target.id)
                    store.deleteMedia(media)
                }
            },
            onDismiss = { deleteTarget = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContactRow(
    contact: Contact,
    subtitle: String,
    isAi: Boolean = false,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(
                if (onLongPress != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress)
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(contact.name, contact.tint, 40.dp, avatar = contact.avatar)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(contact.name, style = QType.sub, color = q.ink, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                if (isAi) QTag("AI")
            }
            Text(subtitle, style = QType.small, color = q.inkFaint, maxLines = 1)
        }
        Icon(QIcons.chevronRight, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(18.dp))
    }
}

/* ----------------------------------------------------------------------------
 * 我
 * ------------------------------------------------------------------------- */

@Composable
fun SelfTab(
    vault: Vault,
    member: Member,
    members: List<Member>,
    store: MemberStore,
    onOpenPanel: () -> Unit,
    onOpenProfile: () -> Unit,
    onEditSelf: () -> Unit,
    onNewMember: () -> Unit,
    onNewAiMember: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenMoments: () -> Unit,
) {
    val q = LocalQ.current
    val systemName by vault.systemName.collectAsStateWithLifecycle()
    // 当前成员可见的真实动态数（共享朋友圈里按可见范围过滤后的条数）
    val momentCount by remember(member.id) { vault.observeMomentCount(member.id) }
        .collectAsStateWithLifecycle(initialValue = 0)
    val aiProfile by remember(member.id) {
        if (member.isAi) vault.ai.observeProfile(member.id) else kotlinx.coroutines.flow.flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(systemName, style = QType.over, color = q.inkFaint)
                Text("我", style = QType.h2, color = q.ink)
            }
            QTag("当前身份", modifier = Modifier)
        }

        Panel(Modifier.padding(horizontal = 20.dp), padding = 20.dp) {
            // 点头像 + 名字这一块进入自己的资料页
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onOpenProfile),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(member.name, member.tint, 56.dp, avatar = member.avatar)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(member.name, style = QType.h2, color = q.ink, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        if (member.isAi) QTag("AI")
                    }
                    Text(member.bio.ifBlank { "还没有介绍" }, style = QType.small, color = q.inkSoft, maxLines = 2)
                    if (member.isAi) {
                        val persona = aiProfile?.persona?.trim().orEmpty().ifBlank { com.nocturne.snow.data.AiDefaults.defaultPersonaFor(member.name) }
                        Text(
                            persona,
                            style = QType.small,
                            color = q.inkFaint,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Icon(QIcons.chevronRight, contentDescription = "查看我的资料", tint = q.inkFaint, modifier = Modifier.size(18.dp))
            }
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QButton(
                    "切换身份",
                    onOpenPanel,
                    variant = BtnVariant.Filled,
                    icon = QIcons.layers,
                    modifier = Modifier.weight(1f),
                )
                QButton("编辑资料", onEditSelf, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f))
            }
        }

        // 朋友圈入口：展示当前成员世界里的真实动态数
        Panel(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp), padding = 12.dp) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenMoments)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(q.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(QIcons.moments, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("朋友圈", style = QType.sub, color = q.ink)
                    Text(
                        "共 $momentCount 条动态",
                        style = QType.small,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(QIcons.chevronRight, contentDescription = "打开朋友圈", tint = q.inkFaint, modifier = Modifier.size(18.dp))
            }
        }

        if (member.isAi) {
            Panel(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp), padding = 12.dp, color = q.container) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenAiSettings)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(q.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(QIcons.sparkle, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("AI 设置", style = QType.sub, color = q.ink)
                        Text(
                            "模型服务 · 人设与说话方式 · 记忆与主动陪伴",
                            style = QType.small,
                            color = q.inkSoft,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(QIcons.chevronRight, contentDescription = "打开 AI 设置", tint = q.inkSoft, modifier = Modifier.size(18.dp))
                }
            }
        }

        SectionTitle("外观与设置", Modifier.padding(horizontal = 4.dp))
        Panel(Modifier.padding(horizontal = 20.dp), padding = 12.dp) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(q.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(QIcons.sliders, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("设置与外观", style = QType.sub, color = q.ink)
                    Text(
                        "当前 ${accentById(member.accent).name} · ${appearanceModeLabel(member.mode)} · 空间名 · 隐私守护",
                        style = QType.small,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(QIcons.chevronRight, contentDescription = "打开设置", tint = q.inkFaint, modifier = Modifier.size(18.dp))
            }
        }

        SectionTitle("同住的成员 · ${members.size} 人", Modifier.padding(horizontal = 4.dp))
        Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
            members.forEachIndexed { index, m ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = m.id != member.id) { onOpenPanel() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(m.name, m.tint, 32.dp, avatar = m.avatar)
                    Spacer(Modifier.width(12.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(m.name, style = QType.sub, color = q.ink, modifier = Modifier.weight(1f, fill = false), maxLines = 1)
                        if (m.isAi) QTag("AI")
                    }
                    if (m.id == member.id) {
                        Text("醒着", style = QType.small, color = q.primary)
                    } else {
                        Icon(QIcons.chevronRight, contentDescription = "切换到${m.name}", tint = q.inkFaint, modifier = Modifier.size(18.dp))
                    }
                }
                if (index != members.lastIndex) DividerLine()
            }
            Spacer(Modifier.height(8.dp))
            QButton(
                "请新成员住进来",
                onNewMember,
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                icon = QIcons.plus,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                "请 AI 成员住进来",
                onNewAiMember,
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                icon = QIcons.sparkle,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/* ----------------------------------------------------------------------------
 * 通用空状态
 * ------------------------------------------------------------------------- */

@Composable
fun EmptyState(
    modifier: Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc: String,
    action: String?,
    onAction: () -> Unit,
) {
    val q = LocalQ.current
    Column(
        modifier.padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(q.soft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = q.primary, modifier = Modifier.size(24.dp))
        }
        Text(title, style = QType.h3, color = q.ink, modifier = Modifier.padding(top = 16.dp))
        Text(desc, style = QType.small, color = q.inkSoft, modifier = Modifier.padding(top = 6.dp))
        if (action != null) {
            QButton(action, onAction, variant = BtnVariant.Tonal, size = BtnSize.Sm, modifier = Modifier.padding(top = 16.dp))
        }
    }
}
