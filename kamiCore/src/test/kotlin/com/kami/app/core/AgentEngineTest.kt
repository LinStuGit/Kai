package com.kami.app.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentEngineTest {
    @Test
    fun dispatchesToolThenReturnsProse() {
        val events = mutableListOf<String>()
        var calls = 0
        val config = object : AgentConfig {
            override fun model() = "test-model"
            override fun systemContent() = "system"
            override fun schemas(disabled: Set<String>) = JSONArray()
            override fun disabledTools() = emptySet<String>()
            override fun post(body: JSONObject): JSONObject {
                calls++
                assertEquals("test-model", body.getString("model"))
                return if (calls == 1) {
                    val fn = JSONObject().put("name", "tool").put("arguments", "{\"x\":1}")
                    val call = JSONObject().put("id", "c1").put("function", fn)
                    val message = JSONObject().put("role", "assistant")
                        .put("tool_calls", JSONArray().put(call))
                    JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
                } else {
                    val message = JSONObject().put("role", "assistant").put("content", "完成")
                    JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
                }
            }

            override fun executeTool(name: String, args: JSONObject) = "ok:${args.getInt("x")}"
            override fun isActive() = true
        }
        val history = JSONArray()
        val reply = AgentEngine(config).turn(history, TurnInput("跑一下")) { events.add(it) }

        assertEquals("完成", reply.text)
        assertEquals(2, calls)
        assertEquals("ok:1", history.getJSONObject(2).getString("content"))
        assertTrue(events.any { it == "tool({\"x\":1})" })
    }

    @Test
    fun cancellationStopsBeforeRequest() {
        var posted = false
        val config = object : AgentConfig {
            override fun model() = "m"
            override fun systemContent() = "s"
            override fun schemas(disabled: Set<String>) = JSONArray()
            override fun disabledTools() = emptySet<String>()
            override fun post(body: JSONObject): JSONObject {
                posted = true
                return JSONObject()
            }

            override fun executeTool(name: String, args: JSONObject) = ""
            override fun isActive() = false
        }
        val reply = AgentEngine(config).turn(JSONArray(), TurnInput("hi")) {}
        assertEquals("已终止", reply.text)
        assertEquals(false, posted)
    }
}
