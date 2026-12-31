package com.nocturne.snow.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Group
import com.nocturne.snow.data.GroupMessage
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Message
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType

/** 消息内容的一句话摘要：引用与转发预览用。 */
internal fun messagePreviewText(kind: String, text: String, durationMs: Int = 0): String = when (kind) {
    Message.KIND_IMAGE -> "[图片]"
    Message.KIND_VIDEO -> "[视频] ${(durationMs + 999) / 1000}″"
    Message.KIND_VOICE -> "[语音] ${(durationMs + 999) / 1000}″"
    Message.KIND_STICKER -> "[表情]"
    Message.KIND_FILE -> "[文件] ${text.ifBlank { "文件" }}"
    else -> text
}

/** 当前账号现在能不能撤回这条消息：自己账号发出（含代发）且在 5 分钟内。 */
internal fun canRecallNow(
    fromMe: Boolean,
    actorMemberId: Long?,
    activeId: Long,
    createdAt: Long,
    now: Long = System.currentTimeMillis(),
): Boolean {
    if (createdAt <= 0L) return false
    if (now - createdAt > Vault.RECALL_WINDOW_MS) return false
    val realSender = actorMemberId ?: if (fromMe) activeId else -1L
    return realSender == activeId
}

/** 复制文字到系统剪贴板。 */
internal fun copyTextToClipboard(context: Context, text: String) {
    runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("消息", text))
    }
}

/**
 * 长按消息的底部操作菜单：复制（仅文字）/ 引用 / 转发 / 精华+（群管理员）/ 撤回（自己账号 5 分钟内）。
 */
@Composable
fun MessageActionSheet(
    preview: String,
    canCopy: Boolean,
    canRecall: Boolean,
    canEssence: Boolean,
    onCopy: () -> Unit,
    onQuote: () -> Unit,
    onForward: () -> Unit,
    onRecall: () -> Unit,
    onEssence: () -> Unit,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    QSheet(
        onDismiss = onDismiss,
        title = "消息操作",
        subtitle = preview.take(80).ifBlank { null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canCopy) {
                ActionRow("复制", QIcons.copy, onClick = onCopy)
            }
            ActionRow("引用", QIcons.message, onClick = onQuote)
            ActionRow("转发", QIcons.share, onClick = onForward)
            if (canEssence) {
                ActionRow("精华+", QIcons.star, tint = q.primary, onClick = onEssence)
            }
            if (canRecall) {
                ActionRow("撤回", QIcons.close, tint = q.error, onClick = onRecall)
            }
        }
        Spacer(Modifier.height(12.dp))
        QButton("取消", onDismiss, variant = BtnVariant.Tonal, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ActionRow(
    label: String,
    icon: ImageVector,
    tint: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    val fg = tint ?: q.ink
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(q.surfaceLow)
            .clickable(onClick = onClick)
            .heightIn(min = 50.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(q.soft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (tint == null) q.primary else fg, modifier = Modifier.size(17.dp))
        }
        Text(label, style = QType.sub, color = fg, maxLines = 1)
    }
}

/** 输入栏上方的引用条：显示被引用的原话摘要，可以取消。 */
@Composable
fun QuoteBar(text: String, onCancel: () -> Unit) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(q.soft)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(width = 2.dp, height = 16.dp).clip(CircleShape).background(q.primary))
        Text(
            "引用：$text",
            style = QType.small,
            color = q.onContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        QIconButton(QIcons.close, onCancel, contentDescription = "取消引用", size = 28.dp, iconSize = 14.dp, tint = q.inkSoft)
    }
}

/**
 * 转发对象选择面板：列出当前世界里活跃的群聊与私聊，选一个就把消息转发过去。
 * 已排除消息来源的当前会话 / 当前群。
 */
@Composable
fun ForwardPickSheet(
    vault: Vault,
    member: Member,
    store: MemberStore,
    excludeConversationId: Long? = null,
    excludeGroupId: Long? = null,
    onDismiss: () -> Unit,
    onPick: (toGroup: Boolean, targetId: Long, targetName: String) -> Unit,
) {
    val q = LocalQ.current
    val conversations by store.observeActiveConversations().collectAsStateWithLifecycle(initialValue = emptyList())
    val groups by store.observeActiveGroups().collectAsStateWithLifecycle(initialValue = emptyList())
    val targetsConversation = conversations.filter { it.conversation.id != excludeConversationId }
    val targetsGroup = groups.filter { it.group.id != excludeGroupId }

    QSheet(
        onDismiss = onDismiss,
        title = "转发给…",
        subtitle = "以「${member.name}」的身份发出，聊天记录里会显示是你转发的。",
    ) {
        if (targetsGroup.isEmpty() && targetsConversation.isEmpty()) {
            EmptyState(
                modifier = Modifier.fillMaxWidth(),
                icon = QIcons.share,
                title = "没有可以转发的地方",
                desc = "先去通讯录或群聊里找一位收件人吧。",
                action = null,
                onAction = {},
            )
        }
        if (targetsGroup.isNotEmpty()) {
            Label("群聊")
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                targetsGroup.forEach { row ->
                    val g: Group = row.group
                    ForwardTargetRow(
                        name = g.name,
                        tint = g.tint,
                        subtitle = "${row.memberCount + 1} 位成员",
                        avatar = "",
                    ) { onPick(true, g.id, g.name) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (targetsConversation.isNotEmpty()) {
            Label("私聊")
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                targetsConversation.forEach { row ->
                    ForwardTargetRow(
                        name = row.cName,
                        tint = row.cTint,
                        subtitle = if (row.cMemberId != null) "同住的成员" else "联系人",
                        avatar = row.cAvatar,
                    ) { onPick(false, row.conversation.id, row.cName) }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun ForwardTargetRow(
    name: String,
    tint: String,
    subtitle: String,
    avatar: String,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, tint, 36.dp, avatar = avatar)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = QType.small, color = q.inkFaint, maxLines = 1)
        }
    }
}

/** 消息下方的归属小字：只在设置里打开开关时显示。 */
@Composable
internal fun AttributionLine(actorName: String) {
    if (actorName.isBlank()) return
    val q = LocalQ.current
    Text(
        "由「$actorName」代发",
        style = QType.monoSmall,
        color = q.inkFaint,
        maxLines = 1,
        modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
    )
}

/** 给一条消息生成引用摘要（引用菜单用）。 */
internal fun quoteOfPrivate(message: Message): String = messagePreviewText(message.kind, message.text, message.durationMs)

internal fun quoteOfGroup(message: GroupMessage): String = messagePreviewText(message.kind, message.text, message.durationMs)
