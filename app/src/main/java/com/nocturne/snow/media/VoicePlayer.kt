package com.nocturne.snow.media

import android.content.Context
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/** 每个聊天页一个：同一时间只播一条语音，播完或切走就停。 */
class VoicePlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    /** 播放中途出错时回调（在构造它的主线程上），界面据此提示。 */
    private val onError: () -> Unit = {},
) {

    private var player: MediaPlayer? = null
    private var ticker: Job? = null

    /** 正在播放的消息 id。 */
    val playingId = MutableStateFlow<Long?>(null)

    /** 当前播放进度 0..1。 */
    val progress = MutableStateFlow(0f)

    fun toggle(messageId: Long, file: File) {
        if (playingId.value == messageId) {
            stop()
            return
        }
        stop()
        val next = MediaPlayer()
        try {
            next.setDataSource(file.absolutePath)
            next.setOnCompletionListener { if (player === next) stop() }
            next.setOnErrorListener { _, _, _ ->
                if (player === next) stop()
                onError()
                true
            }
            next.prepare()
            next.start()
        } catch (e: Exception) {
            runCatching { next.release() }
            playingId.value = null
            throw IllegalStateException("这条语音放不出来", e)
        }
        player = next
        playingId.value = messageId
        progress.value = 0f
        ticker = scope.launch {
            while (isActive && player === next) {
                val total = runCatching { next.duration }.getOrDefault(0)
                val pos = runCatching { next.currentPosition }.getOrDefault(0)
                progress.value = if (total > 0) (pos.toFloat() / total).coerceIn(0f, 1f) else 0f
                delay(80)
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        player?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.release() }
        }
        player = null
        playingId.value = null
        progress.value = 0f
    }

    companion object {
        fun seconds(durationMs: Int): Int = (durationMs + 999) / 1000
    }
}
