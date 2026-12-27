package com.nocturne.snow.probe

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import androidx.room.Room
import com.nocturne.snow.NocturneApp
import com.nocturne.snow.data.Content
import com.nocturne.snow.data.Member
import com.nocturne.snow.data.SharedMoment
import com.nocturne.snow.data.SystemDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sin

/**
 * 仅 debug 构建存在的自检探针。用 adb 广播触发，在没有界面的情况下直接驱动数据层，
 * 把结果写进 logcat（标签 NsProbe，每行以 NSPROBE 开头）。
 *
 *   adb shell am broadcast -n com.nocturne.snow/.probe.ProbeReceiver -a com.nocturne.snow.PROBE --es task mirror
 */
class ProbeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val task = intent.getStringExtra("task") ?: return
        val pending = goAsync()
        Thread {
            val lines = mutableListOf<String>()
            try {
                lines += runBlocking { Probe.run(context.applicationContext as NocturneApp, intent, task) }
            } catch (e: Throwable) {
                lines += "EXCEPTION ${e::class.java.simpleName}: ${e.message}"
                Log.e(TAG, "probe failed", e)
            }
            lines.forEach { Log.i(TAG, "NSPROBE $it") }
            Log.i(TAG, "NSPROBE_END $task")
            pending.finish()
        }.start()
    }

    companion object {
        const val ACTION = "com.nocturne.snow.PROBE"
        private const val TAG = "NsProbe"
    }
}

private object Probe {

    suspend fun run(app: NocturneApp, intent: Intent, task: String): List<String> {
        val vault = app.vault
        val ctx = app.applicationContext
        return when (task) {
            "onboard" -> {
                val ok = vault.completeOnboarding("探针空间", Member(name = "甲", bio = "第一位", tint = "zhusha", accent = "zhusha", mode = "LIGHT"))
                listOf("onboard ok=$ok phase=${vault.phase.value}")
            }
            "seed" -> {
                var created = 0
                if (vault.members.value.none { it.name == "乙" }) {
                    vault.createMember("乙", "第二位", "dianqing", "dianqing", "DARK"); created++
                }
                if (vault.members.value.none { it.name == "丙" }) {
                    vault.createMember("丙", "第三位", "jingui", "jingui", "SYSTEM"); created++
                }
                listOf("seed created=$created members=${vault.members.value.map { "${it.id}:${it.name}" }} active=${vault.activeMember.value?.name}")
            }
            "mirror" -> mirror(vault, ctx)
            "voice" -> {
                val file = synthM4a(ctx)
                val mp = MediaPlayer()
                mp.setDataSource(file.absolutePath)
                mp.prepare()
                val d = mp.duration
                mp.release()
                listOf("voice file=${file.length()}B playableDurationMs=$d")
            }
            "switch" -> {
                val key = intent.getStringExtra("target") ?: ""
                val target = vault.members.value.firstOrNull { it.name == key || it.id.toString() == key }
                    ?: return listOf("switch target not found")
                vault.switchTo(target.id)
                listOf("switch active=${vault.activeMember.value?.name} phase=${vault.phase.value}")
            }
            "secure" -> {
                val value = intent.getBooleanExtra("value", false)
                vault.setSecure(value)
                listOf("secure=$value")
            }
            "state" -> state(vault, ctx)
            "moments" -> moments(vault, ctx, intent)
            else -> listOf("unknown task $task (clear data with: adb shell pm clear com.nocturne.snow)")
        }
    }

