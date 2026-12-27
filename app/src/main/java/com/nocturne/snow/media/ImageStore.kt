package com.nocturne.snow.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** 图片落盘：从相册取到的图压到长边 1920 的 JPEG，再交给成员的媒体目录。 */
object ImageStore {

    private const val MAX_EDGE = 1920
    private const val QUALITY = 86

    suspend fun import(context: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val sample = maxOf(1, maxOf(info.size.width, info.size.height) / MAX_EDGE)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: throw IOException("无法读取这张图片")
        }
        val file = File(context.cacheDir, "img_${UUID.randomUUID()}.jpg")
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) throw IOException("图片压缩失败")
        }
        bitmap.recycle()
        file
    }

    /* ------------------------------------------------------------------ 自定义头像 */

    /** 自定义头像目录：应用私有 filesDir/avatars/，所有成员与联系人共用。 */
    fun avatarsDir(context: Context): File = File(context.filesDir, "avatars")

    /** 头像文件名 → 实际文件；空白或带路径分隔符的名字一律视为没有头像。 */
    fun avatarFile(context: Context, name: String): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        return File(avatarsDir(context), name)
    }

    /**
     * 把已经压好的临时图片（[import] 的产物）收进头像目录，返回唯一文件名。
     * 失败抛 IOException，由调用方提示并保留弹层。
     */
    suspend fun storeAvatar(context: Context, source: File): String = withContext(Dispatchers.IO) {
        if (!source.isFile) throw IOException("头像图片不存在")
        val dir = avatarsDir(context)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建头像目录")
        val name = "${UUID.randomUUID()}.jpg"
        val target = File(dir, name)
        try {
            if (!source.renameTo(target)) {
                source.copyTo(target, overwrite = true)
                source.delete()
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        name
    }

    /** 删除不再使用的头像文件；文件不存在或名字不合法时静默忽略。 */
    fun deleteAvatar(context: Context, name: String) {
        runCatching { avatarFile(context, name)?.delete() }
    }

    /** 界面用的位图缓存：同一张图反复滚动时不重复解码。 */
    private val cache = object : LruCache<String, Bitmap>(48) {
        override fun sizeOf(key: String, value: Bitmap): Int = maxOf(1, value.byteCount / (1024 * 1024))
    }

    /** 把外部分享进来的 Uri 解成小尺寸预览位图（只用于选择收件人时的缩略图）。 */
    suspend fun loadUri(context: Context, uri: Uri, targetPx: Int = 480): Bitmap = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val sample = maxOf(1, maxOf(info.size.width, info.size.height) / targetPx)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > targetPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: throw IOException("无法读取这张图片")
        }
    }

    suspend fun load(file: File, targetPx: Int = 1440): Bitmap = withContext(Dispatchers.IO) {
        val key = "${file.absolutePath}:${file.length()}"
        cache.get(key)?.let { return@withContext it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > targetPx) sample *= 2
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: throw IOException("图片读不出来")
        cache.put(key, bitmap)
        bitmap
    }
}
