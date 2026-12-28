package com.nocturne.snow.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.nocturne.snow.theme.ACCENTS
import com.nocturne.snow.theme.DEFAULT_ACCENT
import com.nocturne.snow.theme.InkBlack
import com.nocturne.snow.theme.buildPalette
import com.nocturne.snow.theme.mix
import kotlin.math.cos
import kotlin.math.sin

/**
 * 内置表情：元数据 + 可复用的矢量图形描述。
 *
 * 同一份 [StickerOp] 列表既给 Compose Canvas 画（ui/Stickers.kt），
 * 也能用 android.graphics 渲染成 Bitmap 给 AI 看图 / 收进表情库。
 * 坐标全部归一化到 0..1 的方形里，与设备像素密度无关。
 */

/** 一个内置表情：id 落进消息的 `text = "builtin:<id>"`，name 是显示名，accent 取 ACCENTS 里的强调色。 */
data class BuiltinSticker(
    val id: String,
    val name: String,
    val accent: String,
    /** 给 AI 检索与理解用的中文描述（名称、情绪、适用场景）。 */
    val description: String = "",
    val keywords: List<String> = emptyList(),
)

val BuiltinStickers: List<BuiltinSticker> = listOf(
    BuiltinSticker(
        "moon", "月", "dianqing",
        "夜空里的弯月和星星，安静、清冷，适合夜里想对方、独自发呆或轻轻道晚安时用",
        listOf("月亮", "弯月", "夜空", "星星", "安静", "清冷", "夜晚"),
    ),
    BuiltinSticker(
        "snow", "雪", "qinglan",
        "一片六角雪花，干净、轻盈、安静，适合下雪天、冬天或心情平静时用",
        listOf("雪花", "下雪", "冬天", "干净", "轻盈", "安静"),
    ),
    BuiltinSticker(
        "tea", "茶", "jingui",
        "一杯冒着热气的茶，温暖、惬意、放松，适合休息、喝茶、安慰对方或慢慢聊天时用",
        listOf("茶杯", "热茶", "热气", "温暖", "惬意", "休息", "放松"),
    ),
    BuiltinSticker(
        "lamp", "灯", "zhusha",
        "一盏亮着的小灯，温暖、陪伴、守候，适合深夜、想对方或给彼此一点光时用",
        listOf("台灯", "灯光", "深夜", "陪伴", "温暖", "守候"),
    ),
    BuiltinSticker(
        "sleepy", "困", "zitan",
        "半闭着的眼睛和 Zzz，表示困了、想睡觉、打哈欠、没精神",
        listOf("困了", "睡觉", "打哈欠", "没精神", "熬夜", "想睡"),
    ),
    BuiltinSticker(
        "wind", "风", "qinglan",
        "几缕风吹过和一片叶子，轻快、自由、清爽，适合轻松、出门或心情舒畅时用",
        listOf("微风", "风", "叶子", "轻快", "自由", "清爽", "出门"),
    ),
    BuiltinSticker(
        "quiet", "静", "songyan",
        "一圈圈涟漪，安静、平和、淡定，适合不想说话、安静待着或安抚对方时用",
        listOf("安静", "平静", "涟漪", "淡定", "陪伴", "安抚", "不说话"),
    ),
    BuiltinSticker(
        "night", "晚安", "dianqing",
        "月牙和星星组成的夜空，适合说晚安、睡前道别、结束今天的聊天时用",
        listOf("晚安", "月牙", "星星", "夜空", "睡前", "道别", "睡觉"),
    ),
    BuiltinSticker(
        "rain", "雨", "dianqing",
        "一朵云和落下的雨滴，有点低落或安静，适合下雨天、想倾诉、想被陪伴时用",
        listOf("下雨", "雨滴", "云", "雨天", "低落", "倾诉", "陪伴"),
    ),
    BuiltinSticker(
        "miss", "念", "zhusha",
        "一颗红色的心，表达想念、喜欢、关心，适合想对方、撒娇或表达心意时用",
        listOf("想念", "念", "爱心", "喜欢", "关心", "撒娇", "心意"),
    ),
)

