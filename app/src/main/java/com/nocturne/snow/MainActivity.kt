package com.nocturne.snow

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import com.nocturne.snow.data.NotificationHelper
import com.nocturne.snow.data.Vault
import com.nocturne.snow.ui.NocturneRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val vault = (application as NocturneApp).vault
        handleShareIntent(intent, vault)
        handleNotificationIntent(intent, vault)
        setContent { NocturneRoot(vault) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val vault = (application as NocturneApp).vault
        handleShareIntent(intent, vault)
        handleNotificationIntent(intent, vault)
    }

    /**
     * 点击通知：AI 消息通知记下目标私聊；被@提醒记下目标群聊与消息。
     * 是否直接进入由界面按当前醒着的身份判断，不是接收者时只打开身份面板，
     * 绝不自动换身份。处理完清掉动作与 extras，避免重建时重复触发。
     */
    private fun handleNotificationIntent(intent: Intent?, vault: Vault) {
        val aiTarget = NotificationHelper.openAiChatTarget(intent)
        if (aiTarget != null) {
            intent?.action = Intent.ACTION_MAIN
            intent?.removeExtra(NotificationHelper.EXTRA_HUMAN_MEMBER_ID)
            intent?.removeExtra(NotificationHelper.EXTRA_AI_MEMBER_ID)
            vault.requestOpenAiChat(aiTarget.first, aiTarget.second)
            return
        }
        val mentionTarget = NotificationHelper.openMentionTarget(intent) ?: return
        intent?.action = Intent.ACTION_MAIN
        intent?.removeExtra(NotificationHelper.EXTRA_MENTION_TARGET_MEMBER_ID)
        intent?.removeExtra(NotificationHelper.EXTRA_MENTION_GROUP_SYNC_KEY)
        intent?.removeExtra(NotificationHelper.EXTRA_MENTION_GROUP_ID)
        intent?.removeExtra(NotificationHelper.EXTRA_MENTION_MESSAGE_ID)
        vault.requestOpenMention(mentionTarget)
    }

    /**
     * 外部分享进来的图片（ACTION_SEND / ACTION_SEND_MULTIPLE）：交给 Vault 记成待发送分享，
     * 由界面弹出「发给谁」。处理完把 intent 上的分享载荷清掉，避免 Activity 重建时重复弹出。
     */
    private fun handleShareIntent(intent: Intent?, vault: Vault) {
        if (intent == null) return
        val uri = extractShareUri(intent) ?: return
        intent.action = Intent.ACTION_MAIN
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.clipData = null
        vault.setPendingShare(uri)
    }

    private fun extractShareUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
        val type = intent.type
        if (type != null && !type.startsWith("image/")) return null
        if (action == Intent.ACTION_SEND) {
            return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                ?: intent.data
        }
        return IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.firstOrNull()
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: intent.data
    }
}
