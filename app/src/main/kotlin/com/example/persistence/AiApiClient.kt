package com.example.persistence

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

internal data class AiApiMessage(val role: String, val content: String)

/** 支持多服务商切换：不同厂商使用各自的 Base URL、模型列表与 API Key。 */
internal enum class AiProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val models: List<String>,
) {
    DEEPSEEK(
        id = "deepseek",
        label = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        models = listOf("deepseek-chat", "deepseek-reasoner"),
    ),
    OPENAI(
        id = "openai",
        label = "GPT",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        models = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"),
    ),
    KIMI(
        id = "kimi",
        label = "Kimi",
        baseUrl = "https://api.moonshot.cn/v1",
        defaultModel = "moonshot-v1-8k",
        models = listOf("moonshot-v1-8k", "moonshot-v1-32k", "moonshot-v1-128k"),
    ),
    GEMINI(
        id = "gemini",
        label = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-2.0-flash",
        models = listOf("gemini-2.0-flash", "gemini-1.5-flash", "gemini-1.5-pro"),
    ),
    GLM(
        id = "glm",
        label = "GLM",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        defaultModel = "glm-4-flash",
        models = listOf("glm-4-flash", "glm-4-air", "glm-4-plus"),
    ),
    QWEN(
        id = "qwen",
        label = "Qwen",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-plus",
        models = listOf("qwen-plus", "qwen-turbo", "qwen-max"),
    ),
    MINIMAX(
        id = "minimax",
        label = "MiniMax",
        baseUrl = "https://api.minimax.chat/v1",
        defaultModel = "abab6.5s-chat",
        models = listOf("abab6.5s-chat", "abab6.5g-chat"),
    ),
    GROK(
        id = "grok",
        label = "Grok",
        baseUrl = "https://api.x.ai/v1",
        defaultModel = "grok-2-latest",
        models = listOf("grok-2-latest", "grok-2-1212"),
    ),
    INTERNLM(
        id = "internlm",
        label = "InternLM",
        baseUrl = "https://internlm.intern-ai.org.cn/api/v1",
        defaultModel = "internlm2_5-20b-chat",
        models = listOf("internlm2_5-20b-chat", "internlm2_5-7b-chat"),
    );

    val endpoint: String get() = "$baseUrl/chat/completions"

    companion object {
        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: DEEPSEEK
    }
}

internal enum class AiApiErrorType {
    CANCELLED,
    NETWORK,
    TIMEOUT,
    AUTH,
    RATE_LIMIT,
    SERVER,
    BAD_REQUEST,
    MALFORMED,
}

internal class AiApiException(
    val type: AiApiErrorType,
    override val message: String,
) : Exception(message)

internal class AiApiClient {
    interface Listener {
        fun onDelta(delta: String)
        fun onComplete()
        fun onError(error: AiApiException)
    }

