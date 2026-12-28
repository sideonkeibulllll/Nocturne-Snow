package com.nocturne.snow.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.BuiltinSticker
import com.nocturne.snow.data.BuiltinStickers
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.PathCmd
import com.nocturne.snow.data.Sticker
import com.nocturne.snow.data.StickerArt
import com.nocturne.snow.data.StickerInk
import com.nocturne.snow.data.StickerOp
import com.nocturne.snow.data.builtinSticker
import com.nocturne.snow.theme.InkBlack
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QColors
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.mix
import kotlin.math.cos
import kotlin.math.sin

/* ----------------------------------------------------------------------------
 * 内置表情：青岚风格，图形描述在 data/StickerArt.kt 里（Compose 与 Bitmap 共用同一份指令）
 * 面板与消息渲染共用同一套定义与绘制函数。
 * ------------------------------------------------------------------------- */

/** 画一个内置表情：圆角小卡片 + 手绘图形 + 主题字，颜色全部来自 LocalQ 与 ACCENTS，深浅色都清楚。 */
@Composable
internal fun BuiltinStickerArt(sticker: BuiltinSticker, modifier: Modifier = Modifier) {
    val q = LocalQ.current
    val accent = accentById(sticker.accent)
    val seed = if (q.dark) accent.seedDark else accent.seed
    val tile = if (q.dark) mix(seed, q.surface, 0.80f) else mix(seed, Color.White, 0.86f)
    val ink = if (q.dark) mix(seed, Color.White, 0.30f) else mix(seed, InkBlack, 0.18f)
    val labelColor = if (q.dark) mix(seed, Color.White, 0.62f) else mix(seed, InkBlack, 0.30f)
    val shape = RoundedCornerShape(percent = 26)
    BoxWithConstraints(
        modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(tile)
            .border(1.dp, seed.copy(alpha = 0.35f), shape),
        contentAlignment = Alignment.Center,
    ) {
        val unit = maxWidth
        val density = LocalDensity.current
        Canvas(Modifier.fillMaxSize()) {
            drawStickerOps(StickerArt.ops(sticker.id), seed, ink, tile, q.warning)
        }
        Text(
            sticker.name,
            color = labelColor,
            fontSize = with(density) { (unit * (if (sticker.name.length > 1) 0.19f else 0.23f)).toSp() },
            lineHeight = with(density) { (unit * 0.25f).toSp() },
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = unit * 0.09f),
        )
    }
}

/** 把 data/StickerArt.kt 里的归一化图形指令画到 Compose Canvas 上。 */
private fun DrawScope.drawStickerOps(ops: List<StickerOp>, seed: Color, ink: Color, tile: Color, warning: Color) {
    val w = size.width
    val h = size.height
    val u = size.minDimension
    fun inkOf(role: StickerInk): Color = when (role) {
        StickerInk.SEED -> seed
        StickerInk.INK -> ink
        StickerInk.TILE -> tile
        StickerInk.WARNING -> warning
    }
    fun buildPath(commands: List<PathCmd>): Path = Path().apply {
        commands.forEach { cmd ->
            when (cmd) {
                is PathCmd.MoveTo -> moveTo(cmd.x * w, cmd.y * h)
                is PathCmd.LineTo -> lineTo(cmd.x * w, cmd.y * h)
                is PathCmd.CubicTo -> cubicTo(cmd.x1 * w, cmd.y1 * h, cmd.x2 * w, cmd.y2 * h, cmd.x3 * w, cmd.y3 * h)
                is PathCmd.QuadTo -> quadraticTo(cmd.cx * w, cmd.cy * h, cmd.x * w, cmd.y * h)
                PathCmd.Close -> close()
            }
        }
    }
    ops.forEach { op ->
        val color = inkOf(op.color).copy(alpha = op.alpha.coerceIn(0f, 1f))
        when (op) {
            is StickerOp.Line -> drawLine(
                color,
                Offset(op.x1 * w, op.y1 * h),
                Offset(op.x2 * w, op.y2 * h),
                strokeWidth = op.width * u,
                cap = if (op.round) StrokeCap.Round else StrokeCap.Butt,
            )
            is StickerOp.Circle -> {
                val center = Offset(op.cx * w, op.cy * h)
                if (op.strokeWidth > 0f) {
                    drawCircle(color, radius = op.radius * u, center = center, style = Stroke(width = op.strokeWidth * u))
                } else {
                    drawCircle(color, radius = op.radius * u, center = center)
                }
            }
            is StickerOp.RoundRect -> drawRoundRect(
                color,
                topLeft = Offset(op.left * w, op.top * h),
                size = Size(op.width * w, op.height * h),
                cornerRadius = CornerRadius(op.radius * u),
            )
            is StickerOp.Arc -> drawArc(
                color,
                startAngle = op.startAngle,
                sweepAngle = op.sweepAngle,
                useCenter = false,
                topLeft = Offset(op.left * w, op.top * h),
                size = Size(op.width * w, op.height * h),
                style = Stroke(width = op.strokeWidth * u, cap = StrokeCap.Round),
            )
            is StickerOp.ShapePath -> {
                val path = buildPath(op.commands)
                if (op.strokeWidth > 0f) {
                    drawPath(path, color, style = Stroke(width = op.strokeWidth * u, cap = StrokeCap.Round))
                } else {
                    drawPath(path, color)
                }
            }
        }
    }
}

