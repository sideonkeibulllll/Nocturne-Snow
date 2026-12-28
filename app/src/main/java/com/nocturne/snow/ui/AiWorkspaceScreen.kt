package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.AiFileWorkspace
import com.nocturne.snow.data.AiMcpLog
import com.nocturne.snow.data.McpRegistry
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.data.WorkspaceFile
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch

private data class WorkspacePreview(
    val name: String,
    val content: String = "",
    val truncated: Boolean = false,
    val error: String? = null,
)

/**
 * AI 工作区（全屏页）：MCP 应用启停、工具说明、最近调用记录，以及 AI 专属文件柜。
 * 从 AI 设置页滑入；每个 AI 的开关与文件互相独立。
 */
@Composable
fun AiWorkspaceScreen(
    vault: Vault,
    member: Member,
    onBack: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val settings by remember(member.id) { vault.ai.observeMcpSettings(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val logs by remember(member.id) { vault.ai.observeMcpLogs(member.id, 30) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val servers = remember { McpRegistry.servers }
    val enabledMap = remember(settings) { settings.associate { it.serverId to it.enabled } }
    val enabledCount = servers.count { enabledMap[it.id] ?: true }

    var files by remember { mutableStateOf<List<WorkspaceFile>>(emptyList()) }
    var loadingFiles by remember { mutableStateOf(true) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<WorkspacePreview?>(null) }
    var previewingName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(member.id, refreshTick) {
        loadingFiles = true
        files = runCatching { vault.ai.listWorkspaceFiles(member.id) }.getOrDefault(emptyList())
        loadingFiles = false
    }

    BackHandler { onBack() }

    fun openFile(file: WorkspaceFile) {
        if (!file.isText) {
            toast("「${file.name}」不是文本文件，暂不支持预览")
            return
        }
        if (previewingName != null) return
        previewingName = file.name
        scope.launch {
            val result = runCatching { vault.ai.readWorkspaceFile(member.id, file.name) }
                .getOrElse { Result.failure(it) }
            previewingName = null
            preview = result.fold(
                onSuccess = { read ->
                    WorkspacePreview(name = read.name, content = read.content, truncated = read.truncated)
                },
                onFailure = { error ->
                    WorkspacePreview(name = file.name, error = error.message ?: "读取失败")
                },
            )
        }
    }

    Box(Modifier.fillMaxSize().background(q.bg)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
                Column(Modifier.padding(start = 4.dp).weight(1f)) {
                    Text("AI 工作区", style = QType.h2, color = q.ink)
                    Text(
                        "「${member.name}」的 MCP 应用与文件柜",
                        style = QType.small,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                SectionTitle("MCP 应用", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("已启用 $enabledCount / ${servers.size} 个应用", style = QType.sub, color = q.ink, modifier = Modifier.weight(1f))
                        QTag(if (enabledCount > 0) "可用" else "已全部关闭", color = if (enabledCount > 0) q.primary else q.inkFaint)
                    }
                    Text(
                        "AI 只能调用已启用应用的工具有：工具调用过程对对方不可见，也不会出现在聊天气泡里；每次调用只在这里留下截断的记录。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        "记忆库代理模式（/agent）由记忆库自己执行工具，不使用这里的 MCP 应用。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                servers.forEach { server ->
                    Spacer(Modifier.height(10.dp))
                    Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(server.name, style = QType.h3, color = q.ink, modifier = Modifier.weight(1f, fill = false))
                            QTag(server.id, color = q.inkSoft)
                        }
                        Text(
                            server.description,
                            style = QType.small,
                            color = q.inkSoft,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        SwitchRow(
                            "启用这个应用",
                            "只对「${member.name}」生效；切换后立即影响后续请求里带不带这些工具。",
                            enabledMap[server.id] ?: true,
                        ) { checked ->
                            scope.launch {
                                val ok = runCatching {
                                    vault.ai.setMcpServerEnabled(member.id, server.id, checked)
                                }.isSuccess
                                if (!ok) toast("保存失败，请再试一次")
                            }
                        }
                        DividerLine(Modifier.padding(vertical = 8.dp))
                        Text("工具（${server.tools.size}）", style = QType.label, color = q.inkSoft)
                        server.tools.forEach { tool ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(q.surfaceLow)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(tool.displayName, style = QType.sub, color = q.ink)
                                    QTag(tool.name, color = q.inkSoft)
                                }
                                Text(
                                    tool.description,
                                    style = QType.small,
                                    color = q.inkSoft,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                Text(
                                    "参数：${tool.paramsHint}",
                                    style = QType.monoSmall,
                                    color = q.inkFaint,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }

                SectionTitle("最近调用记录", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    if (logs.isEmpty()) {
                        Text(
                            "还没有调用记录。AI 在聊天里用到表情或文件柜工具后会出现在这里。",
                            style = QType.small,
                            color = q.inkFaint,
                        )
                    } else {
                        val now = System.currentTimeMillis()
                        logs.forEach { log ->
                            McpLogRow(log, now)
                        }
                    }
                }

                SectionTitle("AI 文件柜", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (loadingFiles) "正在读取…" else "${files.size} 个文件",
                            style = QType.label,
                            color = q.inkSoft,
                            modifier = Modifier.weight(1f),
                        )
                        QButton(
                            "刷新",
                            { refreshTick++ },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            enabled = !loadingFiles,
                        )
                    }
                    Text(
                        "每个 AI 一个专属文件夹（不能访问其他目录）；文本文件可以点开预览。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (!loadingFiles && files.isEmpty()) {
                        Text(
                            "AI 还没有创建文件",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    } else {
                        files.forEach { file ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { openFile(file) }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    if (file.isText) QIcons.file else QIcons.layers,
                                    contentDescription = null,
                                    tint = if (file.isText) q.primary else q.inkFaint,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        file.name,
                                        style = QType.sub,
                                        color = q.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${formatSize(file.size)} · ${TimeText.dayLabel(file.updatedAt, System.currentTimeMillis())} " +
                                            TimeText.clock(file.updatedAt),
                                        style = QType.small,
                                        color = q.inkFaint,
                                        maxLines = 1,
                                    )
                                }
                                if (previewingName == file.name) {
                                    Text("读取中…", style = QType.small, color = q.inkFaint)
                                } else if (file.isText) {
                                    Icon(QIcons.chevronRight, contentDescription = "预览", tint = q.inkFaint, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }

    preview?.let { item ->
        QSheet(
            onDismiss = { preview = null },
            title = "文件预览",
            subtitle = item.name,
        ) {
            if (item.error != null) {
                Text(item.error, style = QType.small, color = q.error)
            } else {
                Text(
                    item.content.ifEmpty { "（空文件）" },
                    style = QType.mono,
                    color = q.ink,
                )
                if (item.truncated) {
                    Text(
                        "内容较长，只显示前 ${AiFileWorkspace.READ_LIMIT} 字",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            QButton("关闭", { preview = null }, variant = BtnVariant.Tonal, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun McpLogRow(log: AiMcpLog, now: Long) {
    val q = LocalQ.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(q.surfaceLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(log.toolName, style = QType.sub, color = q.ink, modifier = Modifier.weight(1f, fill = false))
            QTag(log.serverId, color = q.inkSoft)
            Spacer(Modifier.weight(1f))
            Text(
                "${TimeText.dayLabel(log.createdAt, now)} ${TimeText.clock(log.createdAt)}",
                style = QType.small,
                color = q.inkFaint,
                maxLines = 1,
            )
        }
        Text(
            "参数：${log.argsSummary.ifBlank { "（空）" }}",
            style = QType.small,
            color = q.inkSoft,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            "结果：${log.resultSummary.ifBlank { "（空）" }}",
            style = QType.small,
            color = q.inkFaint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> "${bytes / (1024L * 1024L)} MB"
}
