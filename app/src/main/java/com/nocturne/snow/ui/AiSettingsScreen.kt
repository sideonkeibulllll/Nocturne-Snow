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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.nocturne.snow.data.AiDefaults
import com.nocturne.snow.data.AiException
import com.nocturne.snow.data.AiProfile
import com.nocturne.snow.data.AiRules
import com.nocturne.snow.data.AiService
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType
import kotlinx.coroutines.launch

private data class TestOutcome(val ok: Boolean, val message: String)
private data class ServiceTestState(val testing: Boolean = false, val outcome: TestOutcome? = null)

/**
 * AI 设置全屏页：模型服务、人设与说话方式，以及记忆 / 主动陪伴 / 关系与好感度的入口骨架。
 * 从 AI 身份的「我」页或设置页滑入；返回键回到上一层。
 */
@Composable
fun AiSettingsScreen(
    vault: Vault,
    member: Member,
    onBack: () -> Unit,
) {
    val q = LocalQ.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val services by remember { vault.ai.observeServices() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val profile by remember(member.id) { vault.ai.observeProfile(member.id) }
        .collectAsStateWithLifecycle(initialValue = null)
    val p = profile ?: AiProfile(memberId = member.id, persona = AiDefaults.defaultPersonaFor(member.name))

    var creatingService by remember { mutableStateOf(false) }
    var editingService by remember { mutableStateOf<AiService?>(null) }
    var deletingService by remember { mutableStateOf<AiService?>(null) }
    var personaEditing by remember { mutableStateOf(false) }
    var testStates by remember { mutableStateOf<Map<Long, ServiceTestState>>(emptyMap()) }
    var aliasesDraft by remember { mutableStateOf(p.aliases) }
    var modelDraft by remember { mutableStateOf(p.modelOverride) }
    var startDraft by remember { mutableStateOf(p.activeStart) }
    var endDraft by remember { mutableStateOf(p.activeEnd) }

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

    val defaultService = services.firstOrNull { it.isDefault } ?: services.firstOrNull()
    val effectiveService = if (p.useCustomService && p.serviceId != null) {
        services.firstOrNull { it.id == p.serviceId } ?: defaultService
    } else {
        defaultService
    }
    val effectiveModel = if (p.useCustomService && p.modelOverride.isNotBlank()) p.modelOverride else effectiveService?.model.orEmpty()
    val personaSummary = p.persona.trim().ifBlank { AiDefaults.defaultPersonaFor(member.name) }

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
                        "为「${member.name}」配置模型、人设与说话方式",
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
                        InlineSaveField(
                            label = "单独填模型名",
                            value = modelDraft,
                            placeholder = "留空沿用所选服务里的模型",
                            hint = "只对这个 AI 生效。",
                            onSave = { value ->
                                modelDraft = value
                                update({ it.copy(modelOverride = value) }, success = "模型名已保存")
                            },
                        )
                    }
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
                        "群聊主动插话",
                        "开启后会在群聊里克制地偶尔插一句（群聊 AI 行为会在后续补全）。默认关。",
                        p.groupProactive,
                    ) { checked -> update({ it.copy(groupProactive = checked) }) }
                    SwitchRow(
                        "自动学习表达",
                        "从和这个人的聊天里学习口癖（表达学习会在后续补全）。默认开。",
                        p.learnExpressions,
                    ) { checked -> update({ it.copy(learnExpressions = checked) }) }
                }

                /* ---------------- 记忆（入口骨架） ---------------- */
                SectionTitle("记忆", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    SwitchRow(
                        "自动记住聊天内容",
                        "关闭后不再后台更新，已有记忆保留。",
                        p.autoMemory,
                    ) { checked -> update({ it.copy(autoMemory = checked) }) }
                    Text(
                        "每位人类成员的画像与共同记忆会在下一段接入，按 AI × 人类互相隔离。",
                        style = QType.small,
                        color = q.inkFaint,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                /* ---------------- 主动陪伴（入口骨架 + 活跃时段） ---------------- */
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
                    InfoBanner(
                        "主动消息、定时消息与「立即试发」会在下一段接入。",
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                }

                /* ---------------- 关系与好感度（入口骨架） ---------------- */
                SectionTitle("关系与好感度", Modifier.padding(horizontal = 4.dp))
                Panel(Modifier.padding(horizontal = 20.dp), padding = 16.dp) {
                    Text(
                        "每位人类成员独立计算好感度，初始 30（初识）。分数、阶段、变化记录与重置会在下一段接入。",
                        style = QType.small,
                        color = q.inkSoft,
                    )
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
        QField(model, { model = it }, Modifier.fillMaxWidth(), placeholder = "留空表示用端点默认模型")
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