fun builtinSticker(id: String?): BuiltinSticker? =
    if (id == null) null else BuiltinStickers.firstOrNull { it.id == id }

/** 按名字（如「晚安」）找内置表情；也接受 id。 */
fun builtinStickerByName(name: String?): BuiltinSticker? {
    val clean = name?.trim().orEmpty()
    if (clean.isEmpty()) return null
    return BuiltinStickers.firstOrNull { it.name == clean } ?: BuiltinStickers.firstOrNull { it.id == clean }
}

/* ----------------------------------------------------------------------------
 * 矢量图形描述（归一化坐标 0..1）
 * ------------------------------------------------------------------------- */

enum class StickerInk { SEED, INK, TILE, WARNING }

sealed class PathCmd {
    data class MoveTo(val x: Float, val y: Float) : PathCmd()
    data class LineTo(val x: Float, val y: Float) : PathCmd()
    data class CubicTo(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x3: Float, val y3: Float) : PathCmd()
    data class QuadTo(val cx: Float, val cy: Float, val x: Float, val y: Float) : PathCmd()
    data object Close : PathCmd()
}

sealed class StickerOp {
    abstract val color: StickerInk
    abstract val alpha: Float

    data class Line(
        override val color: StickerInk,
        override val alpha: Float = 1f,
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val width: Float,
        val round: Boolean = true,
    ) : StickerOp()

    data class Circle(
        override val color: StickerInk,
        override val alpha: Float = 1f,
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val strokeWidth: Float = 0f,
    ) : StickerOp()

    data class RoundRect(
        override val color: StickerInk,
        override val alpha: Float = 1f,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
        val radius: Float,
    ) : StickerOp()

    data class Arc(
        override val color: StickerInk,
        override val alpha: Float = 1f,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
        val startAngle: Float,
        val sweepAngle: Float,
        val strokeWidth: Float,
    ) : StickerOp()

    data class ShapePath(
        override val color: StickerInk,
        override val alpha: Float = 1f,
        val commands: List<PathCmd>,
        val strokeWidth: Float = 0f,
    ) : StickerOp()
}

object StickerArt {
    private const val CX = 0.5f
    private const val CY = 0.37f
    private const val R = 0.185f
    private const val STROKE = 0.045f

    private fun ax(x: Float): Float = CX + R * x
    private fun ay(y: Float): Float = CY + R * y

    private fun line(
        color: StickerInk,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        width: Float,
        alpha: Float = 1f,
        round: Boolean = true,
    ): StickerOp.Line = StickerOp.Line(color, alpha, x1, y1, x2, y2, width, round)

    private fun lineAt(
        color: StickerInk,
        ox: Float,
        oy: Float,
        ex: Float,
        ey: Float,
        width: Float,
        alpha: Float = 1f,
    ): StickerOp.Line = line(color, ax(ox), ay(oy), ax(ex), ay(ey), width, alpha)

    private fun circle(
        color: StickerInk,
        cx: Float,
        cy: Float,
        radius: Float,
        strokeWidth: Float = 0f,
        alpha: Float = 1f,
    ): StickerOp.Circle = StickerOp.Circle(color, alpha, cx, cy, radius, strokeWidth)

    private fun circleAt(
        color: StickerInk,
        x: Float,
        y: Float,
        radius: Float,
        alpha: Float = 1f,
    ): StickerOp.Circle = StickerOp.Circle(color, alpha, ax(x), ay(y), radius)

    private fun star(out: MutableList<StickerOp>, x: Float, y: Float, s: Float) {
        val px = ax(x)
        val py = ay(y)
        val d = R * s
        out += line(StickerInk.SEED, px - d, py, px + d, py, STROKE * 0.7f)
        out += line(StickerInk.SEED, px, py - d, px, py + d, STROKE * 0.7f)
    }

