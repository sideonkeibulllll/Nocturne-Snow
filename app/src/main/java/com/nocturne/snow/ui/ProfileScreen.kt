package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.ContactStats
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStats
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import java.time.Instant
import java.time.ZoneId

/* ----------------------------------------------------------------------------
 * 资料页：此刻醒着的成员自己的资料 + 联系人的资料
 * ------------------------------------------------------------------------- */

/** 自己资料页：真实统计、当前外观、编辑资料、去切换身份（仍走 requestPanel 流程）。 */
@Composable
fun SelfProfileScreen(
    vault: Vault,
    member: Member,
    store: MemberStore,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onSwitchIdentity: () -> Unit,
) {
    val q = LocalQ.current
    val stats by store.observeStats().collectAsStateWithLifecycle(initialValue = MemberStats())
    val aiProfile by remember(member.id) {
        if (member.isAi) vault.ai.observeProfile(member.id) else kotlinx.coroutines.flow.flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    var personaEditing by remember { mutableStateOf(false) }
    val persona = aiProfile?.persona?.trim().orEmpty().ifBlank {
        com.nocturne.snow.data.AiDefaults.defaultPersonaFor(member.name)
    }

    BackHandler { onBack() }

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ProfileTopBar(title = "我的资料", onBack = onBack)

        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Avatar(member.name, member.tint, 72.dp, avatar = member.avatar)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(member.name, style = QType.h2, color = q.ink, maxLines = 1)
                if (member.isAi) QTag("AI")
            }
            Text(
                member.bio.ifBlank { "还没有介绍" },
                style = QType.small,
                color = q.inkSoft,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
            )
            QTag("此刻醒着")
            Text(
                joinLabel(member.createdAt),
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (member.isAi) {
            SectionTitle("人设", Modifier.padding(horizontal = 4.dp))
            Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                Text("人设提示词", style = QType.label, color = q.inkSoft)
                Text(
                    persona,
                    style = QType.body,
                    color = q.ink,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(12.dp))
                QButton(
                    "编辑人设",
                    { personaEditing = true },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SectionTitle("此刻的足迹", Modifier.padding(horizontal = 4.dp))
        Panel(Modifier.padding(horizontal = 20.dp), padding = 18.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatCell("会话", stats.conversations, Modifier.weight(1f))
                StatCell("消息", stats.messages, Modifier.weight(1f))
                StatCell("联系人", stats.contacts, Modifier.weight(1f))
            }
        }

        SectionTitle("当前外观", Modifier.padding(horizontal = 4.dp))
        Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
            FactRow("强调色", accentById(member.accent).name)
            DividerLine(Modifier.padding(vertical = 12.dp))
            FactRow("明暗", modeLabel(member.mode))
            Text(
                "外观跟着这位成员走：换成谁，就用谁喜欢的样子。想换的话，到「我」页里改。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QButton("编辑资料", onEdit, variant = BtnVariant.Filled, modifier = Modifier.fillMaxWidth())
            QButton(
                "切换身份",
                onSwitchIdentity,
                variant = BtnVariant.Tonal,
                icon = QIcons.layers,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        InfoBanner(
            "换身份不是点一下的事：会先打开身份面板，按住另一位成员，等圆环走满才会换成 TA。",
            Modifier.padding(horizontal = 20.dp).padding(top = 16.dp),
        )
        Spacer(Modifier.height(24.dp))
    }

    if (personaEditing) {
        PersonaEditorSheet(
            vault = vault,
            memberId = member.id,
            initial = persona,
            onDismiss = { personaEditing = false },
        )
    }
}

/**
 * 联系人资料页。
 *
 * 普通联系人可以编辑、删除；同住成员（memberId != null）的资料由 TA 自己维护，这里只读。
 * 联系人被删掉后会自动回调 onGone 让外层收起本页，不会停留在不存在的联系人上。
 */
@Composable
fun ContactProfileScreen(
    store: MemberStore,
    contactId: Long,
    members: List<Member> = emptyList(),
    vault: Vault? = null,
    onBack: () -> Unit,
    onGone: () -> Unit,
    onMessage: (Contact) -> Unit,
    onEdit: (Contact) -> Unit,
    onDelete: (Contact) -> Unit,
) {
    val q = LocalQ.current
    var contact by remember(contactId) { mutableStateOf<Contact?>(null) }
    var stats by remember(contactId) { mutableStateOf<ContactStats?>(null) }
    var confirmDelete by remember(contactId) { mutableStateOf(false) }

    LaunchedEffect(contactId) {
        store.observeContacts().collect { list ->
            val found = list.firstOrNull { it.id == contactId }
            contact = found
            if (found == null) onGone()
        }
    }
    LaunchedEffect(contactId) {
        stats = runCatching { store.contactStats(contactId) }.getOrNull()
    }

    BackHandler { onBack() }

    val c = contact
    if (c == null) {
        Box(Modifier.fillMaxSize().background(q.bg))
        return
    }
    // 联系人还指向某位成员，但这位成员已经被请离：只保留历史，不提供编辑/删除
    val departed = c.memberId != null && members.isNotEmpty() && members.none { it.id == c.memberId }
    val peerMember = c.memberId?.let { id -> members.firstOrNull { it.id == id } }
    val isAi = !departed && peerMember?.isAi == true
    val aiProfile by remember(peerMember?.id, vault) {
        if (vault != null && isAi) vault.ai.observeProfile(peerMember!!.id) else kotlinx.coroutines.flow.flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val personaSummary = aiProfile?.persona?.trim().orEmpty().ifBlank {
        com.nocturne.snow.data.AiDefaults.defaultPersonaFor(peerMember?.name ?: c.name)
    }
    // 人类视角看 AI 联系人：只读取当前这位人类与这位 AI 之间的关系
    val affection by remember(peerMember?.id, vault, store.memberId) {
        if (vault != null && isAi && peerMember != null) {
            vault.ai.observeAffection(peerMember.id, store.memberId)
        } else {
            kotlinx.coroutines.flow.flowOf(null)
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    LaunchedEffect(peerMember?.id, isAi) {
        val aiId = peerMember?.id
        if (vault != null && isAi && aiId != null) {
            vault.launch { vault.ai.applyDecay(aiId, store.memberId) }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ProfileTopBar(title = "联系人资料", onBack = onBack)

        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Avatar(c.name, c.tint, 72.dp, avatar = c.avatar)
            Spacer(Modifier.height(14.dp))
            Text(c.name, style = QType.h2, color = q.ink, maxLines = 1)
            Text(
                c.bio.ifBlank { "还没有介绍" },
                style = QType.small,
                color = q.inkSoft,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
            )
            if (departed) {
                QTag("已离开的成员", color = q.inkSoft)
                Text(
                    "TA 已经离开，消息发不出去了。",
                    style = QType.small,
                    color = q.inkFaint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp).padding(top = 10.dp),
                )
            } else if (isAi) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    QTag("AI")
                    QTag("同住成员", color = q.inkSoft)
                }
                Text(
                    "TA 是住在长夜听雪的 AI 成员，人设由 TA 自己维护。",
                    style = QType.small,
                    color = q.inkFaint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp).padding(top = 10.dp),
                )
            } else if (c.memberId != null) {
                QTag("同住成员")
                Text(
                    "TA 也是长夜听雪的一位成员，资料由 TA 自己维护。",
                    style = QType.small,
                    color = q.inkFaint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp).padding(top = 10.dp),
                )
            } else {
                QTag("联系人")
            }
        }

        if (isAi) {
            SectionTitle("人设简介", Modifier.padding(horizontal = 4.dp))
            Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                Text(
                    personaSummary,
                    style = QType.body,
                    color = q.ink,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SectionTitle("与 TA 的关系", Modifier.padding(horizontal = 4.dp))
            Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                val score = affection?.score ?: com.nocturne.snow.data.AffectionRules.INITIAL_SCORE
                Text(
                    com.nocturne.snow.data.AffectionRules.relationText(score),
                    style = QType.h3,
                    color = q.ink,
                )
                Text(
                    "每位人类成员独立计算，初始 30（初识）；聊天、回复 TA 的主动消息、群聊里叫到 TA 都会慢慢变化。",
                    style = QType.small,
                    color = q.inkFaint,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        SectionTitle("与 TA 的消息", Modifier.padding(horizontal = 4.dp))
        Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
            val s = stats
            if (s == null) {
                Text("正在读取…", style = QType.small, color = q.inkFaint)
            } else {
                FactRow("消息条数", "${s.messages} 条")
                DividerLine(Modifier.padding(vertical = 12.dp))
                FactRow("最近消息", s.lastAt?.let { lastMessageLabel(it) } ?: "还没有聊过")
            }
        }

        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QButton(
                "发消息",
                { onMessage(c) },
                variant = BtnVariant.Filled,
                icon = QIcons.message,
                modifier = Modifier.fillMaxWidth(),
            )
            if (c.memberId == null) {
                QButton(
                    "编辑资料",
                    { onEdit(c) },
                    variant = BtnVariant.Tonal,
                    modifier = Modifier.fillMaxWidth(),
                )
                QButton(
                    "删除联系人",
                    { confirmDelete = true },
                    variant = BtnVariant.Outlined,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (departed) {
                InfoBanner(
                    "TA 已经离开，消息发不出去了；历史对话仍然保留。",
                    Modifier.fillMaxWidth(),
                )
            } else {
                InfoBanner(
                    "TA 是同住成员，要请 TA 离开请在身份面板里操作。",
                    Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "删除联系人「${c.name}」？",
            body = "与 TA 的对话、其中的图片和语音都会一并删除，无法撤销。",
            confirmText = "删除",
            onConfirm = { onDelete(c) },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun ProfileTopBar(title: String, onBack: () -> Unit) {
    val q = LocalQ.current
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
        Text(title, style = QType.h3, color = q.ink, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun StatCell(label: String, value: Int, modifier: Modifier = Modifier) {
    val q = LocalQ.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), style = QType.num, color = q.ink, maxLines = 1)
        Text(label, style = QType.label, color = q.inkSoft, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun FactRow(label: String, value: String) {
    val q = LocalQ.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = QType.label, color = q.inkSoft, modifier = Modifier.weight(1f))
        Text(value, style = QType.sub, color = q.ink, maxLines = 1)
    }
}

private fun modeLabel(mode: String): String = when (mode) {
    "LIGHT" -> "浅色"
    "DARK" -> "深色"
    else -> "跟随系统"
}

/** 加入时间：「2026 年 12 月 26 日来到这里」。 */
private fun joinLabel(createdAt: Long): String {
    if (createdAt <= 0L) return "很久以前来到这里"
    val day = Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
    return "${day.year} 年 ${day.monthValue} 月 ${day.dayOfMonth} 日来到这里"
}

/** 最近一条消息时间：沿用 TimeText 的日期与时刻格式。 */
private fun lastMessageLabel(ts: Long): String {
    val now = System.currentTimeMillis()
    return "${TimeText.dayLabel(ts, now)} ${TimeText.clock(ts)}"
}
