package com.nocturne.snow.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.AiPendingRound
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.MentionCodec
import com.nocturne.snow.data.MentionRules
import com.nocturne.snow.data.Message
import com.nocturne.snow.data.Sticker
import com.nocturne.snow.data.Vault
import com.nocturne.snow.media.VoicePlayer
import com.nocturne.snow.media.VoiceRecorder
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * 聊天页。
 *
 * 左侧是对方的气泡，右侧是「我」的。普通联系人的话由主人自己写；
 * 点输入栏最左边的头像，可以在「我」与「TA」之间切换说话的人。
 * 给 AI 成员发消息时，AI 会在后台生成拟人回复，逐条按节奏出现。
 *
 * readOnly = true 时是封存档案的只读查看：没有输入栏、不能重发、不占键盘高度，
 * 底部换成「解封」与「彻底删除」两个明确操作。
 */
@Composable
fun ChatScreen(
    vault: Vault,
    me: Member,
    store: MemberStore,
    conversationId: Long,
    onBack: () -> Unit,
    onOpenProfile: (Long) -> Unit,
    readOnly: Boolean = false,
    onUnarchive: (() -> Unit)? = null,
    onDeleted: (() -> Unit)? = null,
    /** 从搜索结果跳进来时要定位并短暂高亮的那条消息；null 表示默认停在最新消息。 */
    highlightMessageId: Long? = null,
    /** 定位完成（或目标已不存在）后回调，由外层清空待高亮状态，避免重复高亮。 */
    onHighlightConsumed: () -> Unit = {},
) {
    val q = LocalQ.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val toast = LocalToast.current

    val row by store.observeConversation(conversationId).collectAsStateWithLifecycle(initialValue = null)
    val messages by store.observeMessages(conversationId).collectAsStateWithLifecycle(initialValue = emptyList())
    val allMembers by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    // 对方联系人仍指向某位成员，但这位成员已经被请离：历史可看，消息发不出去
    val departed = row?.cMemberId != null && allMembers.isNotEmpty() && allMembers.none { it.id == row?.cMemberId }
    val peerMember = remember(row?.cMemberId, allMembers) {
        row?.cMemberId?.let { id -> allMembers.firstOrNull { it.id == id } }
    }
    val peerIsAi = peerMember?.isAi == true
    // 当前会话的 AI 待生成 / 失败状态：PENDING 时顶栏显示「正在输入…」，FAILED 时输入栏上方显示可点重试提示
    val aiRound by remember(conversationId, me.id) { vault.ai.observeRound(me.id, conversationId) }
        .collectAsStateWithLifecycle(initialValue = null)
    // 主动/定时消息按节奏吐字期间也显示「正在输入…」
    val aiTypingKeys by vault.aiTyping.collectAsStateWithLifecycle()
    val aiTyping = peerIsAi &&
        (aiRound?.status == AiPendingRound.STATUS_PENDING || (me.id to conversationId) in aiTypingKeys)
    val aiFailed = !readOnly && peerIsAi && aiRound?.status == AiPendingRound.STATUS_FAILED
    // 打开与 AI 的私聊时清掉对应通知
    LaunchedEffect(peerIsAi, peerMember?.id, me.id) {
        val peerId = peerMember?.id
        if (peerIsAi && peerId != null && !me.isAi) {
            com.nocturne.snow.data.NotificationHelper.cancelAiMessage(context, peerId, me.id)
        }
    }
    // 事项投票：只观察这位成员自己的库，未定案数量直接来自真实投票数据
    val polls by store.observePolls(conversationId).collectAsStateWithLifecycle(initialValue = emptyList())
    val openPollCount = polls.count { !it.poll.closed }

    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val text = input.text
    // 最近一次光标位置（没有光标时插入 @ 追加到末尾）
    var lastCursor by remember { mutableStateOf<Int?>(null) }
    var inputFocused by remember { mutableStateOf(false) }
    var speakAsOther by rememberSaveable { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(false) }
    var stickerOpen by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var cancelArmed by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<File?>(null) }
    var videoPlayer by remember { mutableStateOf<File?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var deleteSticker by remember { mutableStateOf<Sticker?>(null) }
    var pollsOpen by remember(conversationId) { mutableStateOf(false) }
    // 搜索跳转过来的短暂高亮：只影响这一条消息的强调色，不改变其他行为
    var highlightedId by remember(conversationId) { mutableStateOf<Long?>(null) }
    // 长按消息菜单 / 引用 / 转发
    val showAttribution by vault.showAttribution.collectAsStateWithLifecycle()
    var actionTarget by remember { mutableStateOf<Message?>(null) }
    var quoteTarget by remember { mutableStateOf<String?>(null) }
    var forwardTarget by remember { mutableStateOf<Message?>(null) }

    val stickers by store.observeStickers().collectAsStateWithLifecycle(initialValue = emptyList())

    val player = remember { VoicePlayer(context, scope) { toast("这条语音放不出来") } }
    val recorder = remember { VoiceRecorder(context, scope) }
    val level by recorder.level.collectAsStateWithLifecycle()
    val elapsed by recorder.elapsedMs.collectAsStateWithLifecycle()

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val contactId = row?.conversation?.contactId
    val speaker = if (speakAsOther) contactId else null
    val speakerState = rememberUpdatedState(speaker)

    // 进来时：清未读；可写时才恢复草稿（只读档案不改动会话草稿）
    LaunchedEffect(contactId, readOnly) {
        if (contactId != null) {
            if (!readOnly) {
                val draft = row?.conversation?.draft.orEmpty()
                if (input.text.isEmpty() && draft.isNotEmpty()) {
                    input = TextFieldValue(draft, selection = TextRange(draft.length))
                    lastCursor = draft.length
                }
            }
            store.markRead(conversationId)
        }
    }
    // 离开时：可写时存草稿；停播放、放弃未完成的录音
    val latestText by rememberUpdatedState(input.text)
    val latestReadOnly by rememberUpdatedState(readOnly)
    DisposableEffect(conversationId) {
        onDispose {
            if (!latestReadOnly) {
                val draft = latestText
                vault.launch { store.setDraft(conversationId, draft) }
                // 离开聊天页：静默更新与这位 AI 的人物画像与共同记忆摘要
                vault.launch { vault.ai.onConversationLeft(me.id, conversationId) }
            }
            player.stop()
            recorder.cancel()
        }
    }
    // 正打开着这段聊天页：AI 回复落库时不计未读
    DisposableEffect(conversationId, me.id) {
        vault.setViewingConversation(me.id, conversationId)
        onDispose { vault.clearViewingConversation(me.id, conversationId) }
    }

    BackHandler(enabled = viewer != null) { viewer = null }
    BackHandler { onBack() }
    // 表情面板打开时，返回键先关面板
    BackHandler(enabled = stickerOpen) { stickerOpen = false }

    fun hasMic() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            voiceMode = true
            toast("麦克风权限已开启，按住说话")
        } else {
            voiceMode = false
            toast("没有拿到麦克风权限，暂时发不了语音")
        }
    }

    // 相册选照片或视频：按 Uri 的 MIME 分流到图片/视频发送
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val isVideo = runCatching {
                    context.contentResolver.getType(uri)?.startsWith("video/") == true
                }.getOrDefault(false)
                val quoted = quoteTarget.orEmpty()
                val ok = if (isVideo) {
                    vault.sendVideo(conversationId, speakerState.value, uri, quoteText = quoted)
                } else {
                    vault.sendImage(conversationId, speakerState.value, uri, quoteText = quoted)
                }
                if (ok) quoteTarget = null
                if (!ok) {
                    val gone = runCatching { vault.isContactDeparted(conversationId) }.getOrDefault(false)
                    toast(
                        if (gone) {
                            "TA 已经离开，消息发不出去"
                        } else if (isVideo) {
                            "这个视频没有发出去，点气泡上的「重发」再试一次"
                        } else {
                            "这张图片没有发出去，点气泡上的「重发」再试一次"
                        },
                    )
                }
            }
        }
    }

    // 原生文件管理器选任意文件（*/*）：拿到 Uri 后尽快复制进成员媒体目录，并尽量保留持久读权限供重试
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val name = fileNameOf(context, uri)
                val ok = vault.sendFile(conversationId, speakerState.value, uri, name, quoteText = quoteTarget.orEmpty())
                if (ok) quoteTarget = null
                if (!ok) {
                    val gone = runCatching { vault.isContactDeparted(conversationId) }.getOrDefault(false)
                    toast(
                        if (gone) {
                            "TA 已经离开，消息发不出去"
                        } else {
                            "这个文件没有发出去，点气泡上的重发再试一次"
                        },
                    )
                }
            }
        }
    }

    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = vault.addSticker(uri)
                toast(if (ok) "已添加到我的表情" else "这张图没能加进表情，换一张试试")
            }
        }
    }

    fun sendSticker(builtinId: String? = null, file: File? = null) {
        if (builtinId == null && (file == null || !file.exists())) {
            toast("这张表情的图片找不到了")
            return
        }
        val asContact = speakerState.value
        val quoted = quoteTarget.orEmpty()
        scope.launch {
            val result = vault.send(conversationId, asContact, Content.Sticker(builtinId = builtinId, file = file), quoteText = quoted)
            if (result.isSuccess) quoteTarget = null
            if (result.isFailure) {
                toast(
                    if (result.exceptionOrNull() is Vault.ContactGoneException) {
                        "TA 已经离开，消息发不出去"
                    } else {
                        "表情没有发出去，再试一次"
                    },
                )
            }
        }
    }

    fun sendText() {
        val toSend = input.text.trim()
        if (toSend.isEmpty()) return
        val asContact = speakerState.value
        val quoted = quoteTarget.orEmpty()
        input = TextFieldValue("")
        lastCursor = 0
        quoteTarget = null
        scope.launch {
            val result = vault.send(conversationId, asContact, Content.Text(toSend), quoteText = quoted)
            if (result.isFailure) {
                if (result.exceptionOrNull() is Vault.ContactGoneException) {
                    toast("TA 已经离开，消息发不出去")
                } else {
                    input = TextFieldValue(toSend, selection = TextRange(toSend.length))
                    lastCursor = toSend.length
                    toast("没有发出去，再试一次")
                }
            }
        }
    }

    // 私聊里的 @：只做高亮，不产生列表标记、悬浮条与系统通知
    val mentionNames = remember(row?.cName) {
        row?.cName?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
    }
    val mentionTransformation = remember(mentionNames, q.primary) {
        VisualTransformation { textValue ->
            val ranges = MentionRules.findMentionRanges(textValue.text, mentionNames)
            if (ranges.isEmpty()) {
                TransformedText(textValue, OffsetMapping.Identity)
            } else {
                TransformedText(
                    mentionAnnotated(textValue.text, mentionNames, q.primary),
                    OffsetMapping.Identity,
                )
            }
        }
    }
    val mentionQuery = remember(input, inputFocused, voiceMode, stickerOpen) {
        if (!inputFocused || voiceMode || stickerOpen || !input.selection.collapsed) {
            null
        } else {
            MentionRules.activeQuery(input.text, input.selection.start)
        }
    }
    val mentionCandidates = remember(mentionQuery, mentionNames) {
        if (mentionQuery == null) emptyList() else MentionRules.filterCandidates(mentionNames, mentionQuery.query)
    }

    fun insertMention(name: String) {
        if (readOnly || name.isBlank()) return
        val raw = input.text
        val cursor = lastCursor ?: raw.length
        val result = MentionRules.insertMention(raw, cursor, name)
        input = TextFieldValue(result.text, selection = TextRange(result.cursor))
        lastCursor = result.cursor
        voiceMode = false
        stickerOpen = false
        scope.launch {
            delay(80)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    fun pickMentionCandidate(name: String) {
        val cursor = input.selection.start.coerceIn(0, input.text.length)
        val result = MentionRules.applyCandidate(input.text, cursor, name)
        if (!result.inserted) return
        input = TextFieldValue(result.text, selection = TextRange(result.cursor))
        lastCursor = result.cursor
    }

    fun finishTalk(cancel: Boolean) {
        if (!holding) return
        holding = false
        cancelArmed = false
        val result = if (cancel) {
            recorder.cancel()
            null
        } else {
            recorder.stop()
        }
        if (result == null) {
            if (!cancel) toast("太短了")
            return
        }
        val asContact = speakerState.value
        val quoted = quoteTarget.orEmpty()
        scope.launch {
            val sent = vault.send(conversationId, asContact, Content.Voice(result.file, result.durationMs), quoteText = quoted)
            if (sent.isSuccess) quoteTarget = null
            if (sent.isFailure) {
                toast(
                    if (sent.exceptionOrNull() is Vault.ContactGoneException) {
                        "TA 已经离开，消息发不出去"
                    } else {
                        "这段语音没有发出去"
                    },
                )
            }
        }
    }

    // 录到 60 秒上限时系统会自动收尾，这里替主人「松手」
    LaunchedEffect(Unit) {
        while (true) {
            if (holding && recorder.reachedLimit) finishTalk(false)
            delay(60)
        }
    }

    val cancelThreshold = with(density) { 72.dp.toPx() }
    val listState = rememberLazyListState()

    // 从搜索结果定位到目标消息：等消息加载后算出它在倒序列表里的 index 并滚过去；
    // 目标已被删除时安全停在最新位置，不崩溃。
    val latestMessages by rememberUpdatedState(messages)
    LaunchedEffect(highlightMessageId) {
        val target = highlightMessageId ?: return@LaunchedEffect
        val list = withTimeoutOrNull(1500) {
            snapshotFlow { latestMessages }.first { it.isNotEmpty() }
        }
        if (list != null) {
            val index = list.asReversed().indexOfFirst { it.id == target }
            if (index >= 0) {
                listState.scrollToItem(index)
                highlightedId = target
            }
        }
        onHighlightConsumed()
    }
    // 高亮停留约 1.6 秒后自动淡出
    LaunchedEffect(highlightedId) {
        if (highlightedId != null) {
            delay(1600)
            highlightedId = null
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(q.bg),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .then(if (readOnly) Modifier else Modifier.imePadding()),
        ) {
            /* ---------------- 顶栏 ---------------- */
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
                // 点头像与名字进入联系人资料页；清空 / 删除对话仍在右侧「更多」菜单里（只读档案页都没有）
                Row(
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(enabled = !readOnly) { row?.conversation?.contactId?.let(onOpenProfile) }
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(row?.cName ?: "·", row?.cTint ?: "songyan", 36.dp, avatar = row?.cAvatar)
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                row?.cName ?: "",
                                style = QType.sub,
                                color = q.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (peerIsAi) QTag("AI")
                        }
                        if (readOnly) {
                            QTag("已封存 · 只读", modifier = Modifier.padding(top = 2.dp))
                        } else {
                            Text(
                                when {
                                    departed -> "已离开的成员"
                                    peerIsAi -> if (aiTyping) "正在输入…" else "AI 成员"
                                    row?.cMemberId != null -> "同住的成员"
                                    else -> "联系人"
                                },
                                style = QType.small,
                                color = when {
                                    departed -> q.error
                                    aiTyping -> q.primary
                                    else -> q.inkFaint
                                },
                            )
                        }
                    }
                }
                if (!readOnly) {
                    // 事项投票入口：有未定案投票时在图标右上角显示真实数量
                    Box {
                        QIconButton(QIcons.poll, { pollsOpen = true }, contentDescription = "事项投票")
                        if (openPollCount > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(top = 4.dp, end = 2.dp)
                                    .heightIn(min = 16.dp)
                                    .widthIn(min = 16.dp)
                                    .clip(CircleShape)
                                    .background(q.primary)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (openPollCount > 99) "99+" else openPollCount.toString(),
                                    style = QType.monoSmall.copy(fontSize = 9.sp),
                                    color = q.onPrimary,
                                )
                            }
                        }
                    }
                    Box {
                        QIconButton(QIcons.more, { menu = true }, contentDescription = "更多操作")
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("清空聊天记录") },
                                onClick = {
                                    menu = false
                                    confirm = "clear"
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("删除这段对话") },
                                onClick = {
                                    menu = false
                                    confirm = "delete"
                                },
                            )
                        }
                    }
                }
            }

            /* ---------------- 消息 ---------------- */
            Box(Modifier.weight(1f)) {
                val reversed = messages.asReversed()
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    itemsIndexed(reversed, key = { _, m -> m.id }) { index, message ->
                        val previous = reversed.getOrNull(index + 1)
                        val newDay = previous == null || !TimeText.sameDay(message.createdAt, previous.createdAt)
                        Column {
                            if (newDay) DateChip(message.createdAt)
                            MessageBubble(
                                message = message,
                                row = row,
                                store = store,
                                player = player,
                                stickerTick = stickers,
                                highlighted = message.id == highlightedId,
                                canRetry = !readOnly,
                                showAttribution = showAttribution,
                                onLongPress = { if (!readOnly) actionTarget = message },
                                onRetry = {
                                    scope.launch {
                                        val ok = when (message.kind) {
                                            Message.KIND_FILE -> vault.retryFile(message.id)
                                            Message.KIND_VIDEO -> vault.retryVideo(message.id)
                                            else -> vault.retryImage(message.id)
                                        }
                                        if (!ok) {
                                            val gone = runCatching { vault.isContactDeparted(conversationId) }.getOrDefault(false)
                                            toast(if (gone) "TA 已经离开，消息发不出去" else "还是没有发出去")
                                        }
                                    }
                                },
                                onOpenImage = { viewer = it },
                                onOpenVideo = { videoPlayer = it },
                                onPlayError = { toast("这条语音放不出来") },
                                onMention = if (readOnly) {
                                    null
                                } else {
                                    { insertMention(row?.cName.orEmpty()) }
                                },
                            )
                        }
                    }
                }
                if (holding) {
                    RecordingBubble(level = level, elapsedMs = elapsed, cancel = cancelArmed)
                }
            }

            // AI 回复失败：不是 AI 的正常消息，不污染上下文；点一下重新生成这一轮
            if (aiFailed) {
                AiFailureRow(
                    reason = aiRound?.reason.orEmpty(),
                    onRetry = { vault.launch { vault.ai.retry(me.id, conversationId) } },
                )
            }

            /* ---------------- 输入栏（只读档案页换成解封 / 彻底删除） ---------------- */
            if (readOnly) {
                ArchivedActionBar(
                    onUnarchive = { confirm = "unarchive" },
                    onDelete = { confirm = "archiveDelete" },
                )
            } else Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                quoteTarget?.let { quoted ->
                    QuoteBar(text = quoted, onCancel = { quoteTarget = null })
                }
                AnimatedVisibility(visible = speakAsOther) {
                    Row(
                        Modifier
                            .padding(start = 52.dp, bottom = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(q.soft)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(q.primary))
                        Text("正在替 ${row?.cName ?: "TA"} 说话", style = QType.small, color = q.onContainer)
                    }
                }
                if (mentionCandidates.isNotEmpty()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        mentionCandidates.forEach { name ->
                            QChip(text = "@$name", onClick = { pickMentionCandidate(name) })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // 说话的人：我 ↔ TA
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable {
                                speakAsOther = !speakAsOther
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (speakAsOther) {
                            Avatar(row?.cName ?: "TA", row?.cTint ?: "songyan", 32.dp, avatar = row?.cAvatar)
                            Box(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(q.ink)
                                    .border(1.5.dp, q.bg, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(5.dp).clip(CircleShape).background(q.primary))
                            }
                        } else {
                            Avatar(me.name, me.tint, 32.dp, avatar = me.avatar)
                        }
                    }

                    // 附件入口：照片、视频、文件（放在输入框外，框内只留文字）
                    QIconButton(
                        QIcons.plus,
                        { attachOpen = true },
                        contentDescription = "添加照片、视频或文件",
                        size = 36.dp,
                        iconSize = 18.dp,
                        tint = q.inkSoft,
                    )

                    if (voiceMode) {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (cancelArmed) q.errorContainer else if (holding) q.soft else q.surfaceLow)
                                .border(
                                    1.dp,
                                    if (cancelArmed) q.error else q.line,
                                    RoundedCornerShape(16.dp),
                                )
                                .graphicsLayer { scaleX = if (holding) 0.985f else 1f; scaleY = if (holding) 0.985f else 1f }
                                .pointerInput(conversationId) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown()
                                        cancelArmed = false
                                        if (!hasMic()) {
                                            // 首次按住还没授予录音权限：先请求权限，不开始录音
                                            holding = false
                                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            return@awaitEachGesture
                                        }
                                        holding = true
                                        if (!recorder.start()) {
                                            holding = false
                                            toast("录音没有开始，请检查麦克风权限")
                                            return@awaitEachGesture
                                        }
                                        var released = false
                                        while (!released) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.first()
                                            cancelArmed = down.position.y - change.position.y > cancelThreshold
                                            released = event.changes.all { !it.pressed }
                                        }
                                        finishTalk(cancelArmed)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (holding) {
                                    Icon(
                                        if (cancelArmed) QIcons.close else QIcons.arrowUp,
                                        contentDescription = null,
                                        tint = if (cancelArmed) q.error else q.inkSoft,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    when {
                                        cancelArmed -> "松开手指，取消这段语音"
                                        holding -> "松开发送"
                                        else -> "按住 说话"
                                    },
                                    style = QType.sub,
                                    color = if (cancelArmed) q.error else q.ink,
                                )
                            }
                        }
                    } else {
                        QField(
                            value = input,
                            onValueChange = { updated ->
                                input = updated
                                lastCursor = if (updated.selection.collapsed) {
                                    updated.selection.start
                                } else {
                                    updated.selection.end
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .onFocusChanged {
                                    inputFocused = it.isFocused
                                    if (it.isFocused && stickerOpen) stickerOpen = false
                                },
                            placeholder = if (speakAsOther) "以 ${row?.cName ?: "TA"} 的身份说话…" else "说点什么…",
                            singleLine = false,
                            maxLines = 5,
                            visualTransformation = mentionTransformation,
                        )
                    }

                    // 表情面板：在键盘与表情面板之间切换（打开面板时收起键盘）
                    QIconButton(
                        if (stickerOpen) QIcons.message else QIcons.sticker,
                        {
                            if (stickerOpen) {
                                stickerOpen = false
                                scope.launch {
                                    delay(80)
                                    runCatching { focusRequester.requestFocus() }
                                    keyboard?.show()
                                }
                            } else {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                voiceMode = false
                                stickerOpen = true
                            }
                        },
                        contentDescription = if (stickerOpen) "切换到键盘" else "表情面板",
                        tint = if (stickerOpen) q.primary else q.inkSoft,
                        size = 36.dp,
                        iconSize = 19.dp,
                    )

                    QIconButton(
                        if (voiceMode) QIcons.message else QIcons.volume,
                        {
                            if (voiceMode) {
                                voiceMode = false
                                scope.launch {
                                    delay(80)
                                    runCatching { focusRequester.requestFocus() }
                                    keyboard?.show()
                                }
                            } else {
                                stickerOpen = false
                                focusManager.clearFocus()
                                keyboard?.hide()
                                voiceMode = true
                            }
                        },
                        contentDescription = if (voiceMode) "切换到键盘" else "切换到语音",
                        tint = q.inkSoft,
                        size = 36.dp,
                        iconSize = 19.dp,
                    )

                    AnimatedVisibility(
                        visible = !voiceMode && text.isNotBlank(),
                        enter = scaleIn(tween(180, easing = com.nocturne.snow.theme.QEase.overshoot)) + fadeIn(),
                        exit = scaleOut(tween(120)) + fadeOut(),
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(q.primary)
                                .clickable { sendText() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(QIcons.send, contentDescription = "发送", tint = q.onPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (stickerOpen) {
                    Spacer(Modifier.height(8.dp))
                    StickerPanel(
                        store = store,
                        stickers = stickers,
                        onSendBuiltin = { sendSticker(builtinId = it.id) },
                        onSendCustom = { sendSticker(file = store.stickerFile(it.file)) },
                        onAdd = {
                            stickerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        onDelete = { deleteSticker = it },
                    )
                }
            }
        }

        if (attachOpen) {
            AttachSheet(
                onDismiss = { attachOpen = false },
                onPickMedia = {
                    attachOpen = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onPickFile = {
                    attachOpen = false
                    filePicker.launch(arrayOf("*/*"))
                },
            )
        }

        viewer?.let { file ->
            ImageViewer(file) { viewer = null }
        }

        videoPlayer?.let { file ->
            VideoPlayerDialog(file) { videoPlayer = null }
        }

        // 事项投票面板（只读档案页不提供）
        if (pollsOpen && !readOnly) {
            PollsPanel(
                me = me,
                store = store,
                conversationId = conversationId,
                peerId = row?.conversation?.contactId,
                peerName = row?.cName ?: "",
                peerTint = row?.cTint ?: "songyan",
                peerAvatar = row?.cAvatar.orEmpty(),
                peerIsMember = row?.cMemberId != null,
                onDismiss = { pollsOpen = false },
            )
        }

        actionTarget?.let { target ->
        MessageActionSheet(
            preview = messagePreviewText(target.kind, target.text, target.durationMs),
            canCopy = target.kind == Message.KIND_TEXT,
            canRecall = !readOnly && canRecallNow(target.fromMe, target.actorMemberId, me.id, target.createdAt),
            canEssence = false,
            onCopy = {
                copyTextToClipboard(context, target.text)
                actionTarget = null
                toast("已复制")
            },
            onQuote = {
                quoteTarget = quoteOfPrivate(target)
                actionTarget = null
            },
            onForward = {
                forwardTarget = target
                actionTarget = null
            },
            onRecall = {
                actionTarget = null
                scope.launch {
                    val ok = vault.recallMessage(target.id)
                    toast(if (ok) "已撤回" else "撤不回了：只能撤回自己账号 5 分钟内发出的消息")
                }
            },
            onEssence = {},
            onDismiss = { actionTarget = null },
        )
        }

        forwardTarget?.let { target ->
            ForwardPickSheet(
                vault = vault,
                member = me,
                store = store,
                excludeConversationId = conversationId,
                onDismiss = { forwardTarget = null },
                onPick = { toGroup, id, name ->
                    forwardTarget = null
                    scope.launch {
                        val ok = vault.forwardPrivateMessage(target.id, toGroup, id)
                        toast(if (ok) "已转发给「$name」" else "转发失败，再试一次")
                    }
                },
            )
        }
    }

    when (confirm) {
        "clear" -> ConfirmDialog(
            title = "清空聊天记录？",
            body = "这一侧的图片、视频与录音会一起删除，对方那边的记录不受影响。",
            confirmText = "清空",
            onConfirm = {
                vault.launch {
                    vault.ai.clearRoundForConversation(me.id, conversationId)
                    val media = store.mediaOf(conversationId)
                    store.clearMessages(conversationId)
                    store.deleteMedia(media)
                }
            },
            onDismiss = { confirm = null },
        )
        "delete" -> ConfirmDialog(
            title = "删除这段对话？",
            body = "对话会从会话列表里消失，图片、视频与录音一并删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                vault.launch {
                    vault.ai.clearRoundForConversation(me.id, conversationId)
                    val media = store.mediaOf(conversationId)
                    store.deleteConversation(conversationId)
                    store.deleteMedia(media)
                }
                onBack()
            },
            onDismiss = { confirm = null },
        )
        "unarchive" -> ConfirmDialog(
            title = "解封这段对话？",
            body = "解封后它会回到会话列表，可以继续说话，新消息也会恢复正常未读规则。",
            confirmText = "解封",
            danger = false,
            onConfirm = {
                scope.launch {
                    store.unarchiveConversation(conversationId)
                    toast("已解封，可以继续说话了")
                    if (onUnarchive != null) onUnarchive() else onBack()
                }
            },
            onDismiss = { confirm = null },
        )
        "archiveDelete" -> ConfirmDialog(
            title = "彻底删除这段对话？",
            body = "这段对话、其中的图片、视频与录音都会一并删除，归档记录也不会留下，无法恢复。",
            confirmText = "彻底删除",
            onConfirm = {
                scope.launch {
                    runCatching { vault.ai.clearRoundForConversation(me.id, conversationId) }
                    val media = store.mediaOf(conversationId)
                    store.deleteConversation(conversationId)
                    store.deleteMedia(media)
                    toast("已彻底删除")
                    if (onDeleted != null) onDeleted() else onBack()
                }
            },
            onDismiss = { confirm = null },
        )
    }

    deleteSticker?.let { target ->
        ConfirmDialog(
            title = "删除这个表情？",
            body = "只会删掉这张表情图片；历史消息里用到它的地方会显示为占位，不会崩溃。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    store.deleteSticker(target.id)
                    toast("已删除这个表情")
                }
            },
            onDismiss = { deleteSticker = null },
        )
    }
}

