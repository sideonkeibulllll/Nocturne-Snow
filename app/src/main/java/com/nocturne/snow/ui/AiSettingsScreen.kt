package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.AffectionRules
import com.nocturne.snow.data.AiAffectionLog
import com.nocturne.snow.data.AiDefaults
import com.nocturne.snow.data.AiException
import com.nocturne.snow.data.AiExpression
import com.nocturne.snow.data.AiProfile
import com.nocturne.snow.data.AiRules
import com.nocturne.snow.data.AiScheduledMessage
import com.nocturne.snow.data.AiService
import com.nocturne.snow.data.ExpressionRules
import com.nocturne.snow.data.GroupRules
import com.nocturne.snow.data.McpRegistry
import com.nocturne.snow.data.MemoryRules
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.ScheduleRules
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch

private data class TestOutcome(val ok: Boolean, val message: String)
private data class ServiceTestState(val testing: Boolean = false, val outcome: TestOutcome? = null)
private data class ScheduledEditRequest(val existing: AiScheduledMessage?)

/**
 * AI 设置全屏页：模型服务、人设与说话方式（含表达库）、记忆、主动陪伴（含定时消息）、关系与好感度。
 * 从 AI 身份的「我」页或设置页滑入；返回键回到上一层。
 */
@Composable
fun AiSettingsScreen(
    vault: Vault,
    member: Member,
    onBack: () -> Unit,
    onOpenWorkspace: () -> Unit = {},
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val services by remember { vault.ai.observeServices() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val profile by remember(member.id) { vault.ai.observeProfile(member.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    val p = profile ?: AiProfile(memberId = member.id, persona = AiDefaults.defaultPersonaFor(member.name))
    val allMembers by vault.members.collectAsStateWithLifecycle(initialValue = emptyList())
    val humans = remember(allMembers, member.id) {
        allMembers.filter { !it.isAi && it.id != member.id }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    }
    val memories by remember(member.id) { vault.ai.observeMemories(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val expressions by remember(member.id) { vault.ai.observeExpressions(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val scheduled by remember(member.id) { vault.ai.observeScheduled(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val mcpSettings by remember(member.id) { vault.ai.observeMcpSettings(member.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val enabledServerCount = remember(mcpSettings) {
        val map = mcpSettings.associate { it.serverId to it.enabled }
        McpRegistry.servers.count { map[it.id] ?: true }
    }
    var overridePickerOpen by remember { mutableStateOf(false) }
    var overrideManualOpen by remember { mutableStateOf(false) }

    var creatingService by remember { mutableStateOf(false) }
    var editingService by remember { mutableStateOf<AiService?>(null) }
    var deletingService by remember { mutableStateOf<AiService?>(null) }
    var personaEditing by remember { mutableStateOf(false) }
    var testStates by remember { mutableStateOf<Map<Long, ServiceTestState>>(emptyMap()) }
    var aliasesDraft by remember { mutableStateOf(p.aliases) }
    var modelDraft by remember { mutableStateOf(p.modelOverride) }
    var startDraft by remember { mutableStateOf(p.activeStart) }
    var endDraft by remember { mutableStateOf(p.activeEnd) }

    // 记忆 / 表达 / 主动陪伴 / 关系 的弹层与确认
    var memoryDetail by remember { mutableStateOf<Member?>(null) }
    var confirmClearMemory by remember { mutableStateOf<Member?>(null) }
    var confirmClearAllMemories by remember { mutableStateOf(false) }
    var expressionAdding by remember { mutableStateOf(false) }
    var confirmDeleteExpression by remember { mutableStateOf<AiExpression?>(null) }
    var proactiveTargetSheet by remember { mutableStateOf(false) }
    var proactiveSending by remember { mutableStateOf(false) }
    var scheduledEditor by remember { mutableStateOf<ScheduledEditRequest?>(null) }
    var confirmDeleteScheduled by remember { mutableStateOf<AiScheduledMessage?>(null) }
    var confirmResetAffection by remember { mutableStateOf<Member?>(null) }

    LaunchedEffect(member.id) { runCatching { vault.ai.ensureProfile(member.id) } }
    LaunchedEffect(p.aliases) { aliasesDraft = p.aliases }
    LaunchedEffect(p.modelOverride) { modelDraft = p.modelOverride }
    LaunchedEffect(p.activeStart, p.activeEnd) {
        startDraft = p.activeStart
        endDraft = p.activeEnd
    }

    BackHandler { onBack() }

    fun update(transform: (AiProfile) -> AiProfile, success: String? = null) {
        val next = transform(p)
        scope.launch {
            val ok = runCatching { vault.ai.updateProfile(next) }.isSuccess
            if (ok && success != null) toast(success)
            if (!ok) toast("没有保存成功，请再试一次")
        }
    }

    fun sendProactiveTest(human: Member) {
        if (proactiveSending) return
        proactiveSending = true
        proactiveTargetSheet = false
        scope.launch {
            val result = runCatching { vault.ai.sendTestProactive(member.id, human.id) }
                .getOrElse { Result.failure(it) }
            proactiveSending = false
            if (result.isSuccess) {
                toast("已给「${human.name}」发出一条主动消息")
            } else {
                toast("没发出去：${result.exceptionOrNull()?.message ?: "请检查模型服务配置"}")
            }
        }
    }

    val defaultService = services.firstOrNull { it.isDefault } ?: services.firstOrNull()
    val effectiveService = if (p.useCustomService && p.serviceId != null) {
        services.firstOrNull { it.id == p.serviceId } ?: defaultService
    } else {
        defaultService
    }
    val effectiveModel = if (p.useCustomService && p.modelOverride.isNotBlank()) p.modelOverride else effectiveService?.model.orEmpty()
    val personaSummary = p.persona.trim().ifBlank { AiDefaults.defaultPersonaFor(member.name) }
    val humanNames = remember(humans) { humans.associate { it.id to it.name } }
    val memoryCount = memories.count { it.profile.isNotBlank() || it.summary.isNotBlank() }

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
                    Text("AI 设置", style = QType.h2, color = q.ink)
                    Text(
                        "为「${member.name}」配置模型、人设、记忆、主动陪伴与关系",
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
                /* ---------------- 模型服务 ---------------- */
                SectionTitle("模型服务", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text("全局默认服务", style = QType.label, color = q.inkSoft)
                    Text(
                        defaultService?.name ?: "还没有服务",
                        style = QType.h3,
                        color = q.ink,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text(
                        "127.0.0.1 指本机；如果记忆库跑在电脑上，要改成电脑的局域网地址。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Text("这个 AI 当前使用", style = QType.label, color = q.inkSoft)
                    Text(
                        (effectiveService?.name ?: "未设置") +
                            if (effectiveModel.isNotBlank()) " · 模型 $effectiveModel" else " · 端点默认模型",
                        style = QType.sub,
                        color = q.ink,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (effectiveService?.mode == AiDefaults.MODE_AGENT) {
                        Text(
                            "接入方式：记忆库代理（可使用记忆库工具，回复可能明显变慢）",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                services.forEach { service ->
                    val state = testStates[service.id] ?: ServiceTestState()
                    ServiceCard(
                        service = service,
                        state = state,
                        onTest = {
                            if (state.testing) return@ServiceCard
                            testStates = testStates + (service.id to ServiceTestState(testing = true))
                            scope.launch {
                                val result = vault.ai.testConnection(service)
                                val outcome = result.fold(
                                    onSuccess = { TestOutcome(true, it) },
                                    onFailure = { error ->
                                        val message = when (error) {
                                            is AiException -> error.userMessage(service.mode == AiDefaults.MODE_AGENT)
                                            else -> "测试失败：${error.message ?: "未知错误"}"
                                        }
                                        TestOutcome(false, message)
                                    },
                                )
                                testStates = testStates + (service.id to ServiceTestState(testing = false, outcome = outcome))
                            }
                        },
                        onSetDefault = {
                            scope.launch {
                                val ok = runCatching { vault.ai.setDefaultService(service.id) }.getOrDefault(false)
                                toast(if (ok) "已设为全局默认服务" else "设置失败，请再试一次")
                            }
                        },
                        onEdit = { editingService = service },
                        onDelete = { deletingService = service },
                    )
                    Spacer(Modifier.height(10.dp))
                }
                QButton(
                    "新增自定义服务",
                    { creatingService = true },
                    variant = BtnVariant.Tonal,
                    icon = QIcons.plus,
                    modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth(),
                )

                // 单 AI 服务覆盖
                Spacer(Modifier.height(12.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "这个 AI 单独使用",
                        "打开后可以另选服务，或只给这个 AI 单独填模型名；关闭则跟随全局默认。",
                        p.useCustomService,
                    ) { checked -> update({ it.copy(useCustomService = checked) }) }
                    if (p.useCustomService) {
                        DividerLine(Modifier.padding(vertical = 10.dp))
                        Text("选择服务", style = QType.label, color = q.inkSoft)
                        Spacer(Modifier.height(6.dp))
                        SelectRow("跟随全局默认", p.serviceId == null) {
                            update({ it.copy(serviceId = null) })
                        }
                        services.forEach { service ->
                            SelectRow(service.name, p.serviceId == service.id) {
                                update({ it.copy(serviceId = service.id) })
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("单独填模型名", style = QType.label, color = q.inkSoft)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            modelDraft.ifBlank { "留空沿用所选服务里的模型" },
                            style = QType.sub,
                            color = if (modelDraft.isBlank()) q.inkFaint else q.ink,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            QButton(
                                "从模型列表选择",
                                {
                                    if (effectiveService == null) {
                                        toast("还没有可用的模型服务")
                                    } else {
                                        overridePickerOpen = true
                                    }
                                },
                                variant = BtnVariant.Tonal,
                                size = BtnSize.Sm,
                                enabled = effectiveService != null,
                            )
                            QButton(
                                if (overrideManualOpen) "收起手动输入" else "手动输入",
                                { overrideManualOpen = !overrideManualOpen },
                                variant = BtnVariant.Ghost,
                                size = BtnSize.Sm,
                            )
                        }
                        if (overrideManualOpen) {
                            Spacer(Modifier.height(8.dp))
                            InlineSaveField(
                                label = "手动输入模型名",
                                value = modelDraft,
                                placeholder = "留空沿用所选服务里的模型",
                                hint = "只对这个 AI 生效。",
                                onSave = { value ->
                                    modelDraft = value
                                    update({ it.copy(modelOverride = value) }, success = "模型名已保存")
                                },
                            )
                        } else {
                            Text(
                                "只对这个 AI 生效；列表来自「${effectiveService?.name ?: "所选服务"}」的模型列表。",
                                style = QType.small,
                                color = q.inkFaint,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }

                /* ---------------- AI 工作区 ---------------- */
                SectionTitle("AI 工作区", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("MCP 应用与文件柜", style = QType.sub, color = q.ink, modifier = Modifier.weight(1f))
                        QTag("已启用 $enabledServerCount / ${McpRegistry.servers.size} 个应用", color = q.primary)
                    }
                    Text(
                        "内置「表情工作区」与「AI 文件柜」：AI 可以检索/收藏表情并在回复里发表情，也能读写自己专属文件夹里的文件。" +
                            "每个 AI 的启停开关、工具说明、最近调用记录和文件都在工作区里查看。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        "进入 AI 工作区",
                        onOpenWorkspace,
                        variant = BtnVariant.Tonal,
                        icon = QIcons.grid,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                /* ---------------- 人设与说话方式 ---------------- */
                SectionTitle("人设与说话方式", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text("人设摘要", style = QType.label, color = q.inkSoft)
                    Text(
                        personaSummary,
                        style = QType.body,
                        color = q.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        "编辑人设",
                        { personaEditing = true },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    InlineSaveField(
                        label = "别名",
                        value = aliasesDraft,
                        placeholder = "多个别名用顿号或逗号分隔",
                        hint = "用于群聊里叫名字；可以留空。",
                        onSave = { value ->
                            aliasesDraft = value
                            update({ it.copy(aliases = value) }, success = "别名已保存")
                        },
                    )
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Text("回复长度", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    val lengths = listOf(AiDefaults.REPLY_SHORT, AiDefaults.REPLY_NORMAL, AiDefaults.REPLY_TALKATIVE)
                    Segmented(
                        listOf("简短", "适中", "话痨"),
                        lengths.indexOf(p.replyLength).coerceAtLeast(0),
                        onSelect = { index -> update({ it.copy(replyLength = lengths[index]) }) },
                    )
                    Text(
                        "简短回 1 条；适中 1～3 条；话痨 2～5 条。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("打字速度", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    val speeds = listOf(AiDefaults.SPEED_SLOW, AiDefaults.SPEED_NORMAL, AiDefaults.SPEED_FAST)
                    Segmented(
                        listOf("慢", "正常", "快"),
                        speeds.indexOf(p.typingSpeed).coerceAtLeast(0),
                        onSelect = { index -> update({ it.copy(typingSpeed = speeds[index]) }) },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("错别字", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    val typos = listOf(AiDefaults.TYPO_OFF, AiDefaults.TYPO_LOW, AiDefaults.TYPO_MEDIUM, AiDefaults.TYPO_HIGH)
                    Segmented(
                        listOf("关", "低", "中", "高"),
                        typos.indexOf(p.typoLevel).coerceAtLeast(0),
                        onSelect = { index -> update({ it.copy(typoLevel = typos[index]) }) },
                    )
                    Text(
                        "只偶尔替换正文里的常见汉字，不动 @名字、数字、链接与英文；默认低（约 1%）。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    DividerLine(Modifier.padding(vertical = 10.dp))
                    SwitchRow(
                        "引用回复",
                        "偶尔引用对方上一句，第一条气泡上方显示小引用条。默认开。",
                        p.quoteReply,
                    ) { checked -> update({ it.copy(quoteReply = checked) }) }
                    SwitchRow(
                        "让 AI 看图片",
                        "开启后，AI 能真正看到你发来的图片、表情和视频首帧（正常大小原图直发，超过 4MB 才平滑压缩），知道画面内容；" +
                            "模型或端点明确不支持图片时会自动降级为只发文字提示并重试一次。默认开。",
                        p.visionEnabled,
                    ) { checked -> update({ it.copy(visionEnabled = checked) }) }
                    SwitchRow(
                        "群聊主动插话",
                        "开启后会在群聊里克制地偶尔插一句：同一个群至少间隔 ${GroupRules.PROACTIVE_COOLDOWN_MS / 60_000} 分钟、" +
                            "每个群每天最多 ${GroupRules.PROACTIVE_DAILY_LIMIT} 次，且只在活跃时段内；默认关，关掉后只被叫才回。",
                        p.groupProactive,
                    ) { checked -> update({ it.copy(groupProactive = checked) }) }
                    SwitchRow(
                        "自动学习表达",
                        "从和每位人类的聊天里自动学习口癖：约每 ${ExpressionRules.LEARN_EVERY_MESSAGES} 条人类消息学一次，" +
                            "每次最多新增 ${ExpressionRules.MAX_NEW_PER_LEARN} 条，失败静默；默认开。",
                        p.learnExpressions,
                    ) { checked -> update({ it.copy(learnExpressions = checked) }) }
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("表达库", style = QType.label, color = q.inkSoft, modifier = Modifier.weight(1f))
                        QTag("${expressions.size} 条", color = q.inkSoft)
                    }
                    Text(
                        "按「这个 AI × 每位人类」分开，每轮最多挑一条自然融入，不连续两轮用同一条。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (expressions.isEmpty()) {
                        Text(
                            "还没有学到的表达，可以手动添加一条。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        expressions.forEach { expression ->
                            Row(
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        QTag(humanNames[expression.humanMemberId] ?: "已离开的成员", color = q.inkSoft)
                                        if (expression.source == AiExpression.SOURCE_MANUAL) QTag("手动", color = q.primary)
                                    }
                                    Text(
                                        "当${expression.situation}时，可以${expression.expression}",
                                        style = QType.small,
                                        color = q.ink,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                                QIconButton(
                                    QIcons.close,
                                    { confirmDeleteExpression = expression },
                                    contentDescription = "删除这条表达",
                                    size = 34.dp,
                                    iconSize = 15.dp,
                                    tint = q.error,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        "手动添加表达",
                        { expressionAdding = true },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.plus,
                        enabled = humans.isNotEmpty(),
                    )
                }

                /* ---------------- 记忆 ---------------- */
                SectionTitle("记忆", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "自动记住聊天内容",
                        "大约每 10 轮对话或离开聊天页 / 退到后台时，静默更新画像与共同记忆摘要；关闭后不再后台更新，已有记忆保留。默认开。",
                        p.autoMemory,
                    ) { checked -> update({ it.copy(autoMemory = checked) }) }
                    DividerLine(Modifier.padding(vertical = 10.dp))
                    Text(
                        "每位人类成员一份，按「这个 AI × 这位人类」严格隔离，只注入当前对话的这位人类。",
                        style = QType.small,
                        color = q.inkFaint,
                    )
                    if (humans.isEmpty()) {
                        Text(
                            "这里还没有人类成员。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    } else {
                        humans.forEach { human ->
                            MemoryRow(vault, member.id, human, onClick = { memoryDetail = human })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    QButton(
                        "清空全部记忆",
                        { confirmClearAllMemories = true },
                        variant = BtnVariant.Outlined,
                        size = BtnSize.Sm,
                        enabled = memoryCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                /* ---------------- 主动陪伴 ---------------- */
                SectionTitle("主动陪伴", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "允许主动发消息",
                        "总开关；关闭后不再主动或定时发消息。默认开。",
                        p.proactiveEnabled,
                    ) { checked -> update({ it.copy(proactiveEnabled = checked) }) }
                    DividerLine(Modifier.padding(vertical = 10.dp))
                    Text("主动度", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    val levels = listOf(AiDefaults.PROACTIVE_LOW, AiDefaults.PROACTIVE_MEDIUM, AiDefaults.PROACTIVE_HIGH)
                    Segmented(
                        listOf("低", "中", "高"),
                        levels.indexOf(p.proactiveLevel).coerceAtLeast(0),
                        onSelect = { index -> update({ it.copy(proactiveLevel = levels[index]) }) },
                    )
                    Text(
                        "低：每天最多 1 次、间隔至少 8 小时；中：每天最多 2 次、间隔至少 4 小时；高：每天最多 4 次、间隔至少 2 小时。" +
                            "连续 2 次主动都没被回，下一次间隔翻倍退避（最长 24 小时），人类一回复立刻重置。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Text("活跃时段", style = QType.label, color = q.inkSoft)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QField(startDraft, { startDraft = it }, Modifier.weight(1f), placeholder = "08:00")
                        Text("到", style = QType.small, color = q.inkFaint)
                        QField(endDraft, { endDraft = it }, Modifier.weight(1f), placeholder = "23:00")
                        QButton(
                            "保存",
                            {
                                val start = AiRules.normalizeClock(startDraft)
                                val end = AiRules.normalizeClock(endDraft)
                                if (start == null || end == null) {
                                    toast("时间格式要像 08:00 这样")
                                } else {
                                    startDraft = start
                                    endDraft = end
                                    update({ it.copy(activeStart = start, activeEnd = end) }, success = "活跃时段已保存")
                                }
                            },
                            variant = BtnVariant.Tonal,
                            size = BtnSize.Sm,
                            enabled = startDraft.trim() != p.activeStart || endDraft.trim() != p.activeEnd,
                        )
                    }
                    Text(
                        "默认 08:00–23:00。时段外私聊仍会回复，但更短、更慢、带点困意；也不会主动发消息。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    DividerLine(Modifier.padding(vertical = 12.dp))
                    QButton(
                        if (proactiveSending) "正在发送…" else "立即试发一条主动消息",
                        {
                            if (proactiveSending) return@QButton
                            when {
                                humans.isEmpty() -> toast("还没有人类成员可以发送")
                                humans.size == 1 -> sendProactiveTest(humans.first())
                                else -> proactiveTargetSheet = true
                            }
                        },
                        variant = BtnVariant.Tonal,
                        icon = QIcons.send,
                        enabled = !proactiveSending,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "真实走完整链路：AI 生成 1～2 条简短消息，按拟人节奏写进双方会话；人类世界计未读，正开着聊天页则显示正在输入且不计未读。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    DividerLine(Modifier.padding(vertical = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("定时消息", style = QType.label, color = q.inkSoft, modifier = Modifier.weight(1f))
                        QTag("${scheduled.size} 条", color = q.inkSoft)
                    }
                    Text(
                        "到点由 AI 以自己口吻私聊发出，走同一拟人发送层，双向落库；受「允许主动发消息」总开关控制，不受活跃时段限制。" +
                            "仅一次错过 24 小时内补发一次、超过 24 小时标记过期；每天重复错过不补等下一次；醒着的是 AI 时暂缓，切回其他身份后 24 小时内补发。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    if (scheduled.isEmpty()) {
                        Text(
                            "还没有定时消息。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    } else {
                        scheduled.forEach { item ->
                            ScheduledRow(
                                item = item,
                                targetName = humanNames[item.humanMemberId] ?: "已离开的成员",
                                onToggle = { checked ->
                                    vault.launch { runCatching { vault.ai.setScheduledEnabled(item.id, checked) } }
                                },
                                onEdit = { scheduledEditor = ScheduledEditRequest(item) },
                                onDelete = { confirmDeleteScheduled = item },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    QButton(
                        "新增定时消息",
                        { scheduledEditor = ScheduledEditRequest(null) },
                        variant = BtnVariant.Tonal,
                        size = BtnSize.Sm,
                        icon = QIcons.plus,
                        enabled = humans.isNotEmpty(),
                    )
                    if (humans.isEmpty()) {
                        Text(
                            "先请一位人类成员住进来，才能设置定时消息。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }

                /* ---------------- 关系与好感度 ---------------- */
                SectionTitle("关系与好感度", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text(
                        "每位人类成员独立计算：0～100，初始 30（初识）。生疏 0–19、初识 20–39、熟悉 40–59、亲近 60–79、依赖 80–100。" +
                            "每天第一次聊天 +1；每聊满 5 轮有来有回 +1（每天最多 +3）；回复主动消息 +2（每天一次）；" +
                            "群聊里 @ 或叫到名字并得到回复 +1（每天一次）；每天合计最多 +5。连续 7 天没聊，从第 8 天起每天 -0.5，最低 10。",
                        style = QType.small,
                        color = q.inkFaint,
                    )
                    if (humans.isEmpty()) {
                        Text(
                            "这里还没有人类成员。",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    } else {
                        humans.forEach { human ->
                            AffectionCard(
                                vault = vault,
                                aiMemberId = member.id,
                                human = human,
                                onReset = { confirmResetAffection = human },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }

    if (personaEditing) {
        PersonaEditorSheet(
            vault = vault,
            memberId = member.id,
            initial = personaSummary,
            onDismiss = { personaEditing = false },
        )
    }
    if (creatingService) {
        ServiceEditorSheet(
            vault = vault,
            existing = null,
            onDismiss = { creatingService = false },
            onSaved = { creatingService = false },
        )
    }
    editingService?.let { service ->
        ServiceEditorSheet(
            vault = vault,
            existing = service,
            onDismiss = { editingService = null },
            onSaved = { editingService = null },
        )
    }
    deletingService?.let { target ->
        ConfirmDialog(
            title = "删除服务「${target.name}」？",
            body = "删除后，单独使用这个服务的 AI 会改回跟随全局默认；内置服务不能删除。",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.deleteService(target.id) }.getOrDefault(false)
                    toast(if (ok) "已删除服务" else "内置服务不能删除")
                }
            },
            onDismiss = { deletingService = null },
        )
    }
    memoryDetail?.let { human ->
        MemoryDetailSheet(
            vault = vault,
            aiMemberId = member.id,
            human = human,
            onDismiss = { memoryDetail = null },
            onRequestClear = {
                memoryDetail = null
                confirmClearMemory = human
            },
        )
    }
    confirmClearMemory?.let { human ->
        ConfirmDialog(
            title = "清空「${human.name}」的记忆？",
            body = "会清空「${member.name}」对「${human.name}」的人物画像、共同记忆摘要与约定；聊天记录与表达库不受影响，无法撤销。",
            confirmText = "清空",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.clearMemory(member.id, human.id) }.isSuccess
                    toast(if (ok) "已清空这份记忆" else "清空失败，请再试一次")
                }
            },
            onDismiss = { confirmClearMemory = null },
        )
    }
    if (confirmClearAllMemories) {
        ConfirmDialog(
            title = "清空全部记忆？",
            body = "会清空「${member.name}」对所有人的画像、共同记忆摘要与约定（当前 $memoryCount 份）；聊天记录、表达库与好感度不受影响，无法撤销。",
            confirmText = "清空全部",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.clearAllMemories(member.id) }.isSuccess
                    toast(if (ok) "已清空全部记忆" else "清空失败，请再试一次")
                }
            },
            onDismiss = { confirmClearAllMemories = false },
        )
    }
    confirmDeleteExpression?.let { expression ->
        ConfirmDialog(
            title = "删除这条表达？",
            body = "当${expression.situation}时，可以${expression.expression}",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.deleteExpression(expression.id) }.isSuccess
                    toast(if (ok) "已删除这条表达" else "删除失败，请再试一次")
                }
            },
            onDismiss = { confirmDeleteExpression = null },
        )
    }
    if (expressionAdding) {
        ExpressionAddSheet(
            vault = vault,
            aiMemberId = member.id,
            humans = humans,
            onDismiss = { expressionAdding = false },
        )
    }
    if (proactiveTargetSheet) {
        QSheet(
            onDismiss = { proactiveTargetSheet = false },
            title = "立即试发一条主动消息",
            subtitle = "选一位人类成员，AI 会用自己口吻主动发 1～2 条简短消息。",
        ) {
            humans.forEach { human ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !proactiveSending) { sendProactiveTest(human) }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(human.name, human.tint, 36.dp, avatar = human.avatar)
                    Text(
                        human.name,
                        style = QType.sub,
                        color = q.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(QIcons.send, contentDescription = null, tint = q.primary, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    scheduledEditor?.let { request ->
        ScheduledEditorSheet(
            vault = vault,
            aiMemberId = member.id,
            humans = humans,
            existing = request.existing,
            onDismiss = { scheduledEditor = null },
        )
    }
    confirmDeleteScheduled?.let { item ->
        ConfirmDialog(
            title = "删除这条定时消息？",
            body = "${item.time} · ${ScheduleRules.repeatLabel(item.repeat)} · ${humanNames[item.humanMemberId] ?: "已离开的成员"}",
            confirmText = "删除",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.deleteScheduled(item.id) }.isSuccess
                    toast(if (ok) "已删除定时消息" else "删除失败，请再试一次")
                }
            },
            onDismiss = { confirmDeleteScheduled = null },
        )
    }
    confirmResetAffection?.let { human ->
        ConfirmDialog(
            title = "重置与「${human.name}」的关系？",
            body = "好感度会回到 30（初识），变化记录全部清空；聊天记录、记忆与表达库不受影响，无法撤销。",
            confirmText = "重置",
            onConfirm = {
                scope.launch {
                    val ok = runCatching { vault.ai.resetAffection(member.id, human.id) }.isSuccess
                    toast(if (ok) "关系已重置为 30（初识）" else "重置失败，请再试一次")
                }
            },
            onDismiss = { confirmResetAffection = null },
        )
    }
    if (overridePickerOpen && effectiveService != null) {
        ModelPickerSheet(
            vault = vault,
            service = effectiveService,
            current = p.modelOverride,
            title = "选择这个 AI 的模型",
            emptyLabel = "留空沿用所选服务里的模型",
            onDismiss = { overridePickerOpen = false },
            onPick = { value ->
                overridePickerOpen = false
                modelDraft = value
                update({ it.copy(modelOverride = value) }, success = "模型名已保存")
            },
        )
    }
}

@Composable
private fun MemoryRow(
    vault: Vault,
    aiMemberId: Long,
    human: Member,
    onClick: () -> Unit,
) {
    val q = LocalQ.current
    val memory by remember(aiMemberId, human.id) { vault.ai.observeMemory(aiMemberId, human.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    val now = remember { System.currentTimeMillis() }
    val updatedText = memory?.updatedAt?.takeIf { it > 0L }?.let {
        "${TimeText.dayLabel(it, now)} ${TimeText.clock(it)}"
    } ?: "还没有记忆"
    val excerpt = memory?.profile?.trim().orEmpty().ifBlank { memory?.summary?.trim().orEmpty() }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 58.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Avatar(human.name, human.tint, 36.dp, avatar = human.avatar)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(human.name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(updatedText, style = QType.small, color = q.inkFaint, maxLines = 1)
            }
            Text(
                excerpt.ifBlank { "还没有画像，聊几轮后会自动记住" },
                style = QType.small,
                color = q.inkSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(QIcons.chevronRight, contentDescription = "查看记忆", tint = q.inkFaint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun MemoryDetailSheet(
    vault: Vault,
    aiMemberId: Long,
    human: Member,
    onDismiss: () -> Unit,
    onRequestClear: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var profileDraft by remember { mutableStateOf("") }
    var summaryDraft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(aiMemberId, human.id) {
        val memory = runCatching { vault.ai.loadMemory(aiMemberId, human.id) }.getOrNull()
        profileDraft = memory?.profile.orEmpty()
        summaryDraft = memory?.summary.orEmpty()
    }
    QSheet(
        onDismiss = { if (!saving) onDismiss() },
        title = "记忆 · ${human.name}",
        subtitle = "只属于「${human.name}」与这位 AI 之间；可以手动修改或清空。",
    ) {
        Text("人物画像（最多 ${MemoryRules.PROFILE_MAX} 字）", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = profileDraft,
            onValueChange = { profileDraft = it.take(MemoryRules.PROFILE_MAX) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            placeholder = "称呼、身份、喜好、雷区、重要日期、约定、关系备注…",
            singleLine = false,
            maxLines = 8,
        )
        Text(
            "${profileDraft.length} / ${MemoryRules.PROFILE_MAX}",
            style = QType.monoSmall,
            color = if (profileDraft.length >= MemoryRules.PROFILE_MAX) q.error else q.inkFaint,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("共同记忆摘要（最多 ${MemoryRules.SUMMARY_MAX} 字）", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = summaryDraft,
            onValueChange = { summaryDraft = it.take(MemoryRules.SUMMARY_MAX) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
            placeholder = "最近几段聊天的简短回顾…",
            singleLine = false,
            maxLines = 6,
        )
        Text(
            "${summaryDraft.length} / ${MemoryRules.SUMMARY_MAX}",
            style = QType.monoSmall,
            color = if (summaryDraft.length >= MemoryRules.SUMMARY_MAX) q.error else q.inkFaint,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                "取消",
                { if (!saving) onDismiss() },
                variant = BtnVariant.Tonal,
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
            QButton(
                if (saving) "保存中…" else "保存",
                {
                    if (saving) return@QButton
                    saving = true
                    scope.launch {
                        val ok = runCatching {
                            vault.ai.saveMemory(aiMemberId, human.id, profileDraft, summaryDraft)
                        }.getOrDefault(false)
                        saving = false
                        if (ok) {
                            toast("记忆已保存")
                            onDismiss()
                        } else {
                            toast("记忆没能保存，请再试一次")
                        }
                    }
                },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
        }
        Spacer(Modifier.height(8.dp))
        QButton(
            "清空这份记忆",
            { if (!saving) onRequestClear() },
            variant = BtnVariant.Outlined,
            modifier = Modifier.fillMaxWidth(),
            enabled = !saving,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ScheduledRow(
    item: AiScheduledMessage,
    targetName: String,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val q = LocalQ.current
    val expired = item.status == ScheduleRules.STATUS_EXPIRED
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(q.surfaceLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.time, style = QType.h3, color = if (expired) q.inkFaint else q.ink)
            QTag(ScheduleRules.repeatLabel(item.repeat), color = q.inkSoft)
            if (expired) QTag("已过期", color = q.inkFaint)
            Spacer(Modifier.weight(1f))
            Switch(
                checked = item.enabled && !expired,
                onCheckedChange = onToggle,
                enabled = !expired,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = q.primary,
                    checkedThumbColor = q.onPrimary,
                    uncheckedTrackColor = q.surfaceHigh,
                    uncheckedBorderColor = q.line,
                    uncheckedThumbColor = q.surface,
                ),
            )
        }
        Text(
            "发给：$targetName",
            style = QType.small,
            color = q.inkSoft,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            if (item.content.isBlank()) "内容：由 AI 按当前关系和时间自由发挥" else "内容：${item.content}",
            style = QType.small,
            color = q.inkFaint,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QButton("编辑", onEdit, variant = BtnVariant.Ghost, size = BtnSize.Sm)
            QButton("删除", onDelete, variant = BtnVariant.Outlined, size = BtnSize.Sm)
        }
    }
}

@Composable
private fun AffectionCard(
    vault: Vault,
    aiMemberId: Long,
    human: Member,
    onReset: () -> Unit,
) {
    val q = LocalQ.current
    val affection by remember(aiMemberId, human.id) { vault.ai.observeAffection(aiMemberId, human.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    val logs by remember(aiMemberId, human.id) { vault.ai.observeAffectionLogs(aiMemberId, human.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(aiMemberId, human.id) {
        vault.launch { runCatching { vault.ai.applyDecay(aiMemberId, human.id) } }
    }
    val score = affection?.score ?: AffectionRules.INITIAL_SCORE
    val now = remember { System.currentTimeMillis() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(q.surfaceLow)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Avatar(human.name, human.tint, 36.dp, avatar = human.avatar)
            Column(Modifier.weight(1f)) {
                Text(human.name, style = QType.sub, color = q.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "关系：${AffectionRules.stageLabel(score)} · ${AffectionRules.displayScore(score)}",
                    style = QType.small,
                    color = q.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            QButton("重置", onReset, variant = BtnVariant.Outlined, size = BtnSize.Sm)
        }
        DividerLine(Modifier.padding(vertical = 8.dp))
        if (logs.isEmpty()) {
            Text("还没有变化记录", style = QType.small, color = q.inkFaint)
        } else {
            Text("最近变化（最多 20 条）", style = QType.label, color = q.inkSoft)
            logs.forEach { log ->
                AffectionLogLine(log, now)
            }
        }
    }
}

@Composable
private fun AffectionLogLine(log: AiAffectionLog, now: Long) {
    val q = LocalQ.current
    val deltaText = if (log.delta > 0) "+${trimDelta(log.delta)}" else trimDelta(log.delta)
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            deltaText,
            style = QType.monoSmall,
            color = if (log.delta >= 0) q.success else q.error,
        )
        Text(
            log.reason,
            style = QType.small,
            color = q.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "${TimeText.dayLabel(log.createdAt, now)} ${TimeText.clock(log.createdAt)}",
            style = QType.small,
            color = q.inkFaint,
            maxLines = 1,
        )
    }
}

private fun trimDelta(delta: Double): String {
    val rounded = Math.round(delta * 10.0) / 10.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
}

@Composable
private fun ExpressionAddSheet(
    vault: Vault,
    aiMemberId: Long,
    humans: List<Member>,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var targetId by remember { mutableStateOf(humans.firstOrNull()?.id) }
    var situation by remember { mutableStateOf("") }
    var expression by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    QSheet(
        onDismiss = { if (!saving) onDismiss() },
        title = "手动添加表达",
        subtitle = "会以「当……时，可以……」的形式保存，只在和对应人类聊天时自然融入。",
    ) {
        if (humans.size > 1) {
            Text("对谁生效", style = QType.label, color = q.inkSoft)
            Spacer(Modifier.height(4.dp))
            humans.forEach { human ->
                SelectRow(human.name, targetId == human.id) { targetId = human.id }
            }
            Spacer(Modifier.height(8.dp))
        } else {
            Text(
                "对「${humans.firstOrNull()?.name ?: "人类成员"}」生效",
                style = QType.small,
                color = q.inkFaint,
            )
            Spacer(Modifier.height(8.dp))
        }
        Text("当……时", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = situation,
            onValueChange = { situation = it.take(ExpressionRules.SITUATION_MAX) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "例如：对方说累了",
        )
        Spacer(Modifier.height(10.dp))
        Text("可以……", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = expression,
            onValueChange = { expression = it.take(ExpressionRules.EXPRESSION_MAX) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "例如：先安慰一句，别急着讲道理",
        )
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton("取消", { if (!saving) onDismiss() }, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !saving)
            QButton(
                if (saving) "保存中…" else "保存",
                {
                    if (saving) return@QButton
                    val humanId = targetId ?: return@QButton
                    if (situation.isBlank() || expression.isBlank()) {
                        toast("「当……时」和「可以……」都要填")
                        return@QButton
                    }
                    saving = true
                    scope.launch {
                        val ok = runCatching {
                            vault.ai.addExpression(aiMemberId, humanId, situation, expression)
                        }.getOrDefault(false)
                        saving = false
                        if (ok) {
                            toast("表达已添加")
                            onDismiss()
                        } else {
                            toast("添加失败，请再试一次")
                        }
                    }
                },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = !saving && situation.isNotBlank() && expression.isNotBlank(),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ScheduledEditorSheet(
    vault: Vault,
    aiMemberId: Long,
    humans: List<Member>,
    existing: AiScheduledMessage?,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var time by remember { mutableStateOf(existing?.time ?: "09:00") }
    var repeat by remember { mutableStateOf(existing?.repeat ?: ScheduleRules.REPEAT_ONCE) }
    var targetId by remember {
        mutableStateOf(
            existing?.humanMemberId ?: humans.firstOrNull()?.id,
        )
    }
    var content by remember { mutableStateOf(existing?.content.orEmpty()) }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var saving by remember { mutableStateOf(false) }

    QSheet(
        onDismiss = { if (!saving) onDismiss() },
        title = if (existing == null) "新增定时消息" else "编辑定时消息",
        subtitle = "到点由 AI 以自己口吻私聊发出，受「允许主动发消息」总开关控制，不受活跃时段限制。",
    ) {
        Text("时间（时:分）", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = time,
            onValueChange = { time = it.take(5) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "09:00",
            keyboardType = KeyboardType.Text,
        )
        Text("格式像 09:00 或 21:30。", style = QType.small, color = q.inkFaint, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(10.dp))
        Text("重复", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        val repeats = listOf(ScheduleRules.REPEAT_ONCE, ScheduleRules.REPEAT_DAILY)
        Segmented(
            listOf("仅一次", "每天"),
            repeats.indexOf(repeat).coerceAtLeast(0),
            onSelect = { repeat = repeats[it] },
        )
        Spacer(Modifier.height(10.dp))
        Text("发送对象", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(4.dp))
        humans.forEach { human ->
            SelectRow(human.name, targetId == human.id) { targetId = human.id }
        }
        Spacer(Modifier.height(10.dp))
        Text("内容（可留空）", style = QType.label, color = q.inkSoft)
        Spacer(Modifier.height(6.dp))
        QField(
            value = content,
            onValueChange = { content = it.take(200) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp),
            placeholder = "留空由 AI 按当前关系和时间自由发挥；填了就是固定要说的话",
            singleLine = false,
            maxLines = 4,
        )
        Spacer(Modifier.height(10.dp))
        SwitchRow(
            "启用这条定时消息",
            if (repeat == ScheduleRules.REPEAT_ONCE) "仅一次：24 小时内补发一次，超过 24 小时标记过期。" else "每天：错过不补，等下一次设定时间。",
            enabled,
        ) { enabled = it }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton("取消", { if (!saving) onDismiss() }, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !saving)
            QButton(
                if (saving) "保存中…" else "保存",
                {
                    if (saving) return@QButton
                    val humanId = targetId
                    if (humanId == null) {
                        toast("先选一位发送对象")
                        return@QButton
                    }
                    val cleanTime = AiRules.normalizeClock(time)
                    if (cleanTime == null) {
                        toast("时间格式要像 09:00 这样")
                        return@QButton
                    }
                    saving = true
                    scope.launch {
                        val ok = runCatching {
                            vault.ai.saveScheduled(
                                id = existing?.id,
                                aiMemberId = aiMemberId,
                                humanMemberId = humanId,
                                time = cleanTime,
                                repeat = repeat,
                                content = content,
                                enabled = enabled,
                            )
                        }.getOrDefault(false)
                        saving = false
                        if (ok) {
                            time = cleanTime
                            toast(if (existing == null) "定时消息已添加" else "定时消息已保存")
                            onDismiss()
                        } else {
                            toast("保存失败，请再试一次")
                        }
                    }
                },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = !saving && humans.isNotEmpty(),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ServiceCard(
    service: AiService,
    state: ServiceTestState,
    onTest: () -> Unit,
    onSetDefault: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val q = LocalQ.current
    Panel(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                service.name,
                style = QType.sub,
                color = q.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (service.isDefault) QTag("默认", color = q.primary)
            if (service.builtin) QTag("内置", color = q.inkSoft)
        }
        Text(
            service.baseUrl,
            style = QType.monoSmall,
            color = q.inkSoft,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            "模型：${service.model.ifBlank { "端点默认" }} · 接入：${if (service.mode == AiDefaults.MODE_AGENT) "记忆库代理" else "普通对话"} · " +
                "密钥：${if (service.apiKey.isBlank()) "未填写" else "••••••••"}",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            QButton(
                if (state.testing) "测试中…" else "测试连接",
                onTest,
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                enabled = !state.testing,
            )
            if (!service.isDefault) {
                QButton("设为默认", onSetDefault, variant = BtnVariant.Outlined, size = BtnSize.Sm)
            }
            QButton("编辑", onEdit, variant = BtnVariant.Ghost, size = BtnSize.Sm)
            if (!service.builtin) {
                QButton("删除", onDelete, variant = BtnVariant.Outlined, size = BtnSize.Sm)
            }
        }
        state.outcome?.let { outcome ->
            Text(
                outcome.message,
                style = QType.small,
                color = if (outcome.ok) q.success else q.error,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun SelectRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val q = LocalQ.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (selected) QIcons.check else QIcons.chevronRight,
            contentDescription = null,
            tint = if (selected) q.primary else q.inkFaint,
            modifier = Modifier.width(16.dp).height(16.dp),
        )
        Text(label, style = QType.sub, color = if (selected) q.primary else q.ink, maxLines = 1)
    }
}

@Composable
private fun InlineSaveField(
    label: String,
    value: String,
    placeholder: String,
    hint: String? = null,
    onSave: (String) -> Unit,
) {
    val q = LocalQ.current
    var draft by remember { mutableStateOf(value) }
    LaunchedEffect(value) { draft = value }
    Text(label, style = QType.label, color = q.inkSoft)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QField(draft, { draft = it }, Modifier.weight(1f), placeholder = placeholder)
        QButton(
            "保存",
            { onSave(draft.trim()) },
            variant = BtnVariant.Tonal,
            size = BtnSize.Sm,
            enabled = draft.trim() != value.trim(),
        )
    }
    if (hint != null) {
        Text(hint, style = QType.small, color = q.inkFaint, modifier = Modifier.padding(top = 6.dp))
    }
}

/** 编辑人设提示词：多行大文本、上限 2000 字；保存后关闭弹层 + toast + 防连点。 */
@Composable
fun PersonaEditorSheet(
    vault: Vault,
    memberId: Long,
    initial: String,
    onDismiss: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initial.take(AiDefaults.PERSONA_MAX)) }
    var saving by remember { mutableStateOf(false) }

    QSheet(
        onDismiss = { if (!saving) onDismiss() },
        title = "编辑人设",
        subtitle = "这是 TA 的主要人设提示词，最多 ${AiDefaults.PERSONA_MAX} 字；留空会用默认人设模板。",
    ) {
        QField(
            value = text,
            onValueChange = { text = it.take(AiDefaults.PERSONA_MAX) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
            placeholder = "写下 TA 是谁、怎么说话、有哪些小习惯…",
            singleLine = false,
            maxLines = 12,
        )
        Text(
            "${text.length} / ${AiDefaults.PERSONA_MAX}",
            style = QType.monoSmall,
            color = if (text.length >= AiDefaults.PERSONA_MAX) q.error else q.inkFaint,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                "取消",
                { if (!saving) onDismiss() },
                variant = BtnVariant.Tonal,
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
            QButton(
                if (saving) "保存中…" else "保存",
                {
                    if (saving) return@QButton
                    saving = true
                    val clean = text.trim().take(AiDefaults.PERSONA_MAX)
                    scope.launch {
                        val ok = runCatching { vault.ai.setPersona(memberId, clean) }.getOrDefault(false)
                        saving = false
                        if (ok) {
                            toast("人设已保存")
                            onDismiss()
                        } else {
                            toast("人设没能保存，请再试一次")
                        }
                    }
                },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = !saving,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ServiceEditorSheet(
    vault: Vault,
    existing: AiService?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var baseUrl by remember { mutableStateOf(existing?.baseUrl ?: "") }
    var apiKey by remember { mutableStateOf(existing?.apiKey ?: "") }
    var model by remember { mutableStateOf(existing?.model ?: "") }
    var mode by remember { mutableStateOf(existing?.mode ?: AiDefaults.MODE_CHAT) }
    var saving by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchingModels by remember { mutableStateOf(false) }
    var modelError by remember { mutableStateOf<String?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var modelSearch by remember { mutableStateOf("") }
    var manualModel by remember { mutableStateOf(false) }
    val modes = listOf(AiDefaults.MODE_CHAT, AiDefaults.MODE_AGENT)

    fun save() {
        if (saving) return
        val cleanName = name.trim()
        val cleanUrl = baseUrl.trim()
        if (cleanName.isEmpty()) {
            toast("名称不能为空")
            return
        }
        if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            toast("服务地址要以 http:// 或 https:// 开头")
            return
        }
        saving = true
        scope.launch {
            val ok = if (existing == null) {
                vault.ai.addService(cleanName, cleanUrl, apiKey.trim(), model.trim(), mode)
            } else {
                vault.ai.updateService(
                    existing.copy(
                        name = cleanName,
                        baseUrl = cleanUrl,
                        apiKey = apiKey.trim(),
                        model = model.trim(),
                        mode = mode,
                    ),
                )
            }
            saving = false
            if (ok) {
                toast(if (existing == null) "已添加模型服务" else "模型服务已保存")
                onSaved()
            } else {
                toast("保存失败，请再试一次")
            }
        }
    }

    QSheet(
        onDismiss = { if (!saving) onDismiss() },
        title = if (existing == null) "新增模型服务" else "编辑模型服务",
        subtitle = "OpenAI 兼容接口，鉴权方式为 Bearer。密钥只保存在这台手机上。",
    ) {
        Label("名称")
        QField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "例如：DeepSeek / 本地 Ollama")
        Label("服务地址")
        QField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), placeholder = "http://127.0.0.1:4127/v1")
        Text(
            "普通对话请求 服务地址 + /chat/completions；记忆库代理请求 服务地址 + /agent。",
            style = QType.small,
            color = q.inkFaint,
            modifier = Modifier.padding(top = 6.dp),
        )
        Label("密钥")
        QField(
            apiKey,
            { apiKey = it },
            Modifier.fillMaxWidth(),
            placeholder = "本地端点密钥（自定义服务可留空）",
            keyboardType = KeyboardType.Password,
            password = true,
        )
        Label("模型名")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(q.surfaceLow)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                model.ifBlank { "留空 · 端点默认模型" },
                style = QType.body,
                color = if (model.isBlank()) q.inkFaint else q.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton(
                if (fetchingModels) "获取中…" else "获取模型列表",
                {
                    if (fetchingModels) return@QButton
                    val cleanUrl = baseUrl.trim()
                    if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
                        modelError = "服务地址要以 http:// 或 https:// 开头"
                        return@QButton
                    }
                    fetchingModels = true
                    modelError = null
                    scope.launch {
                        val result = vault.ai.listModels(cleanUrl, apiKey.trim(), existing?.builtin ?: false)
                        fetchingModels = false
                        result.fold(
                            onSuccess = { list ->
                                if (list.isEmpty()) {
                                    modelError = "端点返回了空的模型列表，可以手动输入模型名"
                                    pickerOpen = false
                                } else {
                                    models = list
                                    modelSearch = ""
                                    pickerOpen = true
                                    modelError = null
                                }
                            },
                            onFailure = { error ->
                                pickerOpen = false
                                modelError = when (error) {
                                    is AiException -> error.userMessage(false)
                                    else -> "获取模型列表失败：${error.message ?: "未知错误"}"
                                }
                            },
                        )
                    }
                },
                variant = BtnVariant.Tonal,
                size = BtnSize.Sm,
                enabled = !fetchingModels && baseUrl.isNotBlank(),
            )
            QButton(
                if (manualModel) "收起手动输入" else "手动输入",
                { manualModel = !manualModel },
                variant = BtnVariant.Ghost,
                size = BtnSize.Sm,
            )
        }
        modelError?.let { message ->
            Text(message, style = QType.small, color = q.error, modifier = Modifier.padding(top = 6.dp))
        }
        if (manualModel) {
            Spacer(Modifier.height(8.dp))
            QField(model, { model = it }, Modifier.fillMaxWidth(), placeholder = "留空表示用端点默认模型")
            Text("手动填写的模型名会原样保存。", style = QType.small, color = q.inkFaint, modifier = Modifier.padding(top = 4.dp))
        }
        if (pickerOpen) {
            Spacer(Modifier.height(8.dp))
            QField(modelSearch, { modelSearch = it }, Modifier.fillMaxWidth(), placeholder = "搜索模型 id")
            val filtered = remember(models, modelSearch) {
                val key = modelSearch.trim().lowercase()
                if (key.isEmpty()) models else models.filter { it.lowercase().contains(key) }
            }
            Spacer(Modifier.height(6.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(q.surfaceLow)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
            ) {
                SelectRow("留空使用端点默认模型", model.isBlank()) {
                    model = ""
                    pickerOpen = false
                }
                if (filtered.isEmpty()) {
                    Text(
                        "没有匹配的模型",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                } else {
                    filtered.forEach { id ->
                        SelectRow(id, model == id) {
                            model = id
                            pickerOpen = false
                        }
                    }
                }
            }
            Text(
                "共 ${models.size} 个模型；点一下回填，再次点击「获取模型列表」可重新拉取。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Label("接入方式")
        Segmented(
            listOf("普通对话", "记忆库代理"),
            modes.indexOf(mode).coerceAtLeast(0),
            onSelect = { mode = modes[it] },
        )
        if (mode == AiDefaults.MODE_AGENT) {
            Text(
                "记忆库代理会让 AI 使用记忆库的工具（待办、卡片、长期记忆、联网等），回复可能明显变慢。",
                style = QType.small,
                color = q.inkFaint,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QButton("取消", { if (!saving) onDismiss() }, variant = BtnVariant.Tonal, modifier = Modifier.weight(1f), enabled = !saving)
            QButton(
                if (saving) "保存中…" else "保存",
                { save() },
                variant = BtnVariant.Filled,
                modifier = Modifier.weight(1f),
                enabled = !saving && name.isNotBlank() && baseUrl.isNotBlank(),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 从某个服务的 /models 拉取模型列表并单选：顶部可留空沿用服务默认模型，支持搜索。 */
@Composable
private fun ModelPickerSheet(
    vault: Vault,
    service: AiService,
    current: String,
    title: String,
    emptyLabel: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val q = LocalQ.current
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(service.id, service.baseUrl, service.apiKey, service.builtin, reload) {
        loading = true
        error = null
        val result = vault.ai.listModels(service.baseUrl, service.apiKey, service.builtin)
        loading = false
        result.fold(
            onSuccess = { list ->
                models = list
                if (list.isEmpty()) error = "端点返回了空的模型列表"
            },
            onFailure = { failure ->
                models = emptyList()
                error = when (failure) {
                    is AiException -> failure.userMessage(false)
                    else -> "获取模型列表失败：${failure.message ?: "未知错误"}"
                }
            },
        )
    }

    QSheet(
        onDismiss = onDismiss,
        title = title,
        subtitle = "从「${service.name}」的 /models 拉取；也可以留空沿用服务默认模型。",
    ) {
        when {
            loading -> Text("正在获取模型列表…", style = QType.small, color = q.inkFaint)
            error != null -> {
                Text(error!!, style = QType.small, color = q.error)
                Spacer(Modifier.height(8.dp))
                QButton("重试", { reload++ }, variant = BtnVariant.Tonal, size = BtnSize.Sm)
            }
            else -> {
                QField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = "搜索模型 id")
                Spacer(Modifier.height(8.dp))
                val filtered = remember(models, search) {
                    val key = search.trim().lowercase()
                    if (key.isEmpty()) models else models.filter { it.lowercase().contains(key) }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                ) {
                    SelectRow(emptyLabel, current.isBlank()) { onPick("") }
                    if (filtered.isEmpty()) {
                        Text(
                            "没有匹配的模型",
                            style = QType.small,
                            color = q.inkFaint,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    } else {
                        filtered.forEach { id ->
                            SelectRow(id, current == id) { onPick(id) }
                        }
                    }
                }
                Text(
                    "共 ${models.size} 个模型",
                    style = QType.small,
                    color = q.inkFaint,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
