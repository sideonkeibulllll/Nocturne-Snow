package com.nocturne.snow.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.nocturne.snow.data.MentionRules
import com.nocturne.snow.media.ImageStore
import com.nocturne.snow.theme.ACCENTS
import com.nocturne.snow.theme.Accent
import com.nocturne.snow.theme.DEFAULT_ACCENT
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QRadius
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.QColors
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/* ----------------------------------------------------------------------------
 * 小工具
 * ------------------------------------------------------------------------- */

fun accentById(id: String): Accent = ACCENTS.firstOrNull { it.id == id } ?: DEFAULT_ACCENT

/** 头像上的那一个字：中文名取首字，拉丁名取首字母大写。 */
fun initialOf(name: String): String {
    val first = name.trim().firstOrNull() ?: '·'
    return if (first.code < 0x2E80) first.uppercaseChar().toString() else first.toString()
}

object TimeText {
    private fun date(ts: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    private fun fmtClock(ts: Long, zone: ZoneId): String {
        val t = Instant.ofEpochMilli(ts).atZone(zone)
        return "%02d:%02d".format(t.hour, t.minute)
    }

    private fun LocalDate.label(now: LocalDate): String = when {
        this == now -> "今天"
        this == now.minusDays(1) -> "昨天"
        this.isAfter(now.minusDays(7)) -> "星期" + "一二三四五六日"[dayOfWeek.value - 1]
        year == now.year -> "${monthValue}月${dayOfMonth}日"
        else -> "${year}年${monthValue}月${dayOfMonth}日"
    }

    /** 会话列表右侧的时间。 */
    fun listLabel(ts: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = date(ts, zone)
        val today = date(now, zone)
        return when {
            day == today -> fmtClock(ts, zone)
            day == today.minusDays(1) -> "昨天"
            else -> day.label(today)
        }
    }

    /** 聊天页里的日期分隔条。 */
    fun dayLabel(ts: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        date(ts, zone).label(date(now, zone))

    /** 朋友圈动态时间：刚刚 / N 分钟前 / N 小时前 / 昨天 HH:mm / 更早按日期。 */
    fun momentLabel(ts: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val diff = now - ts
        if (diff < 60_000L) return "刚刚"
        if (diff < 3_600_000L) return "${diff / 60_000L} 分钟前"
        val day = date(ts, zone)
        val today = date(now, zone)
        return when {
            day == today -> "${diff / 3_600_000L} 小时前"
            day == today.minusDays(1) -> "昨天 ${fmtClock(ts, zone)}"
            else -> "${day.label(today)} ${fmtClock(ts, zone)}"
        }
    }

    fun sameDay(a: Long, b: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean =
        date(a, zone) == date(b, zone)

    fun clock(ts: Long, zone: ZoneId = ZoneId.systemDefault()): String = fmtClock(ts, zone)
}

/* ----------------------------------------------------------------------------
 * 头像、背景、雪
 * ------------------------------------------------------------------------- */

@Composable
fun Avatar(name: String, tintId: String, size: Dp, modifier: Modifier = Modifier, avatar: String? = null) {
    val context = LocalContext.current
    // 自定义头像文件存在就用图片圆形裁剪显示；文件缺失或解码失败时优雅回退到色块 + 首字
    val file = remember(avatar, context) {
        avatar?.takeIf { it.isNotBlank() }?.let { ImageStore.avatarFile(context, it) }?.takeIf { it.isFile }
    }
    val bitmap by rememberBitmap(file, 256)
    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape),
        )
        return
    }
    val tint = accentById(tintId)
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(tint.seed),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initialOf(name),
            color = Color.White,
            fontSize = (size.value * 0.36f).sp,
            lineHeight = (size.value * 0.36f).sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        )
    }
}

/** 页面底色 + 两团主色柔光。 */
@Composable
fun Backdrop(modifier: Modifier = Modifier) {
    val q = LocalQ.current
    Canvas(modifier.fillMaxSize()) {
        drawRect(q.bg)
        val a = if (q.dark) 0.12f else 0.10f
        val b = if (q.dark) 0.07f else 0.06f
        val r1 = size.width * 0.85f
        val r2 = size.width * 0.75f
        drawCircle(
            Brush.radialGradient(listOf(q.primary.copy(alpha = a), Color.Transparent), Offset(size.width * 0.12f, size.height * 0.04f), r1),
            radius = r1,
            center = Offset(size.width * 0.12f, size.height * 0.04f),
        )
        drawCircle(
            Brush.radialGradient(listOf(q.primary.copy(alpha = b), Color.Transparent), Offset(size.width * 0.92f, size.height * 0.62f), r2),
            radius = r2,
            center = Offset(size.width * 0.92f, size.height * 0.62f),
        )
    }
}

