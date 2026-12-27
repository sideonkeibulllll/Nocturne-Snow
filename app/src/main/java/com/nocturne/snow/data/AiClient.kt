package com.nocturne.snow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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

/** 可读的模型调用失败：区分没填密钥、地址不对、连不上、超时、密钥无效、端点报错、解析失败。 */
class AiException(val kind: Kind, val detail: String = "") : Exception(detail.ifBlank { kind.name }) {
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
 * 最小可用的 OpenAI 兼容客户端：只用 HttpURLConnection + org.json，不引入额外依赖。
 * 只向主人配置的模型服务地址发请求；密钥只放进 Authorization 头，不写日志、不进异常详情。
 */
object AiClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val CHAT_TIMEOUT_MS = 60_000
    private const val AGENT_TIMEOUT_MS = 300_000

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

    suspend fun chat(
        endpoint: AiEndpoint,
        messages: List<ChatMessage>,
        maxTokens: Int? = null,
        timeoutOverrideMs: Int? = null,
    ): String = withContext(Dispatchers.IO) {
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
        val body = JSONObject().apply {
            if (endpoint.model.isNotBlank()) put("model", endpoint.model.trim())
            put(
                "messages",
                JSONArray().apply {
                    messages.forEach { m ->
                        put(JSONObject().apply {
                            put("role", m.role)
                            put("content", m.content)
                        })
                    }
                },
            )
            put("stream", false)
            if (endpoint.mode == AiDefaults.MODE_AGENT) {
                put("session_id", "nocturne-snow")
            } else if (maxTokens != null) {
                put("max_tokens", maxTokens)
            }
        }.toString()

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
                    throw AiException(AiException.Kind.AUTH, detail)
                }
                throw AiException(AiException.Kind.HTTP, "HTTP $code" + if (detail.isNotBlank()) " · $detail" else "")
            }
            val content = parseContent(text)
            if (content.isBlank()) throw AiException(AiException.Kind.EMPTY)
            content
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

    private fun parseContent(text: String): String {
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw AiException(AiException.Kind.PARSE)
        }
        if (json.has("error") && !json.isNull("error")) {
            throw AiException(AiException.Kind.HTTP, sanitize(parseErrorBody(text), ""))
        }
        val choices = json.optJSONArray("choices") ?: throw AiException(AiException.Kind.PARSE)
        val message = choices.optJSONObject(0)?.optJSONObject("message") ?: throw AiException(AiException.Kind.PARSE)
        val contentValue = message.opt("content")
        val content = when (contentValue) {
            is String -> contentValue
            is JSONArray -> buildString {
                for (i in 0 until contentValue.length()) {
                    val part = contentValue.optJSONObject(i) ?: continue
                    append(part.optString("text"))
                }
            }
            else -> ""
        }
        return content.trim()
    }

    private fun parseErrorBody(text: String): String {
        if (text.isBlank()) return ""
        return try {
            val json = JSONObject(text)
            val err = json.opt("error")
            when (err) {
                is JSONObject -> err.optString("message").ifBlank { err.optString("type") }
                is String -> err
                else -> json.optString("message")
            }.trim()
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
