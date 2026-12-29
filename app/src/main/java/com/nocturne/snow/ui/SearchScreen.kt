package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Message
import com.nocturne.snow.data.SearchMessage
import com.nocturne.snow.data.SearchResult
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.delay

/* ----------------------------------------------------------------------------
 * 消息搜索页：只搜当前醒着的成员自己的世界（联系人与私聊/群聊消息）
 * ------------------------------------------------------------------------- */

private val SEARCH_FILTERS: List<Pair<String?, String>> = listOf(
    null to "全部",
    Message.KIND_TEXT to "文字",
    Message.KIND_IMAGE to "图片",
    Message.KIND_VIDEO to "视频",
    Message.KIND_VOICE to "语音",
    Message.KIND_STICKER to "表情",
    Message.KIND_FILE to "文件",
)

@Composable
fun SearchScreen(
    member: Member,
    store: MemberStore,
    onBack: () -> Unit,
    onOpenContact: (Contact) -> Unit,
    onOpenMessage: (SearchMessage) -> Unit,
) {
    val q = LocalQ.current
    var query by rememberSaveable { mutableStateOf("") }
    var kindFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf(SearchResult()) }
    var loaded by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    val keyword = query.trim()

    BackHandler { onBack() }

    // 进入时自动聚焦并弹出键盘
    LaunchedEffect(Unit) {
        delay(180)
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }

    // 输入停止约 200ms 后再查询；查询本身在 IO 线程执行
    LaunchedEffect(keyword, kindFilter) {
        if (keyword.isNotEmpty()) delay(200)
        val next = runCatching { store.search(keyword, kindFilter) }.getOrElse { SearchResult() }
        result = next
        loaded = true
    }

    val showHint = keyword.isEmpty() && kindFilter == null
    val showEmpty = loaded && !showHint && result.contacts.isEmpty() && result.messages.isEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // 顶栏：返回 + 内嵌搜索框
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
            QField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                placeholder = "搜索联系人与消息",
                leading = {
                    Icon(QIcons.search, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(18.dp))
                },
                trailing = if (query.isNotEmpty()) {
                    {
                        QIconButton(
                            QIcons.close,
                            { query = "" },
                            contentDescription = "清空搜索",
                            size = 32.dp,
                            iconSize = 16.dp,
                            tint = q.inkFaint,
                        )
                    }
                } else {
                    null
                },
            )
        }

        // 消息类型筛选：与关键词 AND 组合
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SEARCH_FILTERS.forEach { (kind, label) ->
                QChip(
                    text = label,
                    selected = kindFilter == kind,
                    onClick = { kindFilter = kind },
                )
            }
        }

        if (showEmpty) {
            EmptyState(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                icon = QIcons.search,
                title = "没有找到相关内容",
                desc = "换一个关键词，或切换消息类型再试试。",
                action = null,
                onAction = {},
            )
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            ) {
                if (showHint) {
                    item(key = "hint") {
                        InfoBanner(
                            "搜一搜这个身份里的对话与联系人",
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                if (result.contacts.isNotEmpty()) {
                    item(key = "contacts-title") {
                        SectionTitle("联系人 · ${result.contacts.size}", Modifier.padding(horizontal = 4.dp))
                    }
                    items(result.contacts, key = { "c:${it.id}" }) { contact ->
                        ContactResultCard(
                            contact = contact,
                            keyword = keyword,
                            onClick = { onOpenContact(contact) },
                        )
                    }
                }
                if (result.messages.isNotEmpty()) {
                    item(key = "messages-title") {
                        SectionTitle("消息 · ${result.messages.size}", Modifier.padding(horizontal = 4.dp))
                    }
                    items(
                        result.messages,
                        key = { (if (it.isGroup) "g:" else "p:") + it.id },
                    ) { message ->
                        MessageResultCard(
                            message = message,
                            keyword = keyword,
                            onClick = { onOpenMessage(message) },
                        )
                    }
                    if (result.truncated) {
                        item(key = "truncated") {
                            Text(
                                "只显示最近的 200 条结果",
                                style = QType.small,
                                color = q.inkFaint,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            )
                        }
                    }
                } else if (loaded && !showHint) {
                    item(key = "no-message") {
                        Text(
                            "没有符合条件的消息",
                            style = QType.small,
                            color = q.inkFaint,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        )
                    }
                }
                if (showHint && result.contacts.isEmpty()) {
                    item(key = "no-contact") {
                        Text(
                            "这个身份里还没有联系人。",
                            style = QType.small,
                            color = q.inkFaint,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactResultCard(contact: Contact, keyword: String, onClick: () -> Unit) {
    val q = LocalQ.current
    val bio = contact.bio.ifBlank { "还没有介绍" }
    Panel(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        padding = 12.dp,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(contact.name, contact.tint, 40.dp, avatar = contact.avatar)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    highlightText(contact.name, keyword, q.primary),
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    highlightText(snippetAround(bio.replace('\n', ' '), keyword), keyword, q.primary),
                    style = QType.small,
                    color = q.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(QIcons.chevronRight, contentDescription = null, tint = q.inkFaint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun MessageResultCard(message: SearchMessage, keyword: String, onClick: () -> Unit) {
    val q = LocalQ.current
    val now = remember { System.currentTimeMillis() }
    val preview = message.previewText.replace('\n', ' ')
    val speaker = when {
        message.isGroup -> (if (message.senderContactId == null) "我" else message.senderName ?: "已离开的成员") + "："
        message.senderContactId == null -> "我："
        else -> ""
    }
    Panel(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        padding = 12.dp,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.Top,
        ) {
            Avatar(message.peerName, message.peerTint, 36.dp, avatar = message.peerAvatar)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        highlightText(message.peerName, keyword, q.primary),
                        style = QType.sub,
                        color = q.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (message.isGroup) {
                        QTag("群聊", modifier = Modifier.padding(start = 6.dp))
                    }
                    if (message.archived) {
                        QTag("已封存", color = q.inkFaint, modifier = Modifier.padding(start = 4.dp))
                    }
                    Text(
                        TimeText.listLabel(message.createdAt, now),
                        style = QType.monoSmall,
                        color = q.inkFaint,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    highlightText(speaker + snippetAround(preview, keyword), keyword, q.primary),
                    style = QType.small,
                    color = q.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

/** 命中关键词用主色加粗高亮；关键词为空时原样展示。 */
private fun highlightText(text: String, keyword: String, color: Color): AnnotatedString {
    if (keyword.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var from = 0
        while (from <= text.length - keyword.length) {
            val index = text.indexOf(keyword, from, ignoreCase = true)
            if (index < 0) break
            addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), index, index + keyword.length)
            from = index + keyword.length
        }
    }
}

/** 长文本只截取关键词附近的一段，避免关键内容被两行省略号吞掉。 */
private fun snippetAround(text: String, keyword: String, maxLength: Int = 72): String {
    if (keyword.isEmpty() || text.length <= maxLength) return text
    val index = text.indexOf(keyword, ignoreCase = true)
    if (index < 0) return text.take(maxLength) + "…"
    val start = (index - maxLength / 3).coerceAtLeast(0)
    val end = (start + maxLength).coerceAtMost(text.length)
    return (if (start > 0) "…" else "") + text.substring(start, end) + (if (end < text.length) "…" else "")
}