private class Flake {
    val x = Math.random().toFloat()
    val y = Math.random().toFloat()
    val r = 1.2f + Math.random().toFloat() * 2.2f
    val speed = 0.035f + Math.random().toFloat() * 0.05f
    val sway = 0.004f + Math.random().toFloat() * 0.01f
    val phase = (Math.random() * 6.28).toFloat()
    val alpha = 0.35f + Math.random().toFloat() * 0.5f
}

/** 缓缓落下的雪。只在仪式性的时刻出现：引导页与换身份的雪幕。 */
@Composable
fun Snowfall(modifier: Modifier = Modifier, color: Color, count: Int = 56) {
    val flakes = remember { List(count) { Flake() } }
    // 时间轴只在绘制阶段被读取：每帧只重绘这一层，不触发重组
    val time = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (last != 0L) time.floatValue += ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
            }
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Canvas(modifier) {
        val t = time.floatValue
        flakes.forEach { f ->
            val y = (f.y + f.speed * t) % 1f
            val x = f.x + kotlin.math.sin((t * 0.9f + f.phase).toDouble()).toFloat() * f.sway * 40f
            drawCircle(
                color = color.copy(alpha = f.alpha),
                radius = with(density) { f.r.dp.toPx() },
                center = Offset(x * size.width, y * size.height),
            )
        }
    }
}

/* ----------------------------------------------------------------------------
 * 提示条（应用内 Toast）
 * ------------------------------------------------------------------------- */

val LocalToast = compositionLocalOf<(String) -> Unit> { {} }

@Composable
fun ToastHost(content: @Composable () -> Unit) {
    val q = LocalQ.current
    var message by remember { mutableStateOf<String?>(null) }
    var ticket by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val send: (String) -> Unit = remember {
        { text ->
            message = text
            ticket++
        }
    }
    LaunchedEffect(ticket) {
        if (message != null) {
            delay(1800)
            message = null
        }
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalToast provides send) {
            content()
        }
        AnimatedVisibility(
            visible = message != null,
            enter = fadeIn(tween(240, easing = QEase.decel)) + slideInVertically(tween(240, easing = QEase.decel)) { it / 3 },
            exit = fadeOut(tween(160, easing = QEase.accel)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Row(
                Modifier
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(bottom = 88.dp)
                    .clip(CircleShape)
                    .background(q.ink)
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(QIcons.info, contentDescription = null, tint = q.bg, modifier = Modifier.size(14.dp))
                Text(message ?: "", color = q.bg, style = QType.small, maxLines = 2)
            }
        }
    }
}

/* ----------------------------------------------------------------------------
 * 底部弹层 / 确认框 / 开关行 / 输入框
 * ------------------------------------------------------------------------- */

/** 青岚样式的底部弹层：顶部 28dp 圆角，手柄，随键盘上移。 */
@Composable
fun QSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val q = LocalQ.current
    val state = remember { MutableTransitionState(false) }
    LaunchedEffect(Unit) { state.targetState = true }
    BackHandler { state.targetState = false }
    LaunchedEffect(state.isIdle, state.currentState) {
        if (state.isIdle && !state.currentState) onDismiss()
    }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(q.ink.copy(alpha = if (q.dark) 0.50f else 0.28f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { state.targetState = false },
        )
        AnimatedVisibility(
            visibleState = state,
            enter = slideInVertically(tween(260, easing = QEase.emphasized)) { it },
            exit = slideOutVertically(tween(200, easing = QEase.accel)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(q.surface)
                    .border(1.dp, q.lineSoft, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp),
            ) {
                Box(
                    Modifier
                        .padding(top = 12.dp, bottom = 16.dp)
                        .size(36.dp, 4.dp)
                        .clip(CircleShape)
                        .background(q.line),
                )
                if (title != null) {
                    Text(title, style = QType.h2, color = q.ink)
                }
                if (subtitle != null) {
                    Text(subtitle, style = QType.small, color = q.inkSoft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                }
                Spacer(Modifier.height(if (title == null) 0.dp else 16.dp))
                content()
            }
        }
    }
}

