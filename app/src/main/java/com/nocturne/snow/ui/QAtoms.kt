package com.nocturne.snow.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QRadius
import com.nocturne.snow.theme.QType

/* ----------------------------------------------------------------------------
 * 青岚基础零件（取自图鉴参考实现，只保留聊天应用用得到的部分）
 * ------------------------------------------------------------------------- */

enum class BtnVariant { Filled, Tonal, Outlined, Ghost, Danger }
enum class BtnSize { Sm, Md, Lg }

@Composable
fun QButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: BtnVariant = BtnVariant.Filled,
    size: BtnSize = BtnSize.Md,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 1400f),
        label = "btnScale",
    )
    val bg: Color
    val fg: Color
    val border: Color?
    when (variant) {
        BtnVariant.Filled -> { bg = c.primary; fg = c.onPrimary; border = null }
        BtnVariant.Tonal -> { bg = c.container; fg = c.onContainer; border = null }
        BtnVariant.Outlined -> { bg = Color.Transparent; fg = c.ink; border = c.line }
        BtnVariant.Ghost -> { bg = Color.Transparent; fg = c.primary; border = null }
        BtnVariant.Danger -> { bg = c.error; fg = if (c.dark) Color(0xFF2A0A08) else Color.White; border = null }
    }
    val height = when (size) { BtnSize.Sm -> 36.dp; BtnSize.Md -> 44.dp; BtnSize.Lg -> 52.dp }
    val hpad = when (size) { BtnSize.Sm -> 14.dp; BtnSize.Md -> 20.dp; BtnSize.Lg -> 26.dp }
    val fs = when (size) { BtnSize.Sm -> 13.sp; BtnSize.Md -> 14.sp; BtnSize.Lg -> 15.sp }
    val alpha = if (enabled) 1f else 0.42f

    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
            .height(height)
            .clip(CircleShape)
            .background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, CircleShape) else Modifier)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = fg),
                enabled = enabled,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = hpad),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(if (size == BtnSize.Sm) 16.dp else 18.dp))
            }
            Text(text, color = fg, fontSize = fs, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp, maxLines = 1)
        }
    }
}

/** 圆形图标按钮；filled=true 时带底色与描边。 */
@Composable
fun QIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color? = null,
    filled: Boolean = false,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true,
) {
    val c = LocalQ.current
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 1400f),
        label = "iconBtnScale",
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.4f }
            .size(size)
            .clip(CircleShape)
            .background(if (filled) c.surface else Color.Transparent)
            .then(if (filled) Modifier.border(1.dp, c.line, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(color = tint ?: c.ink), enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint ?: c.ink, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    color: Color? = null,
    radius: Dp = QRadius.lg,
    border: Boolean = true,
    content: @Composable () -> Unit,
) {
    val c = LocalQ.current
    val shape = RoundedCornerShape(radius)
    Column(
        modifier = modifier
            .clip(shape)
            .background(color ?: c.surface)
            .then(if (border) Modifier.border(1.dp, c.lineSoft, shape) else Modifier)
            .padding(padding),
    ) { content() }
}

@Composable
fun DividerLine(modifier: Modifier = Modifier, color: Color? = null) {
    val c = LocalQ.current
    Box(modifier.fillMaxWidth().height(1.dp).background(color ?: c.lineSoft))
}

@Composable
fun QTag(
    text: String,
    color: Color? = null,
    modifier: Modifier = Modifier,
    solid: Boolean = false,
) {
    val c = LocalQ.current
    val tint = color ?: c.primary
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (solid) tint else tint.copy(alpha = if (c.dark) 0.18f else 0.12f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(text, style = QType.label, color = if (solid) c.bg else tint, maxLines = 1)
    }
}

@Composable
fun QChip(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    dot: Color? = null,
) {
    val c = LocalQ.current
    val bg by animateColorAsState(if (selected) c.primary else c.surface, tween(180, easing = QEase.standard), label = "chipBg")
    val fg by animateColorAsState(if (selected) c.onPrimary else c.inkSoft, tween(180, easing = QEase.standard), label = "chipFg")
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, if (selected) Color.Transparent else c.line, CircleShape)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(color = c.primary),
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
                } else Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        Text(text, style = QType.label, color = fg, maxLines = 1)
    }
}

@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalQ.current
    Row(
        modifier
            .clip(CircleShape)
            .background(c.surfaceLow)
            .border(1.dp, c.lineSoft, CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            val bg by animateColorAsState(if (on) c.surface else Color.Transparent, tween(200, easing = QEase.standard), label = "segBg")
            Box(
                Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = QType.label,
                    color = if (on) c.primary else c.inkSoft,
                    maxLines = 1,
                )
            }
        }
    }
}
