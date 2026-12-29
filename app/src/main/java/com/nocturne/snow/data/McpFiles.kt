package com.nocturne.snow.data

import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * AI 文件柜的纯 JVM 文件操作与工具定义。
 * 每个 AI 一个专属目录 filesDir/ai_workspace/<aiMemberId>/，所有路径都锁死在根目录里。
 */

class WorkspaceException(message: String) : Exception(message)

data class WorkspaceFile(
    val name: String,
    val size: Long,
    val updatedAt: Long,
    val isText: Boolean,
)

data class WorkspaceRead(
    val name: String,
    val content: String,
    val truncated: Boolean,
    val totalChars: Int,
)

object AiFileWorkspace {
    const val MAX_WRITE_BYTES = 1_000_000
    const val MAX_COPY_BYTES = 8_000_000
    const val READ_LIMIT = 8000
    const val MAX_NAME_LENGTH = 80

    private val BINARY_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "ico",
        "mp3", "m4a", "aac", "wav", "ogg", "flac", "mp4", "mov", "mkv", "avi", "webm",
        "pdf", "zip", "rar", "7z", "gz", "tar", "apk", "dex", "so", "bin", "class", "jar",
    )

    /** 每个 AI 的专属根目录。 */
    fun root(filesDir: File, aiMemberId: Long): File = File(File(filesDir, "ai_workspace"), aiMemberId.toString())

    /** 校验单个文件名：拒绝空名、路径分隔符、..、控制字符、首尾空白与超长名字。合法返回 null，否则返回错误文案。 */
    fun validateName(name: String): String? {
        if (name.isEmpty()) return "文件名不能为空"
        if (name.length > MAX_NAME_LENGTH) return "文件名太长（最多 $MAX_NAME_LENGTH 个字符）"
        if (name != name.trim()) return "文件名首尾不能有空白"
        if (name == "." || name == "..") return "文件名不合法"
        if (name.contains('/') || name.contains('\\')) return "文件名不能包含路径分隔符"
        if (name.contains("..")) return "文件名不能包含 .."
        for (c in name) {
            if (c.code < 0x20 || c.code == 0x7F) return "文件名不能包含控制字符"
        }
        return null
    }

    /** 把文件名解析成根目录里的文件；名字不合法或 canonical 路径跑出根目录都抛 [WorkspaceException]。 */
    fun resolve(root: File, name: String): File {
        val error = validateName(name)
        if (error != null) throw WorkspaceException(error)
        val rootCanon = try {
            root.canonicalFile
        } catch (e: IOException) {
            throw WorkspaceException("文件柜目录不可用")
        }
        val target = try {
            File(rootCanon, name).canonicalFile
        } catch (e: IOException) {
            throw WorkspaceException("文件名不合法")
        }
        val parent = target.parentFile?.canonicalPath
        if (parent != rootCanon.canonicalPath) throw WorkspaceException("文件路径超出你的文件柜")
        return target
    }

    fun isTextName(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext !in BINARY_EXTENSIONS
    }

    private fun ensureRoot(root: File): File {
        if (!root.exists() && !root.mkdirs()) throw WorkspaceException("无法创建文件柜目录")
        if (!root.isDirectory) throw WorkspaceException("文件柜目录不可用")
        return root
    }

    fun list(root: File): List<WorkspaceFile> {
        if (!root.exists()) return emptyList()
        val files = root.listFiles()?.filter { it.isFile } ?: return emptyList()
        return files.sortedBy { it.name.lowercase() }.map { f ->
            WorkspaceFile(name = f.name, size = f.length(), updatedAt = f.lastModified(), isText = isTextName(f.name))
        }
    }

    fun create(root: File, name: String): WorkspaceFile {
        ensureRoot(root)
        val target = resolve(root, name)
        if (target.exists()) throw WorkspaceException("文件「$name」已经存在")
        try {
            if (!target.createNewFile()) throw WorkspaceException("无法创建文件「$name」")
        } catch (e: IOException) {
            throw WorkspaceException("无法创建文件「$name」：${e.message ?: "写入失败"}")
        }
        return WorkspaceFile(target.name, 0L, target.lastModified(), isTextName(target.name))
    }

    fun write(root: File, name: String, content: String, append: Boolean): WorkspaceFile {
        ensureRoot(root)
        val target = resolve(root, name)
        if (target.exists() && target.isDirectory) throw WorkspaceException("「$name」不是普通文件")
        val existingBytes = if (append && target.exists()) target.length() else 0L
        val addBytes = content.toByteArray(Charsets.UTF_8).size.toLong()
        if (existingBytes + addBytes > MAX_WRITE_BYTES) {
            throw WorkspaceException("文件内容太大（上限 ${MAX_WRITE_BYTES / 1000} KB）")
        }
        try {
            if (append && target.exists()) {
                target.appendBytes(content.toByteArray(Charsets.UTF_8))
            } else {
                target.writeBytes(content.toByteArray(Charsets.UTF_8))
            }
        } catch (e: IOException) {
            throw WorkspaceException("写入文件失败：${e.message ?: "未知错误"}")
        }
        return WorkspaceFile(target.name, target.length(), target.lastModified(), isTextName(target.name))
    }

    fun rename(root: File, oldName: String, newName: String): WorkspaceFile {
        val source = resolve(root, oldName)
        if (!source.isFile) throw WorkspaceException("找不到文件「$oldName」")
        val target = resolve(root, newName)
        if (target.exists()) throw WorkspaceException("目标文件「$newName」已经存在")
        try {
            if (!source.renameTo(target)) {
                source.copyTo(target, overwrite = false)
                source.delete()
            }
        } catch (e: IOException) {
            throw WorkspaceException("重命名失败：${e.message ?: "未知错误"}")
        }
        return WorkspaceFile(target.name, target.length(), target.lastModified(), isTextName(target.name))
    }

    fun delete(root: File, name: String) {
        val target = resolve(root, name)
        if (!target.exists()) throw WorkspaceException("找不到文件「$name」")
        if (!target.isFile) throw WorkspaceException("「$name」不是普通文件")
        if (!target.delete()) throw WorkspaceException("无法删除文件「$name」")
    }

    fun read(root: File, name: String): WorkspaceRead {
        val target = resolve(root, name)
        if (!target.isFile) throw WorkspaceException("找不到文件「$name」")
        if (target.length() > MAX_WRITE_BYTES * 4) throw WorkspaceException("文件太大，无法读取")
        val bytes = try {
            target.readBytes()
        } catch (e: IOException) {
            throw WorkspaceException("读取文件失败：${e.message ?: "未知错误"}")
        }
        if (!isTextName(name) || looksBinary(bytes)) {
            throw WorkspaceException("「$name」不是文本文件，无法按文本读取")
        }
        val text = String(bytes, Charsets.UTF_8)
        val truncated = text.length > READ_LIMIT
        return WorkspaceRead(
            name = target.name,
            content = if (truncated) text.take(READ_LIMIT) else text,
            truncated = truncated,
            totalChars = text.length,
        )
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 8192)
        for (i in 0 until limit) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    /**
     * 把聊天里的文件复制进 AI 文件柜。
     * [preferredName] 为空或不合法时按 ref 生成安全名字；重名时在扩展名前追加 -1、-2……
     */
    fun copyIn(root: File, source: File, preferredName: String?): WorkspaceFile {
        ensureRoot(root)
        if (!source.isFile) throw WorkspaceException("要复制的文件已经不存在")
        if (source.length() > MAX_COPY_BYTES) throw WorkspaceException("文件太大（上限 ${MAX_COPY_BYTES / 1000} KB）")
        val baseName = chooseName(source, preferredName)
        val finalName = uniqueName(root, baseName)
        val target = resolve(root, finalName)
        try {
            source.copyTo(target, overwrite = false)
        } catch (e: IOException) {
            throw WorkspaceException("复制文件失败：${e.message ?: "未知错误"}")
        }
        return WorkspaceFile(target.name, target.length(), target.lastModified(), isTextName(target.name))
    }

    private fun chooseName(source: File, preferredName: String?): String {
        val raw = preferredName?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            if (validateName(raw) == null) return raw
            val sanitized = sanitize(raw)
            if (validateName(sanitized) == null) return sanitized
        }
        val ext = source.extension.lowercase().takeIf { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c in '0'..'9' } }
        return if (ext != null) "chat_${UUID.randomUUID().toString().take(8)}.$ext" else "chat_${UUID.randomUUID().toString().take(8)}"
    }

    private fun sanitize(raw: String): String {
        val cleaned = buildString {
            for (c in raw) {
                when {
                    c == '/' || c == '\\' -> append('_')
                    c.code < 0x20 || c.code == 0x7F -> Unit
                    else -> append(c)
                }
            }
        }.replace("..", "_").trim().trimStart('.')
        return cleaned.take(MAX_NAME_LENGTH)
    }

    private fun uniqueName(root: File, baseName: String): String {
        if (!File(root, baseName).exists()) return baseName
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        val ext = if (dot > 0) baseName.substring(dot) else ""
        var index = 1
        while (index < 1000) {
            val candidate = "$stem-$index$ext"
            if (!File(root, candidate).exists()) return candidate
            index++
        }
        return "${stem}-${System.currentTimeMillis()}$ext"
    }

    /** 读取时把非文本/不存在等情况转成可读错误（给 UI 用）。 */
    fun readForPreview(root: File, name: String): Result<WorkspaceRead> =
        runCatching { read(root, name) }
}