    private suspend fun mirror(vault: com.nocturne.snow.data.Vault, ctx: Context): List<String> {
        val out = mutableListOf<String>()
        val a = vault.activeMember.value ?: return listOf("mirror: no active member")
        val others = vault.members.value.filter { it.id != a.id }
        if (others.size < 2) return listOf("mirror: need at least 2 other members, run seed first")
        val b = others[0]
        val c = others[1]
        val storeA = vault.store.value ?: return listOf("mirror: no store")
        val contactB = storeA.contactByMemberId(b.id) ?: return listOf("mirror: B missing from A's contacts")
        val contactC = storeA.contactByMemberId(c.id) ?: return listOf("mirror: C missing from A's contacts")
        val convAB = storeA.conversationWith(contactB.id)
        val convAC = storeA.conversationWith(contactC.id)

        val t1 = vault.send(convAB, null, Content.Text("甲对乙说：雪落了")).getOrThrow()
        val t2 = vault.send(convAB, contactB.id, Content.Text("乙回应：听见了")).getOrThrow()
        val imgUri = Uri.fromFile(makePng(ctx))
        val convCountBefore = storeA.observeConversations().first().size
        val imageOk = vault.sendImage(convAB, null, imgUri)
        val voice = synthM4a(ctx)
        val v = vault.send(convAB, null, Content.Voice(voice, 1500)).getOrThrow()
        val cMsg = vault.send(convAC, null, Content.Text("甲只对丙说过这一句")).getOrThrow()

        out += "A conversations=${storeA.observeConversations().first().size} (before image $convCountBefore)"
        val msgsA = storeA.observeMessages(convAB).first()
        out += "A↔B count=${msgsA.size} order=" + msgsA.joinToString("|") { (if (it.fromMe) "me" else "TA") + ":" + it.kind }
        val imgA = msgsA.first { it.kind == "IMAGE" }
        out += "A image ok=$imageOk status=${imgA.status} mediaExists=${imgA.media?.let { storeA.mediaFile(it).exists() }} size=${imgA.media?.let { storeA.mediaFile(it).length() }}"
        out += "A voice mediaExists=${v.media?.let { storeA.mediaFile(it).exists() }} durationMs=${v.durationMs}"

        val storeB = vault.storeFor(b.id) ?: return out + "B store missing"
        val contactAinB = storeB.contactByMemberId(a.id) ?: return out + "A missing from B's contacts"
        val convBA = storeB.conversationByContact(contactAinB.id)
        val msgsB = convBA?.let { storeB.observeMessages(it.id).first() } ?: emptyList()
        out += "B↔A count=${msgsB.size} order=" + msgsB.joinToString("|") { (if (it.fromMe) "me" else "TA") + ":" + it.kind + ":" + it.text }
        val imgB = msgsB.firstOrNull { it.kind == "IMAGE" }
        out += "B mirrored image exists=${imgB?.media?.let { storeB.mediaFile(it).exists() }}"
        val unreadB = storeB.unreadTotal()
        out += "B unread=$unreadB (expect 3: text, image, voice from A)"

        val storeC = vault.storeFor(c.id) ?: return out + "C store missing"
        val contactAinC = storeC.contactByMemberId(a.id) ?: return out + "A missing from C's contacts"
        val convCA = storeC.conversationByContact(contactAinC.id)
        val msgsC = convCA?.let { storeC.observeMessages(it.id).first() } ?: emptyList()
        out += "C↔A count=${msgsC.size} (expect 1) leakedFromAB=${msgsC.any { it.text.contains("乙") || it.kind != "TEXT" }}"
        out += "C unread=${storeC.unreadTotal()} (expect 1)"

        // 打开 B 的会话即清未读
        convBA?.let { storeB.markRead(it.id) }
        out += "B unread after markRead=${storeB.unreadTotal()} (expect 0)"

        val dbs = ctx.getDatabasePath("system.db").parentFile?.list()?.sorted()
        out += "db files=$dbs"
        val mediaRoot = File(ctx.filesDir, "members")
        val mediaDirs = mediaRoot.list()?.sorted()?.joinToString(",") { dir ->
            val count = File(File(mediaRoot, dir), "media").list()?.size ?: 0
            "$dir:$count" + "files"
        }
        out += "media dirs=$mediaDirs"
        return out
    }

    private suspend fun state(vault: com.nocturne.snow.data.Vault, ctx: Context): List<String> {
        val out = mutableListOf<String>()
        out += "phase=${vault.phase.value} active=${vault.activeMember.value?.name} space=${vault.systemName.value} secure=${vault.secure.value} gate=${vault.gate.value}"
        for (m in vault.members.value) {
            val s = vault.storeFor(m.id) ?: continue
            val convs = s.observeConversations().first()
            val total = convs.sumOf { s.observeMessages(it.conversation.id).first().size }
            out += "member ${m.id}:${m.name} accent=${m.accent} mode=${m.mode} contacts=${s.observeContacts().first().size} conversations=${convs.size} messages=$total unread=${s.unreadTotal()}"
        }
        return out
    }

