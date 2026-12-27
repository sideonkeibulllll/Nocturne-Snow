package com.nocturne.snow.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Member
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QType

/** 新建 / 编辑成员。新成员会自动成为所有人的好友。 */
@Composable
fun MemberEditor(
    title: String,
    confirmText: String,
    initial: Member?,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (name: String, bio: String, tint: String, accent: String, mode: String) -> Unit,
) {
    val q = LocalQ.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var bio by remember { mutableStateOf(initial?.bio ?: "") }
    var tint by remember { mutableStateOf(initial?.tint ?: "qinglan") }
    var accent by remember { mutableStateOf(initial?.accent ?: "qinglan") }
    var mode by remember { mutableStateOf(initial?.mode ?: "SYSTEM") }
    val modes = listOf("LIGHT", "DARK", "SYSTEM")

    QSheet(
        onDismiss = onDismiss,
        title = title,
        subtitle = if (initial == null) "TA 会自动出现在每位成员的通讯录里。" else null,
    ) {
        Label("名字")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位成员叫什么")
        Label("一句话介绍")
        QField(bio, { bio = it }, Modifier.fillMaxWidth(), placeholder = "TA 是怎样的人（可不填）", singleLine = false, maxLines = 2)
        Label("头像的颜色")
        SwatchRow(tint) { tint = it }
        Label("TA 喜欢的强调色")
        SwatchRow(accent) { accent = it }
        Label("TA 喜欢的明暗")
        Segmented(listOf("浅色", "深色", "跟随系统"), modes.indexOf(mode).coerceAtLeast(0), onSelect = { mode = modes[it] })
        Spacer(Modifier.height(20.dp))
        QButton(
            confirmText,
            { onSave(name, bio, tint, accent, mode) },
            variant = BtnVariant.Filled,
            modifier = Modifier.fillMaxWidth(),
            enabled = name.isNotBlank() && !busy,
        )
        Text(
            "强调色与明暗属于「个性化外观」，不是身份的一部分，之后随时能改。",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** 新建 / 编辑普通联系人（不属于任何成员）。 */
@Composable
fun ContactEditor(
    title: String,
    initial: Contact?,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    onSave: (name: String, bio: String, tint: String) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var bio by remember { mutableStateOf(initial?.bio ?: "") }
    var tint by remember { mutableStateOf(initial?.tint ?: "songyan") }

    QSheet(onDismiss = onDismiss, title = title) {
        Label("名字")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位联系人叫什么")
        Label("备注")
        QField(bio, { bio = it }, Modifier.fillMaxWidth(), placeholder = "一句话备注（可不填）")
        Label("头像的颜色")
        SwatchRow(tint) { tint = it }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                if (initial == null) "新建" else "保存",
                { onSave(name, bio, tint) },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = name.isNotBlank() && !busy,
            )
            QButton("取消", onDismiss, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !busy)
        }
    }
}

@Composable
internal fun Label(text: String) {
    val q = LocalQ.current
    Text(text, style = QType.label, color = q.inkSoft, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
}
