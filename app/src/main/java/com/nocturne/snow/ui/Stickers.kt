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
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.MemberStore
import com.nocturne.snow.data.Sticker
import com.nocturne.snow.theme.InkBlack
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QColors
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.mix
import kotlin.math.cos
import kotlin.math.sin

/* ----------------------------------------------------------------------------
 * 内置表情：青岚风格，全部用 Compose Canvas 手绘（不用 emoji 字符、不联网、不依赖外部素材）
 * 面板与消息渲染共用同一套定义与绘制函数。
 * ------------------------------------------------------------------------- */

/** 一个内置表情：id 落进消息的 `text = "builtin:<id>"`，name 是显示名，accent 取 ACCENTS 里的强调色。 */
data class BuiltinSticker(val id: String, val name: String, val accent: String)

val BuiltinStickers: List<BuiltinSticker> = listOf(
    BuiltinSticker("moon", "月", "dianqing"),
    BuiltinSticker("snow", "雪", "qinglan"),
    BuiltinSticker("tea", "茶", "jingui"),
    BuiltinSticker("lamp", "灯", "zhusha"),
    BuiltinSticker("sleepy", "困", "zitan"),
    BuiltinSticker("wind", "风", "qinglan"),
    BuiltinSticker("quiet", "静", "songyan"),
    BuiltinSticker("night", "晚安", "dianqing"),
    BuiltinSticker("rain", "雨", "dianqing"),
    BuiltinSticker("miss", "念", "zhusha"),
)

fun builtinSticker(id: String?): BuiltinSticker? =
    if (id == null) null else BuiltinStickers.firstOrNull { it.id == id }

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
            drawStickerMotif(sticker.id, seed, ink, tile, q)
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

