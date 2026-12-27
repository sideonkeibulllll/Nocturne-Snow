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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

/** 身份面板：看到所有成员，但想换成谁，都得按住那一位。 */
@Composable
fun IdentityPanel(
    vault: Vault,
    current: Member,
    onDismiss: () -> Unit,
    onSwitch: (Member) -> Unit,
    onEditMember: (Member) -> Unit,
    onNewMember: () -> Unit,
) {
    val members by vault.members.collectAsStateWithLifecycle()
    var unread by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var leaving by remember { mutableStateOf<Member?>(null) }
    val toast = LocalToast.current

    LaunchedEffect(Unit) { unread = vault.unreadCounts() }

    QSheet(
        onDismiss = onDismiss,
        title = "此刻醒着的是「${current.name}」",
        subtitle = "换身份不是点一下的事。按住另一位成员，等圆环走满，才会换成 TA。",
    ) {
        members.forEach { member ->
            MemberRow(
                member = member,
                isCurrent = member.id == current.id,
                unread = unread[member.id] ?: 0,
                onEdit = { onEditMember(member) },
                onLeave = { leaving = member },
                onHold = { onSwitch(member) },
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
    }

    leaving?.let { target ->
        ConfirmDialog(
            title = "请「${target.name}」离开？",
            body = "TA 的通讯录、对话、图片与录音都会被删除；其他人世界里与 TA 的对话也会一并消失。这一步无法撤销。",
            confirmText = "请 TA 离开",
            onConfirm = {
                vault.launch {
                    val ok = vault.deleteMember(target.id)
                    withContext(Dispatchers.Main) {
                        if (!ok) toast("TA 正醒着，或是最后一位成员，不能离开")
                    }
                }
            },
            onDismiss = { leaving = null },
        )
    }
}

@Composable
private fun MemberRow(
    member: Member,
    isCurrent: Boolean,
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
            Avatar(member.name, member.tint, 40.dp)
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
            Text(member.name, style = QType.sub, color = q.ink, maxLines = 1)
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
