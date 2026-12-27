package com.nocturne.snow.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.nocturne.snow.MainActivity
import com.nocturne.snow.NocturneApp
import com.nocturne.snow.R

/** 可靠的前后台判断：由 Application 的 Activity 生命周期回调维护。 */
object AppForeground {
    @Volatile
    private var startedCount: Int = 0

    val isForeground: Boolean get() = startedCount > 0

    @Synchronized
    fun onActivityStarted(): Boolean {
        startedCount++
        return startedCount == 1
    }

    @Synchronized
    fun onActivityStopped(): Boolean {
        startedCount = (startedCount - 1).coerceAtLeast(0)
        return startedCount == 0
    }
}

/**
 * 系统通知基础设施：两个通知渠道（被@提醒 / AI 消息）、权限检查、发送与取消、点击跳转 intent。
 * 09-C 的被@提醒复用 [notifyMention] 与同一个渠道。
 */
object NotificationHelper {
    const val CHANNEL_MENTIONS = "ai_mentions"
    const val CHANNEL_AI = "ai_messages"
    const val ACTION_OPEN_AI_CHAT = "com.nocturne.snow.action.OPEN_AI_CHAT"
    const val EXTRA_HUMAN_MEMBER_ID = "notif_human_member_id"
    const val EXTRA_AI_MEMBER_ID = "notif_ai_member_id"
    const val EXTRA_MENTION_GROUP_ID = "notif_mention_group_id"
    const val EXTRA_MENTION_MESSAGE_ID = "notif_mention_message_id"

    private const val AI_NOTIFICATION_ID = 3000
    private const val MENTION_NOTIFICATION_ID = 4000

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            if (manager.getNotificationChannel(CHANNEL_MENTIONS) == null) {
                val channel = NotificationChannel(
                    CHANNEL_MENTIONS,
                    "被@提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "群聊里有人 @ 你时的提醒"
                }
                manager.createNotificationChannel(channel)
            }
            if (manager.getNotificationChannel(CHANNEL_AI) == null) {
                val channel = NotificationChannel(
                    CHANNEL_AI,
                    "AI 消息",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "应用不在前台时收到的 AI 私聊回复、主动消息与定时消息"
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun hasPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun openAiChatIntent(context: Context, humanMemberId: Long, aiMemberId: Long): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_AI_CHAT
            putExtra(EXTRA_HUMAN_MEMBER_ID, humanMemberId)
            putExtra(EXTRA_AI_MEMBER_ID, aiMemberId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

    /** 从通知点击的 intent 里取出「接收者人类成员 id + AI 成员 id」。 */
    fun openAiChatTarget(intent: Intent?): Pair<Long, Long>? {
        if (intent == null || intent.action != ACTION_OPEN_AI_CHAT) return null
        val human = intent.getLongExtra(EXTRA_HUMAN_MEMBER_ID, -1L)
        val ai = intent.getLongExtra(EXTRA_AI_MEMBER_ID, -1L)
        if (human <= 0L || ai <= 0L) return null
        return human to ai
    }

    private fun aiTag(aiMemberId: Long, humanMemberId: Long) = "ai_msg:$aiMemberId:$humanMemberId"

    /**
     * 应用不在前台时收到 AI 私聊消息：标题是 AI 名字，正文是消息摘要。
     * 同一段私聊的通知原地更新，不刷屏。
     */
    fun notifyAiMessage(
        context: Context,
        aiMemberId: Long,
        humanMemberId: Long,
        aiName: String,
        text: String,
    ): Boolean {
        if (!hasPermission(context)) return false
        ensureChannels(context)
        val summary = NotificationRules.summary(text)
        val intent = openAiChatIntent(context, humanMemberId, aiMemberId)
        val pi = PendingIntent.getActivity(
            context,
            (aiMemberId * 31 + humanMemberId).toInt().and(0x7FFF) + 100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_AI)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(aiName)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .build()
        return runCatching {
            NotificationManagerCompat.from(context).notify(aiTag(aiMemberId, humanMemberId), AI_NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelAiMessage(context: Context, aiMemberId: Long, humanMemberId: Long) {
        runCatching { NotificationManagerCompat.from(context).cancel(aiTag(aiMemberId, humanMemberId), AI_NOTIFICATION_ID) }
    }

    /** 09-C 的被@提醒入口：同一 tag 原地更新并累计条数；点击 intent 由调用方构造。 */
    fun notifyMention(
        context: Context,
        tag: String,
        title: String,
        body: String,
        intent: Intent,
        count: Int = 1,
    ): Boolean {
        if (!hasPermission(context)) return false
        ensureChannels(context)
        val summary = NotificationRules.summary(body)
        val pi = PendingIntent.getActivity(
            context,
            tag.hashCode().and(0x7FFF) + 300,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_MENTIONS)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setNumber(count)
            .setContentIntent(pi)
            .build()
        return runCatching {
            NotificationManagerCompat.from(context).notify(tag, MENTION_NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    fun cancelMention(context: Context, tag: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(tag, MENTION_NOTIFICATION_ID) }
    }
}

/** 非精确闹钟调度：不申请精确闹钟权限，受系统省电策略影响可能延迟；重开应用会补触发。 */
object AiAlarm {
    const val ACTION_TICK = "com.nocturne.snow.action.AI_TICK"
    private const val REQUEST_CODE = 9101

    fun schedule(context: Context, triggerAtMillis: Long) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, AiAlarmReceiver::class.java).setAction(ACTION_TICK)
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val at = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 2000L)
        runCatching {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure {
            runCatching { manager.set(AlarmManager.RTC_WAKEUP, at, pi) }
        }
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, AiAlarmReceiver::class.java).setAction(ACTION_TICK)
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { manager.cancel(pi) }
    }
}

/** 系统闹钟 / 广播触发：跑一轮 AI 定时与主动陪伴检查，然后预约下一次。 */
class AiAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AiAlarm.ACTION_TICK) return
        val app = context.applicationContext as? NocturneApp ?: return
        val pending = goAsync()
        app.vault.launch {
            try {
                val ready = app.vault.awaitReadyOrNull()
                android.util.Log.i("AiAlarm", "receiver tick ready=$ready phase=${app.vault.phase.value}")
                if (ready) {
                    app.vault.ai.onAlarmTick()
                }
            } catch (e: Exception) {
                android.util.Log.w("AiAlarm", "receiver tick failed", e)
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
