package com.nocturne.snow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType

/**
 * 聊天输入栏「+」打开的附件面板：从相册选照片或视频，或者挑任意文件。
 * 私聊与群聊共用。
 */
@Composable
internal fun AttachSheet(
    onDismiss: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
) {
    QSheet(
        onDismiss = onDismiss,
        title = "发送照片、视频或文件",
        subtitle = "从相册里选照片或视频，或者挑一个任意类型的文件发出去。",
    ) {
        AttachOption(QIcons.camera, "照片 / 视频", "从相册里选一张图片或一段视频") { onPickMedia() }
        AttachOption(QIcons.file, "文件", "任意类型的文件，原样发出去") { onPickFile() }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AttachOption(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(q.surfaceLow)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(q.container),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = q.primary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = QType.sub, color = q.ink)
            Text(subtitle, style = QType.small, color = q.inkFaint, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
