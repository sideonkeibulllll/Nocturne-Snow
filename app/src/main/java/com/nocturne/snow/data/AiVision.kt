package com.nocturne.snow.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 让 AI 看图：把聊天图片/自定义表情/内置表情压成 JPEG/PNG 的 data URL（base64）。
 * 长边约 768px、JPEG 质量约 70，控制请求体积。
 */
object AiVision {
    const val MAX_EDGE = 768
    const val JPEG_QUALITY = 70
    const val BUILTIN_SIZE = 320
    const val MAX_VISION_IMAGES = 4

    /** 读取图片文件并压成 data:image/jpeg;base64,...；失败返回 null（不崩）。 */
    fun encodeFile(file: File, maxEdge: Int = MAX_EDGE, quality: Int = JPEG_QUALITY): String? {
        if (!file.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null
            val scaled = scaleDown(decoded, maxEdge)
            val bitmap = scaled ?: decoded
            try {
                val bytes = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bytes)) return null
                val b64 = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                "data:image/jpeg;base64,$b64"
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
                val b64 = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                "data:image/png;base64,$b64"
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
