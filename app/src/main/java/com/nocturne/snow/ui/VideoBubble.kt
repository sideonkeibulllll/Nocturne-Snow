package com.nocturne.snow.ui

import android.graphics.Bitmap
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Message
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.media.VideoStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** 把毫秒格式化成 "m:ss"（超过一小时显示 "h:mm:ss"）。 */
internal fun formatVideoClock(ms: Int): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** 视频首帧缩略图（带磁盘缓存与内存缓存）：没有缩略图时返回 null。 */
@Composable
internal fun rememberVideoThumbnail(file: File?): State<Bitmap?> {
    val context = LocalContext.current
    return produceState<Bitmap?>(initialValue = null, file) {
        value = if (file == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                val thumb = runCatching { VideoStore.thumbnailFile(context, file) }.getOrNull()
                thumb?.let { runCatching { ImageStore.load(it, 720) }.getOrNull() }
            }
        }
    }
}

/**
 * 私聊与群聊共用的视频气泡：首帧缩略图 + 居中播放按钮 + 右下角时长；
 * 发送中显示进度圈，失败显示「没发出去」与可点的「重发」；点开进入应用内全屏播放器。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VideoBubble(
    media: String?,
    durationMs: Int,
    status: String,
    fromMe: Boolean,
    store: MemberStore,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onOpen: (File) -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    val file = remember(media, status, store) {
        if (status != Message.STATUS_SENT) {
            null
        } else {
            media?.takeIf { it.isNotBlank() && !it.contains("://") }
                ?.let { store.mediaFile(it) }
                ?.takeIf { it.isFile }
        }
    }
    if (file != null) {
        val thumb by rememberVideoThumbnail(file)
        Box(
            Modifier
                .size(220.dp, 150.dp)
                .then(
                    if (onLongPress != null) {
                        Modifier.combinedClickable(onClick = { onOpen(file) }, onLongClick = onLongPress)
                    } else {
                        Modifier.clickable { onOpen(file) }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "视频消息",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)))
            }
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(QIcons.play, contentDescription = "播放视频", tint = Color.White, modifier = Modifier.size(24.dp))
            }
            if (durationMs > 0) {
                Text(
                    formatVideoClock(durationMs),
                    style = QType.monoSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
    } else {
        Box(
            Modifier.size(200.dp, 140.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (status) {
                Message.STATUS_FAILED -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这个视频没有发出去", style = QType.small, color = if (fromMe) q.onPrimary else q.inkSoft)
                    if (canRetry) {
                        Text(
                            "重发",
                            style = QType.label,
                            color = if (fromMe) q.onPrimary else q.primary,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clip(CircleShape)
                                .border(1.dp, if (fromMe) q.onPrimary else q.primary, CircleShape)
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                else -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = if (fromMe) q.onPrimary else q.primary,
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

/**
 * 应用内全屏视频播放器：VideoView 播放本地视频，点击画面切换控件显隐；
 * 底部有播放/暂停、可拖动进度条与时间，顶部有返回关闭。
 */
@Composable
internal fun VideoPlayerDialog(file: File, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val q = LocalQ.current
        var view by remember { mutableStateOf<VideoView?>(null) }
        var prepared by remember { mutableStateOf(false) }
        var playing by remember { mutableStateOf(false) }
        var ended by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var duration by remember { mutableIntStateOf(0) }
        var position by remember { mutableIntStateOf(0) }
        var dragging by remember { mutableStateOf(false) }
        var dragValue by remember { mutableFloatStateOf(0f) }
        var controlsVisible by remember { mutableStateOf(true) }

        DisposableEffect(file) {
            onDispose { view?.stopPlayback() }
        }
        LaunchedEffect(view) {
            val v = view ?: return@LaunchedEffect
            while (true) {
                if (v.isPlaying) {
                    playing = true
                    if (!dragging) {
                        position = v.currentPosition
                        dragValue = position.toFloat()
                    }
                } else {
                    playing = false
                    if (duration > 0 && v.currentPosition >= duration - 150 && !dragging) ended = true
                }
                delay(160)
            }
        }

        fun togglePlay() {
            val v = view ?: return
            if (failed) return
            if (ended || !v.isPlaying) {
                if (ended) {
                    v.seekTo(0)
                    ended = false
                    position = 0
                    dragValue = 0f
                }
                v.start()
                playing = true
            } else {
                v.pause()
                playing = false
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setOnPreparedListener { mp ->
                                prepared = true
                                duration = mp.duration.coerceAtLeast(0)
                                mp.isLooping = false
                                start()
                                playing = true
                            }
                            setOnCompletionListener {
                                ended = true
                                playing = false
                            }
                            setOnErrorListener { _, _, _ ->
                                failed = true
                                playing = false
                                true
                            }
                            setVideoPath(file.absolutePath)
                            view = this
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // 透明点击层：点画面切换控件显隐
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { controlsVisible = !controlsVisible },
            )
            if (failed) {
                Text(
                    "这个视频播放不了",
                    style = QType.sub,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (controlsVisible && !failed) {
                // 顶部关闭
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    QIconButton(
                        QIcons.close,
                        onClose,
                        contentDescription = "关闭播放器",
                        tint = Color.White,
                        size = 40.dp,
                        iconSize = 20.dp,
                    )
                }
                // 中央播放 / 暂停
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                        .clickable { togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing && !ended) QIcons.pause else QIcons.play,
                        contentDescription = if (playing && !ended) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
                // 底部进度条
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .navigationBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        QIconButton(
                            if (playing && !ended) QIcons.pause else QIcons.play,
                            { togglePlay() },
                            contentDescription = if (playing && !ended) "暂停" else "播放",
                            tint = Color.White,
                            size = 40.dp,
                            iconSize = 20.dp,
                        )
                        Text(
                            formatVideoClock(if (dragging) dragValue.toInt() else position),
                            style = QType.monoSmall,
                            color = Color.White,
                        )
                        Slider(
                            value = dragValue.coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                            onValueChange = { value ->
                                dragging = true
                                dragValue = value
                            },
                            onValueChangeFinished = {
                                val target = dragValue.toInt().coerceAtLeast(0)
                                view?.seekTo(target)
                                position = target
                                dragging = false
                                if (ended && duration > 0 && target < duration - 200) ended = false
                            },
                            valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                            enabled = prepared && duration > 0,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            formatVideoClock(duration),
                            style = QType.monoSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}
