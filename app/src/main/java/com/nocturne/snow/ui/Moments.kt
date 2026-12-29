package com.nocturne.snow.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.nocturne.snow.data.MemberTag
import com.nocturne.snow.data.MemberTagLink
import com.nocturne.snow.data.SharedMoment
import com.nocturne.snow.data.SharedMomentComment
import com.nocturne.snow.data.SharedMomentLike
import com.nocturne.snow.data.SharedMomentView
import com.nocturne.snow.data.Vault
import com.nocturne.snow.data.canDeleteSharedMoment
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.media.VideoStore
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/* ----------------------------------------------------------------------------
 * 朋友圈标签页：动态存在 system.db 的共享表里，按可见范围跨成员展示；
 * 顶栏可以管理成员标签，发布时可以选公开 / 部分可见 / 仅自己。
 * ------------------------------------------------------------------------- */

@Composable
fun MomentsTab(
    vault: Vault,
    member: Member,
    members: List<Member>,
    store: MemberStore,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val contacts by store.observeContacts().collectAsStateWithLifecycle(initialValue = emptyList())
    val feed by remember(member.id) { vault.observeMomentFeed(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val tags by remember { vault.observeMemberTags() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val tagLinks by remember { vault.observeMemberTagLinks() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val membersMap = remember(members) { members.associateBy { it.id } }
    val contactMap = remember(contacts) { contacts.associateBy { it.id } }
    val now = System.currentTimeMillis()

    var composerOpen by rememberSaveable { mutableStateOf(false) }
    var tagManagerOpen by rememberSaveable { mutableStateOf(false) }
    var actionsFor by remember { mutableStateOf<SharedMomentView?>(null) }
    var confirmDelete by remember { mutableStateOf<SharedMomentView?>(null) }
    var confirmDeleteComment by remember { mutableStateOf<SharedMomentComment?>(null) }
    var likePickerFor by remember { mutableStateOf<Long?>(null) }
    var commentingId by remember { mutableStateOf<Long?>(null) }
    var commentText by remember { mutableStateOf("") }
    var commentAuthor by remember { mutableStateOf<Long?>(null) }
    var commentAuthorPicker by remember { mutableStateOf(false) }
    var submittingComment by remember { mutableStateOf(false) }
    var likeBusy by remember { mutableStateOf(false) }
    var viewerFile by remember { mutableStateOf<File?>(null) }
    var viewerVideo by remember { mutableStateOf<File?>(null) }
    val listState = rememberLazyListState()
    var pendingScrollTop by remember { mutableStateOf(false) }
    val feedSize = feed.size
    // 发布成功后等新动态出现在列表顶部，再滚回顶部让它置顶可见
    LaunchedEffect(feedSize) {
        if (pendingScrollTop) {
            if (feed.isNotEmpty()) listState.scrollToItem(0)
            pendingScrollTop = false
        }
    }

    fun submitComment(momentId: Long) {
        if (submittingComment) return
        val clean = commentText.trim()
        if (clean.isEmpty()) {
            toast("评论不能为空")
            return
        }
        submittingComment = true
        scope.launch {
            val id = runCatching { vault.addSharedMomentComment(momentId, commentAuthor, clean) }.getOrNull()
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
                .imePadding(),
        ) {
            // 顶栏：标题 + 标签 + 发布
            Row(
                Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("朋友圈", style = QType.h2, color = q.ink)
                    Text(
                        "${member.name} 的世界 · 共 ${feed.size} 条动态",
                        style = QType.monoSmall,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                QButton(
                    "标签",
                    { tagManagerOpen = true },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    icon = QIcons.tag,
                )
                Spacer(Modifier.width(8.dp))
                QButton(
                    "发布",
                    { composerOpen = true },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    icon = QIcons.plus,
                )
            }

            if (feed.isEmpty()) {
                EmptyState(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    icon = QIcons.moments,
                    title = "这里还没有动态",
                    desc = "记下此刻的一点心情，也可以以通讯录里某位联系人的身份发一条；公开的动态所有成员都能看到。",
                    action = "发布第一条",
                    onAction = { composerOpen = true },
                )
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    state = listState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(feed, key = { it.moment.id }) { mv ->
                        val canDelete = canDeleteSharedMoment(mv.moment, member.id)
                        MomentCard(
                            mv = mv,
                            me = member,
                            membersMap = membersMap,
                            contactMap = contactMap,
                            vault = vault,
                            now = now,
                            canDelete = canDelete,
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
                                if (!likeBusy) {
                                    likeBusy = true
                                    scope.launch {
                                        runCatching { vault.toggleSharedMomentLike(mv.moment.id, null) }
                                        likeBusy = false
                                    }
                                }
                            },
                            onOpenLikePicker = { likePickerFor = mv.moment.id },
                            onOpenActions = { if (canDelete) actionsFor = mv },
                            onOpenImage = { viewerFile = it },
                            onOpenVideo = { viewerVideo = it },
                            onLongPressComment = { confirmDeleteComment = it },
                        )
                    }
                }
            }
        }

        if (composerOpen) {
            MomentComposer(
                vault = vault,
                me = member,
                members = members,
                tags = tags,
                contacts = contacts,
                onPublished = { pendingScrollTop = true },
                onClose = { composerOpen = false },
            )
        }

        if (tagManagerOpen) {
            TagManagerSheet(
                vault = vault,
                members = members,
                tags = tags,
                links = tagLinks,
                onDismiss = { tagManagerOpen = false },
            )
        }

        // 动态操作菜单：只有发布者本人能删自己的动态
        actionsFor?.takeIf { canDeleteSharedMoment(it.moment, member.id) }?.let { target ->
            QSheet(
                onDismiss = { actionsFor = null },
                title = "这条动态",
                subtitle = momentAuthorDisplay(target.moment, member, membersMap, contactMap).name +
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
            val current = feed.firstOrNull { it.moment.id == momentId }
            if (current == null) {
                LaunchedEffect(momentId) { likePickerFor = null }
            } else {
                val likedKeys = current.likes.map { it.actorKey }.toSet()
                QSheet(
                    onDismiss = { likePickerFor = null },
                    title = "以谁的身份点赞",
                    subtitle = "点一下切换赞或取消，可以用几个身份同时赞同一条动态；同一身份只能赞一次。",
                ) {
                    SelectRow(
                        name = "我",
                        tint = member.tint,
                        role = "此刻醒着 · ${member.name}",
                        avatar = member.avatar,
                        selected = memberActorKey(member.id) in likedKeys,
                        selectedDesc = "已赞",
                        unselectedDesc = "未赞",
                        onClick = {
                            if (!likeBusy) {
                                likeBusy = true
                                scope.launch {
                                    runCatching { vault.toggleSharedMomentLike(momentId, null) }
                                    likeBusy = false
                                }
                            }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    contacts.forEach { c ->
                        SelectRow(
                            name = c.name,
                            tint = c.tint,
                            role = if (c.memberId != null) "同住成员" else "联系人",
                            avatar = c.avatar,
                            selected = contactActorKey(member.id, c) in likedKeys,
                            selectedDesc = "已赞",
                            unselectedDesc = "未赞",
                            onClick = {
                                if (!likeBusy) {
                                    likeBusy = true
                                    scope.launch {
                                        runCatching { vault.toggleSharedMomentLike(momentId, c.id) }
                                        likeBusy = false
                                    }
                                }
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
                SelectRow(
                    name = "我",
                    tint = member.tint,
                    role = "此刻醒着 · ${member.name}",
                    avatar = member.avatar,
                    selected = commentAuthor == null,
                    onClick = {
                        commentAuthor = null
                        commentAuthorPicker = false
                    },
                )
                Spacer(Modifier.height(6.dp))
                contacts.forEach { c ->
                    SelectRow(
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
            body = "这条动态的文字、图片、视频、点赞与评论都会一并删除，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.deleteSharedMoment(id) }.getOrDefault(false)
                    toast(if (ok) "动态已删除" else "只有发布者本人才能删除这条动态")
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }

    // 删除评论二次确认
    confirmDeleteComment?.let { target ->
        val author = commentActorDisplay(target, member, membersMap, contactMap)
        ConfirmDialog(
            title = "删除这条评论？",
            body = "「${author.name}」的这条评论会从动态里消失，无法恢复。",
            confirmText = "删除",
            onConfirm = {
                scope.launch { runCatching { vault.deleteSharedMomentComment(target.id) } }
            },
            onDismiss = { confirmDeleteComment = null },
        )
    }

    viewerFile?.let { file ->
        ImageViewer(file) { viewerFile = null }
    }

    viewerVideo?.let { file ->
        VideoPlayerDialog(file) { viewerVideo = null }
    }
}

/* ----------------------------------------------------------------------------
 * 一条动态卡片
 * ------------------------------------------------------------------------- */

@Composable
private fun MomentCard(
    mv: SharedMomentView,
    me: Member,
    membersMap: Map<Long, Member>,
    contactMap: Map<Long, Contact>,
    vault: Vault,
    now: Long,
    canDelete: Boolean,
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
    onOpenVideo: (File) -> Unit,
    onLongPressComment: (SharedMomentComment) -> Unit,
) {
    val q = LocalQ.current
    val author = momentAuthorDisplay(mv.moment, me, membersMap, contactMap)
    val media = mv.mediaNames
    val likedByMe = mv.likes.any { it.actorKey == memberActorKey(me.id) }

    Panel(Modifier.fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(author.name, author.tint, 40.dp, avatar = author.avatar)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(author.name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    TimeText.momentLabel(mv.moment.createdAt, now),
                    style = QType.monoSmall,
                    color = q.inkFaint,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            if (canDelete) {
                QIconButton(
                    QIcons.more,
                    onOpenActions,
                    contentDescription = "更多操作",
                    size = 32.dp,
                    iconSize = 18.dp,
                    tint = q.inkFaint,
                )
            }
        }

        if (mv.moment.text.isNotEmpty()) {
            Text(
                mv.moment.text,
                style = QType.body,
                color = q.ink,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            )
        }

        mv.videoName?.let { videoName ->
            MomentVideo(
                vault = vault,
                name = videoName,
                durationMs = mv.moment.videoDurationMs,
                onOpen = onOpenVideo,
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (media.isNotEmpty()) {
            MomentImages(
                vault = vault,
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

        // 点赞行：心形 + 点赞人名字（成员用实时资料，普通联系人用快照）
        if (mv.likes.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(QIcons.heart, contentDescription = "点赞", tint = q.primary, modifier = Modifier.size(13.dp))
                Text(
                    mv.likes.joinToString("、") { likeActorDisplay(it, me, membersMap, contactMap).name },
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
                        me = me,
                        membersMap = membersMap,
                        contactMap = contactMap,
                        onLongPress = { onLongPressComment(comment) },
                    )
                }
            }
        }

        // 评论输入行
        if (commenting) {
            val identity = identityDisplay(commentAuthor, me, contactMap)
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
                        Avatar(identity.name, identity.tint, 20.dp, avatar = identity.avatar)
                        Text(
                            identity.name,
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
                        placeholder = "以「${identity.name}」的身份评论…",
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
    comment: SharedMomentComment,
    me: Member,
    membersMap: Map<Long, Member>,
    contactMap: Map<Long, Contact>,
    onLongPress: () -> Unit,
) {
    val q = LocalQ.current
    val name = commentActorDisplay(comment, me, membersMap, contactMap).name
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

/** 动态视频：首帧缩略图 + 居中播放按钮 + 右下角时长，点开进入应用内全屏播放器。 */
@Composable
private fun MomentVideo(
    vault: Vault,
    name: String,
    durationMs: Int,
    onOpen: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = LocalQ.current
    val file = remember(name) { vault.sharedMomentFile(name)?.takeIf { it.isFile } }
    if (file == null) return
    val thumb by rememberVideoThumbnail(file)
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(q.surfaceLow)
            .clickable { onOpen(file) },
        contentAlignment = Alignment.Center,
    ) {
        thumb?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = "动态视频",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(QIcons.play, contentDescription = "播放视频", tint = Color.White, modifier = Modifier.size(24.dp))
        }
        if (durationMs > 0) {
            Text(
                formatVideoClock(durationMs),
                style = QType.monoSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
    }
}

/** 动态图片：1 张用 4:3 大图，2～9 张三列网格；文件在共享目录 filesDir/moments/ 下。 */
@Composable
private fun MomentImages(
    vault: Vault,
    names: List<String>,
    onOpen: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = LocalQ.current
    val files = remember(names) { names.mapNotNull { vault.sharedMomentFile(it) } }
    if (files.isEmpty()) return
    if (files.size == 1) {
        val file = files.first()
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
            files.chunked(3).forEach { rowFiles ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowFiles.forEachIndexed { index, file ->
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
                    repeat(3 - rowFiles.size) { Spacer(Modifier.weight(1f)) }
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
    vault: Vault,
    me: Member,
    members: List<Member>,
    tags: List<MemberTag>,
    contacts: List<Contact>,
    onPublished: () -> Unit,
    onClose: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf<Long?>(null) }
    var visibilityIndex by rememberSaveable { mutableIntStateOf(0) }
    val selectedTagIds = remember { mutableStateListOf<Long>() }
    val selectedMemberIds = remember { mutableStateListOf<Long>() }
    val images = remember { mutableStateListOf<File>() }
    var video by remember { mutableStateOf<File?>(null) }
    var videoDuration by remember { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var videoImporting by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }

    // 面板关闭时清掉还没发布的缓存图片和视频
    DisposableEffect(Unit) {
        onDispose {
            images.forEach { runCatching { it.delete() } }
            video?.let { runCatching { it.delete() } }
        }
    }

    // 选中的联系人若在面板打开期间被删掉，退回「我」
    LaunchedEffect(contacts, author) {
        val id = author
        if (id != null && contacts.none { it.id == id }) author = null
    }
    // 标签被删掉后从已选里移除
    LaunchedEffect(tags) {
        val alive = tags.map { it.id }.toSet()
        selectedTagIds.retainAll(alive)
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(SharedMoment.MAX_MEDIA),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                importing = true
                val remaining = SharedMoment.MAX_MEDIA - images.size
                if (uris.size > remaining) toast("最多只能放 ${SharedMoment.MAX_MEDIA} 张图片，多出的已略过")
                var failed = 0
                uris.take(remaining.coerceAtLeast(0)).forEach { uri ->
                    if (images.size < SharedMoment.MAX_MEDIA) {
                        val file = runCatching { ImageStore.import(context, uri) }.getOrNull()
                        if (file != null) images += file else failed++
                    }
                }
                importing = false
                if (failed > 0) toast("有 $failed 张图片没能读取")
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                videoImporting = true
                val file = runCatching { VideoStore.import(context, uri) }.getOrNull()
                if (file != null) {
                    val duration = withContext(Dispatchers.IO) { VideoStore.durationMs(file) }
                    val old = video
                    video = file
                    videoDuration = duration
                    old?.let { runCatching { it.delete() } }
                } else {
                    toast("这个视频没能读取")
                }
                videoImporting = false
            }
        }
    }

    val visibility = when (visibilityIndex) {
        1 -> SharedMoment.VISIBILITY_SELECTED
        2 -> SharedMoment.VISIBILITY_PRIVATE
        else -> SharedMoment.VISIBILITY_PUBLIC
    }

    fun submit() {
        if (publishing) return
        if (importing || videoImporting) {
            toast("图片或视频还在处理，请稍等")
            return
        }
        if (text.trim().isEmpty() && images.isEmpty() && video == null) {
            toast("写点文字或选一张图片、视频再发布")
            return
        }
        if (visibility == SharedMoment.VISIBILITY_SELECTED && selectedTagIds.isEmpty() && selectedMemberIds.isEmpty()) {
            toast("部分可见至少要选一位成员或一个标签")
            return
        }
        publishing = true
        val files = images.toList()
        val videoToSend = video
        scope.launch {
            val id = runCatching {
                vault.publishSharedMoment(
                    authorContactId = author,
                    text = text,
                    imageFiles = files,
                    visibility = visibility,
                    visibleTagIds = selectedTagIds.toList(),
                    visibleMemberIds = selectedMemberIds.toList(),
                    videoFile = videoToSend,
                    videoDurationMs = videoDuration,
                )
            }.getOrNull()
            publishing = false
            if (id != null && id > 0L) {
                files.forEach { runCatching { it.delete() } }
                images.clear()
                videoToSend?.let { runCatching { it.delete() } }
                video = null
                videoDuration = 0
                toast("已发布")
                onPublished()
                onClose()
            } else {
                toast("没能发布，请再试一次")
            }
        }
    }

    val authorLabel = if (author == null) "我" else contacts.firstOrNull { it.id == author }?.name ?: "已离开的成员"
    val visibilitySummary = when (visibilityIndex) {
        1 -> {
            val parts = buildList {
                if (selectedTagIds.isNotEmpty()) add("${selectedTagIds.size} 个标签")
                if (selectedMemberIds.isNotEmpty()) add("${selectedMemberIds.size} 位成员")
            }
            if (parts.isEmpty()) "部分可见 · 尚未选择" else "部分可见 · ${parts.joinToString("、")}"
        }
        2 -> "仅自己"
        else -> "公开"
    }

    QSheet(
        onDismiss = onClose,
        title = "发布动态",
        subtitle = "文字、图片和视频不能同时为空；最多 ${SharedMoment.MAX_MEDIA} 张图片和 1 段视频，可以一起发。",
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

        // 可见范围：公开 / 部分可见 / 仅自己
        Text("可见范围", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        Segmented(
            options = listOf("公开", "部分可见", "仅自己"),
            selected = visibilityIndex,
            onSelect = { visibilityIndex = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "当前可见范围：$visibilitySummary",
            style = QType.small,
            color = q.primary,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (visibility == SharedMoment.VISIBILITY_SELECTED) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(q.surfaceLow)
                    .padding(10.dp),
            ) {
                Text("按标签选择", style = QType.label, color = q.inkSoft)
                if (tags.isEmpty()) {
                    Text(
                        "还没有标签，可以先到朋友圈顶栏的「标签」里新建。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tags.forEach { tag ->
                            val on = tag.id in selectedTagIds
                            QChip(
                                text = tag.name,
                                selected = on,
                                onClick = { if (on) selectedTagIds.remove(tag.id) else selectedTagIds.add(tag.id) },
                            )
                        }
                    }
                }
                Text("按成员选择", style = QType.label, color = q.inkSoft, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(4.dp))
                members.forEach { m ->
                    val on = m.id in selectedMemberIds
                    SelectRow(
                        name = m.name,
                        tint = m.tint,
                        role = if (m.id == me.id) "此刻醒着" else "同住成员",
                        avatar = m.avatar,
                        selected = on,
                        onClick = { if (on) selectedMemberIds.remove(m.id) else selectedMemberIds.add(m.id) },
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        QField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "此刻想说什么…",
            singleLine = false,
            maxLines = 8,
        )

        // 已选视频预览（最多 1 段，可移除）
        val currentVideo = video
        if (currentVideo != null) {
            val shape = RoundedCornerShape(12.dp)
            val thumb by rememberVideoThumbnail(currentVideo)
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .aspectRatio(16f / 9f)
                    .clip(shape)
                    .background(q.surfaceLow),
            ) {
                thumb?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = "已选视频",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(QIcons.play, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
                if (videoDuration > 0) {
                    Text(
                        formatVideoClock(videoDuration),
                        style = QType.monoSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(q.ink.copy(alpha = 0.72f))
                        .clickable {
                            val old = video
                            video = null
                            videoDuration = 0
                            old?.let { runCatching { it.delete() } }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        QIcons.close,
                        contentDescription = "移除视频",
                        tint = q.bg,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        // 已选图片预览（最多 9 张，可移除）
        val totalCells = images.size + if (images.size < SharedMoment.MAX_MEDIA) 1 else 0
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
                                            if (importing) "处理中…" else "${images.size}/${SharedMoment.MAX_MEDIA}",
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

        // 添加视频（与图片可以同时发，最多 1 段）
        if (currentVideo == null) {
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(shape)
                    .background(q.surfaceLow)
                    .border(1.dp, q.line, shape)
                    .clickable(enabled = !videoImporting) {
                        videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    if (videoImporting) QIcons.clock else QIcons.play,
                    contentDescription = "添加视频",
                    tint = q.inkSoft,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    if (videoImporting) "视频处理中…" else "添加视频（最多 1 段，可与图片一起发）",
                    style = QType.label,
                    color = q.inkSoft,
                )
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
 * 成员标签管理面板：所有成员共享同一套标签，可新建 / 删除 / 勾选成员
 * ------------------------------------------------------------------------- */

@Composable
private fun TagManagerSheet(
    vault: Vault,
    members: List<Member>,
    tags: List<MemberTag>,
    links: List<MemberTagLink>,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var newName by rememberSaveable { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var editingTagId by rememberSaveable { mutableStateOf(-1L) }
    var confirmDelete by remember { mutableStateOf<MemberTag?>(null) }
    val linkedByTag = remember(links) { links.groupBy({ it.tagId }, { it.memberId }) }

    fun createTag() {
        if (creating) return
        val clean = newName.trim()
        if (clean.isEmpty()) {
            toast("标签名不能为空")
            return
        }
        if (tags.any { it.name == clean }) {
            toast("已有同名标签")
            return
        }
        creating = true
        scope.launch {
            val id = runCatching { vault.createMemberTag(clean) }.getOrNull()
            creating = false
            if (id != null && id > 0L) {
                newName = ""
                toast("标签「$clean」已建好")
            } else {
                toast("已有同名标签或写入失败")
            }
        }
    }

    QSheet(
        onDismiss = onDismiss,
        title = "成员标签",
        subtitle = "给成员打标签，发朋友圈时可以把可见范围限定给某个标签里的成员；标签在所有成员之间共享。",
    ) {
        val editing = tags.firstOrNull { it.id == editingTagId }
        if (editing != null) {
            val linked = linkedByTag[editing.id].orEmpty().toSet()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                QButton(
                    "返回",
                    { editingTagId = -1L },
                    variant = BtnVariant.Tonal,
                    size = BtnSize.Sm,
                    icon = QIcons.arrowLeft,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "「${editing.name}」",
                        style = QType.sub,
                        color = q.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("已选 ${linked.size} 位成员", style = QType.small, color = q.inkFaint)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (members.isEmpty()) {
                Text("还没有成员", style = QType.small, color = q.inkFaint)
            } else {
                members.forEach { m ->
                    val on = m.id in linked
                    SelectRow(
                        name = m.name,
                        tint = m.tint,
                        role = "成员",
                        avatar = m.avatar,
                        selected = on,
                        onClick = {
                            scope.launch {
                                runCatching { vault.setMemberTag(editing.id, m.id, !on) }
                            }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
            QButton(
                "完成",
                { editingTagId = -1L },
                variant = BtnVariant.Filled,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QField(
                    value = newName,
                    onValueChange = { newName = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "新标签名称…",
                )
                QButton(
                    if (creating) "新建中…" else "新建",
                    { createTag() },
                    variant = BtnVariant.Filled,
                    size = BtnSize.Sm,
                    enabled = !creating,
                )
            }
            Spacer(Modifier.height(12.dp))
            if (tags.isEmpty()) {
                Text(
                    "还没有标签。新建一个标签，把成员加进去，发朋友圈时就能按标签选择可见范围。",
                    style = QType.small,
                    color = q.inkFaint,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                tags.forEachIndexed { index, tag ->
                    val count = linkedByTag[tag.id]?.size ?: 0
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { editingTagId = tag.id }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(q.soft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(QIcons.tag, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tag.name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$count 位成员", style = QType.small, color = q.inkFaint)
                        }
                        QIconButton(
                            QIcons.close,
                            { confirmDelete = tag },
                            contentDescription = "删除标签 ${tag.name}",
                            size = 32.dp,
                            iconSize = 15.dp,
                            tint = q.inkFaint,
                        )
                        Icon(
                            QIcons.chevronRight,
                            contentDescription = "管理标签成员",
                            tint = q.inkFaint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (index != tags.lastIndex) DividerLine()
                }
            }
            QButton(
                "完成",
                onDismiss,
                variant = BtnVariant.Tonal,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
        }
    }

    confirmDelete?.let { tag ->
        val count = linkedByTag[tag.id]?.size ?: 0
        ConfirmDialog(
            title = "删除标签「${tag.name}」？",
            body = "标签会被删除（当前 $count 位成员），成员本身不受影响；已经发出的动态仍然保留。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    runCatching { vault.deleteMemberTag(tag.id) }
                    toast("标签已删除")
                }
                if (editingTagId == tag.id) editingTagId = -1L
            },
            onDismiss = { confirmDelete = null },
        )
    }
}

/* ----------------------------------------------------------------------------
 * 身份选择行（点赞 / 评论 / 可见成员 / 标签成员）
 * ------------------------------------------------------------------------- */

@Composable
private fun SelectRow(
    name: String,
    tint: String,
    role: String,
    avatar: String = "",
    selected: Boolean,
    onClick: () -> Unit,
    selectedDesc: String = "已选",
    unselectedDesc: String = "未选",
) {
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
            contentDescription = if (selected) selectedDesc else unselectedDesc,
            tint = if (selected) q.primary else q.inkFaint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/* ----------------------------------------------------------------------------
 * 作者 / 点赞人 / 评论人显示：成员用实时资料，普通联系人用快照；
 * 在创建者自己的世界里，普通联系人还在的话用其实时资料；被删则回退「已离开的成员」。
 * ------------------------------------------------------------------------- */

private data class DisplayActor(val name: String, val tint: String, val avatar: String)

private fun memberActorKey(memberId: Long): String = "m:$memberId"

private fun contactActorKey(ownerMemberId: Long, contact: Contact): String =
    contact.memberId?.let { "m:$it" } ?: "c:$ownerMemberId:${contact.id}"

private fun resolveMemberActor(
    actorMemberId: Long,
    snapshotName: String,
    snapshotTint: String,
    snapshotAvatar: String,
    members: Map<Long, Member>,
): DisplayActor {
    val live = members[actorMemberId]
    if (live != null) return DisplayActor(live.name, live.tint, live.avatar)
    return DisplayActor(
        snapshotName.ifBlank { "已离开的成员" },
        snapshotTint.ifBlank { "songyan" },
        snapshotAvatar,
    )
}

private fun momentAuthorDisplay(
    moment: SharedMoment,
    viewer: Member,
    members: Map<Long, Member>,
    contacts: Map<Long, Contact>,
): DisplayActor {
    val authorMemberId = moment.authorMemberId
    if (authorMemberId != null) {
        return resolveMemberActor(authorMemberId, moment.authorName, moment.authorTint, moment.authorAvatar, members)
    }
    if (moment.ownerMemberId == viewer.id) {
        // 创建者自己的世界里，普通联系人还在的话用实时资料
        val live = contacts.values.firstOrNull {
            it.memberId == null && it.name == moment.authorName && it.tint == moment.authorTint
        }
        if (live != null) return DisplayActor(live.name, live.tint, live.avatar)
    }
    return DisplayActor(
        moment.authorName.ifBlank { "已离开的成员" },
        moment.authorTint.ifBlank { "songyan" },
        moment.authorAvatar,
    )
}

private fun actorDisplay(
    actorMemberId: Long?,
    actorContactId: Long?,
    actorOwnerMemberId: Long?,
    name: String,
    tint: String,
    avatar: String,
    viewer: Member,
    members: Map<Long, Member>,
    contacts: Map<Long, Contact>,
): DisplayActor {
    if (actorMemberId != null) {
        return resolveMemberActor(actorMemberId, name, tint, avatar, members)
    }
    if (actorContactId != null && actorOwnerMemberId == viewer.id) {
        val live = contacts[actorContactId]
        if (live != null) {
            val memberId = live.memberId
            if (memberId != null) {
                val m = members[memberId]
                if (m != null) return DisplayActor(m.name, m.tint, m.avatar)
            } else {
                return DisplayActor(live.name, live.tint, live.avatar)
            }
        }
    }
    return DisplayActor(name.ifBlank { "已离开的成员" }, tint.ifBlank { "songyan" }, avatar)
}

private fun likeActorDisplay(
    like: SharedMomentLike,
    viewer: Member,
    members: Map<Long, Member>,
    contacts: Map<Long, Contact>,
): DisplayActor = actorDisplay(
    actorMemberId = like.actorMemberId,
    actorContactId = like.actorContactId,
    actorOwnerMemberId = like.actorOwnerMemberId,
    name = like.actorName,
    tint = like.actorTint,
    avatar = like.actorAvatar,
    viewer = viewer,
    members = members,
    contacts = contacts,
)

private fun commentActorDisplay(
    comment: SharedMomentComment,
    viewer: Member,
    members: Map<Long, Member>,
    contacts: Map<Long, Contact>,
): DisplayActor = actorDisplay(
    actorMemberId = comment.actorMemberId,
    actorContactId = comment.actorContactId,
    actorOwnerMemberId = comment.actorOwnerMemberId,
    name = comment.actorName,
    tint = comment.actorTint,
    avatar = comment.actorAvatar,
    viewer = viewer,
    members = members,
    contacts = contacts,
)

/** 当前成员世界里某个身份（null = 我）的显示信息，用于发布 / 评论输入行。 */
private fun identityDisplay(contactId: Long?, me: Member, contacts: Map<Long, Contact>): DisplayActor =
    if (contactId == null) {
        DisplayActor("我", me.tint, me.avatar)
    } else {
        contacts[contactId]?.let { DisplayActor(it.name, it.tint, it.avatar) }
            ?: DisplayActor("已离开的成员", "songyan", "")
    }
