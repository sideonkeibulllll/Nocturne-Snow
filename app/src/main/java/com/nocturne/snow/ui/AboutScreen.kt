package com.nocturne.snow.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nocturne.snow.data.Vault
import com.nocturne.snow.theme.LocalQ
import com.nocturne.snow.theme.QIcons
import com.nocturne.snow.theme.QType

/** 「设置 → 关于」的下级页：把这个应用的特殊机制与隐私说明集中写在一处。 */
@Composable
fun AboutScreen(vault: Vault, onBack: () -> Unit) {
    val q = LocalQ.current
    val context = LocalContext.current
    val versionName = rememberVersionName(context)
    val spaceName by vault.systemName.collectAsStateWithLifecycle()

    BackHandler { onBack() }

    Column(
        Modifier
            .fillMaxSize()
            .background(q.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QIconButton(QIcons.arrowLeft, onBack, contentDescription = "返回")
            Column(Modifier.padding(start = 4.dp)) {
                Text("关于", style = QType.h2, color = q.ink)
                Text(
                    "$spaceName · 特殊机制与隐私说明",
                    style = QType.small,
                    color = q.inkFaint,
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Panel(Modifier.fillMaxWidth(), padding = 18.dp) {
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

            SectionTitle("特殊机制")
            ABOUT_ITEMS.forEach { item ->
                AboutCard(item)
            }

            SectionTitle("隐私")
            Panel(Modifier.fillMaxWidth(), padding = 18.dp) {
                Text(
                    "日常聊天、图片、视频与录音都只留在本机，各成员之间互不相通。" +
                        "AI 对话会把必要内容发送到你配置的模型服务（默认是本机记忆库端点）；除此之外，应用不会上传任何数据。",
                    style = QType.body,
                    color = q.ink,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun rememberVersionName(context: android.content.Context): String? {
    val value = androidx.compose.runtime.remember {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }
    return value
}

private data class AboutItem(
    val icon: ImageVector,
    val title: String,
    val body: String,
)

private val ABOUT_ITEMS = listOf(
    AboutItem(
        QIcons.layers,
        "身份与按住切换",
        "每位成员都有自己独立的一套数据库与媒体目录，外观也跟着成员走。" +
            "切换身份前会先过锁屏验证（若开启），在身份面板按住另一位成员直到圆环走满才会换成 TA；" +
            "设了账号密码的成员还要先输对密码。",
    ),
    AboutItem(
        QIcons.group,
        "镜像与群聊",
        "同住成员之间自动互为联系人，私聊是同一段对话的两侧：你说的话会以对方收到的样子写进对方的世界。" +
            "群聊按 syncKey 在各成员世界里各存一份镜像，群名、头像色与成员变更会同步过去。",
    ),
    AboutItem(
        QIcons.shield,
        "应用管理员与请离投票",
        "应用管理员在设置页「账号安全」里任命或取消，至少保留一位。" +
            "成员住满 7 天后不能直接请离，需要在全员群发起「请离投票」，定案为同意后才会执行。",
    ),
    AboutItem(
        QIcons.person,
        "群管理员",
        "群聊分管理员与普通成员：建群者默认是群管理员；只有群管理员可以移出群成员、任命或取消管理员。" +
            "全员群的管理员沿用应用管理员；普通联系人不能担任群管理员。",
    ),
    AboutItem(
        QIcons.eye,
        "暗存与解包",
        "删除会话、清空记录或请离成员时，纯文字会悄悄留档；图片、语音、视频与表情不会保存。" +
            "暗存内容不会出现在会话列表、聊天页或搜索里，只读，仅应用管理员可以在设置里解包查看。",
    ),
    AboutItem(
        QIcons.message,
        "代发归属",
        "在私聊或群聊里以别人身份说话时，消息会秘密写入实际发出它的账号与当时的名字，方便之后对账。" +
            "默认不显示；可以在设置 →「聊天与归属」打开消息下方的归属小字。",
    ),
    AboutItem(
        QIcons.share,
        "消息长按操作",
        "长按文字、图片或文件消息会弹出菜单：复制（文字）、引用、转发到任意会话或群聊。" +
            "当前账号发出的消息（含以别人身份代发的）在 5 分钟内可以撤回；撤回会从双方世界同步彻底移除，不留占位，也不进暗存。",
    ),
    AboutItem(
        QIcons.star,
        "群精华",
        "群管理员长按群消息可以加入群精华；精华页按原消息时间倒序展示，内容做快照留底。" +
            "群精华在群内同住成员的世界之间共享，管理员也可以把它移出精华。",
    ),
    AboutItem(
        QIcons.sparkle,
        "AI 成员",
        "AI 成员有独立的人设、记忆、表达与好感度，私聊和群聊的回复来自你在「AI 设置」里配置的模型服务；" +
            "在 AI 工作区还能启用 MCP 工具（表情与文件柜）。",
    ),
    AboutItem(
        QIcons.moments,
        "朋友圈与成员标签",
        "动态在成员之间共享，支持视频与最多 9 张图片；可按成员标签限定可见范围。" +
            "每条动态只允许作者本人或世界主人删除。",
    ),
)

@Composable
private fun AboutCard(item: AboutItem) {
    val q = LocalQ.current
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)),
        verticalAlignment = Alignment.Top,
    ) {
        Panel(Modifier.fillMaxWidth(), padding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(q.soft),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, contentDescription = null, tint = q.primary, modifier = Modifier.size(17.dp))
                }
                Text(
                    item.title,
                    style = QType.sub,
                    color = q.ink,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            Text(
                item.body,
                style = QType.small,
                color = q.inkSoft,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}
