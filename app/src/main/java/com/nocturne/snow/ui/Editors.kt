package com.nocturne.snow.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Member
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch
import java.io.File

/** 新建 / 编辑成员。新成员会自动成为所有人的好友。 */
@Composable
fun MemberEditor(
    title: String,
    confirmText: String,
    initial: Member?,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (name: String, bio: String, tint: String, accent: String, mode: String, pickedAvatar: File?, clearAvatar: Boolean) -> Unit,
) {
    val q = LocalQ.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var bio by remember { mutableStateOf(initial?.bio ?: "") }
    var tint by remember { mutableStateOf(initial?.tint ?: "qinglan") }
    var accent by remember { mutableStateOf(initial?.accent ?: "qinglan") }
    var mode by remember { mutableStateOf(initial?.mode ?: "SYSTEM") }
    var savedAvatar by remember { mutableStateOf(initial?.avatar ?: "") }
    var pickedAvatar by remember { mutableStateOf<File?>(null) }
    var clearAvatar by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val modes = listOf("LIGHT", "DARK", "SYSTEM")

    // 取消或离开时清掉还没保存的临时图片；保存成功时文件已被移进头像目录，这里删不到东西
    DisposableEffect(Unit) {
        onDispose { pickedAvatar?.delete() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                importing = true
                val file = runCatching { ImageStore.import(context, uri) }.getOrNull()
                importing = false
                if (file != null) {
                    pickedAvatar?.delete()
                    pickedAvatar = file
                    clearAvatar = false
                } else {
                    toast("这张图片没能读取，换一张试试")
                }
            }
        }
    }

    fun resetAvatar() {
        pickedAvatar?.delete()
        pickedAvatar = null
        clearAvatar = true
    }

    QSheet(
        onDismiss = onDismiss,
        title = title,
        subtitle = if (initial == null) "TA 会自动出现在每位成员的通讯录里。" else null,
    ) {
        Label("名字")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位成员叫什么")
        Label("一句话介绍")
        QField(bio, { bio = it }, Modifier.fillMaxWidth(), placeholder = "TA 是怎样的人（可不填）", singleLine = false, maxLines = 2)
        Label("头像")
        AvatarField(
            name = name,
            tint = tint,
            savedAvatar = savedAvatar,
            pickedAvatar = pickedAvatar,
            clearAvatar = clearAvatar,
            importing = importing,
            enabled = !busy,
            onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onReset = { resetAvatar() },
        )
        Label("头像的颜色")
        SwatchRow(tint) { tint = it }
        Label("TA 喜欢的强调色")
        SwatchRow(accent) { accent = it }
        Label("TA 喜欢的明暗")
        Segmented(listOf("浅色", "深色", "跟随系统"), modes.indexOf(mode).coerceAtLeast(0), onSelect = { mode = modes[it] })
        Spacer(Modifier.height(20.dp))
        QButton(
            confirmText,
            { onSave(name, bio, tint, accent, mode, pickedAvatar, clearAvatar) },
            variant = BtnVariant.Filled,
            modifier = Modifier.fillMaxWidth(),
            enabled = name.isNotBlank() && !busy && !importing,
        )
        Text(
            "强调色与明暗属于「个性化外观」，不是身份的一部分，之后随时能改。",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** 请一位 AI 成员住进来：填名字、简介、头像色，人设可留空用默认模板。 */
@Composable
fun AiMemberEditor(
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (name: String, bio: String, tint: String, persona: String) -> Unit,
) {
    val q = LocalQ.current
    var name by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var tint by remember { mutableStateOf("qinglan") }
    var persona by remember { mutableStateOf("") }

    QSheet(
        onDismiss = { if (!busy) onDismiss() },
        title = "请 AI 成员住进来",
        subtitle = "TA 会自动出现在每位成员的通讯录里，可以和 TA 聊天。",
    ) {
        Label("名字")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位 AI 成员叫什么")
        Label("一句话介绍")
        QField(
            bio,
            { bio = it },
            Modifier.fillMaxWidth(),
            placeholder = "TA 是怎样的人（可不填）",
            singleLine = false,
            maxLines = 2,
        )
        Label("头像的颜色")
        SwatchRow(tint) { tint = it }
        Label("人设（可留空）")
        QField(
            persona,
            { persona = it.take(com.nocturne.snow.data.AiDefaults.PERSONA_MAX) },
            Modifier.fillMaxWidth(),
            placeholder = "留空会用默认人设模板，之后也可以在 TA 的资料页里改",
            singleLine = false,
            maxLines = 5,
        )
        Text(
            "强调色与明暗先用默认值，之后在资料页和 AI 设置里随时能改；每位 AI 的人设与配置彼此独立。",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 10.dp),
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                if (busy) "住进来中…" else "住进来",
                { onSave(name, bio, tint, persona) },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = name.isNotBlank() && !busy,
            )
            QButton("取消", onDismiss, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !busy)
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 新建 / 编辑普通联系人（不属于任何成员）。 */
@Composable
fun ContactEditor(
    title: String,
    initial: Contact?,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (name: String, bio: String, tint: String, pickedAvatar: File?, clearAvatar: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var bio by remember { mutableStateOf(initial?.bio ?: "") }
    var tint by remember { mutableStateOf(initial?.tint ?: "songyan") }
    var savedAvatar by remember { mutableStateOf(initial?.avatar ?: "") }
    var pickedAvatar by remember { mutableStateOf<File?>(null) }
    var clearAvatar by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { pickedAvatar?.delete() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                importing = true
                val file = runCatching { ImageStore.import(context, uri) }.getOrNull()
                importing = false
                if (file != null) {
                    pickedAvatar?.delete()
                    pickedAvatar = file
                    clearAvatar = false
                } else {
                    toast("这张图片没能读取，换一张试试")
                }
            }
        }
    }

    fun resetAvatar() {
        pickedAvatar?.delete()
        pickedAvatar = null
        clearAvatar = true
    }

    QSheet(onDismiss = onDismiss, title = title) {
        Label("名字")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位联系人叫什么")
        Label("备注")
        QField(bio, { bio = it }, Modifier.fillMaxWidth(), placeholder = "一句话备注（可不填）")
        Label("头像")
        AvatarField(
            name = name,
            tint = tint,
            savedAvatar = savedAvatar,
            pickedAvatar = pickedAvatar,
            clearAvatar = clearAvatar,
            importing = importing,
            enabled = !busy,
            onPick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onReset = { resetAvatar() },
        )
        Label("头像的颜色")
        SwatchRow(tint) { tint = it }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                if (initial == null) "新建" else "保存",
                { onSave(name, bio, tint, pickedAvatar, clearAvatar) },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = name.isNotBlank() && !busy && !importing,
            )
            QButton("取消", onDismiss, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !busy)
        }
    }
}