    /** 某个内置表情的绘制指令；未知 id 退回一个小圆点。 */
    fun ops(id: String): List<StickerOp> {
        val out = ArrayList<StickerOp>()
        when (id) {
            "moon" -> {
                out += circle(StickerInk.SEED, CX, CY, R)
                out += circleAt(StickerInk.TILE, 0.42f, -0.18f, R * 0.82f)
                star(out, 0.82f, -0.62f, 0.16f)
                star(out, 0.42f, 0.72f, 0.10f)
            }
            "snow" -> {
                for (i in 0 until 6) {
                    val a = Math.toRadians(i * 60.0)
                    val dx = cos(a).toFloat()
                    val dy = sin(a).toFloat()
                    out += lineAt(StickerInk.SEED, dx * 0.22f, dy * 0.22f, dx, dy, STROKE)
                    val bx = dx * 0.66f
                    val by = dy * 0.66f
                    val a1 = a + Math.toRadians(45.0)
                    val a2 = a - Math.toRadians(45.0)
                    out += lineAt(
                        StickerInk.SEED, bx, by,
                        bx + cos(a1).toFloat() * 0.30f, by + sin(a1).toFloat() * 0.30f,
                        STROKE * 0.75f,
                    )
                    out += lineAt(
                        StickerInk.SEED, bx, by,
                        bx + cos(a2).toFloat() * 0.30f, by + sin(a2).toFloat() * 0.30f,
                        STROKE * 0.75f,
                    )
                }
                out += circle(StickerInk.INK, CX, CY, 0.035f)
            }
            "tea" -> {
                out += StickerOp.ShapePath(
                    StickerInk.SEED,
                    0.55f,
                    listOf(
                        PathCmd.MoveTo(ax(-0.34f), ay(-0.30f)),
                        PathCmd.CubicTo(ax(-0.52f), ay(-0.62f), ax(-0.14f), ay(-0.78f), ax(-0.34f), ay(-1.08f)),
                        PathCmd.MoveTo(ax(0.34f), ay(-0.30f)),
                        PathCmd.CubicTo(ax(0.16f), ay(-0.62f), ax(0.52f), ay(-0.78f), ax(0.34f), ay(-1.08f)),
                    ),
                    STROKE * 0.8f,
                )
                val cupW = R * 1.45f
                val cupH = R * 1.0f
                out += StickerOp.RoundRect(
                    StickerInk.SEED, 1f,
                    left = CX - cupW / 2f,
                    top = CY - R * 0.18f,
                    width = cupW,
                    height = cupH,
                    radius = R * 0.34f,
                )
                out += StickerOp.Arc(
                    StickerInk.SEED, 1f,
                    left = CX + cupW / 2f - R * 0.30f,
                    top = CY + R * 0.02f,
                    width = R * 0.78f,
                    height = R * 0.78f,
                    startAngle = -72f,
                    sweepAngle = 144f,
                    strokeWidth = STROKE,
                )
                out += line(StickerInk.SEED, ax(-1.0f), ay(1.06f), ax(1.0f), ay(1.06f), STROKE, alpha = 0.45f)
                out += circleAt(StickerInk.TILE, -0.30f, 0.14f, R * 0.11f, alpha = 0.5f)
            }
            "lamp" -> {
                out += circleAt(StickerInk.WARNING, 0f, 0.10f, R * 1.45f, alpha = 0.20f)
                out += StickerOp.RoundRect(
                    StickerInk.SEED, 1f,
                    left = CX - R * 0.60f,
                    top = CY - R * 0.55f,
                    width = R * 1.20f,
                    height = R * 1.35f,
                    radius = R * 0.42f,
                )
                out += StickerOp.RoundRect(
                    StickerInk.INK, 1f,
                    left = CX - R * 0.38f,
                    top = CY - R * 0.78f,
                    width = R * 0.76f,
                    height = R * 0.22f,
                    radius = R * 0.10f,
                )
                out += StickerOp.RoundRect(
                    StickerInk.INK, 1f,
                    left = CX - R * 0.38f,
                    top = CY + R * 0.74f,
                    width = R * 0.76f,
                    height = R * 0.22f,
                    radius = R * 0.10f,
                )
                out += lineAt(StickerInk.WARNING, 0f, 0.96f, 0f, 1.34f, STROKE)
                out += circleAt(StickerInk.WARNING, 0f, 0.10f, R * 0.26f)
                out += circleAt(StickerInk.TILE, 0f, 0.10f, R * 0.11f, alpha = 0.75f)
            }
            "sleepy" -> {
                out += StickerOp.ShapePath(
                    StickerInk.SEED, 1f,
                    listOf(
                        PathCmd.MoveTo(ax(-0.92f), ay(-0.05f)),
                        PathCmd.QuadTo(ax(0f), ay(0.80f), ax(0.92f), ay(-0.05f)),
                    ),
                    STROKE * 1.15f,
                )
                listOf(-0.55f, 0f, 0.55f).forEach { k ->
                    val startY = 0.40f - kotlin.math.abs(k) * 0.20f
                    out += lineAt(
                        StickerInk.SEED, k, startY,
                        k + k * 0.22f, startY + 0.28f,
                        STROKE * 0.7f,
                    )
                }
                fun z(ox: Float, oy: Float, s: Float) {
                    out += lineAt(StickerInk.INK, ox, oy, ox + s, oy, STROKE * 0.75f)
                    out += lineAt(StickerInk.INK, ox + s, oy, ox, oy + s, STROKE * 0.75f)
                    out += lineAt(StickerInk.INK, ox, oy + s, ox + s, oy + s, STROKE * 0.75f)
                }
                z(0.42f, -1.02f, 0.34f)
                z(1.00f, -1.42f, 0.25f)
            }
            "wind" -> {
                out += StickerOp.ShapePath(
                    StickerInk.SEED, 1f,
                    listOf(
                        PathCmd.MoveTo(ax(-1.10f), ay(-0.40f)),
                        PathCmd.CubicTo(ax(-0.30f), ay(-0.78f), ax(0.50f), ay(-0.48f), ax(0.34f), ay(-0.10f)),
                        PathCmd.CubicTo(ax(0.22f), ay(0.16f), ax(-0.10f), ay(0.08f), ax(0.02f), ay(-0.14f)),
                    ),
                    STROKE,
                )
                out += StickerOp.ShapePath(
                    StickerInk.SEED, 1f,
                    listOf(
                        PathCmd.MoveTo(ax(-1.14f), ay(0.22f)),
                        PathCmd.CubicTo(ax(-0.30f), ay(0.04f), ax(0.40f), ay(0.30f), ax(1.06f), ay(0.08f)),
                    ),
                    STROKE,
                )
                out += StickerOp.ShapePath(
                    StickerInk.SEED, 0.55f,
                    listOf(
                        PathCmd.MoveTo(ax(-0.86f), ay(0.70f)),
                        PathCmd.CubicTo(ax(-0.20f), ay(0.62f), ax(0.20f), ay(0.80f), ax(0.62f), ay(0.68f)),
                    ),
                    STROKE * 0.8f,
                )
                out += StickerOp.ShapePath(
                    StickerInk.INK, 0.85f,
                    listOf(
                        PathCmd.MoveTo(ax(0.50f), ay(-0.88f)),
                        PathCmd.QuadTo(ax(1.02f), ay(-1.02f), ax(0.98f), ay(-0.46f)),
                        PathCmd.QuadTo(ax(0.56f), ay(-0.46f), ax(0.50f), ay(-0.88f)),
                        PathCmd.Close,
                    ),
                )
            }
            "quiet" -> {
                out += circle(StickerInk.SEED, CX, CY, R * 0.20f)
                out += circle(StickerInk.SEED, CX, CY, R * 0.55f, strokeWidth = STROKE, alpha = 0.62f)
                out += circle(StickerInk.SEED, CX, CY, R * 0.88f, strokeWidth = STROKE * 0.8f, alpha = 0.36f)
                out += circle(StickerInk.SEED, CX, CY, R * 1.16f, strokeWidth = STROKE * 0.65f, alpha = 0.20f)
            }
            "night" -> {
                val mr = R * 0.86f
                val mx = CX - R * 0.18f
                out += circle(StickerInk.SEED, mx, CY, mr)
                out += circle(StickerInk.TILE, mx + mr * 0.42f, CY - mr * 0.18f, mr * 0.82f)
                star(out, 0.82f, -0.58f, 0.17f)
                star(out, 0.46f, 0.42f, 0.11f)
                star(out, 1.06f, 0.16f, 0.10f)
            }
            "rain" -> {
                out += circleAt(StickerInk.SEED, -0.48f, 0.04f, R * 0.42f)
                out += circleAt(StickerInk.SEED, 0.04f, -0.22f, R * 0.56f)
                out += circleAt(StickerInk.SEED, 0.56f, 0.06f, R * 0.38f)
                out += StickerOp.RoundRect(
                    StickerInk.SEED, 1f,
                    left = CX - R * 0.48f,
                    top = CY + R * 0.04f,
                    width = R * 1.04f,
                    height = R * 0.42f,
                    radius = R * 0.21f,
                )
                listOf(-0.50f, 0f, 0.50f).forEach { k ->
                    out += lineAt(StickerInk.INK, k, 0.70f, k - 0.16f, 1.10f, STROKE * 0.85f)
                }
            }
            "miss" -> {
                val hs = R * 0.95f
                out += StickerOp.ShapePath(
                    StickerInk.SEED, 1f,
                    listOf(
                        PathCmd.MoveTo(CX, CY + hs * 0.86f),
                        PathCmd.CubicTo(CX - hs * 1.50f, CY + hs * 0.04f, CX - hs * 0.86f, CY - hs * 1.06f, CX, CY - hs * 0.34f),
                        PathCmd.CubicTo(CX + hs * 0.86f, CY - hs * 1.06f, CX + hs * 1.50f, CY + hs * 0.04f, CX, CY + hs * 0.86f),
                        PathCmd.Close,
                    ),
                )
                out += circle(StickerInk.TILE, CX - hs * 0.42f, CY - hs * 0.22f, hs * 0.12f, alpha = 0.45f)
            }
            else -> out += circle(StickerInk.SEED, CX, CY, R * 0.6f)
        }
        return out
    }
}

