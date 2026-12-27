package com.nocturne.snow.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Vault
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 外部分享图片进来后的「发给谁」选择面板：以当前醒着的成员身份，把图片发给通讯录里的一位联系人。
 * 选好后交给 [onSent]（联系人、会话 id、是否发送成功）；取消（遮罩 / 返回键 / 关闭）交给 [onCancel]。
 */
@Composable
fun SharePickSheet(
    vault: Vault,
    member: Member,
    store: MemberStore,
    uri: Uri,
    onCancel: () -> Unit,
    onSent: (Contact, Long, Boolean) -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val context = LocalContext.current
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val members by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    var query by remember { mutableStateOf("") }
    var sendingTo by remember { mutableStateOf<Long?>(null) }
    val sending = sendingTo != null

    // 缩略预览：读不出来时留占位，不影响选择联系人
    val preview by produceState<Bitmap?>(null, uri) {
        value = runCatching { ImageStore.loadUri(context, uri, 480) }.getOrNull()
    }

    // 发送中返回键不生效，避免状态打架
    BackHandler { if (!sending) onCancel() }

    val keyword = query.trim()
    val ordered = remember(contacts, keyword) {
        val base = contacts.filter { it.memberId != null } + contacts.filter { it.memberId == null }
        if (keyword.isEmpty()) {
            base
        } else {
            base.filter { it.name.contains(keyword, ignoreCase = true) || it.bio.contains(keyword, ignoreCase = true) }
        }
    }

    fun pick(contact: Contact) {
        if (sending) return
        sendingTo = contact.id
        vault.launch {
            val convId = runCatching { store.conversationWith(contact.id) }.getOrNull()
            if (convId == null || convId <= 0L) {
                withContext(Dispatchers.Main) {
                    sendingTo = null
                    toast("没能打开与「${contact.name}」的对话，再试一次")
                }
                return@launch
            }
            val ok = runCatching { vault.sendImage(convId, null, uri) }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                sendingTo = null
                onSent(contact, convId, ok)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sheetMax = maxHeight * 0.88f
        Box(
            Modifier
                .fillMaxSize()
                .background(q.ink.copy(alpha = if (q.dark) 0.50f else 0.28f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { if (!sending) onCancel() },
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = sheetMax)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(q.surface)
                .border(1.dp, q.lineSoft, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 12.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 12.dp, bottom = 14.dp)
                    .size(36.dp, 4.dp)
                    .clip(CircleShape)
                    .background(q.line),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("发给谁", style = QType.h2, color = q.ink)
                    Text(
                        "以「${member.name}」的身份发送",
                        style = QType.small,
                        color = q.inkSoft,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                QIconButton(
                    QIcons.close,
                    onCancel,
                    contentDescription = "取消分享",
                    filled = true,
                    size = 36.dp,
                    iconSize = 16.dp,
                    enabled = !sending,
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(q.surfaceLow)
                        .border(1.dp, q.lineSoft, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = preview
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "要分享的图片",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(QIcons.moments, contentDescription = "要分享的图片", tint = q.inkFaint, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("分享一张图片", style = QType.sub, color = q.ink)
                    Text(
                        "选一位联系人，把这张图片发给 TA",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            if (contacts.isEmpty()) {
                EmptyState(
                    modifier = Modifier.fillMaxWidth(),
                    icon = QIcons.person,
                    title = "还没有可以发送的人",
                    desc = "先去通讯录添加一位联系人，再回来分享这张图片。",
                    action = null,
                    onAction = {},
                )
            } else {
                QField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    placeholder = "搜索联系人",
                    leading = {
                        Icon(QIcons.search, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(16.dp))
                    },
                )
                if (ordered.isEmpty()) {
                    Text(
                        "没有找到「$keyword」",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
                    )
                } else {
                    LazyColumn(
                        Modifier.weight(1f, fill = false).padding(top = 6.dp),
                        contentPadding = PaddingValues(bottom = 8.dp),
                    ) {
                        items(ordered, key = { it.id }) { contact ->
                            val isMember = contact.memberId != null
                            val departed = isMember && members.isNotEmpty() && members.none { it.id == contact.memberId }
                            ShareContactRow(
                                contact = contact,
                                subtitle = when {
                                    departed -> "已离开的成员"
                                    contact.bio.isNotBlank() -> contact.bio
                                    isMember -> "同住的成员"
                                    else -> "联系人"
                                },
                                showMemberTag = isMember && !departed,
                                enabled = !sending,
                                busy = sendingTo == contact.id,
                                onClick = { pick(contact) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareContactRow(
    contact: Contact,
    subtitle: String,
    showMemberTag: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(contact.name, contact.tint, 40.dp, avatar = contact.avatar)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    contact.name,
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showMemberTag) {
                    Spacer(Modifier.width(6.dp))
                    QTag("同住成员")
                }
            }
            Text(
                subtitle,
                style = QType.small,
                color = q.inkFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = q.primary, strokeWidth = 2.dp)
        } else {
            Icon(QIcons.chevronRight, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(18.dp))
        }
    }
}