/* ----------------------------------------------------------------------------
 * 气泡
 * ------------------------------------------------------------------------- */

/** AI 回复失败时的可点重试行：不算 AI 消息、不进上下文，只在当前会话里显示。 */
@Composable
private fun AiFailureRow(reason: String, onRetry: () -> Unit) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(q.errorContainer)
            .clickable(onClick = onRetry)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(QIcons.info, contentDescription = null, tint = q.error, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f)) {
            Text("没收到回复，点这里重试", style = QType.label, color = q.error)
            val detail = buildString {
                if (reason.isNotBlank()) {
                    append(reason)
                    append(" · ")
                }
                append("去「我 → 设置 → AI 设置」检查服务")
            }
            Text(
                detail,
                style = QType.small,
                color = q.inkSoft,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun DateChip(timestamp: Long) {
    val q = LocalQ.current
    Box(
        Modifier
            .padding(vertical = 8.dp)
            .fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            TimeText.dayLabel(timestamp, System.currentTimeMillis()),
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier
                .clip(CircleShape)
                .background(q.surface.copy(alpha = 0.9f))
                .padding(horizontal = 12.dp, vertical = 3.dp),
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: Message,
    row: com.nocturne.snow.data.ConversationRow?,
    store: MemberStore,
    player: VoicePlayer,
    stickerTick: Any? = null,
    highlighted: Boolean = false,
    canRetry: Boolean = true,
    showAttribution: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onRetry: () -> Unit,
    onOpenImage: (File) -> Unit,
    onPlayError: () -> Unit,
    onOpenVideo: (File) -> Unit = {},
    onMention: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    val fromMe = message.fromMe
    val bubbleColor = if (fromMe) q.primary else q.surfaceLow
    val textColor = if (fromMe) q.onPrimary else q.ink
    val isSticker = message.kind == Message.KIND_STICKER
    val mentionNames = remember(message.mentions) { MentionCodec.names(message.mentions) }
    val shape = RoundedCornerShape(
        topStart = if (fromMe) 18.dp else 4.dp,
        topEnd = if (fromMe) 4.dp else 18.dp,
        bottomStart = 18.dp,
        bottomEnd = 18.dp,
    )
    val highlightShape = RoundedCornerShape(14.dp)
    val highlightBg by animateColorAsState(
        if (highlighted) q.container else Color.Transparent,
        tween(if (highlighted) 180 else 560, easing = QEase.standard),
        label = "messageHighlightBg",
    )
    val highlightEdge by animateColorAsState(
        if (highlighted) q.primary else Color.Transparent,
        tween(if (highlighted) 180 else 560, easing = QEase.standard),
        label = "messageHighlightEdge",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .clip(highlightShape)
            .background(highlightBg)
            .border(1.dp, highlightEdge, highlightShape)
            .padding(vertical = 6.dp),
        horizontalArrangement = if (fromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!fromMe) {
            Avatar(
                row?.cName ?: "TA",
                row?.cTint ?: "songyan",
                32.dp,
                modifier = if (onMention != null) Modifier.mentionLongPress { onMention() } else Modifier,
                avatar = row?.cAvatar,
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start) {
            if (message.quoteText.isNotBlank()) {
                Row(
                    Modifier
                        .widthIn(max = 272.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(q.surfaceHigh)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.width(2.dp).height(16.dp).clip(CircleShape).background(q.primary))
                    Text(
                        message.quoteText,
                        style = QType.small,
                        color = q.inkSoft,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(
                Modifier
                    .widthIn(max = 272.dp)
                    .then(
                        if (isSticker) {
                            // 表情消息不套气泡底色，直接按发送方靠左 / 靠右摆放
                            Modifier
                        } else {
                            Modifier
                                .clip(shape)
                                .background(bubbleColor)
                                .then(if (!fromMe) Modifier.border(1.dp, q.lineSoft, shape) else Modifier)
                        },
                    ),
            ) {
                when (message.kind) {
                    Message.KIND_IMAGE -> ImageBody(message, store, fromMe, canRetry, onRetry, onOpenImage, onLongPress)
                    Message.KIND_VIDEO -> VideoBubble(
                        media = message.media,
                        durationMs = message.durationMs,
                        status = message.status,
                        fromMe = fromMe,
                        store = store,
                        canRetry = canRetry,
                        onRetry = onRetry,
                        onOpen = onOpenVideo,
                        onLongPress = onLongPress,
                    )
                    Message.KIND_VOICE -> VoiceBody(message, store, player, onPlayError, onLongPress)
                    Message.KIND_FILE -> FileBubble(
                        fileName = message.text,
                        media = message.media,
                        status = message.status,
                        fromMe = fromMe,
                        store = store,
                        canRetry = canRetry,
                        onRetry = onRetry,
                        onLongPress = onLongPress,
                    )
                    Message.KIND_STICKER -> Box(
                        Modifier.then(
                            if (onLongPress != null) {
                                Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                            } else {
                                Modifier
                            },
                        ),
                    ) {
                        StickerBubbleArt(
                            text = message.text,
                            media = message.media,
                            store = store,
                            tick = stickerTick,
                        )
                    }
                    else -> {
                        val mentionColor = if (fromMe) q.onPrimary else q.primary
                        Box(
                            Modifier
                                .then(
                                    if (onLongPress != null) {
                                        Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                        ) {
                            Text(
                                mentionAnnotated(message.text, mentionNames, mentionColor),
                                style = QType.body,
                                color = textColor,
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(TimeText.clock(message.createdAt), style = QType.monoSmall, color = q.inkFaint)
                if (fromMe) {
                    when (message.status) {
                        Message.STATUS_SENDING -> CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            color = q.primary,
                            strokeWidth = 1.5.dp,
                        )
                        Message.STATUS_FAILED -> Text("没发出去", style = QType.monoSmall, color = q.error)
                        else -> Icon(QIcons.check, contentDescription = "已发出", tint = q.inkFaint, modifier = Modifier.size(12.dp))
                    }
                } else if (message.status == Message.STATUS_FAILED) {
                    Text("没发出去", style = QType.monoSmall, color = q.error)
                }
            }
            if (showAttribution && message.actorName.isNotBlank()) {
                AttributionLine(message.actorName)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ImageBody(
    message: Message,
    store: MemberStore,
    fromMe: Boolean,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onOpenImage: (File) -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    val file = message.media?.let { store.mediaFile(it) }
    val bitmap by rememberBitmap(file)
    val bmp = bitmap
    if (bmp != null) {
        val ratio = bmp.height.toFloat() / bmp.width
        val height = (236f * ratio).coerceIn(96f, 320f)
        val width = if (236f * ratio > 320f) 320f / ratio else 236f
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "图片消息",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(width.dp, height.dp)
                .then(
                    if (onLongPress != null) {
                        Modifier.combinedClickable(onClick = { file?.let(onOpenImage) }, onLongClick = onLongPress)
                    } else {
                        Modifier.clickable { file?.let(onOpenImage) }
                    },
                ),
        )
    } else {
        Box(
            Modifier
                .size(200.dp, 140.dp)
                .then(
                    if (onLongPress != null) {
                        Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when (message.status) {
                Message.STATUS_FAILED -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这张图片没有发出去", style = QType.small, color = if (fromMe) q.onPrimary else q.inkSoft)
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
                else -> CircularProgressIndicator(modifier = Modifier.size(18.dp), color = if (fromMe) q.onPrimary else q.primary, strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun VoiceBody(
    message: Message,
    store: MemberStore,
    player: VoicePlayer,
    onPlayError: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    VoiceContent(
        messageId = message.id,
        durationMs = message.durationMs,
        media = message.media,
        store = store,
        player = player,
        fromMe = message.fromMe,
        onPlayError = onPlayError,
        onLongPress = onLongPress,
    )
}

/**
 * 私聊与群聊共用的语音条：点击播放 / 暂停（同一时刻只播一条），
 * 播放中波形按进度着色，并显示总时长与已播进度。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun VoiceContent(
    messageId: Long,
    durationMs: Int,
    media: String?,
    store: MemberStore,
    player: VoicePlayer,
    fromMe: Boolean,
    onPlayError: () -> Unit,
    onLongPress: (() -> Unit)? = null,
) {
    val q = LocalQ.current
    val playingId by player.playingId.collectAsStateWithLifecycle()
    val progress by player.progress.collectAsStateWithLifecycle()
    val playing = playingId == messageId
    val seconds = VoicePlayer.seconds(durationMs).coerceAtLeast(1)
    val file = media?.let { store.mediaFile(it) }
    val play = {
        if (file == null || !file.exists()) {
            onPlayError()
        } else {
            try {
                player.toggle(messageId, file)
            } catch (e: IllegalStateException) {
                onPlayError()
            }
        }
    }
    Row(
        Modifier
            .then(
                if (onLongPress != null) {
                    Modifier.combinedClickable(onClick = play, onLongClick = onLongPress)
                } else {
                    Modifier.clickable(onClick = play)
                },
            )
            .heightIn(min = 44.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val accent = if (fromMe) q.onPrimary else q.primary
        val dim = if (fromMe) q.onPrimary.copy(alpha = 0.45f) else q.inkFaint
        Icon(
            if (playing) QIcons.pause else QIcons.play,
            contentDescription = if (playing) "暂停语音" else "播放语音",
            tint = accent,
            modifier = Modifier.size(20.dp),
        )
        VoiceBars(
            count = seconds.coerceIn(3, 16),
            seed = messageId,
            played = if (playing) progress else null,
            color = accent,
            dim = dim,
        )
        val playedSeconds = (progress * seconds).toInt().coerceIn(0, seconds)
        Text(
            if (playing) "${playedSeconds}″ / ${seconds}″" else "${seconds}″",
            style = QType.mono.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
            color = if (fromMe) q.onPrimary.copy(alpha = 0.8f) else q.inkSoft,
            maxLines = 1,
        )
    }
}

@Composable
internal fun VoiceBars(count: Int, seed: Long, played: Float?, color: Color, dim: Color) {
    Canvas(Modifier.size(width = (count * 5).dp, height = 18.dp)) {
        val barWidth = 2.dp.toPx()
        val gap = 3.dp.toPx()
        repeat(count) { index ->
            val step = ((seed * 31 + index * 17) % 5).toInt()
            val barHeight = (7 + step * 3).dp.toPx()
            val left = index * (barWidth + gap)
            val top = (size.height - barHeight) / 2f
            val lit = played == null || (index.toFloat() / count) <= played
            drawRoundRect(
                color = if (lit) color else dim,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
internal fun RecordingBubble(level: Float, elapsedMs: Int, cancel: Boolean) {
    val q = LocalQ.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tint = if (cancel) q.error else q.bg
        Box(
            Modifier
                .size(132.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(if (cancel) q.errorContainer else q.ink)
                .border(1.5.dp, if (cancel) q.error else Color.Transparent, RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    color = tint.copy(alpha = if (cancel) 0.12f else 0.26f),
                    radius = (30f + level * 20f).dp.toPx(),
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "%02d″".format(elapsedMs / 1000),
                    style = QType.mono.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = tint,
                )
                // 实时电平波形：随麦克风音量与时间起伏
                Canvas(Modifier.size(width = 56.dp, height = 16.dp)) {
                    val bars = 9
                    val barWidth = 2.5.dp.toPx()
                    val gap = 2.5.dp.toPx()
                    val phase = elapsedMs / 70f
                    repeat(bars) { index ->
                        val wave = ((kotlin.math.sin((phase + index * 1.35f).toDouble()) + 1.0) / 2.0).toFloat()
                        val barHeight = (2f + level * (4f + 10f * wave)).dp.toPx().coerceAtMost(size.height)
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(index * (barWidth + gap), (size.height - barHeight) / 2f),
                            size = Size(barWidth, barHeight),
                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                        )
                    }
                }
            }
        }
        Row(
            Modifier.padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                if (cancel) QIcons.close else QIcons.arrowUp,
                contentDescription = null,
                tint = if (cancel) q.error else q.inkFaint,
                modifier = Modifier.size(14.dp),
            )
            Text(
                if (cancel) "松开手指，取消这段语音" else "松开发送 · 上滑取消",
                style = QType.small,
                color = if (cancel) q.error else q.inkSoft,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun ImageViewer(file: File, onClose: () -> Unit) {
    val bitmap by rememberBitmap(file)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xF20B1110))
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "查看图片",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