/** 头像编辑区：当前头像预览 + 选择图片 + 恢复默认。 */
@Composable
private fun AvatarField(
    name: String,
    tint: String,
    savedAvatar: String,
    pickedAvatar: File?,
    clearAvatar: Boolean,
    importing: Boolean,
    enabled: Boolean,
    onPick: () -> Unit,
    onReset: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AvatarPreview(
            name = name,
            tint = tint,
            size = 64.dp,
            avatar = if (clearAvatar) "" else savedAvatar,
            pickedFile = pickedAvatar,
        )
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QButton(
                    if (importing) "处理中…" else "选择图片",
                    onPick,
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    enabled = enabled && !importing,
                )
                if (pickedAvatar != null || (!clearAvatar && savedAvatar.isNotBlank())) {
                    QButton(
                        "恢复默认",
                        onReset,
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Sm,
                        enabled = enabled && !importing,
                    )
                }
            }
            Text(
                "不选就沿用色块与名字首字",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** 编辑器里的头像预览：选中了新图先预览新图，否则显示已保存的自定义头像或色块首字。 */
@Composable
private fun AvatarPreview(name: String, tint: String, size: Dp, avatar: String, pickedFile: File?) {
    val bitmap by rememberBitmap(pickedFile, 256)
    val image = bitmap
    if (pickedFile != null && image != null) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = "头像预览",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        Avatar(name, tint, size, avatar = avatar)
    }
}

@Composable
internal fun Label(text: String) {
    val q = LocalQ.current
    Text(text, style = QType.label, color = q.inkSoft, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
}
