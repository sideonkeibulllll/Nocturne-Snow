package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.KeptMessage
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「已删除的文字」只读页：解包后按来源分组查看被暗存的纯文字。
 * 平时这些内容不会出现在会话列表、聊天页或搜索里。
 */
@Composable
fun KeptScreen(
    vault: Vault,
    onBack: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val keptItems by vault.observeKeptMessages().collectAsStateWithLifecycle(initialValue = emptyList())
    var confirmClear by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }

    BackHandler { onBack() }

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
            Column(Modifier.padding(start = 4.dp).weight(1f)) {
                Text("已删除的文字", style = QType.h2, color = q.ink)
                Text(
                    if (keptItems.isEmpty()) "只读 · 还没有暗存的文字" else "只读 · 共 ${keptItems.size} 条 · 不会出现在会话与搜索里",
                    style = QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            QButton(
                "清空全部",
                { confirmClear = true },
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                enabled = keptItems.isNotEmpty(),
            )
        }

        if (keptItems.isEmpty()) {
            EmptyState(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                icon = QIcons.eye,
                title = "还没有暗存的文字",
                desc = "删除会话、清空记录或请离成员时，纯文字会悄悄留存在这里；图片、语音与表情不会保存。",
                action = null,
                onAction = {},
            )
        } else {
            val groups = remember(keptItems) { keptItems.groupBy { it.sourceType to it.sourceName } }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            ) {
                item(key = "hint") {
                    InfoBanner(
                        "这里只是只读留存：暗存的内容不会出现在会话列表、聊天页或搜索里。",
                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    )
                }
                groups.forEach { (key, list) ->
                    item(key = "src:${key.first}:${key.second}") {
                        SourceHeader(type = key.first, name = key.second, count = list.size)
                    }
                    items(list, key = { "k:${it.id}" }) { kept ->
                        KeptCard(kept, now)
                        Spacer(Modifier.height(8.dp))
                    }
                }
                item(key = "bottom") { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "清空全部暗存的文字？",
            body = "清空后这些文字会彻底消失，无法恢复。",
            confirmText = "清空全部",
            onConfirm = {
                vault.launch {
                    runCatching { vault.clearKeptMessages() }
                    withContext(Dispatchers.Main) { toast("已清空暗存的文字") }
                }
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun SourceHeader(type: String, name: String, count: Int) {
    val q = LocalQ.current
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            name,
            style = QType.sub,
            color = q.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        QTag(if (type == KeptMessage.SOURCE_GROUP) "群聊" else "私聊", color = q.inkSoft)
        Text("$count 条", style = QType.monoSmall, color = q.inkFaint)
    }
}

@Composable
private fun KeptCard(kept: KeptMessage, now: Long) {
    val q = LocalQ.current
    Panel(Modifier.fillMaxWidth(), padding = 14.dp, radius = 16.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                kept.senderName,
                style = QType.label,
                color = q.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                "${TimeText.dayLabel(kept.createdAt, now)} ${TimeText.clock(kept.createdAt)}",
                style = QType.monoSmall,
                color = q.inkFaint,
                maxLines = 1,
            )
        }
        Text(
            kept.text,
            style = QType.body,
            color = q.ink,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
