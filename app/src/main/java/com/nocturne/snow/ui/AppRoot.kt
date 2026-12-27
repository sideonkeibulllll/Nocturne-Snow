package com.nocturne.snow.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.DEFAULT_ACCENT
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QEase
import com.nocturne.snow.theme.QTime
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.QinglanTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 应用根：决定此刻的主题，并决定是引导、是某位成员的世界，还是正在换身份。 */
@Composable
fun NocturneRoot(vault: Vault) {
    val phase by vault.phase.collectAsStateWithLifecycle()
    val member by vault.activeMember.collectAsStateWithLifecycle()
    val store by vault.store.collectAsStateWithLifecycle()
    val secure by vault.secure.collectAsStateWithLifecycle()

    // 引导页里选的外观立刻套用到整个界面
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }

    val systemDark = isSystemInDarkTheme()
    val mode = preview?.second ?: member?.mode ?: "SYSTEM"
    val dark = when (mode) {
        "LIGHT" -> false
        "DARK" -> true
        else -> systemDark
    }
    val accent = accentById(preview?.first ?: member?.accent ?: DEFAULT_ACCENT.id)

    ApplyWindowPrefs(secure, dark)

    var pending by remember { mutableStateOf<Member?>(null) }
    val scope = rememberCoroutineScope()

    QinglanTheme(accent, dark) {
        Box(Modifier.fillMaxSize()) {
            Backdrop()
            ToastHost {
                when (phase) {
                    Vault.Phase.Loading -> Unit
                    Vault.Phase.Onboarding -> OnboardingFlow(
                        onPreview = { accentId, modeId -> preview = accentId to modeId },
                        onComplete = { spaceName, draft ->
                            vault.launch {
                                vault.completeOnboarding(spaceName, draft)
                                preview = null
                            }
                        },
                    )
                    Vault.Phase.Ready -> {
                        val m = member
                        val s = store
                        if (m != null && s != null) {
                            key(m.id) {
                                MemberSpace(
                                    vault = vault,
                                    member = m,
                                    store = s,
                                    onSwitchRequest = { pending = it },
                                )
                            }
                        }
                    }
                }
            }

            SwitchVeil(
                target = pending,
                onMidway = { target -> scope.launch { vault.switchTo(target.id) } },
                onFinished = { pending = null },
            )
        }
    }
}

/** 按隐私开关与明暗设置系统栏：阻止截屏时状态栏图标也要跟着明暗走。 */
@Composable
private fun ApplyWindowPrefs(secure: Boolean, dark: Boolean) {
    val view = LocalView.current
    DisposableEffect(secure, dark, view) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            if (secure) {
                window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        onDispose { }
    }
}

/**
 * 换身份的雪幕：落下来 → 雪下到最厚时完成切换 → 雪停、幕起。
 * 切换发生时界面（连同强调色）都在幕布后面换好，睁开眼已经是另一个人。
 */
@Composable
fun SwitchVeil(target: Member?, onMidway: (Member) -> Unit, onFinished: () -> Unit) {
    val q = LocalQ.current
    val haptics = LocalHapticFeedback.current
    var visible by remember { mutableStateOf(false) }
    var swapped by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<Member?>(null) }

    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        shown = t
        swapped = false
        visible = true
        delay(QTime.slow.toLong() + 40)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onMidway(t)
        delay(320)
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        swapped = true
        delay(1150)
        visible = false
        delay(QTime.lazy.toLong() + 60)
        onFinished()
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(QTime.slow, easing = QEase.emphasized)),
        exit = fadeOut(tween(QTime.lazy, easing = QEase.standard)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val bg by androidx.compose.animation.animateColorAsState(q.bg, tween(QTime.normal), label = "veilBg")
        Box(
            Modifier
                .fillMaxSize()
                .background(bg)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
            contentAlignment = Alignment.Center,
        ) {
            Snowfall(Modifier.fillMaxSize(), color = q.primary, count = 72)
            Column(
                Modifier.graphicsLayer {
                    alpha = if (swapped) 1f else 0.55f
                    scaleX = 0.96f + (if (swapped) 0.04f else 0f)
                    scaleY = scaleX
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (swapped) shown?.name ?: "" else "雪落长夜",
                    style = QType.display,
                    color = q.ink,
                    textAlign = TextAlign.Center,
                )
                Text(
                    if (swapped) "以这个身份醒来" else "正在换一个身份",
                    style = QType.small,
                    color = q.inkSoft,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}
