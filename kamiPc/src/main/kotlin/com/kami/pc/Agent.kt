package com.kami.pc

import com.kami.app.WebSearch
import com.kami.app.core.AgentConfig
import com.kami.app.core.AgentEngine
import com.kami.app.core.TurnInput
import org.json.JSONArray
import org.json.JSONObject
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

interface ToolExecutor {
    fun execute(name: String, args: JSONObject): String
}

class WslToolExecutor(
    private val alpine: WslAlpine,
    private val hostShell: () -> HostShell,
) : ToolExecutor {
    override fun execute(name: String, args: JSONObject): String = when (name) {
        "shell_run" -> hostShell().run(args.getString("command"))
        "sandbox_run" -> ContainerRegistry.runOnce("wsl:${WslAlpine.DEFAULT_DISTRO}", args.getString("command"))
        "sandbox_status" -> alpine.status()
        "container_list" -> ContainerRegistry.containers().joinToString("\n") {
            "${ContainerRegistry.key(it)}\t${if (it.running) "running" else "stopped"}"
        }.ifBlank { "(未发现容器运行时)" }
        "container_exec" -> ContainerRegistry.runOnce(
            args.getString("container"),
            args.getString("command"),
            args.optBoolean("stopAfter", true),
        )
        "container_start" -> ContainerRuntimeAction(args.getString("container"), true)
        "container_stop" -> ContainerRuntimeAction(args.getString("container"), false)
        "web_search" -> WebSearch.search(args.getString("query"))
        "web_fetch" -> WebSearch.fetch(args.getString("url"))
        "notify_user" -> notify(args.optString("title", "Kami"), args.getString("text"))
        else -> "未知工具：$name"
    }

    private fun notify(title: String, text: String): String {
        if (!SystemTray.isSupported()) return "系统托盘不可用：$title — $text"
        val tray = SystemTray.getSystemTray()
        tray.add(TrayIcon(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), "$title: $text"))
        return "已通知：$title"
    }
}

private fun ContainerRuntimeAction(key: String, start: Boolean): String {
    val i = key.indexOf(':')
    if (i <= 0 || i == key.lastIndex) return "容器格式应为 runtime:name：$key"
    val runtime = ContainerRegistry.runtime(key.substring(0, i))
        ?: return "未知运行时：${key.substring(0, i)}"
    val name = key.substring(i + 1)
    return if (start) runtime.start(name) else runtime.stop(name)
}

class Agent(
    private val settings: PcSettings,
    private val tools: ToolExecutor,
    private val transport: (JSONObject) -> JSONObject = { body -> httpPost(settings, body) },
) {
    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    fun turn(history: JSONArray, userText: String, onEvent: (String) -> Unit): String {
        cancelled = false
        val config = object : AgentConfig {
            override fun model() = settings.model
            override fun systemContent(): Any = settings.system
            override fun schemas(disabled: Set<String>): JSONArray = TOOL_SCHEMAS
            override fun disabledTools(): Set<String> = emptySet()
            override fun post(body: JSONObject): JSONObject = transport(body)
            override fun executeTool(name: String, args: JSONObject): String = tools.execute(name, args)
            override fun isActive(): Boolean = !cancelled
            override fun emptyReply(): String = "（空回复）"
            override val maxToolSteps: Int = 50
            override val maxHistoryMessages: Int = 60
        }
        return AgentEngine(config).turn(history, TurnInput(userText), onEvent).text
    }

    companion object {
        private val TOOL_SCHEMAS = JSONArray(
            """
            [
              {"type":"function","function":{"name":"shell_run","description":"在 Windows 本地 shell 执行命令（等价手机端 adb/Shizuku shell）；支持 ; && 管道","parameters":{"type":"object","properties":{"command":{"type":"string","description":"要执行的 cmd 命令"}},"required":["command"]}}},
              {"type":"function","function":{"name":"sandbox_run","description":"在内置 Alpine Linux 的 WSL 发行版中执行命令；可 apk add 安装软件包","parameters":{"type":"object","properties":{"command":{"type":"string","description":"要执行的 sh 命令"}},"required":["command"]}}},
              {"type":"function","function":{"name":"sandbox_status","description":"查看 Alpine WSL 沙箱状态","parameters":{"type":"object","properties":{}}}},
              {"type":"function","function":{"name":"container_list","description":"列出本机全部可用容器运行时与容器（WSL/Docker/Podman/nerdctl），返回 runtime:name 与运行状态","parameters":{"type":"object","properties":{}}}},
              {"type":"function","function":{"name":"container_exec","description":"在指定容器中执行命令；容器停止时自动启动，默认执行后按需停止","parameters":{"type":"object","properties":{"container":{"type":"string","description":"runtime:name，例如 wsl:KamiConsoleAlpine"},"command":{"type":"string"},"stopAfter":{"type":"boolean","description":"执行后是否停止，默认 true"}},"required":["container","command"]}}},
              {"type":"function","function":{"name":"container_start","description":"启动指定容器","parameters":{"type":"object","properties":{"container":{"type":"string"}},"required":["container"]}}},
              {"type":"function","function":{"name":"container_stop","description":"停止指定容器","parameters":{"type":"object","properties":{"container":{"type":"string"}},"required":["container"]}}},
              {"type":"function","function":{"name":"web_search","description":"联网搜索（Bing，DuckDuckGo 兜底）","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}},
              {"type":"function","function":{"name":"web_fetch","description":"抓取网页正文","parameters":{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}}},
              {"type":"function","function":{"name":"notify_user","description":"发系统托盘通知","parameters":{"type":"object","properties":{"title":{"type":"string"},"text":{"type":"string"}},"required":["text"]}}}
            ]
            """.trimIndent(),
        )

        private fun httpPost(settings: PcSettings, body: JSONObject): JSONObject {
            require(settings.base.startsWith("http")) { "端点未配置" }
            val client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build()
            val request = HttpRequest.newBuilder(URI(settings.base.trimEnd('/') + "/chat/completions"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer ${settings.key}")
                .timeout(Duration.ofSeconds(180))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() !in 200..299) {
                throw IOException("HTTP ${response.statusCode()}：${response.body().take(200)}")
            }
            val payload = try {
                JSONObject(response.body())
            } catch (t: Throwable) {
                throw IOException("模型返回非 JSON：${response.body().take(150)}")
            }
            if (!payload.has("choices")) {
                throw IOException("模型未返回结果：${payload.optString("message").ifBlank { response.body().take(150) }}")
            }
            return payload
        }
    }
}
