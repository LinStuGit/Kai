package com.kami.pc

import com.kami.app.MadModel
import com.kami.app.core.UiConfigCore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PcSettings(
    val base: String = DEFAULT_BASE,
    val model: String = DEFAULT_MODEL,
    val key: String = "",
    val system: String = DEFAULT_SYSTEM,
) {
    companion object {
        const val DEFAULT_BASE = MadModel.BASE
        const val DEFAULT_MODEL = MadModel.MODEL
        const val DEFAULT_SYSTEM =
            "你是 Kami Console PC 版助手。sandbox_run 在内置 Alpine Linux 的 WSL 发行版中执行命令，" +
                "可 apk add 安装软件包；sandbox_status 查看沙箱状态。命令类任务优先放进沙箱，" +
                "不要假设能直接访问 Windows 宿主文件。回答用中文，简洁直接。"
    }
}

object Store {
    private val dir = File(System.getProperty("user.home"), ".kami-pc")
    private val settingsFile = File(dir, "settings.json")
    private val historyFile = File(dir, "history.json")
    private val sessionsFile = File(dir, "sessions.json")
    private val uiFile = File(dir, "kami_ui.json")

    fun loadSettings(): PcSettings = runCatching {
        if (!settingsFile.exists()) return PcSettings()
        val o = JSONObject(settingsFile.readText(Charsets.UTF_8))
        PcSettings(
            base = o.optString("base", PcSettings.DEFAULT_BASE),
            model = o.optString("model", PcSettings.DEFAULT_MODEL),
            key = o.optString("key", ""),
            system = o.optString("system", PcSettings.DEFAULT_SYSTEM),
        )
    }.getOrDefault(PcSettings())

    fun saveSettings(settings: PcSettings) {
        dir.mkdirs()
        settingsFile.writeText(
            JSONObject()
                .put("base", settings.base)
                .put("model", settings.model)
                .put("key", settings.key)
                .put("system", settings.system)
                .toString(2),
            Charsets.UTF_8,
        )
    }

    fun loadHistory(): JSONArray = runCatching {
        if (!historyFile.exists()) return JSONArray()
        cap(JSONArray(historyFile.readText(Charsets.UTF_8)))
    }.getOrDefault(JSONArray())

    fun saveHistory(history: JSONArray) {
        dir.mkdirs()
        historyFile.writeText(cap(history).toString(2), Charsets.UTF_8)
    }

    fun loadSessions(): JSONArray = runCatching {
        if (!sessionsFile.exists()) return JSONArray()
        JSONArray(sessionsFile.readText(Charsets.UTF_8))
    }.getOrDefault(JSONArray())

    fun saveSessions(sessions: JSONArray) {
        dir.mkdirs()
        sessionsFile.writeText(sessions.toString(2), Charsets.UTF_8)
    }

    fun uiConfigRaw(): String = if (uiFile.exists()) {
        uiFile.readText(Charsets.UTF_8)
    } else {
        UiConfigCore.DEFAULT_SAMPLE
    }

    fun saveUiConfig(text: String) {
        dir.mkdirs()
        uiFile.writeText(text, Charsets.UTF_8)
    }

    private fun cap(history: JSONArray): JSONArray {
        val from = maxOf(0, history.length() - MAX_HISTORY)
        val out = JSONArray()
        for (i in from until history.length()) out.put(history.getJSONObject(i))
        return out
    }

    private const val MAX_HISTORY = 60
}
