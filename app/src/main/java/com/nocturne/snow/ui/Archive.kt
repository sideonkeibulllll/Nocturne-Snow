package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.ArchivedConversationRow
import com.nocturne.snow.data.ArchivedGroupRow
import com.nocturne.snow.data.Group
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* ----------------------------------------------------------------------------
 * 封存档案页：当前成员封存过的私聊与群聊，按封存时间倒序
 * ------------------------------------------------------------------------- */

@Composable
fun ArchiveScreen(
    vault: Vault,
    member: Member,
    store: MemberStore,
    onBack: () -> Unit,
    onOpenChat: (Long) -> Unit,
    onOpenGroup: (Long) -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val archivedChats by store.observeArchivedConversations().collectAsStateWithLifecycle(initialValue = emptyList())
    val archivedGroups by store.observeArchivedGroups().collectAsStateWithLifecycle(initialValue = emptyList())
    val entries = remember(archivedChats, archivedGroups) {
        (archivedChats.map { ArchiveEntry.Private(it) } + archivedGroups.map { ArchiveEntry.GroupChat(it) })
            .sortedByDescending { it.archivedAt }
    }
    var actionsFor by remember { mutableStateOf<ArchiveEntry?>(null) }
    var confirmUnarchive by remember { mutableStateOf<ArchiveEntry?>(null) }
    var confirmDelete by remember { mutableStateOf<ArchiveEntry?>(null) }

    BackHandler { onBack() }

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
            Column(Modifier.padding(start = 4.dp).weight(1f)) {
                Text("封存档案", style = QType.h2, color = q.ink)
                Text(
                    "只读整理 · 此刻醒着：${member.name}",
                    style = QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (entries.isEmpty()) {
            EmptyState(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                icon = QIcons.archive,
                title = "还没有封存过会话",
                desc = "在会话列表长按一段对话或群聊，把它封存到这里。封存后只能只读查看，随时可以解封。",
                action = null,
                onAction = {},
            )
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item { SectionTitle("已封存 · ${entries.size} 段", Modifier.padding(horizontal = 4.dp)) }
                items(entries, key = { it.key }) { entry ->
                    ArchiveItem(
                        entry = entry,
                        onClick = {
                            when (entry) {
                                is ArchiveEntry.Private -> onOpenChat(entry.row.conversation.id)
                                is ArchiveEntry.GroupChat -> onOpenGroup(entry.row.group.id)
                            }
                        },
                        onLongPress = { actionsFor = entry },
                        onMenu = { actionsFor = entry },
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
        QSheet(
            onDismiss = { actionsFor = null },
            title = target.name,
            subtitle = if (target.hasNew) "封存期间有新消息" else target.preview.ifBlank { "还没有消息" },
        ) {
            QButton(
                text = if (target is ArchiveEntry.GroupChat) "解封这个群聊" else "解封这段对话",
                onClick = {
                    actionsFor = null
                    confirmUnarchive = target
                },
                variant = BtnVariant.Tonal,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                text = "彻底删除",
                onClick = {
                    actionsFor = null
                    if (target is ArchiveEntry.GroupChat && target.isDefault) {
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

    confirmUnarchive?.let { target ->
        when (target) {
            is ArchiveEntry.Private -> ConfirmDialog(
                title = "解封这段对话？",
                body = "解封后它会回到会话列表，可以继续说话，新消息也会恢复正常未读规则。",
                confirmText = "解封",
                danger = false,
                onConfirm = {
                    vault.launch {
                        store.unarchiveConversation(target.row.conversation.id)
                        withContext(Dispatchers.Main) { toast("已解封，回到会话列表了") }
                    }
                },
                onDismiss = { confirmUnarchive = null },
            )
            is ArchiveEntry.GroupChat -> ConfirmDialog(
                title = "解封群聊「${target.name}」？",
                body = "解封后它会回到会话列表，可以继续在群里说话。",
                confirmText = "解封",
                danger = false,
                onConfirm = {
                    vault.launch {
                        store.unarchiveGroup(target.row.group.id)
                        withContext(Dispatchers.Main) { toast("已解封，回到会话列表了") }
                    }
                },
                onDismiss = { confirmUnarchive = null },
            )
        }
    }

    confirmDelete?.let { target ->
        when (target) {
            is ArchiveEntry.Private -> {
                val id = target.row.conversation.id
                ConfirmDialog(
                    title = "彻底删除这段对话？",
                    body = "这段对话、其中的图片与录音都会一并删除，归档记录也不会留下，无法恢复。",
                    confirmText = "彻底删除",
                    onConfirm = {
                        vault.launch {
                            val media = store.mediaOf(id)
                            store.deleteConversation(id)
                            store.deleteMedia(media)
                            withContext(Dispatchers.Main) { toast("已彻底删除") }
                        }
                    },
                    onDismiss = { confirmDelete = null },
                )
            }
            is ArchiveEntry.GroupChat -> {
                val id = target.row.group.id
                ConfirmDialog(
                    title = "彻底删除群聊「${target.name}」？",
                    body = "群聊、其中的消息、图片与录音都会一并删除，归档记录也不会留下，无法恢复。",
                    confirmText = "彻底删除",
                    onConfirm = {
                        vault.launch {
                            val ok = runCatching { vault.deleteGroupSynced(id) }.getOrDefault(false)
                            withContext(Dispatchers.Main) {
                                toast(if (ok) "已彻底删除" else "全员群包含所有成员，不能删除")
                            }
                        }
                    },
                    onDismiss = { confirmDelete = null },
                )
            }
        }
    }
}

/** 归档列表里的一行：私聊或群聊，按封存时间倒序混排。 */
private sealed interface ArchiveEntry {
    val key: String
    val name: String
    val tint: String
    val avatar: String
    val preview: String
    val archivedAt: Long
    val lastAt: Long

    /** 封存之后又有新消息入库（镜像写入也照常入库）。 */
    val hasNew: Boolean get() = lastAt > archivedAt

    data class Private(val row: ArchivedConversationRow) : ArchiveEntry {
        override val key: String get() = "p:${row.conversation.id}"
        override val name: String get() = row.cName
        override val tint: String get() = row.cTint
        override val avatar: String get() = row.cAvatar
        override val preview: String get() = row.conversation.lastText
        override val archivedAt: Long get() = row.archivedAt
        override val lastAt: Long get() = row.conversation.lastAt
    }

    data class GroupChat(val row: ArchivedGroupRow) : ArchiveEntry {
        override val key: String get() = "g:${row.group.id}"
        override val name: String get() = row.group.name
        override val tint: String get() = row.group.tint
        override val avatar: String get() = ""
        override val preview: String get() = row.group.lastText
        override val archivedAt: Long get() = row.archivedAt
        override val lastAt: Long get() = row.group.lastAt
        val isDefault: Boolean get() = row.group.isDefault || row.group.syncKey == Group.DEFAULT_SYNC_KEY
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchiveItem(
    entry: ArchiveEntry,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onMenu: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(entry.name, entry.tint, 44.dp, avatar = entry.avatar)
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
                if (entry.hasNew) {
                    QTag("有新消息", modifier = Modifier.padding(start = 8.dp))
                }
            }
            Text(
                entry.preview.ifBlank { "还没有消息" },
                style = QType.small,
                color = if (entry.hasNew) q.inkSoft else q.inkFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                "封存于 ${archiveTimeLabel(entry.archivedAt)}",
                style = QType.monoSmall,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        QIconButton(
            QIcons.more,
            onMenu,
            contentDescription = "更多操作",
            size = 36.dp,
            iconSize = 18.dp,
            tint = q.inkFaint,
        )
    }
}

/** 封存时间：「今天 14:05」「12月26日 09:30」这种日期 + 时刻。 */
private fun archiveTimeLabel(ts: Long): String {
    val now = System.currentTimeMillis()
    return "${TimeText.dayLabel(ts, now)} ${TimeText.clock(ts)}"
}

/* ----------------------------------------------------------------------------
 * 只读档案页底部的两个明确操作（私聊与群聊共用）
 * ------------------------------------------------------------------------- */

@Composable
internal fun ArchivedActionBar(onUnarchive: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        QButton("解封", onUnarchive, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f))
        QButton("彻底删除", onDelete, variant = BtnVariant.Outlined, modifier = Modifier.weight(1f))
    }
}
