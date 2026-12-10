package com.example.persistence

import android.os.Handler
import android.os.Looper

/** 以会话为粒度串行请求；View 销毁只解除监听，Fragment 销毁才停止任务。 */
internal class AiGenerationController(
    private val store: AiChatStore,
    private val client: AiApiClient,
) {
    interface Listener {
        fun onChatChanged(conversationId: String)
    }

    var listener: Listener? = null
    private val handler = Handler(Looper.getMainLooper())
    private val active = mutableMapOf<String, ActiveRequest>()

    private inner class ActiveRequest(
        val conversationId: String,
        val userId: String,
        val assistantId: String,
    ) {
        var call: AiApiClient.Call? = null
        val pending = StringBuilder()
        var flushScheduled = false
        val flushRunnable = Runnable { flush(this) }
    }

    fun isActive(conversationId: String): Boolean = synchronized(active) {
        active.containsKey(conversationId)
    }

    fun activeCount(): Int = synchronized(active) { active.size }

    fun start(
        conversationId: String,
        userId: String,
        assistantId: String,
        messages: List<AiApiMessage>,
        endpoint: String,
        serviceName: String,
        model: String,
        temperature: Double,
        maxTokens: Int,
        apiKey: String,
    ): Boolean {
        val request = ActiveRequest(conversationId, userId, assistantId)
        synchronized(active) {
            if (active.containsKey(conversationId)) return false
            active[conversationId] = request
        }
        notifyChanged(conversationId)
        request.call = client.streamChat(
            apiKey = apiKey,
            endpoint = endpoint,
            serviceName = serviceName,
            model = model,
            temperature = temperature,
            maxTokens = maxTokens,
            messages = messages,
            listener = object : AiApiClient.Listener {
                override fun onDelta(delta: String) {
                    val shouldSchedule = synchronized(active) {
                        if (active[conversationId] !== request || delta.isEmpty()) {
                            false
                        } else {
                            request.pending.append(delta)
                            if (!request.flushScheduled) {
                                request.flushScheduled = true
                                true
                            } else false
                        }
                    }
                    if (shouldSchedule) handler.postDelayed(request.flushRunnable, FLUSH_DELAY_MS)
                }

                override fun onComplete() {
                    handler.post { complete(request, null) }
                }

                override fun onError(error: AiApiException) {
                    handler.post { complete(request, error) }
                }
            },
        )
        return true
    }

    fun stop(conversationId: String) {
        val request = synchronized(active) { active[conversationId] } ?: return
        request.call?.cancel()
        // 先合并尚未落到界面的最后一段流式内容，再移除请求。
        flush(request)
        synchronized(active) {
            if (active[conversationId] === request) active.remove(conversationId)
        }
        handler.removeCallbacks(request.flushRunnable)
        store.setMessageState(conversationId, request.userId, AiMessageStatus.DONE)
        store.setMessageState(
            conversationId,
            request.assistantId,
            AiMessageStatus.STOPPED,
            "已手动停止，已生成内容已保留",
        )
        notifyChanged(conversationId)
    }

    fun close() {
        val ids = synchronized(active) { active.keys.toList() }
        ids.forEach(::stop)
        listener = null
        client.close()
    }

    private fun complete(request: ActiveRequest, error: AiApiException?) {
        val isCurrent = synchronized(active) { active[request.conversationId] === request }
        if (!isCurrent) return
        flush(request)
        synchronized(active) { active.remove(request.conversationId) }
        handler.removeCallbacks(request.flushRunnable)
        store.setMessageState(request.conversationId, request.userId, AiMessageStatus.DONE)
        if (error == null) {
            store.setMessageState(
                request.conversationId,
                request.assistantId,
                AiMessageStatus.DONE,
            )
        } else if (error.type != AiApiErrorType.CANCELLED) {
            store.setMessageState(request.conversationId, request.userId, AiMessageStatus.FAILED)
            store.setMessageState(
                request.conversationId,
                request.assistantId,
                AiMessageStatus.FAILED,
                error.message,
            )
        }
        notifyChanged(request.conversationId)
    }

    private fun flush(request: ActiveRequest) {
        val delta = synchronized(active) {
            request.flushScheduled = false
            if (active[request.conversationId] !== request || request.pending.isEmpty()) {
                ""
            } else {
                request.pending.toString().also { request.pending.clear() }
            }
        }
        if (delta.isNotEmpty()) {
            store.appendContent(request.conversationId, request.assistantId, delta)
        }
    }

    private fun notifyChanged(conversationId: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listener?.onChatChanged(conversationId)
        } else {
            handler.post { listener?.onChatChanged(conversationId) }
        }
    }

    private companion object {
        const val FLUSH_DELAY_MS = 140L
    }
}