    /** 朋友圈自检：op = dump / publish / like / comment / delete / seedlegacy。 */
    private suspend fun moments(vault: com.nocturne.snow.data.Vault, ctx: Context, intent: Intent): List<String> {
        val op = intent.getStringExtra("op") ?: "dump"
        val out = mutableListOf<String>()
        val db = Room.databaseBuilder(ctx, SystemDatabase::class.java, "system.db")
            .addMigrations(
                SystemDatabase.MIGRATION_1_2,
                SystemDatabase.MIGRATION_2_3,
                SystemDatabase.MIGRATION_3_4,
                SystemDatabase.MIGRATION_4_5,
            )
            .build()
        val dao = db.sharedMomentDao()
        try {
            when (op) {
                "dump" -> {
                    out += "system_db_version=${db.openHelper.readableDatabase.version}"
                    val moments = dao.observeMoments().first()
                    val likes = dao.observeLikes().first()
                    val comments = dao.observeComments().first()
                    val tags = dao.observeTags().first()
                    val links = dao.observeTagLinks().first()
                    out += "shared_moments=${moments.size}"
                    for (m in moments) {
                        val files = m.media.split('\n').filter { it.isNotBlank() }.map { name ->
                            val f = File(File(ctx.filesDir, "moments"), name)
                            "$name:${f.exists()}:${f.length()}"
                        }
                        out += "M ${m.id} authorMember=${m.authorMemberId} author=${m.authorName} owner=${m.ownerMemberId} " +
                            "vis=${m.visibility} tags=[${m.visibleTagIds}] members=[${m.visibleMemberIds}] text=${m.text} media=$files"
                    }
                    out += "shared_likes=${likes.size} " + likes.joinToString("|") {
                        "L ${it.momentId} key=${it.actorKey} member=${it.actorMemberId} contact=${it.actorContactId} owner=${it.actorOwnerMemberId} name=${it.actorName}"
                    }
                    out += "shared_comments=${comments.size} " + comments.joinToString("|") {
                        "C ${it.momentId} key=${it.actorKey} member=${it.actorMemberId} contact=${it.actorContactId} name=${it.actorName} text=${it.text}"
                    }
                    out += "tags=${tags.joinToString("|") { "${it.id}:${it.name}" }} links=${links.joinToString("|") { "${it.tagId}>${it.memberId}" }}"
                }
                "publish" -> {
                    val store = vault.store.value ?: return listOf("no store")
                    val owner = vault.activeMember.value ?: return listOf("no active member")
                    val authorName = intent.getStringExtra("author") ?: ""
                    val contactId = if (authorName.isBlank()) {
                        null
                    } else {
                        store.allContacts().firstOrNull { it.name == authorName }?.id ?: return listOf("author not found: $authorName")
                    }
                    val withImage = intent.getStringExtra("image") == "1"
                    val files = if (withImage) listOf(makePng(ctx)) else emptyList()
                    val tagIds = (intent.getStringExtra("tagIds") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }
                    val memberIds = (intent.getStringExtra("memberIds") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }
                    val id = vault.publishSharedMoment(
                        authorContactId = contactId,
                        text = intent.getStringExtra("text") ?: "",
                        imageFiles = files,
                        visibility = intent.getStringExtra("visibility") ?: SharedMoment.VISIBILITY_PUBLIC,
                        visibleTagIds = tagIds,
                        visibleMemberIds = memberIds,
                    )
                    out += "publish active=${owner.name} author=$authorName image=$withImage id=$id"
                }
                "like" -> {
                    val store = vault.store.value ?: return listOf("no store")
                    val momentId = intent.getLongExtra("momentId", 0L)
                    val contactName = intent.getStringExtra("contact") ?: ""
                    val contactId = if (contactName.isBlank()) {
                        null
                    } else {
                        store.allContacts().firstOrNull { it.name == contactName }?.id ?: return listOf("contact not found: $contactName")
                    }
                    val liked = vault.toggleSharedMomentLike(momentId, contactId)
                    out += "like active=${vault.activeMember.value?.name} moment=$momentId as=${contactName.ifBlank { "me" }} liked=$liked"
                }
                "comment" -> {
                    val store = vault.store.value ?: return listOf("no store")
                    val momentId = intent.getLongExtra("momentId", 0L)
                    val contactName = intent.getStringExtra("contact") ?: ""
                    val contactId = if (contactName.isBlank()) {
                        null
                    } else {
                        store.allContacts().firstOrNull { it.name == contactName }?.id ?: return listOf("contact not found: $contactName")
                    }
                    val id = vault.addSharedMomentComment(momentId, contactId, intent.getStringExtra("text") ?: "")
                    out += "comment active=${vault.activeMember.value?.name} moment=$momentId as=${contactName.ifBlank { "me" }} id=$id"
                }
                "delete" -> {
                    val momentId = intent.getLongExtra("momentId", 0L)
                    val moment = dao.momentById(momentId)
                    val names = moment?.media?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
                    val before = names.map { File(File(ctx.filesDir, "moments"), it).exists() }
                    val ok = vault.deleteSharedMoment(momentId)
                    val after = names.map { File(File(ctx.filesDir, "moments"), it).exists() }
                    val likesLeft = dao.observeLikes().first().count { it.momentId == momentId }
                    val commentsLeft = dao.observeComments().first().count { it.momentId == momentId }
                    out += "delete moment=$momentId ok=$ok filesBefore=$before filesAfter=$after likesLeft=$likesLeft commentsLeft=$commentsLeft"
                }
                "seedlegacy" -> {
                    val owner = vault.activeMember.value ?: return listOf("no active member")
                    val store = vault.store.value ?: return listOf("no store")
                    val mediaDir = File(ctx.filesDir, "members/${owner.id}/media").apply { mkdirs() }
                    val mediaName = "legacy_${System.currentTimeMillis()}.png"
                    val legacyFile = File(mediaDir, mediaName)
                    makePng(ctx).copyTo(legacyFile, overwrite = true)
                    val contacts = store.allContacts()
                    val normal = contacts.firstOrNull { it.memberId == null }
                    val now = System.currentTimeMillis()
                    val sqlDb = SQLiteDatabase.openDatabase(
                        ctx.getDatabasePath("member_${owner.id}.db").path,
                        null,
                        SQLiteDatabase.OPEN_READWRITE,
                    )
                    try {
                        val meMoment = sqlDb.insert(
                            "moments",
                            null,
                            ContentValues().apply {
                                putNull("authorContactId")
                                put("text", "legacy me moment")
                                put("media", mediaName)
                                put("createdAt", now - 5000)
                            },
                        )
                        sqlDb.insert(
                            "moment_likes",
                            null,
                            ContentValues().apply {
                                putNull("authorContactId")
                                put("momentId", meMoment)
                                put("createdAt", now - 1000)
                            },
                        )
                        var contactMoment = -1L
                        if (normal != null) {
                            contactMoment = sqlDb.insert(
                                "moments",
                                null,
                                ContentValues().apply {
                                    put("authorContactId", normal.id)
                                    put("text", "legacy contact moment")
                                    put("media", "")
                                    put("createdAt", now - 4000)
                                },
                            )
                            sqlDb.insert(
                                "moment_comments",
                                null,
                                ContentValues().apply {
                                    put("momentId", meMoment)
                                    put("authorContactId", normal.id)
                                    put("text", "legacy comment")
                                    put("createdAt", now - 900)
                                },
                            )
                            sqlDb.insert(
                                "moment_likes",
                                null,
                                ContentValues().apply {
                                    putNull("authorContactId")
                                    put("momentId", contactMoment)
                                    put("createdAt", now - 800)
                                },
                            )
                        }
                        ctx.getSharedPreferences("system", Context.MODE_PRIVATE)
                            .edit().putBoolean("moments_migrated_v1", false).apply()
                        out += "seedlegacy owner=${owner.id}:${owner.name} meMoment=$meMoment contactMoment=$contactMoment normalContact=${normal?.name} media=$legacyFile"
                    } finally {
                        sqlDb.close()
                    }
                }
                else -> out += "unknown op $op"
            }
        } finally {
            db.close()
        }
        return out
    }

