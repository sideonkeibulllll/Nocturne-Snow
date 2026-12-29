package com.nocturne.snow.data

import java.io.File
import java.security.MessageDigest

/**
 * 轻量 MCP 风格的工具框架：每个内置应用（server）提供一组工具（tool），
 * 对模型暴露为 OpenAI function calling 的 tools；函数名做安全映射 `mcp__<server>__<tool>`。
 * 所有工具执行结果都是结构化 JSON 字符串（{ok:true,...} / {ok:false,error:"..."}），不抛异常。
 */

/** 聊天上下文里可被工具引用的文件：ref 形如 img1 / vid1 / file1。 */
data class RefFile(
    val ref: String,
    val file: File,
    val name: String,
    /** Message.KIND_IMAGE / KIND_VIDEO / KIND_STICKER / KIND_FILE */
    val kind: String,
    val builtinId: String? = null,
)

/**
 * 一次工具调用的上下文：当前 AI、当前世界、会话/群、可引用的聊天文件与 AI 专属文件柜根目录。
 * 工具需要让模型「看见」图片时，把 data URL 放进 [images]；工具循环会在下一轮请求前把它附成图片消息。
 */
data class McpContext(
    val aiMember: Member,
    val worldOwner: Member,
    val aiStore: MemberStore,
    val worldStore: MemberStore,
    val conversationId: Long? = null,
    val groupId: Long? = null,
    val refs: Map<String, RefFile> = emptyMap(),
    val workspaceRoot: File,
    val images: MutableList<String> = mutableListOf(),
)

data class McpToolSpec(
    val serverId: String,
    val name: String,
    val displayName: String,
    val description: String,
    val paramsHint: String,
    val parameters: Map<String, Any?>,
    val execute: suspend (McpContext, Map<String, Any?>) -> String,
)

data class McpServer(
    val id: String,
    val name: String,
    val description: String,
    val tools: List<McpToolSpec>,
)

/** 给模型看的工具定义（已做函数名安全映射）。 */
data class McpToolDef(
    val functionName: String,
    val serverId: String,
    val toolName: String,
    val description: String,
    val parameters: Map<String, Any?>,
) {
    fun toApiMap(): Map<String, Any?> = mapOf(
        "type" to "function",
        "function" to mapOf(
            "name" to functionName,
            "description" to description,
            "parameters" to parameters,
        ),
    )
}

object McpRegistry {
    const val SERVER_STICKERS = "mcp"
    const val SERVER_FILES = "files"
    private const val PREFIX = "mcp__"

    fun functionName(serverId: String, toolName: String): String = "$PREFIX${serverId}__$toolName"

    /** `mcp__files__write_file` → ("files", "write_file")；不合法返回 null。 */
    fun parseFunctionName(name: String): Pair<String, String>? {
        if (!name.startsWith(PREFIX)) return null
        val rest = name.removePrefix(PREFIX)
        val idx = rest.indexOf("__")
        if (idx <= 0 || idx + 2 >= rest.length) return null
        val server = rest.substring(0, idx)
        val tool = rest.substring(idx + 2)
        if (server.contains("__") || tool.contains("__")) return null
        return server to tool
    }

    /** 内置应用：mcp 表情工作区、files AI 文件柜。 */
    val servers: List<McpServer> get() = listOf(StickerMcp.server, FilesMcp.server)

    fun server(id: String): McpServer? = servers.firstOrNull { it.id == id }

    fun findTool(serverId: String, toolName: String): McpToolSpec? =
        server(serverId)?.tools?.firstOrNull { it.name == toolName }

    /** 只把已启用应用的工具有序地映射成 OpenAI tools。 */
    fun toolDefs(enabledServerIds: Set<String>): List<McpToolDef> =
        servers.filter { it.id in enabledServerIds }.flatMap { server ->
            server.tools.map { tool ->
                McpToolDef(
                    functionName = functionName(server.id, tool.name),
                    serverId = server.id,
                    toolName = tool.name,
                    description = tool.description,
                    parameters = tool.parameters,
                )
            }
        }
}

object McpResult {
    fun ok(vararg pairs: Pair<String, Any?>): String {
        val map = LinkedHashMap<String, Any?>()
        map["ok"] = true
        pairs.forEach { map[it.first] = it.second }
        return MiniJson.stringify(map)
    }

    fun error(message: String): String =
        MiniJson.stringify(linkedMapOf("ok" to false, "error" to message))
}

object McpArgs {
    /** 解析模型给的函数参数 JSON；空字符串当空对象，非法 JSON 或非对象抛 IllegalArgumentException。 */
    fun parse(raw: String): Map<String, Any?> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val parsed = try {
            MiniJson.parse(trimmed)
        } catch (e: MiniJson.ParseException) {
            throw IllegalArgumentException("工具参数不是合法的 JSON：${e.message}")
        }
        return MiniJson.map(parsed) ?: throw IllegalArgumentException("工具参数必须是 JSON 对象")
    }

    /** 把参数/结果压成单行摘要，供调用日志与工作区展示（截断，不落密钥）。 */
    fun summarize(raw: String, max: Int = 120): String {
        val clean = raw.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        return if (clean.length <= max) clean else clean.take(max).trimEnd() + "…"
    }
}

object McpHash {
    /** 文件内容的 SHA-256 十六进制（用于表情按内容去重）。 */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
