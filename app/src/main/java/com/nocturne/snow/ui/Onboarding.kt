package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.ACCENTS
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QType

/**
 * 第一次打开时的引导：建立空间 → 请第一位成员住进来 → 挑一处光线。
 */
@Composable
fun OnboardingFlow(
    onPreview: (accentId: String, modeId: String) -> Unit,
    onComplete: (spaceName: String, draft: Member) -> Unit,
) {
    val q = LocalQ.current
    var step by remember { mutableIntStateOf(0) }
    var spaceName by remember { mutableStateOf(Vault.DEFAULT_NAME) }
    var name by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var tint by remember { mutableStateOf("qinglan") }
    var accent by remember { mutableStateOf("qinglan") }
    var mode by remember { mutableStateOf("SYSTEM") }

    BackHandler(enabled = step > 0) { step -= 1 }

    LaunchedEffect(step, accent, mode) {
        if (step == 2) onPreview(accent, mode)
    }

    Box(Modifier.fillMaxSize()) {
        Snowfall(Modifier.fillMaxSize(), color = q.primary.copy(alpha = 0.45f))
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Row(
                Modifier.padding(top = 20.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { index ->
                    Box(
                        Modifier
                            .size(width = if (index == step) 22.dp else 8.dp, height = 8.dp)
                            .clip(CircleShape)
                            .background(if (index <= step) q.primary else q.surfaceHigh),
                    )
                }
            }

            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    (fadeIn(tween(380, easing = QEase.decel)) + androidx.compose.animation.slideInHorizontally(tween(380, easing = QEase.decel)) { it / 6 })
                        .togetherWith(fadeOut(tween(160, easing = QEase.accel)))
                },
                label = "onboarding",
                modifier = Modifier.weight(1f),
            ) { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (current) {
                        0 -> {
                            Text("01 · 建立空间", style = QType.over, color = q.primary)
                            Text(Vault.DEFAULT_NAME, style = QType.display, color = q.ink)
                            Text(
                                "一个只住在这台手机里的聊天空间。它没有联网权限，" +
                                    "这里说过的话不会被带出去，也没有人能替你看见。",
                                style = QType.body,
                                color = q.inkSoft,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("给这个空间起个名字", style = QType.label, color = q.inkSoft)
                            QField(spaceName, { spaceName = it }, Modifier.fillMaxWidth(), placeholder = Vault.DEFAULT_NAME)
                        }
                        1 -> {
                            Text("02 · 第一位成员", style = QType.over, color = q.primary)
                            Text("先请一位成员住进来", style = QType.h1, color = q.ink)
                            Text(
                                "每位成员都有自己的通讯录、对话与外观。成员之间自动互为好友，" +
                                    "但各自的记忆互不相通。",
                                style = QType.body,
                                color = q.inkSoft,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("名字", style = QType.label, color = q.inkSoft)
                            QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "这位成员叫什么")
                            Text("一句话介绍（可不填）", style = QType.label, color = q.inkSoft)
                            QField(
                                bio, { bio = it }, Modifier.fillMaxWidth(),
                                placeholder = "TA 是怎样的人", singleLine = false, maxLines = 2,
                            )
                            Text("头像的颜色", style = QType.label, color = q.inkSoft)
                            SwatchRow(tint) { tint = it }
                        }
                        else -> {
                            Text("03 · 光线", style = QType.over, color = q.primary)
                            Text("TA 喜欢怎样的光线", style = QType.h1, color = q.ink)
                            Text(
                                "这是属于 TA 的个性化外观，不是身份的一部分。以后随时都能改，换一位成员就会换成 TA 喜欢的样子。",
                                style = QType.body,
                                color = q.inkSoft,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("强调色", style = QType.label, color = q.inkSoft)
                            SwatchRow(accent) { accent = it }
                            Text("明暗", style = QType.label, color = q.inkSoft)
                            Segmented(listOf("浅色", "深色", "跟随系统"), listOf("LIGHT", "DARK", "SYSTEM").indexOf(mode), onSelect = { mode = listOf("LIGHT", "DARK", "SYSTEM")[it] })
                            Spacer(Modifier.height(8.dp))
                            PreviewBubbles(name.ifBlank { "成员" }, tint)
                        }
                    }
                }
            }

            Row(
                Modifier.padding(bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (step > 0) {
                    QButton("上一步", { step -= 1 }, variant = BtnVariant.Ghost)
                }
                QButton(
                    text = when (step) { 0 -> "建立空间"; 1 -> "就位"; else -> "醒来" },
                    onClick = {
                        if (step < 2) {
                            step += 1
                        } else {
                            onComplete(spaceName, Member(name = name, bio = bio, tint = tint, accent = accent, mode = mode))
                        }
                    },
                    modifier = Modifier.weight(1f),
                    size = BtnSize.Lg,
                    enabled = step != 1 || name.isNotBlank(),
                )
            }
        }
    }
}

/** 六套强调色的圆点选择。 */
@Composable
fun SwatchRow(selected: String, onSelect: (String) -> Unit) {
    val q = LocalQ.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ACCENTS.forEach { accent ->
            val on = accent.id == selected
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.seed)
                    .border(if (on) 2.dp else 1.dp, if (on) q.ink else q.line, CircleShape)
                    .clickable { onSelect(accent.id) },
            )
        }
    }
}

/** 引导页里的一对气泡，用来预览强调色与明暗。 */
@Composable
private fun PreviewBubbles(name: String, tint: String) {
    val q = LocalQ.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Avatar(name, tint, 32.dp)
            Box(
                Modifier
                    .clip(RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp))
                    .background(q.surfaceLow)
                    .border(1.dp, q.lineSoft, RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp))
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            ) {
                Text("这里的雪，只落给我们听。", style = QType.body, color = q.ink)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(18.dp, 4.dp, 18.dp, 18.dp))
                    .background(q.primary)
                    .padding(horizontal = 13.dp, vertical = 10.dp),
            ) {
                Text("那就一直下到天亮。", style = QType.body, color = q.onPrimary)
            }
        }
    }
}
