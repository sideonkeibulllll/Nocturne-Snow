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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.nocturne.snow.data.GroupPoll
import com.nocturne.snow.data.GroupPollOptionView
import com.nocturne.snow.data.GroupPollView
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
 * 群聊事项投票面板：某个群里发起过的事项，分「进行中」「已定案」两组；
 * 全员群里针对某位成员的请离投票也在这里定案与执行。
 * ------------------------------------------------------------------------- */

@Composable
fun GroupPollsPanel(
    me: Member,
    vault: Vault,
    store: MemberStore,
    groupId: Long,
    groupName: String,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val polls by store.observeGroupPolls(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val members by store.observeGroupMembers(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val allMembers by vault.members.collectAsStateWithLifecycle()

    var creating by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var voting by remember { mutableStateOf<Pair<GroupPollView, GroupPollOptionView>?>(null) }
    var deciding by remember { mutableStateOf<GroupPollView?>(null) }
    var confirmDecide by remember { mutableStateOf<Pair<GroupPollView, GroupPollOptionView>?>(null) }
    var confirmDelete by remember { mutableStateOf<GroupPollView?>(null) }
    var executing by remember { mutableStateOf<Pair<GroupPollView, Member>?>(null) }

    // 投票人身份解析：null = 我；联系人还在就用现在的名字与头像色；
    // 联系人已不在（被移出群或被删除）时显示「已离开的成员」，不崩溃。
    fun voterName(voterContactId: Long?): String = when {
        voterContactId == null -> me.name
        else -> contacts.firstOrNull { it.id == voterContactId }?.name ?: "已离开的成员"
    }

    fun voterTint(voterContactId: Long?): String = when {
        voterContactId == null -> me.tint
        else -> contacts.firstOrNull { it.id == voterContactId }?.tint ?: "songyan"
    }

    fun voterAvatar(voterContactId: Long?): String = when {
        voterContactId == null -> me.avatar
        else -> contacts.firstOrNull { it.id == voterContactId }?.avatar ?: ""
    }

    fun castVote(target: Pair<GroupPollView, GroupPollOptionView>, voter: Long?) {
        voting = null
        val (pv, ov) = target
        scope.launch {
            val ok = runCatching { store.toggleGroupPollVote(pv.poll.id, ov.option.id, voter) }.getOrDefault(false)
            if (!ok) toast("这项投票已经定案或已不存在，不能再投了")
        }
    }

    val open = polls.filter { !it.poll.closed }
    val closed = polls.filter { it.poll.closed }
    val groupLabel = groupName.ifBlank { "群聊" }

    Box(Modifier.fillMaxSize()) {
        QSheet(
            onDismiss = onDismiss,
            title = "群事项投票",
            subtitle = "「$groupLabel」里的事，只留在你的世界，不会变成聊天消息。",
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
                    title = "还没有群事项投票",
                    desc = "围绕群里的一件事发起投票，用「我」或群成员的身份表态，最后可以定案。",
                    action = null,
                    onAction = {},
                )
            } else {
                if (open.isNotEmpty()) {
                    SectionTitle("进行中 · ${open.size}", Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        open.forEach { pv ->
                            GroupPollCard(
                                pv = pv,
                                me = me,
                                allMembers = allMembers,
                                voterName = { voterName(it) },
                                voterTint = { voterTint(it) },
                                voterAvatar = { voterAvatar(it) },
                                onVote = { ov -> voting = pv to ov },
                                onDecide = { deciding = pv },
                                onReopen = {},
                                onDelete = { confirmDelete = pv },
                                onExecute = { target -> executing = pv to target },
                            )
                        }
                    }
                }
                if (closed.isNotEmpty()) {
                    SectionTitle("已定案 · ${closed.size}", Modifier.padding(horizontal = 4.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        closed.forEach { pv ->
                            GroupPollCard(
                                pv = pv,
                                me = me,
                                allMembers = allMembers,
                                voterName = { voterName(it) },
                                voterTint = { voterTint(it) },
                                voterAvatar = { voterAvatar(it) },
                                onVote = {},
                                onDecide = {},
                                onReopen = {
                                    scope.launch {
                                        if (runCatching { store.reopenGroupPoll(pv.poll.id) }.getOrDefault(false)) {
                                            toast("已重新打开，可以继续投票了")
                                        }
                                    }
                                },
                                onDelete = { confirmDelete = pv },
                                onExecute = { target -> executing = pv to target },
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
                subtitle = "围绕群里的一件事，用「我」或群成员的身份各表个态。",
                onDismiss = { creating = false },
                onCreate = { title, options, multi ->
                    if (!submitting) {
                        submitting = true
                        scope.launch {
                            val id = runCatching { store.createGroupPoll(groupId, title, options, multi) }.getOrNull()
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
                members.forEach { contact ->
                    IdentityRow(
                        name = contact.name,
                        tint = contact.tint,
                        role = "群成员",
                        avatar = contact.avatar,
                        onClick = { castVote(target, contact.id) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if (members.isEmpty()) {
                    Text(
                        "群里暂时没有其他成员，只能以「我」的身份投票。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Spacer(Modifier.height(2.dp))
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
                    val ok = runCatching { store.decideGroupPoll(pv.poll.id, ov.option.id) }.getOrDefault(false)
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
                    runCatching { store.deleteGroupPoll(pv.poll.id) }
                    toast("投票已删除")
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }

    executing?.let { (_, target) ->
        ConfirmDialog(
            title = "按全员群决议请「${target.name}」离开？",
            body = "决议已经定案为「同意」。确认后 TA 的通讯录、对话、图片与录音都会被删除；这一步无法撤销。",
            confirmText = "请 TA 离开",
            onConfirm = {
                vault.launch {
                    val result = runCatching { vault.deleteMemberResult(target.id, viaVote = true) }
                        .getOrDefault(Vault.DeleteMemberResult.NOT_FOUND)
                    withContext(Dispatchers.Main) {
                        when (result) {
                            Vault.DeleteMemberResult.OK -> {
                                toast("已按全员群决议请「${target.name}」离开")
                                onDismiss()
                            }
                            Vault.DeleteMemberResult.NOT_ADMIN -> Unit
                            Vault.DeleteMemberResult.SELF -> toast("TA 正醒着，不能离开")
                            Vault.DeleteMemberResult.LAST_MEMBER -> toast("最后一位成员不能离开")
                            Vault.DeleteMemberResult.NEEDS_VOTE -> toast("这项决议还不能执行")
                            Vault.DeleteMemberResult.NOT_FOUND -> toast("这位成员已经不在了")
                        }
                    }
                }
            },
            onDismiss = { executing = null },
        )
    }
}

/* ----------------------------------------------------------------------------
 * 群投票卡片：复用私聊投票卡片的视觉；请离投票定案为「同意」后追加执行入口
 * ------------------------------------------------------------------------- */

@Composable
private fun GroupPollCard(
    pv: GroupPollView,
    me: Member,
    allMembers: List<Member>,
    voterName: (Long?) -> String,
    voterTint: (Long?) -> String,
    voterAvatar: (Long?) -> String,
    onVote: (GroupPollOptionView) -> Unit,
    onDecide: () -> Unit,
    onReopen: () -> Unit,
    onDelete: () -> Unit,
    onExecute: (Member) -> Unit,
) {
    val q = LocalQ.current
    val poll = pv.poll
    val decidedText = pv.options.firstOrNull { it.option.id == poll.decidedOptionId }?.option?.text
    val approvedRemoval = poll.closed && poll.targetMemberId != null && decidedText == GroupPoll.APPROVE_TEXT
    val target = poll.targetMemberId?.let { id -> allMembers.firstOrNull { it.id == id } }

    PollCard(
        title = poll.title,
        multi = poll.multi,
        closed = poll.closed,
        decidedOptionId = poll.decidedOptionId,
        createdAt = poll.createdAt,
        totalVotes = pv.totalVotes,
        options = pv.options.map { ov ->
            PollUiOption(
                id = ov.option.id,
                text = ov.option.text,
                count = ov.count,
                voters = ov.voters.map { it.voterContactId },
            )
        },
        voterName = voterName,
        voterTint = voterTint,
        voterAvatar = voterAvatar,
        onVote = { uiOption ->
            pv.options.firstOrNull { it.option.id == uiOption.id }?.let(onVote)
        },
        onDecide = onDecide,
        onReopen = onReopen,
        onDelete = onDelete,
        footer = if (approvedRemoval) {
            when {
                target == null -> {
                    {
                        Spacer(Modifier.height(12.dp))
                        Text("这位成员已经离开", style = QType.small, color = q.inkFaint)
                    }
                }
                me.isAdmin -> {
                    {
                        Spacer(Modifier.height(12.dp))
                        QButton(
                            "执行决议 · 请 TA 离开",
                            { onExecute(target) },
                            variant = BtnVariant.Danger,
                            size = BtnSize.Sm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                else -> null
            }
        } else {
            null
        },
    )
}