private fun DrawScope.drawStickerMotif(id: String, seed: Color, ink: Color, tile: Color, q: QColors) {
    val u = size.minDimension
    val cx = size.width / 2f
    val cy = size.height * 0.37f
    val r = u * 0.185f
    val stroke = u * 0.045f

    fun at(x: Float, y: Float) = Offset(cx + r * x, cy + r * y)
    fun star(x: Float, y: Float, s: Float) {
        val p = at(x, y)
        val d = r * s
        drawLine(seed, Offset(p.x - d, p.y), Offset(p.x + d, p.y), strokeWidth = stroke * 0.7f, cap = StrokeCap.Round)
        drawLine(seed, Offset(p.x, p.y - d), Offset(p.x, p.y + d), strokeWidth = stroke * 0.7f, cap = StrokeCap.Round)
    }

    when (id) {
        "moon" -> {
            drawCircle(seed, radius = r, center = Offset(cx, cy))
            drawCircle(tile, radius = r * 0.82f, center = at(0.42f, -0.18f))
            star(0.82f, -0.62f, 0.16f)
            star(0.42f, 0.72f, 0.10f)
        }
        "snow" -> {
            for (i in 0 until 6) {
                val a = Math.toRadians(i * 60.0)
                val dx = cos(a).toFloat()
                val dy = sin(a).toFloat()
                drawLine(seed, at(dx * 0.22f, dy * 0.22f), at(dx, dy), strokeWidth = stroke, cap = StrokeCap.Round)
                val bx = dx * 0.66f
                val by = dy * 0.66f
                val a1 = a + Math.toRadians(45.0)
                val a2 = a - Math.toRadians(45.0)
                drawLine(
                    seed,
                    at(bx, by),
                    at(bx + cos(a1).toFloat() * 0.30f, by + sin(a1).toFloat() * 0.30f),
                    strokeWidth = stroke * 0.75f,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    seed,
                    at(bx, by),
                    at(bx + cos(a2).toFloat() * 0.30f, by + sin(a2).toFloat() * 0.30f),
                    strokeWidth = stroke * 0.75f,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(ink, radius = u * 0.035f, center = Offset(cx, cy))
        }
        "tea" -> {
            val steam = Path().apply {
                moveTo(cx - r * 0.34f, cy - r * 0.30f)
                cubicTo(cx - r * 0.52f, cy - r * 0.62f, cx - r * 0.14f, cy - r * 0.78f, cx - r * 0.34f, cy - r * 1.08f)
                moveTo(cx + r * 0.34f, cy - r * 0.30f)
                cubicTo(cx + r * 0.16f, cy - r * 0.62f, cx + r * 0.52f, cy - r * 0.78f, cx + r * 0.34f, cy - r * 1.08f)
            }
            drawPath(steam, seed.copy(alpha = 0.55f), style = Stroke(width = stroke * 0.8f, cap = StrokeCap.Round))
            val cupW = r * 1.45f
            val cupH = r * 1.0f
            drawRoundRect(
                seed,
                topLeft = Offset(cx - cupW / 2f, cy - r * 0.18f),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(r * 0.34f),
            )
            drawArc(
                seed,
                startAngle = -72f,
                sweepAngle = 144f,
                useCenter = false,
                topLeft = Offset(cx + cupW / 2f - r * 0.30f, cy + r * 0.02f),
                size = Size(r * 0.78f, r * 0.78f),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawLine(
                seed.copy(alpha = 0.45f),
                Offset(cx - r * 1.0f, cy + r * 1.06f),
                Offset(cx + r * 1.0f, cy + r * 1.06f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(tile.copy(alpha = 0.5f), radius = r * 0.11f, center = at(-0.30f, 0.14f))
        }
        "lamp" -> {
            drawCircle(q.warning.copy(alpha = 0.20f), radius = r * 1.45f, center = at(0f, 0.10f))
            drawRoundRect(
                seed,
                topLeft = Offset(cx - r * 0.60f, cy - r * 0.55f),
                size = Size(r * 1.20f, r * 1.35f),
                cornerRadius = CornerRadius(r * 0.42f),
            )
            drawRoundRect(
                ink,
                topLeft = Offset(cx - r * 0.38f, cy - r * 0.78f),
                size = Size(r * 0.76f, r * 0.22f),
                cornerRadius = CornerRadius(r * 0.10f),
            )
            drawRoundRect(
                ink,
                topLeft = Offset(cx - r * 0.38f, cy + r * 0.74f),
                size = Size(r * 0.76f, r * 0.22f),
                cornerRadius = CornerRadius(r * 0.10f),
            )
            drawLine(q.warning, at(0f, 0.96f), at(0f, 1.34f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawCircle(q.warning, radius = r * 0.26f, center = at(0f, 0.10f))
            drawCircle(tile.copy(alpha = 0.75f), radius = r * 0.11f, center = at(0f, 0.10f))
        }
        "sleepy" -> {
            val eye = Path().apply {
                moveTo(cx - r * 0.92f, cy - r * 0.05f)
                quadraticTo(cx, cy + r * 0.80f, cx + r * 0.92f, cy - r * 0.05f)
            }
            drawPath(eye, seed, style = Stroke(width = stroke * 1.15f, cap = StrokeCap.Round))
            listOf(-0.55f, 0f, 0.55f).forEach { k ->
                val ax = cx + r * k
                val ay = cy + r * (0.40f - kotlin.math.abs(k) * 0.20f)
                drawLine(
                    seed,
                    Offset(ax, ay),
                    Offset(ax + r * k * 0.22f, ay + r * 0.28f),
                    strokeWidth = stroke * 0.7f,
                    cap = StrokeCap.Round,
                )
            }
            fun z(ox: Float, oy: Float, s: Float) {
                drawLine(ink, at(ox, oy), at(ox + s, oy), strokeWidth = stroke * 0.75f, cap = StrokeCap.Round)
                drawLine(ink, at(ox + s, oy), at(ox, oy + s), strokeWidth = stroke * 0.75f, cap = StrokeCap.Round)
                drawLine(ink, at(ox, oy + s), at(ox + s, oy + s), strokeWidth = stroke * 0.75f, cap = StrokeCap.Round)
            }
            z(0.42f, -1.02f, 0.34f)
            z(1.00f, -1.42f, 0.25f)
        }
        "wind" -> {
            val w1 = Path().apply {
                moveTo(cx - r * 1.10f, cy - r * 0.40f)
                cubicTo(cx - r * 0.30f, cy - r * 0.78f, cx + r * 0.50f, cy - r * 0.48f, cx + r * 0.34f, cy - r * 0.10f)
                cubicTo(cx + r * 0.22f, cy + r * 0.16f, cx - r * 0.10f, cy + r * 0.08f, cx + r * 0.02f, cy - r * 0.14f)
            }
            val w2 = Path().apply {
                moveTo(cx - r * 1.14f, cy + r * 0.22f)
                cubicTo(cx - r * 0.30f, cy + r * 0.04f, cx + r * 0.40f, cy + r * 0.30f, cx + r * 1.06f, cy + r * 0.08f)
            }
            val w3 = Path().apply {
                moveTo(cx - r * 0.86f, cy + r * 0.70f)
                cubicTo(cx - r * 0.20f, cy + r * 0.62f, cx + r * 0.20f, cy + r * 0.80f, cx + r * 0.62f, cy + r * 0.68f)
            }
            drawPath(w1, seed, style = Stroke(width = stroke, cap = StrokeCap.Round))
            drawPath(w2, seed, style = Stroke(width = stroke, cap = StrokeCap.Round))
            drawPath(w3, seed.copy(alpha = 0.55f), style = Stroke(width = stroke * 0.8f, cap = StrokeCap.Round))
            val leaf = Path().apply {
                moveTo(cx + r * 0.50f, cy - r * 0.88f)
                quadraticTo(cx + r * 1.02f, cy - r * 1.02f, cx + r * 0.98f, cy - r * 0.46f)
                quadraticTo(cx + r * 0.56f, cy - r * 0.46f, cx + r * 0.50f, cy - r * 0.88f)
                close()
            }
            drawPath(leaf, ink.copy(alpha = 0.85f))
        }
        "quiet" -> {
            drawCircle(seed, radius = r * 0.20f, center = Offset(cx, cy))
            drawCircle(seed.copy(alpha = 0.62f), radius = r * 0.55f, center = Offset(cx, cy), style = Stroke(width = stroke))
            drawCircle(seed.copy(alpha = 0.36f), radius = r * 0.88f, center = Offset(cx, cy), style = Stroke(width = stroke * 0.8f))
            drawCircle(seed.copy(alpha = 0.20f), radius = r * 1.16f, center = Offset(cx, cy), style = Stroke(width = stroke * 0.65f))
        }
        "night" -> {
            val mr = r * 0.86f
            drawCircle(seed, radius = mr, center = Offset(cx - r * 0.18f, cy))
            drawCircle(tile, radius = mr * 0.82f, center = Offset(cx - r * 0.18f + mr * 0.42f, cy - mr * 0.18f))
            star(0.82f, -0.58f, 0.17f)
            star(0.46f, 0.42f, 0.11f)
            star(1.06f, 0.16f, 0.10f)
        }
        "rain" -> {
            drawCircle(seed, radius = r * 0.42f, center = at(-0.48f, 0.04f))
            drawCircle(seed, radius = r * 0.56f, center = at(0.04f, -0.22f))
            drawCircle(seed, radius = r * 0.38f, center = at(0.56f, 0.06f))
            drawRoundRect(
                seed,
                topLeft = Offset(cx - r * 0.48f, cy + r * 0.04f),
                size = Size(r * 1.04f, r * 0.42f),
                cornerRadius = CornerRadius(r * 0.21f),
            )
            listOf(-0.50f, 0f, 0.50f).forEach { k ->
                drawLine(
                    ink,
                    at(k, 0.70f),
                    at(k - 0.16f, 1.10f),
                    strokeWidth = stroke * 0.85f,
                    cap = StrokeCap.Round,
                )
            }
        }
        "miss" -> {
            val hs = r * 0.95f
            val heart = Path().apply {
                moveTo(cx, cy + hs * 0.86f)
                cubicTo(cx - hs * 1.50f, cy + hs * 0.04f, cx - hs * 0.86f, cy - hs * 1.06f, cx, cy - hs * 0.34f)
                cubicTo(cx + hs * 0.86f, cy - hs * 1.06f, cx + hs * 1.50f, cy + hs * 0.04f, cx, cy + hs * 0.86f)
                close()
            }
            drawPath(heart, seed)
            drawCircle(tile.copy(alpha = 0.45f), radius = hs * 0.12f, center = Offset(cx - hs * 0.42f, cy - hs * 0.22f))
        }
        else -> drawCircle(seed, radius = r * 0.6f, center = Offset(cx, cy))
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
