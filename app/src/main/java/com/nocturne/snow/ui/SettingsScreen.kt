package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.ACCENTS
import com.nocturne.snow.theme.Accent
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.contrastOn

/** 明暗模式的中文说法。 */
internal fun appearanceModeLabel(mode: String): String = when (mode) {
    "LIGHT" -> "浅色"
    "DARK" -> "深色"
    else -> "跟随系统"
}

/**
 * 设置页：个性化外观（当前成员的强调色与明暗）、隐私守护、空间名与关于。
 * 外观跟着成员走；隐私开关与空间名是整个应用共用的。
 */
@Composable
fun SettingsScreen(
    vault: Vault,
    member: Member,
    onBack: () -> Unit,
) {
    val q = LocalQ.current
    val context = LocalContext.current
    val toast = LocalToast.current
    val systemName by vault.systemName.collectAsStateWithLifecycle()
    val secure by vault.secure.collectAsStateWithLifecycle()
    val gate by vault.gate.collectAsStateWithLifecycle()
    val versionName = remember {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    var renaming by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }

    BackHandler(enabled = !renaming) { onBack() }

    Box(Modifier.fillMaxSize().background(q.bg)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
                Column(Modifier.padding(start = 4.dp).weight(1f)) {
                    Text("设置", style = QType.h2, color = q.ink)
                    Text(
                        "此刻醒着：${member.name}",
                        style = QType.small,
                        color = q.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                // 个性化外观：属于当前醒着的这位成员
                SectionTitle("个性化外观", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text("强调色", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(10.dp))
                    AccentPicker(member.accent) { id ->
                        vault.launch { vault.updateMember(member.copy(accent = id)) }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("明暗", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(10.dp))
                    val modes = listOf("LIGHT", "DARK", "SYSTEM")
                    Segmented(
                        listOf("浅色", "深色", "跟随系统"),
                        modes.indexOf(member.mode).coerceAtLeast(0),
                        onSelect = { index ->
                            vault.launch { vault.updateMember(member.copy(mode = modes[index])) }
                        },
                    )
                    Text(
                        "外观跟着成员走：换成谁，就用谁喜欢的样子。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("当前外观", style = QType.label, color = q.inkSoft, modifier = Modifier.weight(1f))
                        Text(
                            "${accentById(member.accent).name} · ${appearanceModeLabel(member.mode)}",
                            style = QType.sub,
                            color = q.ink,
                            maxLines = 1,
                        )
                    }
                }

                // 隐私守护：全局开关，沿用原有行为
                SectionTitle("隐私守护", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "阻止截屏与最近任务预览",
                        "打开后，这个应用的内容无法被截屏，最近任务里只显示空白。",
                        secure,
                    ) { vault.setSecure(it) }
                    DividerLine()
                    SwitchRow(
                        "切换身份前验证锁屏",
                        "打开身份面板之前，先用手机的锁屏密码或指纹确认是你。",
                        gate,
                    ) { vault.setGate(it) }
                }

                // 空间名：整个应用共用的名字
                SectionTitle("这个空间", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("空间名", style = QType.label, color = q.inkSoft)
                            Text(
                                systemName,
                                style = QType.h3,
                                color = q.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        QButton(
                            "重命名",
                            {
                                draft = systemName
                                renaming = true
                            },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                        )
                    }
                    Text(
                        "空间名是这整个应用的名字，所有成员共用。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }

                // 关于：版本号动态读取，附隐私说明
                SectionTitle("关于", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text(
                        if (versionName != null) "长夜听雪 · Nocturne Snow $versionName" else "长夜听雪 · Nocturne Snow",
                        style = QType.sub,
                        color = q.ink,
                    )
                    Text(
                        "本地自用 · 多重人格聊天空间",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                InfoBanner(
                    "长夜听雪没有申请联网权限，系统层面就无法把这里的数据发出去。" +
                        "每位成员的对话、图片与录音各自独立保存，只在本机。",
                    Modifier.padding(horizontal = 20.dp).padding(top = 12.dp),
                )
                Spacer(Modifier.height(28.dp))
            }
        }

        if (renaming) {
            QSheet(
                onDismiss = { renaming = false },
                title = "给这个空间起个名字",
                subtitle = "空间名是所有成员共用的名字。",
            ) {
                QField(draft, { draft = it }, Modifier.fillMaxWidth(), placeholder = Vault.DEFAULT_NAME)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QButton("取消", { renaming = false }, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f))
                    QButton(
                        "保存",
                        {
                            val trimmed = draft.trim()
                            if (vault.setSystemName(trimmed)) {
                                renaming = false
                                toast("空间名已改为「$trimmed」")
                            } else {
                                toast("空间名不能为空")
                            }
                        },
                        variant = BtnVariant.Filled,
                        modifier = Modifier.weight(1f),
                        enabled = draft.isNotBlank(),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 六套强调色的卡片选择：两列三行，圆点里打勾表示选中。 */
@Composable
private fun AccentPicker(selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ACCENTS.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { accent ->
                    AccentCard(
                        accent = accent,
                        selected = accent.id == selected,
                        modifier = Modifier.weight(1f),
                    ) { onSelect(accent.id) }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AccentCard(
    accent: Accent,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    val shape = RoundedCornerShape(14.dp)
    val dotColor = if (q.dark) accent.seedDark else accent.seed
    Row(
        modifier
            .clip(shape)
            .background(if (selected) q.container else q.surfaceLow)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) q.primary else q.lineSoft, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(dotColor),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(QIcons.check, contentDescription = "已选中", tint = contrastOn(dotColor), modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(accent.name, style = QType.sub, color = q.ink, maxLines = 1)
            Text(accent.en, style = QType.monoSmall, color = q.inkFaint, maxLines = 1)
        }
    }
}
