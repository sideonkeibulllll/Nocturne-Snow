package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.GroupEssence
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Message
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import java.io.File

/**
 * 群精华展示页：全屏、朋友圈式的卡片流，按原消息时间倒序。
 * 群管理员可以在卡片上把某条精华移出（会同步移除所有同住成员世界里的同一份）。
 */
@Composable
fun GroupEssencePage(
    groupName: String,
    store: MemberStore,
    essences: List<GroupEssence>,
    isAdmin: Boolean,
    onBack: () -> Unit,
    onRemove: (GroupEssence) -> Unit,
) {
    val q = LocalQ.current
    var confirmTarget by remember { mutableStateOf<GroupEssence?>(null) }
    var viewer by remember { mutableStateOf<File?>(null) }
    var videoPlayer by remember { mutableStateOf<File?>(null) }
    val now = remember(essences.size) { System.currentTimeMillis() }

    BackHandler { onBack() }

    Box(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
                Column(Modifier.padding(start = 4.dp).weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(QIcons.star, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                        Text("群精华", style = QType.h2, color = q.ink)
                    }
                    Text(
                        if (groupName.isBlank()) "值得留下的对话" else "「$groupName」里值得留下的对话 · ${essences.size} 条",
                        style = QType.small,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (essences.isEmpty()) {
                EmptyState(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    icon = QIcons.star,
                    title = "群里还没有精华",
                    desc = "群管理员长按一条群消息，选择「精华+」，把值得留下的对话收藏到这里。",
                    action = null,
                    onAction = {},
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(essences, key = { it.id }) { essence ->
                        EssenceCard(
                            essence = essence,
                            store = store,
                            now = now,
                            isAdmin = isAdmin,
                            onClickImage = { viewer = it },
                            onClickVideo = { videoPlayer = it },
                            onClickRemove = { confirmTarget = essence },
                        )
                    }
                    item(key = "bottom") { Spacer(Modifier.height(12.dp)) }
                }
            }
        }

        viewer?.let { file ->
            ImageViewer(file) { viewer = null }
        }
        videoPlayer?.let { file ->
            VideoPlayerDialog(file) { videoPlayer = null }
        }
    }

    confirmTarget?.let { target ->
        ConfirmDialog(
            title = "把这条移出群精华？",
            body = "群内所有同住成员的世界里都会一起移除这条精华；原聊天消息不受影响。",
            confirmText = "移出精华",
            onConfirm = { onRemove(target) },
            onDismiss = { confirmTarget = null },
        )
    }
}

@Composable
private fun EssenceCard(
    essence: GroupEssence,
    store: MemberStore,
    now: Long,
    isAdmin: Boolean,
    onClickImage: (File) -> Unit,
    onClickVideo: (File) -> Unit,
    onClickRemove: () -> Unit,
) {
    val q = LocalQ.current
    val context = LocalContext.current
    val mediaFile = remember(essence.media, store) {
        essence.media?.takeIf { it.isNotBlank() }?.let { store.mediaFile(it) }?.takeIf { it.isFile }
    }
    Panel(Modifier.fillMaxWidth(), padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(essence.senderName.ifBlank { "成员" }, essence.senderTint.ifBlank { "songyan" }, 38.dp, avatar = essence.senderAvatar)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    essence.senderName.ifBlank { "已离开的成员" },
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    TimeText.momentLabel(essence.messageAt, now),
                    style = QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                )
            }
            QTag("精华", color = q.primary)
        }

        Spacer(Modifier.height(12.dp))

        when (essence.kind) {
            Message.KIND_IMAGE -> EssenceImage(mediaFile, onClickImage)
            Message.KIND_VIDEO -> EssenceVideo(mediaFile, essence.durationMs, onClickVideo)
            Message.KIND_STICKER -> EssenceImage(mediaFile, onClickImage, maxSize = 128)
            Message.KIND_FILE -> Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(q.soft)
                    .clickable {
                        val file = mediaFile
                        when {
                            file == null -> Unit
                            !openFileWithSystem(context, file) -> Unit
                            else -> Unit
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(q.surfaceLow),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(QIcons.file, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                }
                Text(
                    essence.text.ifBlank { "文件" },
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Message.KIND_VOICE -> Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(q.soft)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(QIcons.volume, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                Text(
                    "语音 ${(essence.durationMs / 1000).coerceAtLeast(1)}″",
                    style = QType.sub,
                    color = q.ink,
                )
            }
            else -> Text(
                essence.text,
                style = QType.body,
                color = q.ink,
            )
        }

        if (isAdmin) {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                QButton(
                    "移出精华",
                    onClickRemove,
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                )
            }
        }
    }
}

@Composable
private fun EssenceImage(file: File?, onClick: (File) -> Unit, maxSize: Int? = null) {
    val q = LocalQ.current
    val bitmap by rememberBitmap(file)
    val bmp = bitmap
    if (bmp != null && file != null) {
        if (maxSize != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "精华表情",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(maxSize.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onClick(file) },
            )
        } else {
            val ratio = bmp.height.toFloat() / bmp.width.toFloat()
            val height = (280f * ratio).coerceIn(120f, 360f)
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "精华图片",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onClick(file) },
            )
        }
    } else {
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(q.surfaceLow),
            contentAlignment = Alignment.Center,
        ) {
            Text("这张图片找不到了", style = QType.small, color = q.inkFaint)
        }
    }
}

@Composable
private fun EssenceVideo(file: File?, durationMs: Int, onClick: (File) -> Unit) {
    val q = LocalQ.current
    val thumb by rememberVideoThumbnail(file)
    Box(
        Modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(q.surfaceLow)
            .clickable { file?.let(onClick) },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "精华视频",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(QIcons.play, contentDescription = "播放视频", tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(24.dp))
        }
        if (durationMs > 0) {
            Text(
                formatVideoClock(durationMs),
                style = QType.monoSmall,
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
    }
}