/* ----------------------------------------------------------------------------
 * android.graphics 渲染：把内置表情画成 Bitmap（给 AI 看图、收进 AI 表情库）
 * ------------------------------------------------------------------------- */

data class StickerArgb(
    val seed: Int,
    val ink: Int,
    val tile: Int,
    val warning: Int,
    val label: Int,
    val border: Int,
)

object StickerBitmap {
    fun palette(accentId: String, dark: Boolean): StickerArgb {
        val accent = ACCENTS.firstOrNull { it.id == accentId } ?: DEFAULT_ACCENT
        val q = buildPalette(accent, dark)
        val seed = if (dark) accent.seedDark else accent.seed
        val tile = if (dark) mix(seed, q.surface, 0.80f) else mix(seed, Color.White, 0.86f)
        val ink = if (dark) mix(seed, Color.White, 0.30f) else mix(seed, InkBlack, 0.18f)
        val label = if (dark) mix(seed, Color.White, 0.62f) else mix(seed, InkBlack, 0.30f)
        return StickerArgb(
            seed = seed.toArgb(),
            ink = ink.toArgb(),
            tile = tile.toArgb(),
            warning = q.warning.toArgb(),
            label = label.toArgb(),
            border = seed.copy(alpha = 0.35f).toArgb(),
        )
    }