/** 确认框。danger=true 时只把文字与按钮染成错误色。 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
) {
    val q = LocalQ.current
    Dialog(onDismissRequest = onDismiss) {
        Panel(
            modifier = Modifier.fillMaxWidth(),
            padding = 20.dp,
            radius = 22.dp,
        ) {
            Column {
                Text(if (danger) title else title, style = QType.h3, color = if (danger) q.error else q.ink)
                Text(body, style = QType.small, color = q.inkSoft, modifier = Modifier.padding(top = 8.dp))
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    QButton("先不", onDismiss, variant = BtnVariant.Tonal, size = BtnSize.Sm)
                    QButton(confirmText, { onConfirm(); onDismiss() }, variant = if (danger) BtnVariant.Danger else BtnVariant.Filled, size = BtnSize.Sm)
                }
            }
        }
    }
}

/** 资料卡下面的一行：左标题 + 可选说明，右控件。 */
@Composable
fun SwitchRow(
    title: String,
    desc: String? = null,
    checked: Boolean,
    tint: Color? = null,
    onChange: (Boolean) -> Unit,
) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .heightIn(min = 48.dp)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = QType.sub, color = tint ?: q.ink)
            if (desc != null) Text(desc, style = QType.small, color = q.inkFaint)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedTrackColor = q.primary,
                checkedThumbColor = q.onPrimary,
                uncheckedTrackColor = q.surfaceHigh,
                uncheckedBorderColor = q.line,
                uncheckedThumbColor = q.surface,
            ),
        )
    }
}

/** 青岚输入框。 */
@Composable
fun QField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    password: Boolean = false,
) {
    val q = LocalQ.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        textStyle = QType.body.copy(color = q.ink),
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        interactionSource = interaction,
        cursorBrush = SolidColor(q.primary),
        decorationBox = { inner ->
            QFieldFrame(
                focused = focused,
                empty = value.isEmpty(),
                placeholder = placeholder,
                leading = leading,
                trailing = trailing,
                inner = inner,
            )
        },
    )
}

/** 带光标/选区与自定义 visualTransformation 的青岚输入框（聊天输入栏的 @ 高亮与光标处插入用）。 */
@Composable
fun QField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val q = LocalQ.current
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        textStyle = QType.body.copy(color = q.ink),
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else maxLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        interactionSource = interaction,
        cursorBrush = SolidColor(q.primary),
        decorationBox = { inner ->
            QFieldFrame(
                focused = focused,
                empty = value.text.isEmpty(),
                placeholder = placeholder,
                leading = leading,
                trailing = trailing,
                inner = inner,
                multiline = !singleLine,
            )
        },
    )
}

@Composable
private fun QFieldFrame(
    focused: Boolean,
    empty: Boolean,
    placeholder: String,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    inner: @Composable () -> Unit,
    multiline: Boolean = false,
) {
    val q = LocalQ.current
    val border by androidx.compose.animation.animateColorAsState(
        if (focused) q.primary else q.line,
        tween(180, easing = QEase.standard),
        label = "fieldBorder",
    )
    Row(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(q.surfaceLow)
            .border(if (focused) 1.5.dp else 1.dp, border, RoundedCornerShape(16.dp))
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = if (multiline) 8.dp else 10.dp),
        verticalAlignment = if (multiline) Alignment.Bottom else Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (empty) Text(placeholder, style = QType.body, color = q.inkFaint)
            inner()
        }
        trailing?.invoke()
    }
}

/** 长按约 0.4～0.5 秒：触发一次轻震动并回调（不弹二次菜单）。 */
@Composable
fun Modifier.mentionLongPress(onLongPress: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(onLongPress)
    return pointerInput(Unit) {
        detectTapGestures(
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                current()
            },
        )
    }
}

/** 把文本里的「@名字」用强调色加粗，其余保持原样。 */
fun mentionAnnotated(text: String, names: List<String>, color: Color): AnnotatedString =
    buildAnnotatedString {
        append(text)
        MentionRules.findMentionRanges(text, names).forEach { range ->
            addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), range.first, range.last + 1)
        }
    }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val q = LocalQ.current
    Text(
        text,
        style = QType.over,
        color = q.inkFaint,
        modifier = modifier.padding(start = 16.dp, top = 28.dp, bottom = 8.dp),
    )
}

@Composable
fun InfoBanner(text: String, modifier: Modifier = Modifier) {
    val q = LocalQ.current
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(q.soft)
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(QIcons.info, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
        Text(text, style = QType.small, color = q.onContainer)
    }
}

/** 把媒体目录里的图片读成位图（带缓存）；targetPx 控制解码尺寸，头像之类小图可以传小一点。 */
@Composable
fun rememberBitmap(file: File?, targetPx: Int = 1440): State<Bitmap?> =
    produceState<Bitmap?>(null, file, targetPx) { value = file?.let { runCatching { ImageStore.load(it, targetPx) }.getOrNull() } }
