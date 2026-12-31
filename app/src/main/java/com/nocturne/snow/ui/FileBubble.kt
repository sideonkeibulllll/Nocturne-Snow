package com.nocturne.snow.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Message
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import java.io.File
import java.util.Locale

/** 文件大小文案：B 取整，KB / MB / GB 保留一位小数。 */
fun formatFileSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val units = listOf("KB", "MB", "GB")
    var value = safe.toDouble() / 1024.0
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** 从系统文件选择器返回的 Uri 里查显示名：优先 OpenableColumns.DISPLAY_NAME，查不到退回路径末段或「文件」。 */
internal fun fileNameOf(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            }
    }.getOrNull()
    return queried?.trim()?.takeIf { it.isNotEmpty() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim()?.takeIf { it.isNotEmpty() }
        ?: "文件"
}

/** 用系统查看器打开成员媒体目录里的文件；没有可用应用或 Provider 失败时返回 false。 */
internal fun openFileWithSystem(context: Context, file: File): Boolean = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val ext = file.extension.lowercase(Locale.US)
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(intent)
    true
}.getOrDefault(false)

/**
 * 私聊与群聊共用的文件气泡内容：文档图标 + 原始文件名 + 文件大小（已发出时），
 * 发送中显示小进度圈，失败显示「没发出去」与可点的「重发」；点气泡用系统查看器打开。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileBubble(
    fileName: String,
    media: String?,
    status: String,
    fromMe: Boolean,
    store: MemberStore,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    val context = LocalContext.current
    val toast = LocalToast.current
    // 落盘前 media 暂存的是系统选择器返回的 Uri，不是成员媒体目录里的文件名
    val file = remember(media, status, store) {
        if (status != Message.STATUS_SENT) {
            null
        } else {
            media?.takeIf { it.isNotBlank() && !it.contains("://") }
                ?.let { store.mediaFile(it) }
                ?.takeIf { it.isFile }
        }
    }
    val sizeText = remember(file) { file?.let { formatFileSize(it.length()) }.orEmpty() }
    val accent = if (fromMe) q.onPrimary else q.primary
    val dim = if (fromMe) q.onPrimary.copy(alpha = 0.78f) else q.inkSoft
    val open = {
        val target = file
        if (target == null) {
            toast("这个文件找不到了")
        } else if (!openFileWithSystem(context, target)) {
            toast("没有能打开这种文件的应用")
        }
    }
    Row(
        Modifier
            .then(
                when {
                    status == Message.STATUS_SENT && onLongPress != null ->
                        Modifier.combinedClickable(onClick = open, onLongClick = onLongPress)
                    status == Message.STATUS_SENT -> Modifier.clickable(onClick = open)
                    onLongPress != null -> Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                    else -> Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (fromMe) q.onPrimary.copy(alpha = 0.16f) else q.soft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(QIcons.file, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.widthIn(max = 180.dp)) {
            Text(
                fileName.ifBlank { "文件" },
                style = QType.sub,
                color = if (fromMe) q.onPrimary else q.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when {
                status == Message.STATUS_SENDING -> Row(
                    Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        color = accent,
                        strokeWidth = 1.5.dp,
                    )
                    Text("发送中…", style = QType.small, color = dim)
                }
                status == Message.STATUS_FAILED -> Row(
                    Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("没发出去", style = QType.small, color = if (fromMe) q.onPrimary else q.error)
                    if (fromMe && canRetry) {
                        Text(
                            "重发",
                            style = QType.label,
                            color = accent,
                            modifier = Modifier
                                .clip(CircleShape)
                                .border(1.dp, accent, CircleShape)
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                else -> if (sizeText.isNotEmpty()) {
                    Text(sizeText, style = QType.small, color = dim, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}
