package com.nocturne.snow.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 让 AI 看图：把聊天图片/自定义表情/内置表情/视频首帧转成 data URL（base64）。
 *
 * 原则是尽量原图直发：文件本身是正常图片且不超过 [MAX_ORIGINAL_BYTES] 时直接编码原始字节，
 * 不做任何二次压缩（相册图在入库时已经是高质量 JPEG，截图文字能看清）。
 * 只有超过大小上限时才重新压一遍：采样不会低于目标尺寸，再平滑缩到长边 [MAX_EDGE]，质量 [JPEG_QUALITY]。
 */
object AiVision {
    /** 原图直发的体积上限：以下直接发原始字节。 */
    const val MAX_ORIGINAL_BYTES = 4_000_000
    /** 需要重新压缩时的长边上限与 JPEG 质量。 */
    const val MAX_EDGE = 2048
    const val JPEG_QUALITY = 90
    const val BUILTIN_SIZE = 320
    /** 视频首帧的长边上限与 JPEG 质量。 */
    const val VIDEO_FRAME_EDGE = 1280

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "ico")

    fun isImageFile(file: File): Boolean = file.extension.lowercase() in IMAGE_EXTENSIONS

    fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    private fun dataUrl(mime: String, bytes: ByteArray): String =
        "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

    /** 读取图片文件并转成 data URL：正常大小原图直发，过大时才平滑缩放重压；失败返回 null（不崩）。 */
    fun encodeFile(file: File, maxEdge: Int = MAX_EDGE, quality: Int = JPEG_QUALITY): String? {
        if (!file.isFile) return null
        return try {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return null
            val mime = mimeOf(file)
            if (isImageFile(file) && bytes.size <= MAX_ORIGINAL_BYTES) {
                return dataUrl(mime, bytes)
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            // 采样后仍不低于目标长边，避免手机截图被采成一小块
            var sample = 1
            while (longest / (sample * 2) >= maxEdge) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null
            val scaled = scaleDown(decoded, maxEdge)
            val bitmap = scaled ?: decoded
            try {
                val out = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
                dataUrl("image/jpeg", out.toByteArray())
            } finally {
                if (bitmap !== decoded) bitmap.recycle()
                decoded.recycle()
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** 视频首帧：用 MediaMetadataRetriever 抽第一帧再编码成 JPEG data URL；失败返回 null。 */
    fun firstFrame(video: File, maxEdge: Int = VIDEO_FRAME_EDGE, quality: Int = JPEG_QUALITY): String? {
        if (!video.isFile) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.absolutePath)
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            try {
                val scaled = scaleDown(frame, maxEdge)
                val bitmap = scaled ?: frame
                try {
                    val out = ByteArrayOutputStream()
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
                    dataUrl("image/jpeg", out.toByteArray())
                } finally {
                    if (bitmap !== frame) bitmap.recycle()
                    frame.recycle()
                }
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleDown(source: Bitmap, maxEdge: Int): Bitmap? {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxEdge) return null
        val ratio = maxEdge.toFloat() / longest
        val w = (source.width * ratio).toInt().coerceAtLeast(1)
        val h = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    /** 内置表情没有文件：用同一份图形描述渲染成 PNG data URL；失败返回 null。 */
    fun encodeBuiltin(sticker: BuiltinSticker): String? {
        return try {
            val bitmap = StickerBitmap.render(sticker, BUILTIN_SIZE, dark = false)
            try {
                val bytes = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)) return null
                dataUrl("image/png", bytes.toByteArray())
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** 把内置表情渲染成缓存目录里的 PNG 文件（给 describe_image / copy_chat_file 当实际文件用）。 */
    fun ensureBuiltinFile(sticker: BuiltinSticker, dir: File): File? = synchronized(this) {
        try {
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, "builtin_${sticker.id}.png")
            if (out.isFile && out.length() > 0L) return out
            val bitmap = StickerBitmap.render(sticker, BUILTIN_SIZE, dark = false)
            try {
                FileOutputStream(out).use { stream ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) return null
                }
            } finally {
                bitmap.recycle()
            }
            out
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}