    interface Call {
        fun cancel()
    }

    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "ai-service").apply { isDaemon = true }
    }

    fun streamChat(
        apiKey: String,
        endpoint: String,
        serviceName: String,
        model: String,
        temperature: Double,
        maxTokens: Int,
        messages: List<AiApiMessage>,
        listener: Listener,
    ): Call {
        val call = StreamCall(
            apiKey,
            endpoint,
            serviceName,
            model,
            temperature,
            maxTokens,
            messages,
            listener,
        )
        call.future = executor.submit(call)
        return call
    }

    fun close() {
        executor.shutdownNow()
    }

    private inner class StreamCall(
        private val apiKey: String,
        private val endpoint: String,
        private val serviceName: String,
        private val model: String,
        private val temperature: Double,
        private val maxTokens: Int,
        private val messages: List<AiApiMessage>,
        private val listener: Listener,
    ) : Call, Runnable {
        @Volatile var future: Future<*>? = null
        @Volatile private var connection: HttpURLConnection? = null
        private val cancelled = AtomicBoolean(false)

        override fun cancel() {
            if (cancelled.compareAndSet(false, true)) {
                connection?.disconnect()
                future?.cancel(true)
            }
        }

        override fun run() {
            try {
                execute()
                if (!cancelled.get()) listener.onComplete()
            } catch (error: AiApiException) {
                listener.onError(error)
            } catch (error: SocketTimeoutException) {
                listener.onError(AiApiException(AiApiErrorType.TIMEOUT, "连接或响应超时，请检查网络后重试"))
            } catch (error: UnknownHostException) {
                listener.onError(
                    AiApiException(
                        AiApiErrorType.NETWORK,
                        "无法连接 $serviceName，请检查网络或 DNS",
                    ),
                )
            } catch (error: SSLException) {
                listener.onError(AiApiException(AiApiErrorType.NETWORK, "安全连接失败，请检查系统时间与网络"))
            } catch (error: IOException) {
                val type = if (cancelled.get()) AiApiErrorType.CANCELLED else AiApiErrorType.NETWORK
                val text = if (cancelled.get()) "生成已停止" else "网络连接中断，请重试"
                listener.onError(AiApiException(type, text))
            } catch (error: Exception) {
                if (cancelled.get()) {
                    listener.onError(AiApiException(AiApiErrorType.CANCELLED, "生成已停止"))
                } else {
                    listener.onError(AiApiException(AiApiErrorType.MALFORMED, "服务响应格式异常，请稍后重试"))
                }
            } finally {
                connection?.disconnect()
                connection = null
            }
        }

        private fun execute() {
            if (cancelled.get()) throw AiApiException(AiApiErrorType.CANCELLED, "生成已停止")
            val payload = JSONObject().apply {
                put("model", model)
                put("stream", true)
                put("temperature", temperature)
                put("max_tokens", maxTokens)
                put("messages", JSONArray().apply {
                    messages.forEach { message ->
                        put(JSONObject().put("role", message.role).put("content", message.content))
                    }
                })
            }
            val http = URL(endpoint).openConnection() as HttpURLConnection
            connection = http
            http.requestMethod = "POST"
            http.connectTimeout = 20_000
            http.readTimeout = 90_000
            http.doOutput = true
            http.useCaches = false
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            http.setRequestProperty("Accept", "text/event-stream")
            http.setRequestProperty("Authorization", "Bearer $apiKey")
            http.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = http.responseCode
            if (code !in 200..299) {
                val body = http.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw httpError(code, body)
            }
            var completed = false
            var receivedContent = false
            http.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val eventData = mutableListOf<String>()
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) {
                        val result = dispatchEvent(eventData.joinToString("\n"), listener)
                        eventData.clear()
                        if (result == EventResult.DONE) {
                            completed = true
                            break
                        }
                        if (result == EventResult.CONTENT) receivedContent = true
                    } else if (line.startsWith("data:")) {
                        eventData += line.substring(5).trimStart()
                    }
                }
                if (!completed && eventData.isNotEmpty() && !cancelled.get()) {
                    val result = dispatchEvent(eventData.joinToString("\n"), listener)
                    if (result == EventResult.DONE) completed = true
                    if (result == EventResult.CONTENT) receivedContent = true
                }
            }
            if (cancelled.get()) throw AiApiException(AiApiErrorType.CANCELLED, "生成已停止")
            if (!receivedContent && !completed) {
                throw AiApiException(AiApiErrorType.MALFORMED, "服务未返回可显示的内容，请重试")
            }
            if (!receivedContent && completed) {
                throw AiApiException(AiApiErrorType.MALFORMED, "服务返回了空内容，请重试")
            }
        }

        private fun dispatchEvent(data: String, listener: Listener): EventResult {
            if (data.isBlank()) return EventResult.EMPTY
            if (data.trim() == "[DONE]") return EventResult.DONE
            val json = runCatching { JSONObject(data) }.getOrElse {
                throw AiApiException(AiApiErrorType.MALFORMED, "流式响应格式异常，请重试")
            }
            json.optJSONObject("error")?.let { error ->
                throw AiApiException(
                    AiApiErrorType.SERVER,
                    error.optString("message").ifBlank { "$serviceName 返回错误" }.take(180),
                )
            }
            val choice = json.optJSONArray("choices")?.optJSONObject(0)
                ?: return EventResult.EMPTY
            val delta = choice.optJSONObject("delta")
            val content = delta?.optString("content").orEmpty()
            if (content.isNotEmpty()) listener.onDelta(content)
            return if (content.isNotEmpty()) EventResult.CONTENT else EventResult.EMPTY
        }

        private fun httpError(code: Int, body: String): AiApiException {
            val detail = runCatching {
                JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
            }.getOrDefault("").replace(Regex("[\\r\\n]+"), " ").take(160)
            val suffix = if (detail.isBlank()) "" else "：$detail"
            return when (code) {
                400, 404, 422 -> AiApiException(
                    AiApiErrorType.BAD_REQUEST,
                    "请求未被服务接受（HTTP $code），请检查模型参数$suffix",
                )
                401, 403 -> AiApiException(
                    AiApiErrorType.AUTH,
                    "API Key 无效或没有访问权限，请重新配置",
                )
                429 -> AiApiException(AiApiErrorType.RATE_LIMIT, "请求过于频繁或额度不足，请稍后重试")
                in 500..599 -> AiApiException(
                    AiApiErrorType.SERVER,
                    "$serviceName 服务暂时不可用（HTTP $code），请稍后重试",
                )
                else -> AiApiException(
                    AiApiErrorType.SERVER,
                    "请求失败（HTTP $code）$suffix",
                )
            }
        }
    }

    private enum class EventResult { EMPTY, CONTENT, DONE }

}
