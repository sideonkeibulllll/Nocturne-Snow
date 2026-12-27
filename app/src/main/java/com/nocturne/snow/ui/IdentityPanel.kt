package com.nocturne.snow.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「按住才会发生」：按住 holdMs 毫秒才触发 onComplete，中途松手就弹回去。
 * 换身份用它——不能点一下就换，得真的按住一会儿。
 */
fun Modifier.holdToActivate(
    scope: CoroutineScope,
    progress: Animatable<Float, AnimationVector1D>,
    holdMs: Int = 900,
    onStart: () -> Unit = {},
    onComplete: () -> Unit,
): Modifier = pointerInput(holdMs) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        onStart()
        val job = scope.launch {
            progress.animateTo(1f, tween(holdMs, easing = LinearEasing))
            onComplete()
        }
        waitForUpOrCancellation()
        job.cancel()
        scope.launch { progress.animateTo(0f, tween(220, easing = QEase.standard)) }
    }
}

/** 身份面板：看到所有成员，但想换成谁，都得按住那一位；设了密码的成员还要先输对密码。 */
@Composable
fun IdentityPanel(
    vault: Vault,
    current: Member,
    onDismiss: () -> Unit,
    onSwitch: (Member) -> Unit,
    onEditMember: (Member) -> Unit,
    onNewMember: () -> Unit,
    onNewAiMember: () -> Unit = {},
    onOpenDefaultGroup: () -> Unit = {},
) {
    val members by vault.members.collectAsStateWithLifecycle()
    var unread by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var leaving by remember { mutableStateOf<Member?>(null) }
    var votePrompt by remember { mutableStateOf<Member?>(null) }
    var passwordTarget by remember { mutableStateOf<Member?>(null) }
    var passwordInput by remember { mutableStateOf("") }
    val toast = LocalToast.current
    val canRemove = current.isAdmin

    LaunchedEffect(Unit) { unread = vault.unreadCounts() }

    Box(Modifier.fillMaxSize()) {
        QSheet(
            onDismiss = onDismiss,
            title = "此刻醒着的是「${current.name}」",
            subtitle = "换身份不是点一下的事。按住另一位成员，等圆环走满，才会换成 TA。",
        ) {
            if (!canRemove) {
                InfoBanner(
                    "只有管理员可以请成员离开",
                    Modifier.fillMaxWidth().padding(bottom = 10.dp),
                )
            }
            members.forEach { member ->
                MemberRow(
                    member = member,
                    isCurrent = member.id == current.id,
                    canRemove = canRemove,
                    unread = unread[member.id] ?: 0,
                    onEdit = { onEditMember(member) },
                    onLeave = {
                        if (System.currentTimeMillis() - member.createdAt > Vault.REMOVAL_VOTE_AGE_MS) {
                            votePrompt = member
                        } else {
                            leaving = member
                        }
                    },
                    onHold = {
                        if (member.passwordHash.isNotEmpty()) {
                            passwordInput = ""
                            passwordTarget = member
                        } else {
                            onSwitch(member)
                        }
                    },
                )
                if (member != members.last()) DividerLine()
            }
            Spacer(Modifier.height(16.dp))
            QButton(
                "请新成员住进来",
                onNewMember,
                variant = BtnVariant.Tonal,
                icon = QIcons.plus,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            QButton(
                "请 AI 成员住进来",
                onNewAiMember,
                variant = BtnVariant.Tonal,
                icon = QIcons.sparkle,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        /* ---------------- 切换身份前的账号密码 ---------------- */
        passwordTarget?.let { target ->
            QSheet(
                onDismiss = { passwordTarget = null },
                title = "输入「${target.name}」的账号密码",
                subtitle = "这位成员设了密码，输入正确才会切换身份。",
            ) {
                QField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "账号密码",
                    keyboardType = KeyboardType.Password,
                    password = true,
                )
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QButton(
                        "取消",
                        { passwordTarget = null },
                        variant = BtnVariant.Tonal,
                        modifier = Modifier.weight(1f),
                    )
                    QButton(
                        "确认切换",
                        {
                            if (vault.verifyPassword(target, passwordInput)) {
                                passwordTarget = null
                                passwordInput = ""
                                onSwitch(target)
                            } else {
                                toast("密码不对")
                            }
                        },
                        variant = BtnVariant.Filled,
                        modifier = Modifier.weight(1f),
                        enabled = passwordInput.isNotEmpty(),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    /* ---------------- 直接请离（住了不超过 7 天） ---------------- */
    leaving?.let { target ->
        ConfirmDialog(
            title = "请「${target.name}」离开？",
            body = "TA 的通讯录、对话、图片与录音都会被删除；这一步无法撤销。",
            confirmText = "请 TA 离开",
            onConfirm = {
                vault.launch {
                    val result = runCatching { vault.deleteMemberResult(target.id) }
                        .getOrDefault(Vault.DeleteMemberResult.NOT_FOUND)
                    withContext(Dispatchers.Main) {
                        when (result) {
                            Vault.DeleteMemberResult.OK -> toast("「${target.name}」已经离开")
                            Vault.DeleteMemberResult.NOT_ADMIN -> toast("只有管理员可以请成员离开")
                            Vault.DeleteMemberResult.SELF -> toast("TA 正醒着，不能离开")
                            Vault.DeleteMemberResult.LAST_MEMBER -> toast("最后一位成员不能离开")
                            Vault.DeleteMemberResult.NEEDS_VOTE -> toast("TA 已经住了超过 7 天，需要先在全员群发起投票")
                            Vault.DeleteMemberResult.NOT_FOUND -> toast("这位成员已经不在了")
                        }
                    }
                }
            },
            onDismiss = { leaving = null },
        )
    }

    /* ---------------- 住了超过 7 天：去全员群发起投票 ---------------- */
    votePrompt?.let { target ->
        ConfirmDialog(
            title = "「${target.name}」已经住了超过 7 天",
            body = "TA 已经住了超过 7 天，不能直接请离。需要在「全员群」发起投票，定案为同意后才能执行。",
            confirmText = "去全员群发起投票",
            danger = false,
            onConfirm = {
                vault.launch {
                    val id = runCatching { vault.createRemovalPoll(target) }.getOrNull()
                    withContext(Dispatchers.Main) {
                        if (id != null && id > 0L) {
                            toast("已在全员群发起投票")
                            onOpenDefaultGroup()
                        } else {
                            toast("没能发起请离投票，请再试一次")
                        }
                    }
                }
            },
            onDismiss = { votePrompt = null },
        )
    }
}

@Composable
private fun MemberRow(
    member: Member,
    isCurrent: Boolean,
    canRemove: Boolean,
    unread: Int,
    onEdit: () -> Unit,
    onLeave: () -> Unit,
    onHold: () -> Unit,
) {
    val q = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val progress = remember { Animatable(0f) }
    val gestureScope = rememberCoroutineScope()
    val gesture = if (isCurrent) {
        Modifier
    } else {
        Modifier.holdToActivate(
            scope = gestureScope,
            progress = progress,
            onStart = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onComplete = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onHold()
            },
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(gesture)
            .heightIn(min = 72.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Avatar(member.name, member.tint, 40.dp, avatar = member.avatar)
            Canvas(Modifier.size(48.dp)) {
                val p = progress.value
                if (p > 0f) {
                    drawArc(
                        color = q.primary,
                        startAngle = -90f,
                        sweepAngle = 360f * p,
                        useCenter = false,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                        topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    member.name,
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (member.isAi) QTag("AI")
                if (member.isAdmin) QTag("管理员", color = q.primary)
            }
            Text(
                when {
                    isCurrent -> "正在醒着"
                    unread > 0 -> "$unread 条新消息 · 按住换成 TA"
                    else -> member.bio.ifBlank { "按住这一行，换成 TA" }
                },
                style = QType.small,
                color = if (unread > 0) q.primary else q.inkFaint,
                maxLines = 1,
            )
        }
        if (isCurrent) {
            QTag("当前")
        } else {
            QIconButton(QIcons.sliders, onEdit, contentDescription = "编辑${member.name}的资料", size = 40.dp, iconSize = 18.dp)
            if (canRemove) {
                QIconButton(
                    QIcons.close,
                    onLeave,
                    contentDescription = "请${member.name}离开",
                    size = 40.dp,
                    iconSize = 18.dp,
                    tint = q.error,
                )
            }
        }
    }
}
