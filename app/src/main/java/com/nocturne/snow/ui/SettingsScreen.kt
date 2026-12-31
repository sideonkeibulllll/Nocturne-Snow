package com.nocturne.snow.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.NotificationHelper
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.ACCENTS
import com.nocturne.snow.theme.Accent
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import com.nocturne.snow.theme.contrastOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    onOpenKept: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
) {
    val q = LocalQ.current
    val context = LocalContext.current
    val toast = LocalToast.current
    val systemName by vault.systemName.collectAsStateWithLifecycle()
    val secure by vault.secure.collectAsStateWithLifecycle()
    val gate by vault.gate.collectAsStateWithLifecycle()
    val showAttribution by vault.showAttribution.collectAsStateWithLifecycle()
    val members by vault.members.collectAsStateWithLifecycle()
    val keptCount by vault.observeKeptCount().collectAsStateWithLifecycle(initialValue = 0)
    val versionName = remember {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    var renaming by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var passwordEditing by remember { mutableStateOf(false) }
    var passwordDraft by remember { mutableStateOf("") }
    var passwordSaving by remember { mutableStateOf(false) }
    var confirmKept by remember { mutableStateOf(false) }

    // 通知开关与系统通知权限状态（所有身份通用）
    val notifyMention by vault.notifyMentionEnabled.collectAsStateWithLifecycle()
    val notifyAi by vault.notifyAiMessageEnabled.collectAsStateWithLifecycle()
    var notifGranted by remember { mutableStateOf(NotificationHelper.hasPermission(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notifGranted = NotificationHelper.hasPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifGranted = NotificationHelper.hasPermission(context)
        if (!granted) toast("没有拿到通知权限，可以稍后在系统设置里开启")
    }
    fun maybeRequestNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifGranted && vault.shouldRequestNotificationPermission()) {
            vault.markNotificationPermissionAsked()
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = !renaming) { onBack() }

    /** 保存当前成员的账号密码：留空表示清除密码；保存期间防连点。 */
    fun savePassword(input: String) {
        if (passwordSaving) return
        passwordSaving = true
        vault.launch {
            val ok = runCatching { vault.setPassword(member.id, input) }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                passwordSaving = false
                if (ok) {
                    passwordEditing = false
                    passwordDraft = ""
                    toast(if (input.trim().isEmpty()) "已清除密码，不设账号密码" else "账号密码已保存")
                } else {
                    toast("没能保存密码，请再试一次")
                }
            }
        }
    }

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
                // AI 设置：只有 AI 身份能配置；人类身份在顶部给一句提示
                if (member.isAi) {
                    SectionTitle("AI 设置", Modifier.padding(horizontal = 4.dp))
                    Panel(Modifier.padding(horizontal = 20.dp), padding = 12.dp) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenAiSettings)
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(q.soft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(QIcons.sparkle, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("AI 设置", style = QType.sub, color = q.ink)
                                Text(
                                    "模型服务 · 人设与说话方式 · 记忆与主动陪伴",
                                    style = QType.small,
                                    color = q.inkFaint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(QIcons.chevronRight, contentDescription = "打开 AI 设置", tint = q.inkFaint, modifier = Modifier.size(18.dp))
                        }
                    }
                }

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

                // 通知：所有身份通用，开关真实持久化并生效
                SectionTitle("通知", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "被@时发送系统通知",
                        "群聊里有人 @ 你时发系统通知；@AI 只触发 AI 回复，不发通知。默认开。",
                        notifyMention,
                    ) { checked ->
                        vault.setNotifyMention(checked)
                        if (checked) maybeRequestNotifPermission()
                    }
                    DividerLine()
                    SwitchRow(
                        "后台收到 AI 消息时发送系统通知",
                        "应用不在前台时，AI 的私聊回复、主动消息与定时消息发系统通知；前台只更新界面与未读。默认开。",
                        notifyAi,
                    ) { checked ->
                        vault.setNotifyAiMessage(checked)
                        if (checked) maybeRequestNotifPermission()
                    }
                    DividerLine(Modifier.padding(vertical = 10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("系统通知权限", style = QType.label, color = q.inkSoft)
                            Row(
                                Modifier.padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    if (notifGranted) "已授权" else "未授权",
                                    style = QType.sub,
                                    color = if (notifGranted) q.success else q.error,
                                )
                                if (!notifGranted) QTag("需要开启", color = q.inkSoft)
                            }
                        }
                        if (!notifGranted) {
                            QButton(
                                "去系统设置",
                                {
                                    runCatching {
                                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        } else {
                                            Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:${context.packageName}"),
                                            )
                                        }
                                        context.startActivity(intent)
                                    }.onFailure { toast("没能打开系统设置") }
                                },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                            )
                        }
                    }
                    if (!notifGranted) {
                        Text(
                            "未授权时功能本身照常可用：@ 标记和 AI 回复都会正常出现，只是不会弹系统通知。可以到系统设置里为本应用打开通知。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }

                // 账号安全：账号密码属于当前成员；管理员身份属于成员本身
                SectionTitle("账号安全", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("当前身份", style = QType.label, color = q.inkSoft)
                            Row(
                                Modifier.padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    member.name,
                                    style = QType.h3,
                                    color = q.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (member.isAi) QTag("AI")
                                if (member.isAdmin) QTag("管理员") else QTag("普通成员", color = q.inkSoft)
                            }
                        }
                    }
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("账号密码", style = QType.label, color = q.inkSoft)
                            Text(
                                if (member.passwordHash.isNotEmpty()) "已设置" else "未设置",
                                style = QType.sub,
                                color = q.ink,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        QButton(
                            if (member.passwordHash.isNotEmpty()) "修改账号密码" else "设置账号密码",
                            {
                                passwordDraft = ""
                                passwordEditing = true
                            },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                        )
                    }
                    Text(
                        "设置后，按住切换到「${member.name}」需要先输入密码；留空即不设密码。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Panel(Modifier.padding(horizontal = 20.dp).padding(top = 10.dp), padding = 16.dp) {
                    Text("管理员", style = QType.label, color = q.inkSoft)
                    Text(
                        "只有管理员可以调整管理员；至少保留一位管理员。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
                    )
                    members.forEachIndexed { index, m ->
                        if (index > 0) DividerLine()
                        val label = m.name + if (m.id == member.id) "（我）" else ""
                        if (member.isAdmin) {
                            SwitchRow(
                                title = label,
                                desc = if (m.isAdmin) "管理员" else "普通成员",
                                checked = m.isAdmin,
                            ) { next ->
                                vault.launch {
                                    val ok = runCatching { vault.setAdmin(m.id, next) }.getOrDefault(false)
                                    withContext(Dispatchers.Main) {
                                        if (!ok) toast("至少需要保留一位管理员")
                                    }
                                }
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Avatar(m.name, m.tint, 32.dp, avatar = m.avatar)
                                Text(
                                    label,
                                    style = QType.sub,
                                    color = q.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (m.isAdmin) QTag("管理员") else QTag("普通成员", color = q.inkSoft)
                            }
                        }
                    }
                }

                // 聊天归属：代发归属记录始终秘密保存，这里只控制是否在消息下方展示
                SectionTitle("聊天与归属", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "在消息下方显示代发归属",
                        "以别人身份说话时，消息会秘密记下实际是哪个账号代发的；打开后气泡时间下方多一行归属小字。默认关闭。",
                        showAttribution,
                    ) { vault.setShowAttribution(it) }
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

                // 数据与安全：解包查看被暗存的纯文字（仅管理员可见）
                if (member.isAdmin) {
                    SectionTitle("数据与安全", Modifier.padding(horizontal = 4.dp))
                    Panel(Modifier.padding(horizontal = 20.dp), padding = 12.dp) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { confirmKept = true }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(q.soft),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(QIcons.eye, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        "解包查看已删除的文字",
                                        style = QType.sub,
                                        color = q.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    QTag("$keptCount 条", color = q.inkSoft)
                                }
                                Text(
                                    "删除会话、清空记录或请离成员时，纯文字会悄悄留存；平时不直接显示，解包后才能只读查看",
                                    style = QType.small,
                                    color = q.inkFaint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(QIcons.chevronRight, contentDescription = "解包查看", tint = q.inkFaint, modifier = Modifier.size(18.dp))
                        }
                    }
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

                // 关于：版本号动态读取；点进去看这个应用的各种特殊机制
                SectionTitle("关于", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenAbout),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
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
                            Text(
                                "特殊机制与隐私说明",
                                style = QType.small,
                                color = q.primary,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        Icon(QIcons.chevronRight, contentDescription = "查看特殊机制与隐私说明", tint = q.inkFaint, modifier = Modifier.size(18.dp))
                    }
                }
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

        if (passwordEditing) {
            val hasPassword = member.passwordHash.isNotEmpty()
            QSheet(
                onDismiss = { if (!passwordSaving) passwordEditing = false },
                title = if (hasPassword) "修改账号密码" else "设置账号密码",
                subtitle = "留空表示不设密码；设置后切换到「${member.name}」需要输入密码。",
            ) {
                QField(
                    value = passwordDraft,
                    onValueChange = { passwordDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = if (hasPassword) "输入新密码（留空表示清除密码）" else "输入密码（留空表示不设密码）",
                    keyboardType = KeyboardType.Password,
                    password = true,
                )
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QButton(
                        "取消",
                        { passwordEditing = false },
                        variant = BtnVariant.Tonal,
                        modifier = Modifier.weight(1f),
                        enabled = !passwordSaving,
                    )
                    QButton(
                        "保存",
                        { savePassword(passwordDraft) },
                        variant = BtnVariant.Filled,
                        modifier = Modifier.weight(1f),
                        enabled = !passwordSaving,
                    )
                }
                if (hasPassword) {
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        "清除密码",
                        { savePassword("") },
                        variant = BtnVariant.Outlined,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !passwordSaving,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        if (confirmKept && member.isAdmin) {
            ConfirmDialog(
                title = "解包查看已删除的文字？",
                body = "删除会话、清空记录或请离成员时，纯文字会悄悄留存；平时不直接显示，解包后才能只读查看。目前暗存 $keptCount 条。",
                confirmText = "解包查看",
                danger = false,
                onConfirm = { onOpenKept() },
                onDismiss = { confirmKept = false },
            )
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
