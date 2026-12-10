package com.kami.pc

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcTest {
    @Test
    fun `wsl exec args stay argument based`() {
        assertEquals(
            listOf("-d", "KamiConsoleAlpine", "--", "/bin/sh", "-c", "echo hi"),
            WslAlpine().execArgs("echo hi"),
        )
    }

    @Test
    fun `container key identifies runtime and name`() {
        assertEquals(
            "wsl:KamiConsoleAlpine",
            ContainerRegistry.key(com.kami.app.core.ContainerInfo("wsl", "KamiConsoleAlpine", true)),
        )
    }

    @Test
    fun `host shell argv matches adb shell equivalent`() {
        assertEquals(listOf("cmd.exe", "/q"), HostShell.argv())
    }

    @Test
    fun `pc agent uses shared engine and dispatches tools`() {
        val events = mutableListOf<String>()
        var calls = 0
        val transport: (JSONObject) -> JSONObject = {
            calls++
            if (calls == 1) {
                val fn = JSONObject()
                    .put("name", "sandbox_run")
                    .put("arguments", "{\"command\":\"echo hi\"}")
                val call = JSONObject().put("id", "call_1").put("function", fn)
                val message = JSONObject().put("role", "assistant")
                    .put("tool_calls", JSONArray().put(call))
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
            } else {
                val message = JSONObject().put("role", "assistant").put("content", "完成")
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)))
            }
        }
        val tool = object : ToolExecutor {
            override fun execute(name: String, args: JSONObject): String =
                "executed:${args.getString("command")}"
        }
        val agent = Agent(PcSettings(), tool, transport)
        val history = JSONArray()
        val answer = agent.turn(history, "跑一下") { events.add(it) }

        assertEquals("完成", answer)
        assertEquals(2, calls)
        assertEquals("executed:echo hi", history.getJSONObject(2).getString("content"))
        assertTrue(events.any { it.contains("sandbox_run") })
    }
}
