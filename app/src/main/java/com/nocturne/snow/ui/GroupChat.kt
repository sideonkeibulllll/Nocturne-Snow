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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.Group
import com.nocturne.snow.data.GroupEssence
import com.nocturne.snow.data.GroupMessage
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.MentionCodec
import com.nocturne.snow.data.MentionRules
import com.nocturne.snow.data.Message
import com.nocturne.snow.data.NotificationHelper
import com.nocturne.snow.data.Sticker
import com.nocturne.snow.data.Vault
import com.nocturne.snow.media.VoicePlayer
import com.nocturne.snow.media.VoiceRecorder
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/* ----------------------------------------------------------------------------
 * 建群面板
 * ------------------------------------------------------------------------- */

@Composable
fun GroupCreateSheet(
    store: MemberStore,
    onDismiss: () -> Unit,
    busy: Boolean,
    onCreate: (name: String, tint: String, contactIds: List<Long>) -> Unit,
) {
    val q = LocalQ.current
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    var name by remember { mutableStateOf("") }
    var tint by remember { mutableStateOf("qinglan") }
    var picked by remember { mutableStateOf(setOf<Long>()) }

    QSheet(
        onDismiss = onDismiss,
        title = "新建群聊",
        subtitle = "从通讯录里挑几位，围在一处说话。",
    ) {
        Label("群名")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "给这个群起个名字")
        Label("群头像色")
        SwatchRow(tint) { tint = it }
        Label("选成员（至少 1 位）")
        if (contacts.isEmpty()) {
            Text("通讯录里还没有联系人，先去添加一位吧。", style = QType.small, color = q.inkFaint)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                contacts.forEach { contact ->
                    val on = contact.id in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                picked = if (on) picked - contact.id else picked + contact.id
                            }
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(contact.name, contact.tint, 36.dp, avatar = contact.avatar)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            contact.name,
                            style = QType.sub,
                            color = q.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (on) q.primary else q.surfaceLow)
                                .border(1.dp, if (on) q.primary else q.line, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Icon(QIcons.check, contentDescription = "已选", tint = q.onPrimary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        QButton(
            "建群",
            { onCreate(name, tint, picked.toList()) },
            variant = BtnVariant.Filled,
            modifier = Modifier.fillMaxWidth(),
            enabled = name.isNotBlank() && picked.isNotEmpty() && !busy,
        )
    }
}

/* ----------------------------------------------------------------------------
 * 群聊天页
 * ------------------------------------------------------------------------- */

/**
 * 群聊天页。readOnly = true 时是封存档案的只读查看：没有输入栏、不能重发、不占键盘高度，
 * 底部换成「解封」与「彻底删除」两个明确操作。
 */
@Composable
fun GroupChatScreen(
    vault: Vault,
    me: Member,
    store: MemberStore,
    groupId: Long,
    onBack: () -> Unit,
    readOnly: Boolean = false,
    onUnarchive: (() -> Unit)? = null,
    onDeleted: (() -> Unit)? = null,
    /** 从搜索结果跳进来时要定位并短暂高亮的那条群消息；null 表示默认停在最新消息。 */
    highlightMessageId: Long? = null,
    /** 定位完成（或目标已不存在）后回调，由外层清空待高亮状态，避免重复高亮。 */
    onHighlightConsumed: () -> Unit = {},
    /** 从请离投票流程进入时自动打开群事项面板。 */
    openPolls: Boolean = false,
    /** 自动打开事项面板后回调，由外层清空待打开状态，避免再次进入时重复打开。 */
    onOpenPollsConsumed: () -> Unit = {},
    /** 短按群成员头像进入联系人资料。 */
    onOpenProfile: (Long) -> Unit = {},
) {
    val q = LocalQ.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val toast = LocalToast.current

    val group by store.observeGroup(groupId).collectAsStateWithLifecycle(initialValue = null)
    val members by store.observeGroupMembers(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val messages by store.observeGroupMessages(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val contactMap = remember(contacts) { contacts.associateBy { it.id } }
    // 群成员里联系人仍指向某位成员、但这位成员已经被请离：显示为「已离开」，发送仍不影响其他人
    val vaultMembers by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    val aiMemberIds = remember(vaultMembers) { vaultMembers.filter { it.isAi }.map { it.id }.toSet() }
    val departedIds = remember(members, vaultMembers) {
        if (vaultMembers.isEmpty()) {
            emptySet()
        } else {
            members.filter { it.memberId != null && vaultMembers.none { m -> m.id == it.memberId } }
                .map { it.id }
                .toSet()
        }
    }
    // 群事项投票：只观察这位成员自己的库，未定案数量直接来自真实投票数据
    val polls by store.observeGroupPolls(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val openPollCount = polls.count { !it.poll.closed }

    var input by rememberSaveable(groupId, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val text = input.text
    var lastCursor by remember(groupId) { mutableStateOf<Int?>(null) }
    var inputFocused by remember { mutableStateOf(false) }
    // 进入群聊时抓到的未读 @我（本次停留期间保留悬浮条，直到点击或离开）
    var mentionBanner by remember(groupId) { mutableStateOf<List<Long>?>(null) }
    var speakerId by rememberSaveable(groupId) { mutableStateOf<Long?>(null) }
    var speakerSheet by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var pollsOpen by remember(groupId) { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(false) }
    var stickerOpen by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    var cancelArmed by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<File?>(null) }
    var videoPlayer by remember { mutableStateOf<File?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var deleteSticker by remember { mutableStateOf<Sticker?>(null) }
    // 搜索跳转过来的短暂高亮：只影响这一条群消息的强调色，不改变其他行为
    var highlightedId by remember(groupId) { mutableStateOf<Long?>(null) }
    // 长按消息菜单 / 引用 / 转发 / 群精华
    val showAttribution by vault.showAttribution.collectAsStateWithLifecycle()
    val adminIds by store.observeGroupAdminIds(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val essences by store.observeGroupEssence(groupId).collectAsStateWithLifecycle(initialValue = emptyList())
    val essenceSyncIds = remember(essences) { essences.map { it.syncId }.toSet() }
    val isGroupAdmin = group?.let { g ->
        if (g.isDefault || g.syncKey == Group.DEFAULT_SYNC_KEY) me.isAdmin else me.id in adminIds
    } ?: false
    var essenceOpen by remember(groupId) { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<GroupMessage?>(null) }
    var quoteTarget by remember { mutableStateOf<String?>(null) }
    var forwardTarget by remember { mutableStateOf<GroupMessage?>(null) }

    val stickers by store.observeStickers().collectAsStateWithLifecycle(initialValue = emptyList())
    val player = remember { VoicePlayer(context, scope) { toast("这条语音放不出来") } }
    val recorder = remember { VoiceRecorder(context, scope) }
    val level by recorder.level.collectAsStateWithLifecycle()
    val elapsed by recorder.elapsedMs.collectAsStateWithLifecycle()

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    // 发言人被移出群聊后自动回到「我」
    val speakerValid = speakerId == null || members.any { it.id == speakerId }
    LaunchedEffect(speakerValid) { if (!speakerValid) speakerId = null }
    val speaker = if (speakerValid) speakerId else null
    val speakerState = rememberUpdatedState(speaker)

    // 进入群聊（以及停留在群里收到新消息）时把未读清零；只读档案页同样清零
    LaunchedEffect(groupId, readOnly, messages.size) {
        store.markGroupRead(groupId)
    }

    // 进入群聊（非只读）：先记下未读 @我 用于本次悬浮条，再把它们标记为已读（列表标记随之清除）
    LaunchedEffect(groupId, readOnly, me.id) {
        if (readOnly) {
            mentionBanner = null
            return@LaunchedEffect
        }
        val unread = runCatching { store.unreadMentions(groupId) }.getOrDefault(emptyList())
        if (unread.isNotEmpty()) {
            mentionBanner = unread.map { it.id }
            runCatching { store.markGroupMentionsRead(groupId) }
        } else {
            mentionBanner = null
        }
    }

    // 打开群聊时清掉这个群给当前成员留下的被@提醒通知
    val groupSyncKey = group?.syncKey.orEmpty()
    LaunchedEffect(groupId, readOnly, me.id, groupSyncKey, group != null) {
        if (!readOnly && group != null) {
            runCatching {
                NotificationHelper.cancelMention(context, NotificationHelper.mentionTag(me.id, groupSyncKey, groupId))
            }
        }
    }

    // 从「请离投票」流程进入：自动打开事项面板（只读档案页不打开）
    LaunchedEffect(groupId, openPolls) {
        if (openPolls) {
            if (!readOnly) pollsOpen = true
            onOpenPollsConsumed()
        }
    }

    DisposableEffect(groupId) {
        onDispose {
            player.stop()
            recorder.cancel()
        }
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
                    vault.sendGroupVideo(groupId, speakerState.value, uri, quoteText = quoted)
                } else {
                    vault.sendGroupImage(groupId, speakerState.value, uri, quoteText = quoted)
                }
                if (ok) quoteTarget = null
                if (!ok) {
                    toast(if (isVideo) "这个视频没有发出去，点气泡上的「重发」再试一次" else "这张图片没有发出去，点气泡上的「重发」再试一次")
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
                val ok = vault.sendGroupFile(groupId, speakerState.value, uri, name, quoteText = quoteTarget.orEmpty())
                if (ok) quoteTarget = null
                if (!ok) toast("这个文件没有发出去，点气泡上的重发再试一次")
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
            val result = vault.sendGroup(groupId, asContact, Content.Sticker(builtinId = builtinId, file = file), quoteText = quoted)
            if (result.isSuccess) quoteTarget = null
            if (result.isFailure) toast("表情没有发出去，再试一次")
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
            val result = vault.sendGroup(groupId, asContact, Content.Text(toSend), quoteText = quoted)
            if (result.isFailure) {
                input = TextFieldValue(toSend, selection = TextRange(toSend.length))
                lastCursor = toSend.length
                toast("没有发出去，再试一次")
            }
        }
    }

    // 群聊 @：候选条列出群内除自己外的成员；输入框与气泡按已知名字高亮
    val mentionCandidateNames = remember(members, departedIds) {
        members.filter { it.id !in departedIds }
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    val mentionHighlightNames = remember(mentionCandidateNames, messages, me.name) {
        val names = mutableListOf<String>()
        names += mentionCandidateNames
        messages.filter { it.senderContactId == GroupMessage.EXTERNAL_SENDER && it.senderName.isNotBlank() }
            .forEach { names += it.senderName.trim() }
        if (me.name.isNotBlank()) names += me.name.trim()
        names.filter { it.isNotEmpty() }.distinct()
    }
    val mentionTransformation = remember(mentionHighlightNames, q.primary) {
        VisualTransformation { textValue ->
            val ranges = MentionRules.findMentionRanges(textValue.text, mentionHighlightNames)
            if (ranges.isEmpty()) {
                TransformedText(textValue, OffsetMapping.Identity)
            } else {
                TransformedText(
                    mentionAnnotated(textValue.text, mentionHighlightNames, q.primary),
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
    val mentionCandidates = remember(mentionQuery, mentionCandidateNames) {
        if (mentionQuery == null) {
            emptyList()
        } else {
            MentionRules.filterCandidates(mentionCandidateNames, mentionQuery.query)
        }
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
            val sent = vault.sendGroup(groupId, asContact, Content.Voice(result.file, result.durationMs), quoteText = quoted)
            if (sent.isSuccess) quoteTarget = null
            if (sent.isFailure) toast("这段语音没有发出去")
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            if (holding && recorder.reachedLimit) finishTalk(false)
            delay(60)
        }
    }

    val cancelThreshold = with(density) { 72.dp.toPx() }
    val listState = rememberLazyListState()

    // 从搜索结果定位到目标群消息：等消息加载后算出它在倒序列表里的 index 并滚过去；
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

    // 点「有人@我」悬浮条：跳到最早一条未读 @我 并短暂高亮
    fun jumpToMention(id: Long) {
        scope.launch {
            val index = messages.asReversed().indexOfFirst { it.id == id }
            if (index >= 0) {
                listState.scrollToItem(index)
                highlightedId = id
            }
        }
    }

    val currentSpeaker = speaker?.let { contactMap[it] }
    val speakerName = currentSpeaker?.name ?: me.name
    val speakerTint = currentSpeaker?.tint ?: me.tint
    val speakerAvatar = currentSpeaker?.avatar ?: me.avatar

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
                Row(
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(enabled = !readOnly) { manage = true }
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(group?.name ?: "群", group?.tint ?: "qinglan", 36.dp)
                    Column {
                        Text(
                            group?.name ?: "",
                            style = QType.sub,
                            color = q.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (readOnly) {
                            QTag("已封存 · 只读", modifier = Modifier.padding(top = 2.dp))
                        } else {
                            Text(
                                "${members.size + 1} 位成员 · 点这里管理",
                                style = QType.small,
                                color = q.inkFaint,
                            )
                        }
                    }
                }
                if (!readOnly) {
                    // 群精华入口：与群投票图标并排
                    QIconButton(QIcons.star, { essenceOpen = true }, contentDescription = "群精华")
                    // 群事项投票入口：有未定案投票时在图标右上角显示真实数量
                    Box {
                        QIconButton(QIcons.poll, { pollsOpen = true }, contentDescription = "群事项投票")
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
                    QIconButton(QIcons.more, { manage = true }, contentDescription = "群管理")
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
                        val showHeader = !message.fromMe && (newDay || previous?.senderKey() != message.senderKey())
                        Column {
                            if (newDay) DateChip(message.createdAt)
                            val senderContact = message.senderContactId?.let { contactMap[it] }
                            val canMentionSender = !readOnly && !message.fromMe &&
                                !(senderContact != null && senderContact.id in departedIds) &&
                                (senderContact?.name ?: message.senderName).isNotBlank()
                            GroupBubble(
                                message = message,
                                sender = senderContact,
                                showHeader = showHeader,
                                store = store,
                                player = player,
                                stickerTick = stickers,
                                highlighted = message.id == highlightedId,
                                canRetry = !readOnly,
                                showAttribution = showAttribution,
                                onLongPress = { if (!readOnly) actionTarget = message },
                                onOpenProfile = senderContact?.let { c -> { onOpenProfile(c.id) } },
                                onRetry = {
                                    scope.launch {
                                        val ok = when (message.kind) {
                                            Message.KIND_FILE -> vault.retryGroupFile(message.id)
                                            Message.KIND_VIDEO -> vault.retryGroupVideo(message.id)
                                            else -> vault.retryGroupImage(message.id)
                                        }
                                        if (!ok) toast("还是没有发出去")
                                    }
                                },
                                onOpenImage = { viewer = it },
                                onOpenVideo = { videoPlayer = it },
                                onPlayError = { toast("这条语音放不出来") },
                                onMention = if (canMentionSender) {
                                    { name -> insertMention(name) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
                if (holding) {
                    RecordingBubble(level = level, elapsedMs = elapsed, cancel = cancelArmed)
                }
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
                mentionBanner?.takeIf { it.isNotEmpty() }?.let { ids ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(q.soft)
                            .clickable {
                                val target = ids.first()
                                mentionBanner = null
                                jumpToMention(target)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(q.primary))
                        Text(
                            "有人@我（${ids.size}）",
                            style = QType.label,
                            color = q.primary,
                            modifier = Modifier.weight(1f),
                        )
                        Text("查看", style = QType.small, color = q.primary)
                    }
                }
                quoteTarget?.let { quoted ->
                    QuoteBar(text = quoted, onCancel = { quoteTarget = null })
                }
                AnimatedVisibility(visible = speaker != null) {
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
                        Text("正在替 $speakerName 说话", style = QType.small, color = q.onContainer)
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
                    // 发言人：我 或 群内任一成员
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { speakerSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (speaker != null) {
                            Avatar(speakerName, speakerTint, 32.dp, avatar = speakerAvatar)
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
                                .pointerInput(groupId) {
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
                            placeholder = if (speaker != null) "以 $speakerName 的身份说话…" else "说点什么…",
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

        // 群事项投票面板（只读档案页不提供）
        if (pollsOpen && !readOnly) {
            GroupPollsPanel(
                me = me,
                vault = vault,
                store = store,
                groupId = groupId,
                groupName = group?.name ?: "",
                onDismiss = { pollsOpen = false },
            )
        }

        // 群精华展示页（全屏盖在群聊上）
        if (essenceOpen && !readOnly) {
            GroupEssencePage(
                groupName = group?.name ?: "",
                store = store,
                essences = essences,
                isAdmin = isGroupAdmin,
                onBack = { essenceOpen = false },
                onRemove = { essence ->
                    scope.launch {
                        val ok = vault.removeGroupEssence(groupId, essence.id)
                        toast(if (ok) "已移出精华" else "移出失败：只有群管理员可以操作")
                    }
                },
            )
        }

        /* ---------------- 长按消息菜单 ---------------- */
        actionTarget?.let { target ->
        val canEssence = !readOnly && isGroupAdmin && target.status == Message.STATUS_SENT &&
            target.syncId !in essenceSyncIds
        MessageActionSheet(
            preview = messagePreviewText(target.kind, target.text, target.durationMs),
            canCopy = target.kind == Message.KIND_TEXT,
            canRecall = !readOnly && canRecallNow(target.fromMe, target.actorMemberId, me.id, target.createdAt),
            canEssence = canEssence,
            onCopy = {
                copyTextToClipboard(context, target.text)
                actionTarget = null
                toast("已复制")
            },
            onQuote = {
                quoteTarget = quoteOfGroup(target)
                actionTarget = null
            },
            onForward = {
                forwardTarget = target
                actionTarget = null
            },
            onEssence = {
                actionTarget = null
                scope.launch {
                    val ok = vault.addGroupEssence(groupId, target.id)
                    toast(if (ok) "已加入群精华" else "没能加精华：只有群管理员可以操作")
                }
            },
            onRecall = {
                actionTarget = null
                scope.launch {
                    val ok = vault.recallGroupMessage(target.id)
                    toast(if (ok) "已撤回" else "撤不回了：只能撤回自己账号 5 分钟内发出的消息")
                }
            },
            onDismiss = { actionTarget = null },
        )
    }

    forwardTarget?.let { target ->
        ForwardPickSheet(
            vault = vault,
            member = me,
            store = store,
            excludeGroupId = groupId,
            onDismiss = { forwardTarget = null },
            onPick = { toGroup, id, name ->
                forwardTarget = null
                scope.launch {
                    val ok = vault.forwardGroupMessage(target.id, toGroup, id)
                    toast(if (ok) "已转发给「$name」" else "转发失败，再试一次")
                }
            },
        )
        }
    }

    /* ---------------- 发言人选择 ---------------- */
    if (speakerSheet) {
        QSheet(
            onDismiss = { speakerSheet = false },
            title = "以谁的身份说话",
            subtitle = "群聊里的每一句话，都可以替群内任意一位成员说出口。",
        ) {
            SpeakerRow(me.name, me.tint, "我", selected = speaker == null, avatar = me.avatar) {
                speakerId = null
                speakerSheet = false
            }
            members.forEach { contact ->
                SpeakerRow(
                    contact.name,
                    contact.tint,
                    when {
                        contact.id in departedIds -> "已离开的成员"
                        contact.memberId?.let { it in aiMemberIds } == true -> "AI 成员"
                        else -> "群成员"
                    },
                    selected = speaker == contact.id,
                    avatar = contact.avatar,
                ) {
                    speakerId = contact.id
                    speakerSheet = false
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    /* ---------------- 群管理 ---------------- */
    if (manage) {
        val g = group
        if (g != null) {
            GroupManageSheet(
                vault = vault,
                me = me,
                group = g,
                members = members,
                contacts = contacts,
                departedIds = departedIds,
                adminIds = adminIds,
                isGroupAdmin = isGroupAdmin,
                onDismiss = { manage = false },
                onClear = {
                    manage = false
                    confirm = "clear"
                },
                onDelete = {
                    manage = false
                    confirm = "delete"
                },
            )
        }
    }

    when (confirm) {
        "clear" -> ConfirmDialog(
            title = "清空群聊记录？",
            body = "这个群里的图片与录音会一起删除，群聊本身和成员都保留。",
            confirmText = "清空",
            onConfirm = {
                vault.launch {
                    val media = store.groupMediaOf(groupId)
                    store.clearGroupMessages(groupId)
                    store.deleteMedia(media)
                }
            },
            onDismiss = { confirm = null },
        )
        "delete" -> ConfirmDialog(
            title = "删除群聊「${group?.name ?: ""}」？",
            body = "群聊、其中的消息、图片与录音都会一并删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                vault.launch {
                    val ok = runCatching { vault.deleteGroupSynced(groupId) }.getOrDefault(false)
                    withContext(Dispatchers.Main) {
                        if (ok) {
                            onBack()
                        } else {
                            toast("全员群包含所有成员，不能删除")
                        }
                    }
                }
            },
            onDismiss = { confirm = null },
        )
        "unarchive" -> ConfirmDialog(
            title = "解封群聊「${group?.name ?: ""}」？",
            body = "解封后这个群聊会回到会话列表，可以继续在群里说话。",
            confirmText = "解封",
            danger = false,
            onConfirm = {
                scope.launch {
                    store.unarchiveGroup(groupId)
                    toast("已解封，可以继续说话了")
                    if (onUnarchive != null) onUnarchive() else onBack()
                }
            },
            onDismiss = { confirm = null },
        )
        "archiveDelete" -> ConfirmDialog(
            title = "彻底删除群聊「${group?.name ?: ""}」？",
            body = "群聊、其中的消息、图片与录音都会一并删除，归档记录也不会留下，无法恢复。",
            confirmText = "彻底删除",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.deleteGroupSynced(groupId) }.getOrDefault(false)
                    if (ok) {
                        toast("已彻底删除")
                        if (onDeleted != null) onDeleted() else onBack()
                    } else {
                        toast("全员群包含所有成员，不能删除")
                    }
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

@Composable
private fun SpeakerRow(
    name: String,
    tint: String,
    role: String,
    selected: Boolean,
    avatar: String = "",
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(name, tint, 40.dp, avatar = avatar)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = QType.sub, color = q.ink, maxLines = 1)
            Text(role, style = QType.small, color = q.inkFaint, maxLines = 1)
        }
        if (selected) {
            Icon(QIcons.check, contentDescription = "当前发言人", tint = q.primary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun GroupManageSheet(
    vault: Vault,
    me: Member,
    group: Group,
    members: List<Contact>,
    contacts: List<Contact>,
    departedIds: Set<Long>,
    adminIds: List<Long>,
    isGroupAdmin: Boolean,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val vaultMembers by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    val aiMemberIds = remember(vaultMembers) { vaultMembers.filter { it.isAi }.map { it.id }.toSet() }
    var name by remember(group.id) { mutableStateOf(group.name) }
    val memberIds = remember(members) { members.map { it.id }.toSet() }
    val candidates = contacts.filter { it.id !in memberIds }
    val isDefault = group.isDefault || group.syncKey == Group.DEFAULT_SYNC_KEY
    // 全员群的管理员沿用应用管理员；普通群看 group_admins 表里与当前世界同步过来的成员 id
    val adminSet: Set<Long> = if (isDefault) {
        remember(vaultMembers) { vaultMembers.filter { it.isAdmin }.map { it.id }.toSet() }
    } else {
        remember(adminIds) { adminIds.toSet() }
    }
    // 可以担任群管理员的同住成员：自己 + 群内还健在的成员联系人（普通联系人不能当管理员）
    val roleRows = remember(me.id, members, departedIds, vaultMembers) {
        val rows = mutableListOf<GroupRoleRow>()
        rows += GroupRoleRow(me.id, me.name, me.tint, me.avatar)
        members.forEach { c ->
            val mid = c.memberId ?: return@forEach
            if (c.id in departedIds) return@forEach
            if (vaultMembers.none { it.id == mid }) return@forEach
            rows += GroupRoleRow(mid, c.name, c.tint, c.avatar)
        }
        rows
    }

    QSheet(
        onDismiss = onDismiss,
        title = "群管理",
        subtitle = "${group.name} · ${members.size + 1} 位成员",
    ) {
        Label("群名")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QField(name, { name = it }, Modifier.weight(1f), placeholder = "群名")
            QButton(
                "保存",
                {
                    val trimmed = name.trim()
                    if (trimmed.isBlank()) {
                        toast("群名不能为空")
                    } else {
                        vault.launch {
                            val ok = runCatching { vault.updateGroupSynced(group.copy(name = trimmed)) }.getOrDefault(false)
                            withContext(Dispatchers.Main) {
                                if (ok) toast("群名已改好") else toast("群名没有保存成功")
                            }
                        }
                    }
                },
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                enabled = name.isNotBlank() && name.trim() != group.name,
            )
        }
        Label("群头像色")
        SwatchRow(group.tint) { id ->
            vault.launch { runCatching { vault.updateGroupSynced(group.copy(tint = id)) } }
        }
        Label("群成员 · ${members.size + 1} 人")
        // 群成员数包含自己：最上方固定一行当前成员，无移除按钮
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(me.name, me.tint, 32.dp, avatar = me.avatar)
            Spacer(Modifier.width(12.dp))
            Text(
                me.name,
                style = QType.sub,
                color = q.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (me.isAi) {
                QTag("AI")
                Spacer(Modifier.width(6.dp))
            }
            QTag(if (me.id in adminSet) "管理员" else "普通成员", color = if (me.id in adminSet) q.primary else q.inkSoft)
            Spacer(Modifier.width(6.dp))
            QTag("我")
        }
        if (members.isEmpty()) {
            Text("群里暂时没有其他成员。", style = QType.small, color = q.inkFaint)
        }
        members.forEach { contact ->
            val departed = contact.id in departedIds
            val roleAdmin = contact.memberId != null && contact.memberId in adminSet
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(contact.name, contact.tint, 32.dp, avatar = contact.avatar)
                Spacer(Modifier.width(12.dp))
                Text(
                    contact.name,
                    style = QType.sub,
                    color = q.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (contact.memberId?.let { it in aiMemberIds } == true) {
                    QTag("AI")
                    Spacer(Modifier.width(6.dp))
                }
                if (departed) {
                    QTag("已离开", color = q.inkFaint)
                    Spacer(Modifier.width(6.dp))
                } else {
                    QTag(if (roleAdmin) "管理员" else "普通成员", color = if (roleAdmin) q.primary else q.inkSoft)
                    Spacer(Modifier.width(6.dp))
                }
                // 仅群管理员可以移出成员
                if (!isDefault && isGroupAdmin && !departed) {
                    QIconButton(
                        QIcons.close,
                        {
                            vault.launch {
                                val ok = runCatching { vault.removeGroupMemberSynced(group.id, contact.id) }.getOrDefault(false)
                                withContext(Dispatchers.Main) {
                                    if (!ok) toast("移出失败：只有群管理员可以移出成员")
                                }
                            }
                        },
                        contentDescription = "把${contact.name}移出群聊",
                        size = 36.dp,
                        iconSize = 16.dp,
                        tint = q.error,
                    )
                }
            }
        }
        if (!isDefault && candidates.isNotEmpty()) {
            Label("添加成员")
            candidates.forEach { contact ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(contact.name, contact.tint, 32.dp, avatar = contact.avatar)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        contact.name,
                        style = QType.sub,
                        color = q.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (contact.memberId?.let { it in aiMemberIds } == true) {
                        QTag("AI")
                        Spacer(Modifier.width(6.dp))
                    }
                    QIconButton(
                        QIcons.plus,
                        { vault.launch { vault.addGroupMembersSynced(group.id, listOf(contact.id)) } },
                        contentDescription = "把${contact.name}拉进群聊",
                        size = 36.dp,
                        iconSize = 16.dp,
                        tint = q.primary,
                    )
                }
            }
        }
        Label("群权限")
        if (isDefault) {
            Text(
                "全员群的管理员沿用应用管理员，在设置页「账号安全」里调整。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else if (isGroupAdmin) {
            Text(
                "你是群管理员，可以开关管理员身份；至少要保留一位管理员。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
            )
            roleRows.forEach { row ->
                val admin = row.memberId in adminSet
                SwitchRow(
                    title = row.name + if (row.memberId == me.id) "（我）" else "",
                    desc = if (admin) "管理员" else "普通成员",
                    checked = admin,
                ) { next ->
                    vault.launch {
                        val ok = runCatching { vault.setGroupAdminSynced(group.id, row.memberId, next) }.getOrDefault(false)
                        withContext(Dispatchers.Main) {
                            if (!ok) toast(if (next) "只有群管理员可以任命管理员" else "至少要保留一位群管理员")
                        }
                    }
                }
            }
        } else {
            Text(
                "只有群管理员可以移出成员、任命或取消管理员。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
            )
            roleRows.forEach { row ->
                val admin = row.memberId in adminSet
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(row.name, row.tint, 28.dp, avatar = row.avatar)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        row.name + if (row.memberId == me.id) "（我）" else "",
                        style = QType.sub,
                        color = q.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    QTag(if (admin) "管理员" else "普通成员", color = if (admin) q.primary else q.inkSoft)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        QButton("清空聊天记录", onClear, variant = BtnVariant.Tonal, modifier = Modifier.fillMaxWidth())
        if (!isDefault) {
            Spacer(Modifier.height(8.dp))
            QButton("删除群聊", onDelete, variant = BtnVariant.Outlined, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(16.dp))
    }
}

private data class GroupRoleRow(
    val memberId: Long,
    val name: String,
    val tint: String,
    val avatar: String,
)

/* ----------------------------------------------------------------------------
 * 群聊气泡
 * ------------------------------------------------------------------------- */

/** 群消息发送人标识：连续消息据此判断是否省略头像与名字（外部联系人按快照区分）。 */
private fun GroupMessage.senderKey(): String? = when {
    fromMe -> null
    senderContactId == GroupMessage.EXTERNAL_SENDER -> "ext:$senderName:$senderTint"
    else -> "c:$senderContactId"
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GroupBubble(
    message: GroupMessage,
    sender: Contact?,
    showHeader: Boolean,
    store: MemberStore,
    player: VoicePlayer,
    stickerTick: Any? = null,
    highlighted: Boolean = false,
    canRetry: Boolean = true,
    showAttribution: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onOpenProfile: (() -> Unit)? = null,
    onRetry: () -> Unit,
    onOpenImage: (File) -> Unit,
    onPlayError: () -> Unit,
    onOpenVideo: (File) -> Unit = {},
    onMention: ((String) -> Unit)? = null,
) {
    val q = LocalQ.current
    val fromMe = message.fromMe
    // 发送人解析：联系人命中用当前资料；未命中（含跨成员镜像的外部联系人哨兵）用快照；否则「已离开的成员」
    val name = sender?.name ?: message.senderName.ifBlank { "已离开的成员" }
    val tint = sender?.tint ?: message.senderTint.ifBlank { "songyan" }
    // 发送人头像：命中通讯录联系人用其自定义头像；外部/已离开成员只有名字与色快照，回退首字
    val avatar = sender?.avatar.orEmpty()
    val mentionNames = remember(message.mentions) { MentionCodec.names(message.mentions) }
    val bubbleColor = if (fromMe) q.primary else q.surfaceLow
    val textColor = if (fromMe) q.onPrimary else q.ink
    val isSticker = message.kind == Message.KIND_STICKER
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
        label = "groupMessageHighlightBg",
    )
    val highlightEdge by animateColorAsState(
        if (highlighted) q.primary else Color.Transparent,
        tween(if (highlighted) 180 else 560, easing = QEase.standard),
        label = "groupMessageHighlightEdge",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .clip(highlightShape)
            .background(highlightBg)
            .border(1.dp, highlightEdge, highlightShape)
            .padding(vertical = 4.dp),
        horizontalArrangement = if (fromMe) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!fromMe) {
            if (showHeader) {
                // 短按头像进联系人资料，长按头像 @ 对方
                val avatarGesture = if (onOpenProfile != null || onMention != null) {
                    Modifier.combinedClickable(
                        onClick = { onOpenProfile?.invoke() },
                        onLongClick = { onMention?.invoke(name) },
                    )
                } else {
                    Modifier
                }
                Avatar(
                    name,
                    tint,
                    32.dp,
                    modifier = avatarGesture,
                    avatar = avatar,
                )
            } else {
                Spacer(Modifier.width(32.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start) {
            if (!fromMe && showHeader) {
                Row(
                    Modifier.padding(start = 4.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        name,
                        style = QType.label,
                        color = q.inkSoft,
                    )
                    if (message.mentionMe) QTag("@你")
                }
            } else if (!fromMe && message.mentionMe) {
                QTag("@你", modifier = Modifier.padding(start = 4.dp, bottom = 3.dp))
            }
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
                    Message.KIND_IMAGE -> GroupImageBody(message, store, fromMe, canRetry, onRetry, onOpenImage, onLongPress)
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
                    Message.KIND_VOICE -> GroupVoiceBody(message, store, player, onPlayError, onLongPress)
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
private fun GroupImageBody(
    message: GroupMessage,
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
                else -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = if (fromMe) q.onPrimary else q.primary,
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

@Composable
private fun GroupVoiceBody(
    message: GroupMessage,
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