    /** 渲染成正方形 Bitmap（带圆角底卡、图形与名字）；调用方负责 recycle。 */
    fun render(sticker: BuiltinSticker, sizePx: Int, dark: Boolean = false): Bitmap {
        val size = sizePx.coerceIn(64, 1024)
        val palette = palette(sticker.accent, dark)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val u = size.toFloat()
        val tileRect = RectF(0f, 0f, u, u)
        val radius = u * 0.26f

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = palette.tile
        }
        canvas.drawRoundRect(tileRect, radius, radius, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (u * 0.012f).coerceAtLeast(1.5f)
            color = palette.border
        }
        canvas.drawRoundRect(tileRect, radius, radius, border)

        StickerArt.ops(sticker.id).forEach { op -> drawOp(canvas, op, palette, u) }

        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.label
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = u * if (sticker.name.length > 1) 0.19f else 0.23f
        }
        val fm = label.fontMetrics
        val baseline = u - u * 0.09f - fm.descent
        canvas.drawText(sticker.name, u / 2f, baseline, label)
        return bitmap
    }

    private fun paintFor(op: StickerOp, palette: StickerArgb, u: Float, stroke: Boolean): Paint {
        val base = when (op.color) {
            StickerInk.SEED -> palette.seed
            StickerInk.INK -> palette.ink
            StickerInk.TILE -> palette.tile
            StickerInk.WARNING -> palette.warning
        }
        val alpha = ((op.alpha.coerceIn(0f, 1f)) * 255f).toInt()
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = base
            this.alpha = alpha
            if (stroke) {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            } else {
                style = Paint.Style.FILL
            }
            if (op is StickerOp.Line && !op.round) strokeCap = Paint.Cap.BUTT
        }
    }

    private fun drawOp(canvas: Canvas, op: StickerOp, palette: StickerArgb, u: Float) {
        when (op) {
            is StickerOp.Line -> {
                val paint = paintFor(op, palette, u, stroke = true).apply { strokeWidth = op.width * u }
                canvas.drawLine(op.x1 * u, op.y1 * u, op.x2 * u, op.y2 * u, paint)
            }
            is StickerOp.Circle -> {
                val stroke = op.strokeWidth > 0f
                val paint = paintFor(op, palette, u, stroke = stroke)
                if (stroke) paint.strokeWidth = op.strokeWidth * u
                canvas.drawCircle(op.cx * u, op.cy * u, op.radius * u, paint)
            }
            is StickerOp.RoundRect -> {
                val paint = paintFor(op, palette, u, stroke = false)
                val rect = RectF(op.left * u, op.top * u, (op.left + op.width) * u, (op.top + op.height) * u)
                val r = op.radius * u
                canvas.drawRoundRect(rect, r, r, paint)
            }
            is StickerOp.Arc -> {
                val paint = paintFor(op, palette, u, stroke = true).apply { strokeWidth = op.strokeWidth * u }
                val rect = RectF(op.left * u, op.top * u, (op.left + op.width) * u, (op.top + op.height) * u)
                canvas.drawArc(rect, op.startAngle, op.sweepAngle, false, paint)
            }
            is StickerOp.ShapePath -> {
                val stroke = op.strokeWidth > 0f
                val paint = paintFor(op, palette, u, stroke = stroke)
                if (stroke) paint.strokeWidth = op.strokeWidth * u
                val path = Path()
                for (cmd in op.commands) {
                    when (cmd) {
                        is PathCmd.MoveTo -> path.moveTo(cmd.x * u, cmd.y * u)
                        is PathCmd.LineTo -> path.lineTo(cmd.x * u, cmd.y * u)
                        is PathCmd.CubicTo -> path.cubicTo(cmd.x1 * u, cmd.y1 * u, cmd.x2 * u, cmd.y2 * u, cmd.x3 * u, cmd.y3 * u)
                        is PathCmd.QuadTo -> path.quadTo(cmd.cx * u, cmd.cy * u, cmd.x * u, cmd.y * u)
                        PathCmd.Close -> path.close()
                    }
                }
                canvas.drawPath(path, paint)
            }
        }
    }
}
