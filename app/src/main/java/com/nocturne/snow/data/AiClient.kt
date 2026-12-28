package com.nocturne.snow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** 一次请求实际使用的端点参数（已应用单 AI 的服务 / 模型覆盖）。 */
data class AiEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val mode: String,
    val builtin: Boolean,
)

/** 一次模型回复：正文 + 原生 function calling 的 tool_calls。 */
data class AiCompletion(
    val content: String,
    val toolCalls: List<AiToolCall> = emptyList(),
    val finishReason: String = "",
)

/** 可读的模型调用失败：区分没填密钥、地址不对、连不上、超时、密钥无效、端点报错、解析失败。 */
class AiException(val kind: Kind, val detail: String = "", val httpCode: Int = 0) : Exception(detail.ifBlank { kind.name }) {
    enum class Kind { MISSING_KEY, INVALID_CONFIG, CONNECT, TIMEOUT, AUTH, HTTP, PARSE, EMPTY }

    fun userMessage(agentMode: Boolean = false): String {
        val base = when (kind) {
            Kind.MISSING_KEY -> "还没配好模型服务。切到 AI 身份，在「我 → 设置 → AI 设置」里填好服务地址和密钥，再来找 TA。"
            Kind.INVALID_CONFIG -> "模型服务的地址不对，要以 http:// 或 https:// 开头"
            Kind.CONNECT -> "连不上模型服务" + if (detail.isNotBlank()) "（$detail）" else ""
            Kind.TIMEOUT -> "模型服务响应超时"
            Kind.AUTH -> "密钥无效或没有权限"
            Kind.HTTP -> "端点报错" + if (detail.isNotBlank()) "（$detail）" else ""
            Kind.PARSE -> "模型服务返回的内容看不懂"
            Kind.EMPTY -> "模型没有返回内容"
        }
        return if (agentMode && kind != Kind.MISSING_KEY && kind != Kind.INVALID_CONFIG) {
            "$base；可以切回普通对话，或检查记忆库 App 是否在运行"
        } else {
            base
        }
    }
}

/**
 * 最小可用的 OpenAI 兼容客户端：只用 HttpURLConnection + 纯 Kotlin JSON（MiniJson），不引入额外依赖。
 * 只向主人配置的模型服务地址发请求；密钥只放进 Authorization 头，不写日志、不进异常详情。
 * 支持多模态 content 数组、tools / tool_calls / role=tool、以及 GET /models 模型列表。
 */
object AiClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val CHAT_TIMEOUT_MS = 60_000
    private const val AGENT_TIMEOUT_MS = 300_000
    private const val MODELS_TIMEOUT_MS = 20_000

    /** baseUrl 可能是 `.../v1` 或完整的 `/chat/completions`、`/agent`，统一按接入方式拼出目标地址。 */
    fun endpoint(baseUrl: String, mode: String): String {
        val base = baseUrl.trim().trimEnd('/')
        val chatSuffix = "/chat/completions"
        val agentSuffix = "/agent"
        val wanted = if (mode == AiDefaults.MODE_AGENT) agentSuffix else chatSuffix
        return when {
            base.endsWith(chatSuffix) -> base.removeSuffix(chatSuffix) + wanted
            base.endsWith(agentSuffix) -> base.removeSuffix(agentSuffix) + wanted
            else -> base + wanted
        }
    }

    /** 模型列表地址：`{baseUrl}/models`（去掉误填的 /chat/completions、/agent、/models 后缀）。 */
    fun modelsUrl(baseUrl: String): String {
        var base = baseUrl.trim().trimEnd('/')
        listOf("/chat/completions", "/agent", "/models").forEach { suffix ->
            if (base.endsWith(suffix)) base = base.removeSuffix(suffix)
        }
        return "$base/models"
    }

    /**
     * 构造 /chat/completions 或 /agent 的请求体 JSON（纯函数，方便单测）：
     *  - 普通消息 content 是字符串；带图片时编码为多模态数组（text + image_url data URL）；
     *  - assistant 的 tool_calls 与 role=tool 的 tool_call_id 按 OpenAI 标准回填；
     *  - tools 非空时附上 function 定义数组。
     */
    fun buildRequestBody(
        endpoint: AiEndpoint,
        messages: List<ChatMessage>,
        tools: List<McpToolDef> = emptyList(),
        maxTokens: Int? = null,
    ): String {
        val root = LinkedHashMap<String, Any?>()
        if (endpoint.model.isNotBlank()) root["model"] = endpoint.model.trim()
        root["messages"] = messages.map { messageMap(it) }
        root["stream"] = false
        if (endpoint.mode == AiDefaults.MODE_AGENT) {
            root["session_id"] = "nocturne-snow"
        } else if (maxTokens != null) {
            root["max_tokens"] = maxTokens
        }
        if (tools.isNotEmpty()) root["tools"] = tools.map { it.toApiMap() }
        return MiniJson.stringify(root)
    }

    private fun messageMap(m: ChatMessage): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        map["role"] = m.role
        if (m.toolCalls.isNotEmpty()) {
            map["content"] = m.content
            map["tool_calls"] = m.toolCalls.map { call ->
                linkedMapOf(
                    "id" to call.id,
                    "type" to "function",
                    "function" to linkedMapOf("name" to call.name, "arguments" to call.arguments),
                )
            }
        } else if (m.images.isNotEmpty() && m.role == "user") {
            val parts = ArrayList<Map<String, Any?>>()
            if (m.content.isNotEmpty()) parts += mapOf("type" to "text", "text" to m.content)
            m.images.forEach { url ->
                parts += mapOf("type" to "image_url", "image_url" to mapOf("url" to url))
            }
            if (parts.isEmpty()) parts += mapOf("type" to "text", "text" to m.content)
            map["content"] = parts
        } else {
            map["content"] = m.content
        }
        if (m.role == "tool" && m.toolCallId.isNotBlank()) map["tool_call_id"] = m.toolCallId
        return map
    }

    /** 解析标准 chat.completion 响应：正文 + tool_calls；纯函数，方便单测。 */
    fun parseCompletion(text: String): AiCompletion {
        val root = try {
            MiniJson.map(MiniJson.parse(text))
        } catch (e: Exception) {
            throw AiException(AiException.Kind.PARSE)
        } ?: throw AiException(AiException.Kind.PARSE)
        if (root.containsKey("error") && root["error"] != null) {
            throw AiException(AiException.Kind.HTTP, errorMessageOf(root))
        }
        val choices = MiniJson.asList(root["choices"]) ?: throw AiException(AiException.Kind.PARSE)
        val first = MiniJson.map(choices.firstOrNull()) ?: throw AiException(AiException.Kind.PARSE)
        val message = MiniJson.map(first["message"]) ?: throw AiException(AiException.Kind.PARSE)
        val content = when (val raw = message["content"]) {
            is String -> raw
            is List<*> -> buildString {
                raw.forEach { part ->
                    val map = MiniJson.map(part) ?: return@forEach
                    append(map.str("text").orEmpty())
                }
            }
            else -> ""
        }.trim()
        val toolCalls = ArrayList<AiToolCall>()
        val calls = MiniJson.asList(message["tool_calls"]).orEmpty()
        calls.forEachIndexed { index, rawCall ->
            val call = MiniJson.map(rawCall) ?: return@forEachIndexed
            val fn = MiniJson.map(call["function"]) ?: return@forEachIndexed
            val name = fn.str("name")?.trim().orEmpty()
            if (name.isEmpty()) return@forEachIndexed
            val argsValue = fn["arguments"]
            val args = when (argsValue) {
                is String -> argsValue
                null -> ""
                is Map<*, *>, is List<*> -> MiniJson.stringify(argsValue)
                else -> argsValue.toString()
            }
            val id = call.str("id")?.trim().orEmpty().ifEmpty { "call_$index" }
            toolCalls += AiToolCall(id = id, name = name, arguments = args)
        }
        val finish = first.str("finish_reason").orEmpty()
        return AiCompletion(content = content, toolCalls = toolCalls, finishReason = finish)
    }

    /** 解析 GET /models 的返回：`data[].id` 去重、去空、排序；纯函数，方便单测。 */
    fun parseModelIds(text: String): List<String> {
        val root = try {
            MiniJson.map(MiniJson.parse(text))
        } catch (e: Exception) {
            throw IllegalArgumentException("模型列表不是合法的 JSON")
        } ?: throw IllegalArgumentException("模型列表不是 JSON 对象")
        if (root.containsKey("error") && root["error"] != null) {
            throw IllegalArgumentException(errorMessageOf(root).ifBlank { "端点返回了错误" })
        }
        val data = MiniJson.asList(root["data"]) ?: throw IllegalArgumentException("模型列表缺少 data 数组")
        return data.mapNotNull { item ->
            MiniJson.map(item)?.str("id")?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct().sorted()
    }

    suspend fun complete(
        endpoint: AiEndpoint,
        messages: List<ChatMessage>,
        tools: List<McpToolDef> = emptyList(),
        maxTokens: Int? = null,
        timeoutOverrideMs: Int? = null,
    ): AiCompletion = withContext(Dispatchers.IO) {
        val baseUrl = endpoint.baseUrl.trim()
        if (!baseUrl.startsWith("http://", ignoreCase = true) && !baseUrl.startsWith("https://", ignoreCase = true)) {
            throw AiException(AiException.Kind.INVALID_CONFIG)
        }
        if (endpoint.builtin && endpoint.apiKey.isBlank()) {
            throw AiException(AiException.Kind.MISSING_KEY)
        }
        val url = try {
            URL(endpoint(endpoint.baseUrl, endpoint.mode))
        } catch (e: Exception) {
            throw AiException(AiException.Kind.INVALID_CONFIG)
        }
        val timeout = timeoutOverrideMs ?: if (endpoint.mode == AiDefaults.MODE_AGENT) AGENT_TIMEOUT_MS else CHAT_TIMEOUT_MS
        val body = buildRequestBody(endpoint, messages, tools, maxTokens)

        var conn: HttpURLConnection? = null
        try {
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = timeout
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                if (endpoint.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${endpoint.apiKey.trim()}")
                }
            }
            conn.outputStream.use { out -> out.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = sanitize(parseErrorBody(text), endpoint.apiKey)
                if (code == 401 || code == 403) {
                    throw AiException(AiException.Kind.AUTH, detail, code)
                }
                throw AiException(
                    AiException.Kind.HTTP,
                    "HTTP $code" + if (detail.isNotBlank()) " · $detail" else "",
                    code,
                )
            }
            try {
                parseCompletion(text)
            } catch (e: AiException) {
                throw AiException(e.kind, sanitize(e.detail, endpoint.apiKey), e.httpCode)
            }
        } catch (e: AiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiException(AiException.Kind.TIMEOUT)
        } catch (e: UnknownHostException) {
            throw AiException(AiException.Kind.CONNECT, "找不到主机")
        } catch (e: ConnectException) {
            throw AiException(AiException.Kind.CONNECT, "连接被拒绝")
        } catch (e: IOException) {
            throw AiException(AiException.Kind.CONNECT, sanitize(e.message.orEmpty(), endpoint.apiKey))
        } catch (e: Exception) {
            throw AiException(AiException.Kind.PARSE)
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    suspend fun chat(
        endpoint: AiEndpoint,
        messages: List<ChatMessage>,
        maxTokens: Int? = null,
        timeoutOverrideMs: Int? = null,
    ): String {
        val completion = complete(endpoint, messages, emptyList(), maxTokens, timeoutOverrideMs)
        if (completion.content.isBlank()) throw AiException(AiException.Kind.EMPTY)
        return completion.content
    }

    /** 发一个最小请求验证服务是否可用；成功返回可展示的结果文本，失败抛出 [AiException]。 */
    suspend fun testConnection(endpoint: AiEndpoint): String {
        val timeout = if (endpoint.mode == AiDefaults.MODE_AGENT) 120_000 else 20_000
        return try {
            val reply = chat(
                endpoint = endpoint,
                messages = listOf(ChatMessage("user", "你好，只回复两个字：在的")),
                maxTokens = 24,
                timeoutOverrideMs = timeout,
            )
            "连接成功 · 模型回复：${sanitize(reply, endpoint.apiKey).take(40)}"
        } catch (e: AiException) {
            if (e.kind == AiException.Kind.EMPTY) "连接成功，但模型没有返回内容" else throw e
        }
    }

    /** GET {baseUrl}/models：拉取可用模型列表；区分连不上、超时、401、404、解析失败等错误。 */
    suspend fun listModels(baseUrl: String, apiKey: String, builtin: Boolean = false): Result<List<String>> =
        withContext(Dispatchers.IO) {
            val cleanBase = baseUrl.trim()
            if (!cleanBase.startsWith("http://", ignoreCase = true) && !cleanBase.startsWith("https://", ignoreCase = true)) {
                return@withContext Result.failure(AiException(AiException.Kind.INVALID_CONFIG))
            }
            val url = try {
                URL(modelsUrl(cleanBase))
            } catch (e: Exception) {
                return@withContext Result.failure(AiException(AiException.Kind.INVALID_CONFIG))
            }
            var conn: HttpURLConnection? = null
            try {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = MODELS_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    if (apiKey.isNotBlank()) {
                        setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                    }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val detail = sanitize(parseErrorBody(text), apiKey)
                    val error = when {
                        code == 401 || code == 403 -> AiException(AiException.Kind.AUTH, detail, code)
                        code == 404 -> AiException(AiException.Kind.HTTP, "这个服务没有模型列表接口（HTTP 404）", code)
                        else -> AiException(
                            AiException.Kind.HTTP,
                            "HTTP $code" + if (detail.isNotBlank()) " · $detail" else "",
                            code,
                        )
                    }
                    return@withContext Result.failure(error)
                }
                val ids = try {
                    parseModelIds(text)
                } catch (e: IllegalArgumentException) {
                    return@withContext Result.failure(
                        AiException(AiException.Kind.PARSE, e.message.orEmpty(), code),
                    )
                }
                Result.success(ids)
            } catch (e: SocketTimeoutException) {
                Result.failure(AiException(AiException.Kind.TIMEOUT))
            } catch (e: UnknownHostException) {
                Result.failure(AiException(AiException.Kind.CONNECT, "找不到主机"))
            } catch (e: ConnectException) {
                Result.failure(AiException(AiException.Kind.CONNECT, "连接被拒绝"))
            } catch (e: IOException) {
                Result.failure(AiException(AiException.Kind.CONNECT, sanitize(e.message.orEmpty(), apiKey)))
            } catch (e: Exception) {
                Result.failure(AiException(AiException.Kind.PARSE))
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

    suspend fun listModels(service: AiService): Result<List<String>> =
        listModels(service.baseUrl, service.apiKey, service.builtin)

    private fun errorMessageOf(root: Map<String, Any?>): String = when (val err = root["error"]) {
        is Map<*, *> -> {
            val map = MiniJson.map(err)
            val message = map?.str("message").orEmpty()
            val type = map?.str("type").orEmpty()
            message.ifBlank { type }
        }
        is String -> err
        else -> root.str("message").orEmpty()
    }.trim()

    private fun parseErrorBody(text: String): String {
        if (text.isBlank()) return ""
        return try {
            val root = MiniJson.map(MiniJson.parse(text))
            if (root != null) errorMessageOf(root).ifBlank { text.trim() } else text.trim()
        } catch (e: Exception) {
            text.trim()
        }
    }

    private fun sanitize(raw: String, apiKey: String): String {
        var s = raw.replace(Regex("\\s+"), " ").trim()
        if (apiKey.isNotBlank()) s = s.replace(apiKey, "***")
        return if (s.length > 120) s.take(120) + "…" else s
    }
}