/* ----------------------------------------------------------------------------
 * 消息里的表情与自定义表情图片
 * ------------------------------------------------------------------------- */

/** 消息气泡里的表情：内置按 `builtin:<id>` 重绘；自定义按成员媒体目录里的 stickers/ 图片加载。 */
@Composable
internal fun StickerBubbleArt(
    text: String,
    media: String?,
    store: MemberStore,
    tick: Any? = null,
    size: Dp = 120.dp,
) {
    val builtin = builtinSticker(Content.builtinStickerId(text))
    if (builtin != null) {
        BuiltinStickerArt(builtin, Modifier.size(size))
        return
    }
    StickerMediaArt(
        media = media,
        store = store,
        modifier = Modifier.size(size),
        tick = tick,
        radius = size * 0.22f,
    )
}

/**
 * 自定义表情图片。文件被删掉（表情被删除）或读不出来时显示占位，不崩溃。
 * [tick] 变化时会重新确认文件是否还在（删除表情后历史消息能立刻降级成占位）。
 */
@Composable
internal fun StickerMediaArt(
    media: String?,
    store: MemberStore,
    modifier: Modifier = Modifier,
    tick: Any? = null,
    radius: Dp = 18.dp,
    compact: Boolean = false,
) {
    val q = LocalQ.current
    val shape = RoundedCornerShape(radius)
    val file = media?.let { store.mediaFile(it) }
    val present = remember(media, tick) { file != null && file.exists() }
    if (!present) {
        Box(
            modifier.clip(shape).background(q.surfaceLow).border(1.dp, q.line, shape),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    QIcons.sticker,
                    contentDescription = null,
                    tint = q.inkFaint,
                    modifier = Modifier.size(if (compact) 16.dp else 22.dp),
                )
                Text(
                    if (compact) "已删除" else "表情已删除",
                    style = if (compact) QType.monoSmall else QType.small,
                    color = q.inkFaint,
                    maxLines = 1,
                )
            }
        }
        return
    }
    val bitmap by rememberBitmap(file)
    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "自定义表情",
            contentScale = ContentScale.Fit,
            modifier = modifier.clip(shape).background(q.surfaceLow),
        )
    } else {
        Box(modifier.clip(shape).background(q.surfaceLow), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = q.primary, strokeWidth = 1.5.dp)
        }
    }
}

/* ----------------------------------------------------------------------------
 * 表情面板：内置 + 我的（添加 / 长按删除）
 * ------------------------------------------------------------------------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPanel(
    store: MemberStore,
    stickers: List<Sticker>,
    onSendBuiltin: (BuiltinSticker) -> Unit,
    onSendCustom: (Sticker) -> Unit,
    onAdd: () -> Unit,
    onDelete: (Sticker) -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = LocalQ.current
    val shape = RoundedCornerShape(20.dp)
    val cols = 5
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(shape)
            .background(q.surface)
            .border(1.dp, q.lineSoft, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("内置", style = QType.over, color = q.inkFaint)
            Spacer(Modifier.weight(1f))
            Text("点一下直接发出", style = QType.small, color = q.inkFaint)
        }
        Spacer(Modifier.height(8.dp))
        BuiltinStickers.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { sticker ->
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSendBuiltin(sticker) },
                    ) {
                        BuiltinStickerArt(sticker, Modifier.fillMaxSize())
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(2.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("我的", style = QType.over, color = q.inkFaint)
            Spacer(Modifier.weight(1f))
            Text(if (stickers.isEmpty()) "从相册添加" else "长按可删除", style = QType.small, color = q.inkFaint)
        }
        Spacer(Modifier.height(8.dp))
        val cells = listOf<Sticker?>(null) + stickers
        cells.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { cell ->
                    if (cell == null) {
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(q.surfaceLow)
                                .border(1.dp, q.line, RoundedCornerShape(16.dp))
                                .clickable(onClick = onAdd),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    QIcons.plus,
                                    contentDescription = "添加表情",
                                    tint = q.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text("添加", style = QType.monoSmall, color = q.inkSoft)
                            }
                        }
                    } else {
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .combinedClickable(
                                    onClick = { onSendCustom(cell) },
                                    onLongClick = { onDelete(cell) },
                                ),
                        ) {
                            StickerMediaArt(
                                media = store.stickerMediaPath(cell.file),
                                store = store,
                                modifier = Modifier.fillMaxSize(),
                                tick = stickers,
                                radius = 16.dp,
                                compact = true,
                            )
                        }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