object FilesMcp {
    private fun prop(type: String, desc: String): Map<String, Any?> =
        mapOf("type" to type, "description" to desc)

    private fun schema(required: List<String>, vararg props: Pair<String, Map<String, Any?>>): Map<String, Any?> =
        mapOf(
            "type" to "object",
            "properties" to linkedMapOf<String, Any?>().apply { props.forEach { put(it.first, it.second) } },
            "required" to required,
        )

    private fun fileInfoMap(f: WorkspaceFile): Map<String, Any?> =
        linkedMapOf("name" to f.name, "size" to f.size, "updatedAt" to f.updatedAt)

    private fun runTool(block: () -> String): String = try {
        block()
    } catch (e: WorkspaceException) {
        McpResult.error(e.message ?: "文件操作失败")
    } catch (e: IOException) {
        McpResult.error("文件操作失败：${e.message ?: "未知错误"}")
    }

    val server: McpServer = McpServer(
        id = McpRegistry.SERVER_FILES,
        name = "AI 文件柜",
        description = "每个 AI 一个专属文件夹，可以列目录、新建、读写文本文件、查看图片、改名、删除，也能把聊天里收到的图片/表情/视频/文件复制进来。",
        tools = listOf(
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "list_files",
                displayName = "列出文件",
                description = "列出你专属文件柜里的所有文件（名称、字节大小、修改时间）。",
                paramsHint = "无参数",
                parameters = schema(emptyList()),
                execute = { ctx, _ ->
                    runTool {
                        val files = AiFileWorkspace.list(ctx.workspaceRoot).map { fileInfoMap(it) }
                        McpResult.ok("files" to files)
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "create_file",
                displayName = "新建空文件",
                description = "在你的文件柜里新建一个空的文本文件。name 只能是单个文件名，不能包含 / 或 \\ 或 ..；同名文件已存在时返回错误。",
                paramsHint = "name",
                parameters = schema(
                    listOf("name"),
                    "name" to prop("string", "文件名，例如 note.txt"),
                ),
                execute = { ctx, args ->
                    val name = args.str("name")?.trim().orEmpty()
                    runTool {
                        val info = AiFileWorkspace.create(ctx.workspaceRoot, name)
                        McpResult.ok("name" to info.name, "size" to info.size)
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "write_file",
                displayName = "写入文件",
                description = "把文本内容写入文件柜里的文件（UTF-8）。append=true 时追加到末尾，默认覆盖；文件不存在会创建。单个文件上限约 1MB。",
                paramsHint = "name, content, append?",
                parameters = schema(
                    listOf("name", "content"),
                    "name" to prop("string", "文件名"),
                    "content" to prop("string", "要写入的文本内容"),
                    "append" to prop("boolean", "是否追加到文件末尾，默认 false（覆盖）"),
                ),
                execute = { ctx, args ->
                    val name = args.str("name")?.trim().orEmpty()
                    val content = args.str("content").orEmpty()
                    val append = args.bool("append") ?: false
                    runTool {
                        val info = AiFileWorkspace.write(ctx.workspaceRoot, name, content, append)
                        McpResult.ok("name" to info.name, "size" to info.size)
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "rename_file",
                displayName = "重命名文件",
                description = "把文件柜里的 oldName 改名为 newName；目标已存在或名字不合法时返回错误。",
                paramsHint = "oldName, newName",
                parameters = schema(
                    listOf("oldName", "newName"),
                    "oldName" to prop("string", "原来的文件名"),
                    "newName" to prop("string", "新的文件名"),
                ),
                execute = { ctx, args ->
                    val oldName = args.str("oldName")?.trim().orEmpty()
                    val newName = args.str("newName")?.trim().orEmpty()
                    runTool {
                        val info = AiFileWorkspace.rename(ctx.workspaceRoot, oldName, newName)
                        McpResult.ok("name" to info.name)
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "delete_file",
                displayName = "删除文件",
                description = "删除文件柜里的一个文件；文件不存在时返回错误。",
                paramsHint = "name",
                parameters = schema(
                    listOf("name"),
                    "name" to prop("string", "要删除的文件名"),
                ),
                execute = { ctx, args ->
                    val name = args.str("name")?.trim().orEmpty()
                    runTool {
                        AiFileWorkspace.delete(ctx.workspaceRoot, name)
                        McpResult.ok("deleted" to name)
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "read_file",
                displayName = "读取文件",
                description = "读取文件柜里一个文本文件的内容（UTF-8，最多返回约 ${AiFileWorkspace.READ_LIMIT} 字，超出会截断并标记 truncated）；" +
                    "如果 name 是图片文件（jpg/jpeg/png/webp/gif/bmp 等），会把图片直接附给你看画面；其他二进制文件返回错误。",
                paramsHint = "name",
                parameters = schema(
                    listOf("name"),
                    "name" to prop("string", "文件名"),
                ),
                execute = { ctx, args ->
                    val name = args.str("name")?.trim().orEmpty()
                    runTool {
                        val target = AiFileWorkspace.resolve(ctx.workspaceRoot, name)
                        if (!target.isFile) throw WorkspaceException("找不到文件「$name」")
                        if (AiVision.isImageFile(target)) {
                            val data = AiVision.encodeFile(target)
                                ?: return@runTool McpResult.error("图片「$name」读取失败")
                            ctx.images += data
                            McpResult.ok(
                                "name" to target.name,
                                "kind" to "image",
                                "size" to target.length(),
                                "attached" to true,
                                "note" to "图片已经附在接下来的消息里，直接看即可",
                            )
                        } else {
                            val read = AiFileWorkspace.read(ctx.workspaceRoot, name)
                            McpResult.ok(
                                "name" to read.name,
                                "content" to read.content,
                                "truncated" to read.truncated,
                                "totalChars" to read.totalChars,
                            )
                        }
                    }
                },
            ),
            McpToolSpec(
                serverId = McpRegistry.SERVER_FILES,
                name = "copy_chat_file",
                displayName = "复制聊天文件",
                description = "把聊天上下文里带引用编号的文件（ref 如 img1、file1）复制进你的文件柜；name 可省略，省略时用原文件名或自动生成安全名，重名会自动加 -1、-2。",
                paramsHint = "ref, name?",
                parameters = schema(
                    listOf("ref"),
                    "ref" to prop("string", "聊天上下文里的引用编号，例如 img1、file1"),
                    "name" to prop("string", "可选：复制到文件柜后的文件名"),
                ),
                execute = { ctx, args ->
                    val ref = args.str("ref")?.trim().orEmpty()
                    val preferred = args.str("name")?.trim()?.takeIf { it.isNotEmpty() }
                    runTool {
                        val refFile = ctx.refs[ref]
                            ?: return@runTool McpResult.error("找不到聊天引用：$ref")
                        if (!refFile.file.isFile) return@runTool McpResult.error("引用「$ref」对应的文件已经不存在")
                        val preferredOrOriginal = preferred ?: refFile.name.takeIf {
                            refFile.kind == Message.KIND_FILE && AiFileWorkspace.validateName(it) == null
                        }
                        val info = AiFileWorkspace.copyIn(ctx.workspaceRoot, refFile.file, preferredOrOriginal)
                        McpResult.ok(
                            "name" to info.name,
                            "size" to info.size,
                            "ref" to ref,
                            "from" to refFile.name,
                        )
                    }
                },
            ),
        ),
    )
}
