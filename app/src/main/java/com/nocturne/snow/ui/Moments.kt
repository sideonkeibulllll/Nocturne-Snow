package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Contact
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Moment
import com.nocturne.snow.data.MomentComment
import com.nocturne.snow.data.MomentView
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch
import java.io.File

/* ----------------------------------------------------------------------------
 * 朋友圈页：只属于当前醒着的成员自己的世界，不跨成员共享
 * ------------------------------------------------------------------------- */

@Composable
fun MomentsScreen(
    member: Member,
    store: MemberStore,
    onBack: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val moments by store.observeMoments().collectAsStateWithLifecycle(initialValue = emptyList())
    val contactMap = remember(contacts) { contacts.associateBy { it.id } }
    val now = System.currentTimeMillis()

    var composerOpen by rememberSaveable { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<MomentView?>(null) }
    var confirmDelete by remember { mutableStateOf<MomentView?>(null) }
    var confirmDeleteComment by remember { mutableStateOf<MomentComment?>(null) }
    var likePickerFor by remember { mutableStateOf<Long?>(null) }
    var commentingId by remember { mutableStateOf<Long?>(null) }
    var commentText by remember { mutableStateOf("") }
    var commentAuthor by remember { mutableStateOf<Long?>(null) }
    var commentAuthorPicker by remember { mutableStateOf(false) }
    var submittingComment by remember { mutableStateOf(false) }
    var viewerFile by remember { mutableStateOf<File?>(null) }

    BackHandler { onBack() }

    fun submitComment(momentId: Long) {
        if (submittingComment) return
        val clean = commentText.trim()
        if (clean.isEmpty()) {
            toast("评论不能为空")
            return
        }
        submittingComment = true
        scope.launch {
            val id = runCatching { store.addMomentComment(momentId, commentAuthor, clean) }.getOrNull()
            submittingComment = false
            if (id != null && id > 0L) {
                commentText = ""
            } else {
                toast("评论没有发出去，请再试一次")
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(q.bg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // 顶栏：返回 + 标题 + 发布
            Row(
                Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("朋友圈", style = QType.h3, color = q.ink)
                    Text(
                        "${member.name} 的世界 · 共 ${moments.size} 条动态",
                        style = QType.monoSmall,
                        color = q.inkFaint,
                    )
                }
                QButton(
                    "发布",
                    { composerOpen = true },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    icon = QIcons.plus,
                )
            }

            if (moments.isEmpty()) {
                EmptyState(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    icon = QIcons.moments,
                    title = "这里还没有动态",
                    desc = "记下此刻的一点心情，也可以以通讯录里某位联系人的身份发一条。",
                    action = "发布第一条",
                    onAction = { composerOpen = true },
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(moments, key = { it.moment.id }) { mv ->
                        MomentCard(
                            mv = mv,
                            me = member,
                            contacts = contactMap,
                            store = store,
                            now = now,
                            commenting = commentingId == mv.moment.id,
                            commentText = commentText,
                            commentAuthor = commentAuthor,
                            commentBusy = submittingComment,
                            onCommentTextChange = { commentText = it },
                            onToggleComment = {
                                if (commentingId == mv.moment.id) {
                                    commentingId = null
                                } else {
                                    commentingId = mv.moment.id
                                    commentText = ""
                                    commentAuthor = null
                                }
                            },
                            onOpenCommentAuthor = { commentAuthorPicker = true },
                            onSubmitComment = { submitComment(mv.moment.id) },
                            onLikeAsMe = {
                                scope.launch {
                                    runCatching { store.toggleMomentLike(mv.moment.id, null) }
                                }
                            },
                            onOpenLikePicker = { likePickerFor = mv.moment.id },
                            onOpenActions = { actionsFor = mv },
                            onOpenImage = { viewerFile = it },
                            onLongPressComment = { confirmDeleteComment = it },
                        )
                    }
                }
            }
        }

        if (composerOpen) {
            MomentComposer(
                me = member,
                contacts = contacts,
                store = store,
                onClose = { composerOpen = false },
            )
        }

        // 动态操作菜单
        actionsFor?.let { target ->
            QSheet(
                onDismiss = { actionsFor = null },
                title = "这条动态",
                subtitle = authorName(target.moment.authorContactId, contactMap) +
                    " · " + TimeText.momentLabel(target.moment.createdAt, now),
            ) {
                QButton(
                    "删除这条动态",
                    {
                        actionsFor = null
                        confirmDelete = target
                    },
                    variant = BtnVariant.Outlined,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                QButton(
                    "先不",
                    { actionsFor = null },
                    variant = BtnVariant.Tonal,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 以谁的身份点赞
        likePickerFor?.let { momentId ->
            val current = moments.firstOrNull { it.moment.id == momentId }
            if (current == null) {
                LaunchedEffect(momentId) { likePickerFor = null }
            } else {
                val liked = current.likes.map { it.authorContactId }.toSet()
                QSheet(
                    onDismiss = { likePickerFor = null },
                    title = "以谁的身份点赞",
                    subtitle = "点一下切换赞或取消，可以用几个身份同时赞同一条动态。",
                ) {
                    PickerIdentityRow(
                        name = "我",
                        tint = member.tint,
                        role = "此刻醒着",
                        avatar = member.avatar,
                        selected = null in liked,
                        onClick = {
                            scope.launch { runCatching { store.toggleMomentLike(momentId, null) } }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    contacts.forEach { c ->
                        PickerIdentityRow(
                            name = c.name,
                            tint = c.tint,
                            role = if (c.memberId != null) "同住成员" else "联系人",
                            avatar = c.avatar,
                            selected = c.id in liked,
                            onClick = {
                                scope.launch { runCatching { store.toggleMomentLike(momentId, c.id) } }
                            },
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    QButton(
                        "完成",
                        { likePickerFor = null },
                        variant = BtnVariant.Tonal,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }
        }

        // 以谁的身份评论
        if (commentAuthorPicker && commentingId != null) {
            QSheet(
                onDismiss = { commentAuthorPicker = false },
                title = "以谁的身份评论",
                subtitle = "选一个身份写下这条评论。",
            ) {
                PickerIdentityRow(
                    name = "我",
                    tint = member.tint,
                    role = "此刻醒着",
                    avatar = member.avatar,
                    selected = commentAuthor == null,
                    onClick = {
                        commentAuthor = null
                        commentAuthorPicker = false
                    },
                )
                Spacer(Modifier.height(6.dp))
                contacts.forEach { c ->
                    PickerIdentityRow(
                        name = c.name,
                        tint = c.tint,
                        role = if (c.memberId != null) "同住成员" else "联系人",
                        avatar = c.avatar,
                        selected = commentAuthor == c.id,
                        onClick = {
                            commentAuthor = c.id
                            commentAuthorPicker = false
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }

    // 删除动态二次确认
    confirmDelete?.let { target ->
        val id = target.moment.id
        ConfirmDialog(
            title = "删除这条动态？",
            body = "这条动态的文字、图片、点赞与评论都会一并删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    runCatching { store.deleteMoment(id) }
                    toast("动态已删除")
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }

    // 删除评论二次确认
    confirmDeleteComment?.let { target ->
        ConfirmDialog(
            title = "删除这条评论？",
            body = "「${authorName(target.authorContactId, contactMap)}」的这条评论会从动态里消失，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                scope.launch { runCatching { store.deleteMomentComment(target.id) } }
            },
            onDismiss = { confirmDeleteComment = null },
        )
    }

    viewerFile?.let { file ->
        ImageViewer(file) { viewerFile = null }
    }
}

/* ----------------------------------------------------------------------------
 * 一条动态卡片
 * ------------------------------------------------------------------------- */

@Composable
private fun MomentCard(
    mv: MomentView,
    me: Member,
    contacts: Map<Long, Contact>,
    store: MemberStore,
    now: Long,
    commenting: Boolean,
    commentText: String,
    commentAuthor: Long?,
    commentBusy: Boolean,
    onCommentTextChange: (String) -> Unit,
    onToggleComment: () -> Unit,
    onOpenCommentAuthor: () -> Unit,
    onSubmitComment: () -> Unit,
    onLikeAsMe: () -> Unit,
    onOpenLikePicker: () -> Unit,
    onOpenActions: () -> Unit,
    onOpenImage: (File) -> Unit,
    onLongPressComment: (MomentComment) -> Unit,
) {
    val q = LocalQ.current
    val name = authorName(mv.moment.authorContactId, contacts)
    val tint = authorTint(mv.moment.authorContactId, me, contacts)
    val avatar = authorAvatar(mv.moment.authorContactId, me, contacts)
    val media = mv.mediaNames
    val likedByMe = mv.likes.any { it.authorContactId == null }

    Panel(Modifier.fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, tint, 40.dp, avatar = avatar)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    TimeText.momentLabel(mv.moment.createdAt, now),
                    style = QType.monoSmall,
                    color = q.inkFaint,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            QIconButton(
                QIcons.more,
                onOpenActions,
                contentDescription = "更多操作",
                size = 32.dp,
                iconSize = 18.dp,
                tint = q.inkFaint,
            )
        }

        if (mv.moment.text.isNotEmpty()) {
            Text(
                mv.moment.text,
                style = QType.body,
                color = q.ink,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            )
        }

        if (media.isNotEmpty()) {
            MomentImages(
                store = store,
                names = media,
                onOpen = onOpenImage,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        // 操作行：赞 / 以谁赞 / 评论
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MomentAction(
                icon = QIcons.heart,
                label = if (likedByMe) "已赞" else "赞",
                active = likedByMe,
                onClick = onLikeAsMe,
            )
            MomentAction(
                icon = QIcons.person,
                label = "以谁赞",
                active = false,
                onClick = onOpenLikePicker,
            )
            MomentAction(
                icon = QIcons.message,
                label = if (commenting) "收起" else "评论",
                active = commenting,
                onClick = onToggleComment,
            )
        }

        // 点赞行：心形 + 点赞人名字
        if (mv.likes.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(QIcons.heart, contentDescription = "点赞", tint = q.primary, modifier = Modifier.size(13.dp))
                Text(
                    mv.likes.joinToString("、") { authorName(it.authorContactId, contacts) },
                    style = QType.small,
                    color = q.inkSoft,
                )
            }
        }

        // 评论区
        if (mv.comments.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(q.surfaceLow)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                mv.comments.forEach { comment ->
                    CommentRow(
                        comment = comment,
                        contacts = contacts,
                        onLongPress = { onLongPressComment(comment) },
                    )
                }
            }
        }

        // 评论输入行
        if (commenting) {
            val cName = authorName(commentAuthor, contacts)
            val cTint = authorTint(commentAuthor, me, contacts)
            val cAvatar = authorAvatar(commentAuthor, me, contacts)
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(q.surfaceLow)
                            .border(1.dp, q.lineSoft, CircleShape)
                            .clickable(onClick = onOpenCommentAuthor)
                            .padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Avatar(cName, cTint, 20.dp, avatar = cAvatar)
                        Text(
                            cName,
                            style = QType.label,
                            color = q.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 64.dp),
                        )
                        Icon(
                            QIcons.chevronDown,
                            contentDescription = "选择评论身份",
                            tint = q.inkFaint,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    QField(
                        value = commentText,
                        onValueChange = onCommentTextChange,
                        modifier = Modifier.weight(1f),
                        placeholder = "以「$cName」的身份评论…",
                        trailing = {
                            QIconButton(
                                QIcons.send,
                                onSubmitComment,
                                contentDescription = "发送评论",
                                size = 30.dp,
                                iconSize = 16.dp,
                                tint = q.primary,
                                enabled = !commentBusy,
                            )
                        },
                    )
                }
                Text(
                    "长按评论可以删除",
                    style = QType.small,
                    color = q.inkFaint,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun MomentAction(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val q = LocalQ.current
    val tint = if (active) q.primary else q.inkSoft
    Row(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(label, style = QType.label, color = tint)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommentRow(
    comment: MomentComment,
    contacts: Map<Long, Contact>,
    onLongPress: () -> Unit,
) {
    val q = LocalQ.current
    val name = authorName(comment.authorContactId, contacts)
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = q.ink, fontWeight = FontWeight.SemiBold)) {
                append(name)
                append("：")
            }
            append(comment.text)
        },
        style = QType.small,
        color = q.inkSoft,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = onLongPress)
            .padding(vertical = 2.dp),
    )
}

/** 动态图片：1 张用 4:3 大图，2～9 张三列网格。 */
@Composable
private fun MomentImages(
    store: MemberStore,
    names: List<String>,
    onOpen: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = LocalQ.current
    if (names.size == 1) {
        val file = store.mediaFile(names.first())
        val bmp by rememberBitmap(file)
        Box(
            modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .background(q.surfaceLow)
                .clickable { onOpen(file) },
            contentAlignment = Alignment.Center,
        ) {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = "动态图片",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        val shape = RoundedCornerShape(10.dp)
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            names.chunked(3).forEach { rowNames ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowNames.forEachIndexed { index, name ->
                        val file = store.mediaFile(name)
                        val bmp by rememberBitmap(file)
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(shape)
                                .background(q.surfaceLow)
                                .clickable { onOpen(file) },
                            contentAlignment = Alignment.Center,
                        ) {
                            bmp?.let {
                                Image(
                                    bitmap = it.asImageBitmap(),
                                    contentDescription = "动态图片 ${index + 1}",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    repeat(3 - rowNames.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/* ----------------------------------------------------------------------------
 * 发布面板
 * ------------------------------------------------------------------------- */

@Composable
private fun MomentComposer(
    me: Member,
    contacts: List<Contact>,
    store: MemberStore,
    onClose: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf<Long?>(null) }
    val images = remember { mutableStateListOf<File>() }
    var importing by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }

    // 面板关闭时清掉还没发布的缓存图片
    DisposableEffect(Unit) {
        onDispose { images.forEach { runCatching { it.delete() } } }
    }

    // 选中的联系人若在面板打开期间被删掉，退回「我」
    LaunchedEffect(contacts, author) {
        val id = author
        if (id != null && contacts.none { it.id == id }) author = null
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(Moment.MAX_MEDIA),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                importing = true
                val remaining = Moment.MAX_MEDIA - images.size
                if (uris.size > remaining) toast("最多只能放 ${Moment.MAX_MEDIA} 张图片，多出的已略过")
                var failed = 0
                uris.take(remaining.coerceAtLeast(0)).forEach { uri ->
                    if (images.size < Moment.MAX_MEDIA) {
                        val file = runCatching { ImageStore.import(context, uri) }.getOrNull()
                        if (file != null) images += file else failed++
                    }
                }
                importing = false
                if (failed > 0) toast("有 $failed 张图片没能读取")
            }
        }
    }

    fun submit() {
        if (publishing) return
        if (importing) {
            toast("图片还在处理，请稍等")
            return
        }
        if (text.trim().isEmpty() && images.isEmpty()) {
            toast("写点文字或选一张图片再发布")
            return
        }
        publishing = true
        val files = images.toList()
        scope.launch {
            val id = runCatching { store.publishMoment(author, text, files) }.getOrNull()
            publishing = false
            if (id != null && id > 0L) {
                files.forEach { runCatching { it.delete() } }
                images.clear()
                toast("已发布")
                onClose()
            } else {
                toast("没能发布，请再试一次")
            }
        }
    }

    val authorLabel = if (author == null) "我" else contacts.firstOrNull { it.id == author }?.name ?: "已离开的成员"

    QSheet(
        onDismiss = onClose,
        title = "发布动态",
        subtitle = "文字和图片不能同时为空，最多 ${Moment.MAX_MEDIA} 张图片。",
    ) {
        Text("以谁的身份发布", style = QType.label, color = q.inkSoft)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IdentityAvatar(
                name = "我",
                tint = me.tint,
                avatar = me.avatar,
                selected = author == null,
                onClick = { author = null },
            )
            contacts.forEach { c ->
                IdentityAvatar(
                    name = c.name,
                    tint = c.tint,
                    avatar = c.avatar,
                    selected = author == c.id,
                    onClick = { author = c.id },
                )
            }
        }
        Text(
            "当前以「$authorLabel」的身份发布",
            style = QType.small,
            color = q.primary,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
        )

        QField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "此刻想说什么…",
            singleLine = false,
            maxLines = 8,
        )

        // 已选图片预览（最多 9 张，可移除）
        val totalCells = images.size + if (images.size < Moment.MAX_MEDIA) 1 else 0
        val rows = (totalCells + 2) / 3
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (r in 0 until rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in 0 until 3) {
                        val index = r * 3 + c
                        Box(Modifier.weight(1f).aspectRatio(1f)) {
                            when {
                                index < images.size -> {
                                    val file = images[index]
                                    val bmp by rememberBitmap(file)
                                    val shape = RoundedCornerShape(12.dp)
                                    Box(Modifier.fillMaxSize().clip(shape).background(q.surfaceLow)) {
                                        bmp?.let {
                                            Image(
                                                bitmap = it.asImageBitmap(),
                                                contentDescription = "已选图片 ${index + 1}",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(4.dp)
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(q.ink.copy(alpha = 0.72f))
                                                .clickable {
                                                    images.removeAt(index)
                                                    runCatching { file.delete() }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                QIcons.close,
                                                contentDescription = "移除第 ${index + 1} 张图片",
                                                tint = q.bg,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                                index == images.size -> {
                                    val shape = RoundedCornerShape(12.dp)
                                    Column(
                                        Modifier
                                            .fillMaxSize()
                                            .clip(shape)
                                            .background(q.surfaceLow)
                                            .border(1.dp, q.line, shape)
                                            .clickable(enabled = !importing) {
                                                picker.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                )
                                            },
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(
                                            if (importing) QIcons.clock else QIcons.plus,
                                            contentDescription = "添加图片",
                                            tint = q.inkSoft,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Text(
                                            if (importing) "处理中…" else "${images.size}/${Moment.MAX_MEDIA}",
                                            style = QType.label,
                                            color = q.inkFaint,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QButton(
                "先不发",
                onClose,
                variant = BtnVariant.Tonal,
                enabled = !publishing,
                modifier = Modifier.weight(1f),
            )
            QButton(
                if (publishing) "发布中…" else "发布",
                { submit() },
                variant = BtnVariant.Filled,
                enabled = !publishing,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun IdentityAvatar(name: String, tint: String, avatar: String = "", selected: Boolean, onClick: () -> Unit) {
    val q = LocalQ.current
    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .border(2.dp, if (selected) q.primary else Color.Transparent, CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Avatar(name, tint, 38.dp, avatar = avatar)
        }
        Text(
            name,
            style = QType.label,
            color = if (selected) q.primary else q.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 64.dp).padding(top = 4.dp),
        )
    }
}

/* ----------------------------------------------------------------------------
 * 身份选择行（点赞 / 评论）
 * ------------------------------------------------------------------------- */

@Composable
private fun PickerIdentityRow(name: String, tint: String, role: String, avatar: String = "", selected: Boolean, onClick: () -> Unit) {
    val q = LocalQ.current
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) q.container else q.surfaceLow)
            .border(1.dp, if (selected) q.primary else q.lineSoft, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(name, tint, 36.dp, avatar = avatar)
        Column(Modifier.weight(1f)) {
            Text(name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(role, style = QType.small, color = q.inkFaint)
        }
        Icon(
            if (selected) QIcons.check else QIcons.plus,
            contentDescription = if (selected) "已赞" else "未赞",
            tint = if (selected) q.primary else q.inkFaint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/* ----------------------------------------------------------------------------
 * 作者解析：联系人被删掉后显示「已离开的成员」，不崩溃
 * ------------------------------------------------------------------------- */

private fun authorName(contactId: Long?, contacts: Map<Long, Contact>): String = when {
    contactId == null -> "我"
    else -> contacts[contactId]?.name ?: "已离开的成员"
}

private fun authorTint(contactId: Long?, me: Member, contacts: Map<Long, Contact>): String = when {
    contactId == null -> me.tint
    else -> contacts[contactId]?.tint ?: "songyan"
}

private fun authorAvatar(contactId: Long?, me: Member, contacts: Map<Long, Contact>): String = when {
    contactId == null -> me.avatar
    else -> contacts[contactId]?.avatar.orEmpty()
}
