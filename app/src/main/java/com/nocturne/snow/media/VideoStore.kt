package com.nocturne.snow.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * 视频落盘、时长与首帧缩略图：视频原样复制不做转码，首帧只用于气泡缩略图和 AI 看图。
 */
object VideoStore {
    private const val THUMB_EDGE = 720
    private const val THUMB_QUALITY = 85

    /** 把相册选到的视频流式复制进缓存目录，按 MIME 保留合适的扩展名；失败抛 IOException。 */
    suspend fun import(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val mime = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val ext = when {
            mime == "video/webm" -> "webm"
            mime == "video/quicktime" -> "mov"
            mime == "video/3gpp" -> "3gp"
            mime == "video/x-matroska" -> "mkv"
            mime == "video/x-msvideo" || mime == "video/avi" -> "avi"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?.takeIf { it.isNotBlank() && it.all { c -> c in 'a'..'z' || c in '0'..'9' } }
                ?: "mp4"
        }
        val input = resolver.openInputStream(uri) ?: throw IOException("无法读取这个视频")
        val temp = File(context.cacheDir, "video_${UUID.randomUUID()}.$ext")
        try {
            input.use { src ->
                FileOutputStream(temp).use { out ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
        } catch (e: Exception) {
            runCatching { temp.delete() }
            throw e
        }
        if (temp.length() <= 0L) {
            temp.delete()
            throw IOException("这个视频是空的")
        }
        temp
    }

    /** 视频时长（毫秒）；读不出来返回 0。 */
    fun durationMs(file: File): Int {
        if (!file.isFile) return 0
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.toInt()
                ?.coerceAtLeast(0)
                ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 首帧缩略图文件（缓存在 cacheDir/video_thumbs，按文件名与大小区分）；失败返回 null。 */
    fun thumbnailFile(context: Context, video: File): File? {
        if (!video.isFile) return null
        val dir = File(context.cacheDir, "video_thumbs").apply { mkdirs() }
        val out = File(dir, "${video.nameWithoutExtension}_${video.length()}.jpg")
        if (out.isFile && out.length() > 0L) return out
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            try {
                val longest = maxOf(frame.width, frame.height).coerceAtLeast(1)
                val bitmap = if (longest > THUMB_EDGE) {
                    val ratio = THUMB_EDGE.toFloat() / longest
                    Bitmap.createScaledBitmap(
                        frame,
                        (frame.width * ratio).toInt().coerceAtLeast(1),
                        (frame.height * ratio).toInt().coerceAtLeast(1),
                        true,
                    )
                } else {
                    frame
                }
                try {
                    FileOutputStream(out).use { stream ->
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, stream)) return null
                    }
                } finally {
                    if (bitmap !== frame) bitmap.recycle()
                }
            } finally {
                frame.recycle()
            }
            out
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
