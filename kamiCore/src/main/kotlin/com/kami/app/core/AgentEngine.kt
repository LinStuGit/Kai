package com.kami.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class TurnReply(val text: String, val thinking: String?)

data class TurnInput(val content: Any, val fallbackContent: Any? = null)

interface AgentConfig {
    fun model(): String
    fun systemContent(): Any
    fun schemas(disabled: Set<String>): JSONArray
    fun disabledTools(): Set<String>
    fun post(body: JSONObject): JSONObject
    fun executeTool(name: String, args: JSONObject): String
    fun isActive(): Boolean
    fun emptyReply(): String = "（空回复）"
    val maxToolResult: Int get() = 6000
    val maxToolSteps: Int get() = Int.MAX_VALUE
    val maxHistoryMessages: Int get() = Int.MAX_VALUE
}

class AgentEngine(private val config: AgentConfig) {
    fun turn(history: JSONArray, input: TurnInput, onEvent: (String) -> Unit): TurnReply {
        history.put(JSONObject().put("role", "user").put("content", input.content))
        trimHistory(history)
        val thinkings = mutableListOf<String>()
        var firstCall = true
        var steps = 0
        while (config.isActive() && steps++ < config.maxToolSteps) {
            val response = try {
                config.post(request(history))
            } catch (t: IOException) {
                val fallback = input.fallbackContent
                if (firstCall && fallback != null) {
                    history.getJSONObject(history.length() - 1).put("content", fallback)
                    config.post(request(history))
                } else {
                    throw t
                }
            }
            firstCall = false
            val message = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val reasoning = message.optString("reasoning_content")
            if (reasoning.isNotBlank()) thinkings.add(reasoning.trim())
            val calls = message.optJSONArray("tool_calls")
            if (calls == null || calls.length() == 0) {
                val content = message.optString("content")
                history.put(JSONObject().put("role", "assistant").put("content", content))
                trimHistory(history)
                return TurnReply(
                    content.ifBlank { config.emptyReply() },
                    thinkings.joinToString("\n\n").ifBlank { null },
                )
            }
            history.put(message)
            for (i in 0 until calls.length()) {
                if (!config.isActive()) break
                val call = calls.getJSONObject(i)
                val fn = call.getJSONObject("function")
                val name = fn.getString("name")
                val args = JSONObject(fn.optString("arguments").ifBlank { "{}" })
                onEvent("$name($args)")
                val result = try {
                    config.executeTool(name, args)
                } catch (t: Throwable) {
                    "工具执行异常：$t"
                }
                onEvent("→ " + result.take(150))
                history.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", call.getString("id"))
                        .put("content", result.take(config.maxToolResult)),
                )
                trimHistory(history)
            }
        }
        if (!config.isActive()) return TurnReply("已终止", thinkings.joinToString("\n\n").ifBlank { null })
        throw IllegalStateException("工具调用超过 ${config.maxToolSteps} 步")
    }

    private fun trimHistory(history: JSONArray) {
        while (history.length() > config.maxHistoryMessages) history.remove(0)
    }

    private fun request(history: JSONArray): JSONObject {
        val messages = JSONArray().put(
            JSONObject().put("role", "system").put("content", config.systemContent()),
        )
        val from = maxOf(0, history.length() - config.maxHistoryMessages)
        for (i in from until history.length()) messages.put(history.getJSONObject(i))
        return JSONObject()
            .put("model", config.model())
            .put("messages", messages)
            .put("tools", config.schemas(config.disabledTools()))
    }
}
