package com.nocturne.snow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Poll
import com.nocturne.snow.data.PollOptionView
import com.nocturne.snow.data.PollView
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch

/* ----------------------------------------------------------------------------
 * 事项投票面板：某段私聊里发起过的事项，分「进行中」「已定案」两组
 * ------------------------------------------------------------------------- */

/** 投票卡片用的通用选项模型：私聊投票与群聊投票共用同一套卡片视觉。 */
internal data class PollUiOption(
    val id: Long,
    val text: String,
    val count: Int,
    val voters: List<Long?>,
)

internal fun PollView.toUiOptions(): List<PollUiOption> = options.map { ov ->
    PollUiOption(
        id = ov.option.id,
        text = ov.option.text,
        count = ov.count,
        voters = ov.voters.map { it.voterContactId },
    )
}

/**
 * 事项面板（底部弹层）。投票只属于当前成员自己的世界，不写消息、不镜像。
 *
 * @param peerId 会话对端联系人 id；对端联系人被删除后为 null（不会崩溃，只是不能再以 TA 的身份投票）
 */
@Composable
fun PollsPanel(
    me: Member,
    store: MemberStore,
    conversationId: Long,
    peerId: Long?,
    peerName: String,
    peerTint: String,
    peerIsMember: Boolean,
    onDismiss: () -> Unit,
    peerAvatar: String = "",
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val polls by store.observePolls(conversationId).collectAsStateWithLifecycle(initialValue = emptyList())
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())

    var creating by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var voting by remember { mutableStateOf<Pair<PollView, PollOptionView>?>(null) }
    var deciding by remember { mutableStateOf<PollView?>(null) }
    var confirmDecide by remember { mutableStateOf<Pair<PollView, PollOptionView>?>(null) }
    var confirmDelete by remember { mutableStateOf<PollView?>(null) }

    // 投票人身份解析：null = 我；联系人还在就用联系人现在的名字与头像色；
    // 联系人已不在（已删除）时显示「已离开的成员」，不崩溃。
    fun voterName(voterContactId: Long?): String = when {
        voterContactId == null -> me.name
        else -> contacts.firstOrNull { it.id == voterContactId }?.name
            ?: if (voterContactId == peerId) peerName.ifBlank { "TA" } else "已离开的成员"
    }

    fun voterTint(voterContactId: Long?): String = when {
        voterContactId == null -> me.tint
        else -> contacts.firstOrNull { it.id == voterContactId }?.tint
            ?: if (voterContactId == peerId) peerTint else "songyan"
    }

    fun voterAvatar(voterContactId: Long?): String = when {
        voterContactId == null -> me.avatar
        else -> contacts.firstOrNull { it.id == voterContactId }?.avatar
            ?: if (voterContactId == peerId) peerAvatar else ""
    }

    fun castVote(target: Pair<PollView, PollOptionView>, voter: Long?) {
        voting = null
        val (pv, ov) = target
        scope.launch {
            val ok = runCatching { store.togglePollVote(pv.poll.id, ov.option.id, voter) }.getOrDefault(false)
            if (!ok) toast("这项投票已经定案或已不存在，不能再投了")
        }
    }

    val open = polls.filter { !it.poll.closed }
    val closed = polls.filter { it.poll.closed }
    val peerLabel = peerName.ifBlank { "TA" }

    Box(Modifier.fillMaxSize()) {
        QSheet(
            onDismiss = onDismiss,
            title = "事项投票",
            subtitle = "与 ${peerLabel} 之间的事，只留在你的世界，不会变成聊天消息。",
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (polls.isEmpty()) "还没有事项" else "进行中 ${open.size} · 已定案 ${closed.size}",
                    style = QType.small,
                    color = q.inkSoft,
                    modifier = Modifier.weight(1f),
                )
                QButton(
                    "发起投票",
                    { creating = true },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    icon = QIcons.plus,
                )
            }
            Spacer(Modifier.height(8.dp))

            if (polls.isEmpty()) {
                EmptyState(
                    modifier = Modifier.fillMaxWidth(),
                    icon = QIcons.poll,
                    title = "还没有事项投票",
                    desc = "围绕一件事发起投票，用「我」或 ${peerLabel} 的身份表态，最后可以定案。",
                    action = null,
                    onAction = {},
                )
            } else {
                if (open.isNotEmpty()) {
                    SectionTitle("进行中 · ${open.size}", Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        open.forEach { pv ->
                            PollCard(
                                title = pv.poll.title,
                                multi = pv.poll.multi,
                                closed = pv.poll.closed,
                                decidedOptionId = pv.poll.decidedOptionId,
                                createdAt = pv.poll.createdAt,
                                totalVotes = pv.totalVotes,
                                options = pv.toUiOptions(),
                                voterName = { voterName(it) },
                                voterTint = { voterTint(it) },
                                voterAvatar = { voterAvatar(it) },
                                onVote = { uiOption ->
                                    pv.options.firstOrNull { it.option.id == uiOption.id }?.let { voting = pv to it }
                                },
                                onDecide = { deciding = pv },
                                onReopen = {},
                                onDelete = { confirmDelete = pv },
                            )
                        }
                    }
                }
                if (closed.isNotEmpty()) {
                    SectionTitle("已定案 · ${closed.size}", Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        closed.forEach { pv ->
                            PollCard(
                                title = pv.poll.title,
                                multi = pv.poll.multi,
                                closed = pv.poll.closed,
                                decidedOptionId = pv.poll.decidedOptionId,
                                createdAt = pv.poll.createdAt,
                                totalVotes = pv.totalVotes,
                                options = pv.toUiOptions(),
                                voterName = { voterName(it) },
                                voterTint = { voterTint(it) },
                                voterAvatar = { voterAvatar(it) },
                                onVote = {},
                                onDecide = {},
                                onReopen = {
                                    scope.launch {
                                        if (runCatching { store.reopenPoll(pv.poll.id) }.getOrDefault(false)) {
                                            toast("已重新打开，可以继续投票了")
                                        }
                                    }
                                },
                                onDelete = { confirmDelete = pv },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        /* ---------------- 发起投票 ---------------- */
        if (creating) {
            CreatePollSheet(
                busy = submitting,
                onDismiss = { creating = false },
                onCreate = { title, options, multi ->
                    if (!submitting) {
                        submitting = true
                        scope.launch {
                            val id = runCatching { store.createPoll(conversationId, title, options, multi) }.getOrNull()
                            submitting = false
                            if (id != null && id > 0L) {
                                creating = false
                                toast("投票已发起")
                            } else {
                                toast("没能发起投票，标题必填且至少要有两个非空选项")
                            }
                        }
                    }
                },
            )
        }

        /* ---------------- 以谁的身份投票 ---------------- */
        voting?.let { target ->
            val (pv, ov) = target
            QSheet(
                onDismiss = { voting = null },
                title = "以谁的身份投票",
                subtitle = "「${pv.poll.title}」·「${ov.option.text}」",
            ) {
                IdentityRow(
                    name = me.name,
                    tint = me.tint,
                    role = "此刻醒着",
                    avatar = me.avatar,
                    onClick = { castVote(target, null) },
                )
                Spacer(Modifier.height(8.dp))
                IdentityRow(
                    name = peerLabel,
                    tint = peerTint,
                    role = if (peerIsMember) "同住成员" else "联系人",
                    avatar = contacts.firstOrNull { it.id == peerId }?.avatar ?: peerAvatar,
                    onClick = {
                        val peer = peerId
                        if (peer == null) {
                            voting = null
                            toast("对端联系人已经不在了，无法以 TA 的身份投票")
                        } else {
                            castVote(target, peer)
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                QButton("先不投", { voting = null }, variant = BtnVariant.Tonal, modifier = Modifier.fillMaxWidth())
            }
        }

        /* ---------------- 定案：先选选项 ---------------- */
        deciding?.let { pv ->
            QSheet(
                onDismiss = { deciding = null },
                title = "定案",
                subtitle = "选一项作为「${pv.poll.title}」的最终结果。定案后不能再投票，之后仍可重新打开。",
            ) {
                pv.options.forEach { ov ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(q.surfaceLow)
                            .border(1.dp, q.lineSoft, RoundedCornerShape(14.dp))
                            .clickable {
                                deciding = null
                                confirmDecide = pv to ov
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            ov.option.text,
                            style = QType.sub,
                            color = q.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${ov.count} 票", style = QType.mono, color = q.inkSoft)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                QButton("再想想", { deciding = null }, variant = BtnVariant.Tonal, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    /* ---------------- 确认框 ---------------- */
    confirmDecide?.let { (pv, ov) ->
        ConfirmDialog(
            title = "就定为「${ov.option.text}」？",
            body = "「${pv.poll.title}」会标记为已定案，不能再投票；之后可以重新打开。",
            confirmText = "定案",
            danger = false,
            onConfirm = {
                scope.launch {
                    val ok = runCatching { store.decidePoll(pv.poll.id, ov.option.id) }.getOrDefault(false)
                    toast(if (ok) "已定案" else "这项投票已经不在了")
                }
            },
            onDismiss = { confirmDecide = null },
        )
    }

    confirmDelete?.let { pv ->
        ConfirmDialog(
            title = "删除这项投票？",
            body = "「${pv.poll.title}」连同它的选项和所有票都会一起删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    runCatching { store.deletePoll(pv.poll.id) }
                    toast("投票已删除")
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/* ----------------------------------------------------------------------------
 * 投票卡片
 * ------------------------------------------------------------------------- */

@Composable
internal fun PollCard(
    title: String,
    multi: Boolean,
    closed: Boolean,
    decidedOptionId: Long?,
    createdAt: Long,
    totalVotes: Int,
    options: List<PollUiOption>,
    voterName: (Long?) -> String,
    voterTint: (Long?) -> String,
    voterAvatar: (Long?) -> String = { "" },
    onVote: (PollUiOption) -> Unit,
    onDecide: () -> Unit,
    onReopen: () -> Unit,
    onDelete: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
) {
    val q = LocalQ.current
    val total = totalVotes
    var menu by remember { mutableStateOf(false) }

    Panel(
        modifier = Modifier.fillMaxWidth(),
        padding = 16.dp,
        color = if (closed) q.surfaceLow else q.surface,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(title, style = QType.h3, color = q.ink)
                Row(
                    Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QTag(if (multi) "多选" else "单选", color = q.inkSoft)
                    if (closed) QTag("已定案", color = q.success)
                }
                Row(
                    Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "${TimeText.dayLabel(createdAt, System.currentTimeMillis())} ${TimeText.clock(createdAt)}",
                        style = QType.monoSmall,
                        color = q.inkFaint,
                    )
                    Text("共 $total 票", style = QType.monoSmall, color = q.inkFaint)
                }
            }
            Box {
                QIconButton(
                    QIcons.more,
                    { menu = true },
                    contentDescription = "投票操作",
                    size = 36.dp,
                    iconSize = 18.dp,
                    tint = q.inkFaint,
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!closed) {
                        DropdownMenuItem(
                            text = { Text("就这个 · 定案") },
                            onClick = {
                                menu = false
                                onDecide()
                            },
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text("重新打开") },
                            onClick = {
                                menu = false
                                onReopen()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("删除投票") },
                        onClick = {
                            menu = false
                            onDelete()
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { ov ->
                PollOptionRow(
                    text = ov.text,
                    count = ov.count,
                    voters = ov.voters,
                    closed = closed,
                    total = total,
                    decided = closed && decidedOptionId == ov.id,
                    voterName = voterName,
                    voterTint = voterTint,
                    voterAvatar = voterAvatar,
                    onClick = { onVote(ov) },
                )
            }
        }
        if (!closed) {
            Text(
                "点一个选项，选择以谁的身份投票",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        footer?.invoke()
    }
}

@Composable
private fun PollOptionRow(
    text: String,
    count: Int,
    voters: List<Long?>,
    closed: Boolean,
    total: Int,
    decided: Boolean,
    voterName: (Long?) -> String,
    voterTint: (Long?) -> String,
    voterAvatar: (Long?) -> String,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    val ratio = if (total > 0) count.toFloat() / total else 0f
    val shape = RoundedCornerShape(14.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (decided) q.container else q.surfaceLow)
            .border(1.dp, if (decided) q.primary else q.lineSoft, shape)
            .clickable(enabled = !closed, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text,
                style = QType.sub,
                color = q.ink,
                modifier = Modifier.weight(1f),
            )
            if (decided) QTag("定案", color = q.primary, solid = true)
            Text(
                "$count 票",
                style = QType.mono,
                color = if (decided) q.primary else q.inkSoft,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(q.surfaceHigh),
        ) {
            if (ratio > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(ratio.coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(if (closed && !decided) q.inkFaint else q.primary),
                )
            }
        }
        if (voters.isNotEmpty()) {
            Row(
                Modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                voters.forEach { voter ->
                    Avatar(voterName(voter), voterTint(voter), 22.dp, avatar = voterAvatar(voter))
                }
                Text(
                    voters.joinToString("、") { voterName(it) },
                    style = QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/* ----------------------------------------------------------------------------
 * 发起投票面板
 * ------------------------------------------------------------------------- */

@Composable
internal fun CreatePollSheet(
    busy: Boolean,
    onDismiss: () -> Unit,
    subtitle: String = "围绕一件事，用「我」或对方的身份各表个态。",
    onCreate: (title: String, options: List<String>, multi: Boolean) -> Unit,
) {
    val q = LocalQ.current
    var title by remember { mutableStateOf("") }
    var options by remember { mutableStateOf(listOf("", "")) }
    var multi by remember { mutableStateOf(false) }
    val canCreate = !busy && title.isNotBlank() && options.size >= 2 && options.all { it.isNotBlank() }

    QSheet(
        onDismiss = onDismiss,
        title = "发起投票",
        subtitle = subtitle,
    ) {
        Label("标题（必填）")
        QField(
            value = title,
            onValueChange = { title = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "比如：周末去哪里",
        )
        Label("选项（至少两个，每项都要填写）")
        options.forEachIndexed { index, value ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QField(
                    value = value,
                    onValueChange = { next ->
                        options = options.toMutableList().also { it[index] = next }
                    },
                    modifier = Modifier.weight(1f),
                    placeholder = "选项 ${index + 1}",
                )
                if (options.size > 2) {
                    QIconButton(
                        QIcons.close,
                        { options = options.filterIndexed { i, _ -> i != index } },
                        contentDescription = "删除选项 ${index + 1}",
                        size = 36.dp,
                        iconSize = 16.dp,
                        tint = q.inkFaint,
                    )
                }
            }
        }
        QButton(
            "添加选项",
            { options = options + "" },
            variant = BtnVariant.Ghost,
            size = BtnSize.Sm,
            icon = QIcons.plus,
        )
        Label("投票方式")
        Segmented(
            options = listOf("单选", "多选"),
            selected = if (multi) 1 else 0,
            onSelect = { multi = it == 1 },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (multi) "多选：每个身份可以同时勾选多项。" else "单选：每个身份只能选一项，再点已投的选项就是撤票。",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QButton("先不发", onDismiss, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f))
            QButton("发起", { onCreate(title, options, multi) }, variant = BtnVariant.Filled, enabled = canCreate, modifier = Modifier.weight(1f))
        }
    }
}

/* ----------------------------------------------------------------------------
 * 身份选择行
 * ------------------------------------------------------------------------- */

@Composable
internal fun IdentityRow(name: String, tint: String, role: String, avatar: String = "", onClick: () -> Unit) {
    val q = LocalQ.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(q.surfaceLow)
            .border(1.dp, q.lineSoft, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(name, tint, 40.dp, avatar = avatar)
        Column(Modifier.weight(1f)) {
            Text(name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(role, style = QType.small, color = q.inkFaint)
        }
        Icon(QIcons.chevronRight, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(18.dp))
    }
}