    private fun makePng(ctx: Context): File {
        val bmp = Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { color = 0xFF2D7866.toInt() }
        canvas.drawRect(0f, 0f, 480f, 320f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(240f, 160f, 90f, paint)
        val file = File(ctx.cacheDir, "probe_image.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    /** 用 MediaCodec 合成一小段 440Hz 的 AAC 音频，不依赖麦克风。 */
    private fun synthM4a(ctx: Context): File {
        val sampleRate = 44100
        val seconds = 1.5
        val out = File(ctx.cacheDir, "probe_tone.m4a")
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 48000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var muxerStarted = false
        var frame = 0
        var inputDone = false
        var outputDone = false
        val timeout = 10_000L
        while (!outputDone) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(timeout)
                if (index >= 0) {
                    val buffer = codec.getInputBuffer(index)!!
                    buffer.clear()
                    val remaining = (seconds * sampleRate).toInt() - frame
                    val n = minOf(1024, remaining)
                    if (n <= 0) {
                        codec.queueInputBuffer(index, 0, 0, frame * 1_000_000L / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val samples = ShortArray(n)
                        for (i in 0 until n) {
                            val t = (frame + i).toDouble() / sampleRate
                            samples[i] = (sin(2 * Math.PI * 440 * t) * 0.4 * 32767).toInt().toShort()
                        }
                        buffer.asShortBuffer().put(samples)
                        codec.queueInputBuffer(index, 0, n * 2, frame * 1_000_000L / sampleRate, 0)
                        frame += n
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, timeout)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                outIndex >= 0 -> {
                    val buffer = codec.getOutputBuffer(outIndex)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxerStarted) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        codec.stop()
        codec.release()
        muxer.stop()
        muxer.release()
        return out
    }
}
