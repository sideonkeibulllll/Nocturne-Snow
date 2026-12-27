package com.nocturne.snow.media

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** 语音消息录制：按住说话，松手发送，上滑取消。 */
class VoiceRecorder(context: Context, private val scope: CoroutineScope) {

    data class Result(val file: File, val durationMs: Int)

    private val context = context.applicationContext
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private var ticker: Job? = null

    /** 麦克风音量 0..1（用于录音时的气泡起伏）。 */
    val level = MutableStateFlow(0f)

    /** 已经录了多久（毫秒）。 */
    val elapsedMs = MutableStateFlow(0)

    /** 录到时间上限时系统会自动收尾，界面看到这个标记就当作「松手」。 */
    @Volatile
    var reachedLimit = false
        private set

    val recording: Boolean get() = recorder != null

    fun start(): Boolean {
        cancel()
        val target = File(context.cacheDir, "rec_${UUID.randomUUID()}.m4a")
        val next = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return try {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioChannels(1)
            next.setAudioSamplingRate(44100)
            next.setAudioEncodingBitRate(48000)
            next.setOutputFile(target.absolutePath)
            next.setMaxDuration(MAX_MS)
            next.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) reachedLimit = true
            }
            next.prepare()
            next.start()
            recorder = next
            file = target
            startedAt = System.currentTimeMillis()
            reachedLimit = false
            ticker = scope.launch {
                while (isActive && recorder === next) {
                    level.value = (runCatching { next.maxAmplitude }.getOrDefault(0) / 12000f).coerceIn(0.04f, 1f)
                    elapsedMs.value = (System.currentTimeMillis() - startedAt).toInt().coerceAtMost(MAX_MS)
                    delay(70)
                }
            }
            true
        } catch (e: Exception) {
            runCatching { next.release() }
            target.delete()
            recorder = null
            file = null
            false
        }
    }

    /** 结束并返回录音；说话太短时返回 null（文件会被删掉）。 */
    fun stop(): Result? {
        val current = recorder ?: return null
        // 到达 60 秒上限自动收尾时，时长按上限记，避免出现 61″
        val duration = (System.currentTimeMillis() - startedAt).coerceAtMost(MAX_MS.toLong())
        ticker?.cancel()
        ticker = null
        recorder = null
        runCatching { current.stop() }
        runCatching { current.release() }
        val out = file
        file = null
        level.value = 0f
        elapsedMs.value = 0
        if (duration < MIN_MS || out == null || !out.exists() || out.length() == 0L) {
            out?.delete()
            return null
        }
        return Result(out, duration.toInt())
    }

    fun cancel() {
        val current = recorder ?: return
        ticker?.cancel()
        ticker = null
        recorder = null
        runCatching { current.stop() }
        runCatching { current.release() }
        file?.delete()
        file = null
        level.value = 0f
        elapsedMs.value = 0
    }

    companion object {
        const val MAX_MS = 60_000
        const val MIN_MS = 1_000
    }
}
