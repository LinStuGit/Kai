package com.kami.pc

import com.kami.app.core.UiConfigCore
import org.json.JSONArray
import org.json.JSONObject
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.net.URI
import java.util.UUID
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.SwingWorker

fun main() {
    val rawUi = Store.uiConfigRaw()
    PcTheme.apply(UiConfigCore.parse(rawUi))
    SwingUtilities.invokeLater { PcWindow(rawUi) }
}

private class PcWindow(private var uiRaw: String) : JFrame("Kami Console PC") {
    private val alpine = WslAlpine()
    private val hostShell by lazy { shellCreated = true; HostShell() }
    private var shellCreated = false
    private var settings = Store.loadSettings()
    private var sessions = Store.loadSessions()
    private var activeId: String? = null
    private var uiConfig = UiConfigCore.parse(uiRaw)
    private var currentAgent: Agent? = null

    private val header = JPanel(BorderLayout(8, 0))
    private val tabs = JTabbedPane()
    private val transcript = JTextArea()
    private val chatInput = JTextField()
    private val sessionCombo = JComboBox<String>()
    private val terminalArea = JTextArea()
    private val commandInput = JTextField()
    private val shellButton = JToggleButton("Shell", true)
    private val containerButton = JToggleButton("容器")
    private val containerCombo = JComboBox<String>()
    private var terminalMode = "shell"
    private val statusLabel = JLabel("Alpine: 按需检查")
    private val sendButton = JButton("发送")
    private val stopButton = JButton("■ 终止")
    private val runButton = JButton("执行")

    init {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        setSize(920, 760)
        setLocationRelativeTo(null)
        layout = BorderLayout(8, 8)

        header.add(JLabel("Kami"), BorderLayout.WEST)
        header.add(statusLabel, BorderLayout.CENTER)
        header.add(JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
            add(JButton("终端").apply { addActionListener { tabs.selectedIndex = 4 } })
            add(JButton("归档").apply { addActionListener { openArchive() } })
            add(JButton("设置").apply { addActionListener { openSettings() } })
        }, BorderLayout.EAST)
        add(header, BorderLayout.NORTH)

        tabs.addTab("课表", infoPanel("课程表", "PC 版课程表数据沿用 ~/.kami-pc 配置。"))
        tabs.addTab("负一屏", widgetPanel(uiConfig.home))
        tabs.addTab("对话", chatPanel())
        tabs.addTab("应用", infoPanel("应用", "本机容器运行时：WSL / Docker / Podman / nerdctl（按需发现）"))
        tabs.addTab("终端", terminalPanel())
        uiConfig.pages.forEach { tabs.addTab(it.title, widgetPanel(it.widgets)) }
        tabs.selectedIndex = 2
        add(tabs, BorderLayout.CENTER)

        addWindowListener(object : WindowAdapter() {
            override fun windowClosed(e: WindowEvent?) {
                if (shellCreated) hostShell.killAll()
                Store.saveHistory(activeSession().optJSONArray("history") ?: JSONArray())
                Store.saveSessions(sessions)
            }
        })
        refreshSessions()
        isVisible = true
    }

    private fun chatPanel(): JPanel {
        transcript.isEditable = false
        transcript.lineWrap = true
        transcript.font = Font(Font.MONOSPACED, Font.PLAIN, 13)
        sessionCombo.addActionListener {
            val i = sessionCombo.selectedIndex
            if (i in 0 until sessions.length()) {
                activeId = sessions.getJSONObject(i).optString("id")
                renderHistory()
            }
        }
        val sessionBar = JPanel(FlowLayout(FlowLayout.LEFT, 6, 2)).apply {
            add(sessionCombo)
            add(JButton("+").apply { addActionListener { newSession() } })
            add(JButton("归档").apply { addActionListener { archiveActive() } })
        }
        val composer = JPanel(BorderLayout(4, 0)).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
                add(JButton("附件").apply { addActionListener { attachFile() } })
                add(stopButton)
            }, BorderLayout.WEST)
            add(chatInput, BorderLayout.CENTER)
            add(sendButton, BorderLayout.EAST)
        }
        sendButton.addActionListener { send() }
        stopButton.addActionListener { currentAgent?.cancel() }
        return JPanel(BorderLayout(4, 4)).apply {
            add(sessionBar, BorderLayout.NORTH)
            add(JScrollPane(transcript), BorderLayout.CENTER)
            add(composer, BorderLayout.SOUTH)
        }
    }

    private fun terminalPanel(): JPanel {
        terminalArea.isEditable = false
        terminalArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        val modePanel = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            add(shellButton)
            add(containerButton)
            add(containerCombo)
            add(JButton("刷新容器").apply { addActionListener { ensureContainers(true) } })
        }
        ButtonGroup().apply { add(shellButton); add(containerButton) }
        shellButton.addActionListener { terminalMode = "shell" }
        containerButton.addActionListener { terminalMode = "container"; ensureContainers(false) }
        runButton.addActionListener { runCommand() }
        appendTerminal("Shell = 本地终端（对应手机 adb/Shizuku）；容器 = WSL/Docker/Podman 按需启停。\n")
        return JPanel(BorderLayout(4, 4)).apply {
            add(modePanel, BorderLayout.NORTH)
            add(JScrollPane(terminalArea), BorderLayout.CENTER)
            add(JPanel(BorderLayout(4, 0)).apply {
                add(commandInput, BorderLayout.CENTER)
                add(runButton, BorderLayout.EAST)
            }, BorderLayout.SOUTH)
        }
    }

    private fun infoPanel(title: String, text: String): JPanel = JPanel(BorderLayout()).apply {
        add(JLabel(title), BorderLayout.NORTH)
        add(JTextArea(text).apply { isEditable = false; lineWrap = true }, BorderLayout.CENTER)
    }

    private fun widgetPanel(widgets: List<UiConfigCore.Widget>): JPanel = JPanel().apply {
        layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.Y_AXIS)
        widgets.forEach { w ->
            when (w.type) {
                "header" -> add(JLabel(w.text))
                "link" -> add(JButton(w.text).apply {
                    addActionListener {
                        runCatching { Desktop.getDesktop().browse(URI(w.url)) }
                            .onFailure { JOptionPane.showMessageDialog(this@PcWindow, "打开失败：${it.message}") }
                    }
                })
                "button" -> add(JButton(w.text).apply {
                    addActionListener {
                        if (w.target == "settings") openSettings()
                        else JOptionPane.showMessageDialog(this@PcWindow, w.toast.ifBlank { w.target })
                    }
                })
                else -> add(JLabel(w.text))
            }
        }
    }

    private fun activeSession(): JSONObject {
        if (sessions.length() == 0) sessions.put(newSession("新会话"))
        for (i in 0 until sessions.length()) {
            val s = sessions.getJSONObject(i)
            if (s.optString("id") == activeId && !s.optBoolean("archived")) return s
        }
        val first = sessions.getJSONObject(0)
        activeId = first.optString("id")
        return first
    }

    private fun newSession(title: String = "新会话"): JSONObject {
        val s = JSONObject()
            .put("id", UUID.randomUUID().toString().take(8))
            .put("title", title)
            .put("history", Store.loadHistory())
            .put("archived", false)
        sessions.put(s)
        activeId = s.optString("id")
        Store.saveSessions(sessions)
        refreshSessions()
        renderHistory()
        return s
    }

    private fun refreshSessions() {
        sessionCombo.removeAllItems()
        for (i in 0 until sessions.length()) {
            val s = sessions.getJSONObject(i)
            if (!s.optBoolean("archived")) sessionCombo.addItem(s.optString("title"))
        }
    }

    private fun archiveActive() {
        val s = activeSession()
        s.put("archived", true)
        Store.saveSessions(sessions)
        newSession()
    }

    private fun send() {
        val text = chatInput.text.trim()
        if (text.isEmpty() || !sendButton.isEnabled) return
        chatInput.text = ""
        appendTranscript("你：$text\n")
        val session = activeSession()
        val history = session.optJSONArray("history") ?: JSONArray().also { session.put("history", it) }
        val agent = Agent(settings, WslToolExecutor(alpine) { hostShell })
        currentAgent = agent
        sendButton.isEnabled = false
        object : SwingWorker<String, String>() {
            override fun doInBackground(): String =
                agent.turn(history, text) { publish("工具：$it\n") }

            override fun process(chunks: MutableList<String>?) {
                chunks?.forEach(::appendTranscript)
            }

            override fun done() {
                try {
                    appendTranscript("Kami：${get()}\n")
                } catch (t: Exception) {
                    appendTranscript("错误：${t.message}\n")
                }
                if (session.optString("title") == "新会话") {
                    session.put("title", text.replace(Regex("\\s+"), " ").take(14))
                }
                Store.saveSessions(sessions)
                refreshSessions()
                renderHistory()
                sendButton.isEnabled = true
                chatInput.requestFocus()
            }
        }.execute()
    }

    private fun renderHistory() {
        val history = activeSession().optJSONArray("history") ?: return
        transcript.text = ""
        for (i in 0 until history.length()) {
            val m = history.optJSONObject(i) ?: continue
            when (m.optString("role")) {
                "user" -> appendTranscript("你：${m.optString("content")}\n")
                "assistant" -> if (!m.optString("content").isBlank()) {
                    appendTranscript("Kami：${m.optString("content")}\n")
                }
                "tool" -> appendTranscript("  ▸ ${m.optString("content").take(160)}\n")
            }
        }
    }

    private fun attachFile() {
        val chooser = JFileChooser()
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            val file = chooser.selectedFile
            val body = runCatching { file.readText(Charsets.UTF_8).take(4000) }
                .getOrDefault("(二进制附件，仅记录路径)")
            chatInput.text = chatInput.text + "\n[附件 ${file.name}]\n$body"
        }
    }

    private fun ensureContainers(force: Boolean) {
        if (!force && containerCombo.itemCount > 1) return
        containerCombo.removeAllItems()
        containerCombo.addItem("(选择容器)")
        ContainerRegistry.containers().forEach { containerCombo.addItem(ContainerRegistry.key(it)) }
    }

    private fun runCommand() {
        val command = commandInput.text.trim()
        if (command.isEmpty() || !runButton.isEnabled) return
        if (terminalMode == "container") ensureContainers(false)
        val container = containerCombo.selectedItem as? String
        commandInput.text = ""
        appendTerminal("> [$terminalMode${if (terminalMode == "container") ":$container" else ""}] $command\n")
        runButton.isEnabled = false
        object : SwingWorker<String, Void>() {
            override fun doInBackground(): String = if (terminalMode == "shell") {
                hostShell.run(command)
            } else {
                if (container.isNullOrBlank() || container.startsWith("(")) {
                    "请先选择容器（WSL / Docker / Podman）"
                } else {
                    ContainerRegistry.runOnce(container, command)
                }
            }

            override fun done() {
                try {
                    appendTerminal("${get()}\n")
                } catch (t: Exception) {
                    appendTerminal("错误：${t.message}\n")
                }
                runButton.isEnabled = true
                commandInput.requestFocus()
            }
        }.execute()
    }

    private fun openSettings() {
        val dialog = JDialog(this, "设置", true)
        dialog.setSize(620, 520)
        val tabs = JTabbedPane()
        tabs.addTab("Agent", agentSettings())
        tabs.addTab("系统提示词", promptSettings())
        tabs.addTab("沙箱", sandboxSettings())
        tabs.addTab("界面", uiSettings(dialog))
        tabs.addTab("记忆", memorySettings())
        dialog.add(tabs)
        dialog.setLocationRelativeTo(this)
        dialog.isVisible = true
    }

    private fun agentSettings(): JPanel {
        val base = JTextField(settings.base)
        val model = JTextField(settings.model)
        val key = JPasswordField(settings.key)
        return JPanel(java.awt.GridLayout(0, 2, 6, 6)).apply {
            val save = JButton("保存")
            save.addActionListener {
                settings = PcSettings(base.text.trim(), model.text.trim(), String(key.password).trim(), settings.system)
                Store.saveSettings(settings)
                JOptionPane.showMessageDialog(this, "已保存")
            }
            add(JLabel("端点")); add(base)
            add(JLabel("模型")); add(model)
            add(JLabel("API Key")); add(key)
            add(JLabel(""))
            add(save)
        }
    }

    private fun promptSettings(): JPanel {
        val text = JTextArea(settings.system, 12, 40).apply { lineWrap = true }
        return JPanel(BorderLayout(4, 4)).apply {
            add(JScrollPane(text), BorderLayout.CENTER)
            add(JButton("保存").apply {
                addActionListener {
                    settings = settings.copy(system = text.text.trim().ifBlank { PcSettings.DEFAULT_SYSTEM })
                    Store.saveSettings(settings)
                }
            }, BorderLayout.SOUTH)
        }
    }

    private fun sandboxSettings(): JPanel {
        val status = JTextArea(runCatching { alpine.status() }.getOrDefault("未检查"), 4, 30)
        val pkg = JTextField("curl")
        return JPanel(BorderLayout(4, 4)).apply {
            add(status, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(JButton("初始化 Alpine").apply {
                    addActionListener {
                        status.text = alpine.setup()
                        statusLabel.text = alpine.status()
                    }
                })
                add(pkg)
                add(JButton("apk add").apply {
                    addActionListener {
                        status.text = alpine.run("apk add --no-cache ${pkg.text.trim()}")
                    }
                })
            }, BorderLayout.SOUTH)
        }
    }

    private fun uiSettings(dialog: JDialog): JPanel {
        val text = JTextArea(uiRaw, 14, 40)
        return JPanel(BorderLayout(4, 4)).apply {
            add(JScrollPane(text), BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(JButton("深色").apply { addActionListener { saveUi(forceDark = "dark", text = text.text, dialog = dialog) } })
                add(JButton("浅色").apply { addActionListener { saveUi(forceDark = "light", text = text.text, dialog = dialog) } })
                add(JButton("保存").apply { addActionListener { saveUi(forceDark = "", text = text.text, dialog = dialog) } })
            }, BorderLayout.SOUTH)
        }
    }

    private fun saveUi(forceDark: String, text: String, dialog: JDialog) {
        val root = try {
            org.json.JSONObject(text)
        } catch (t: Throwable) {
            JOptionPane.showMessageDialog(this, "JSON 无效：${t.message}")
            return
        }
        if (forceDark.isNotBlank()) root.put("darkTheme", forceDark)
        val saved = root.toString(2)
        runCatching { UiConfigCore.parse(saved) }.onFailure {
            JOptionPane.showMessageDialog(this, "配置无效：${it.message}")
            return
        }
        uiRaw = saved
        Store.saveUiConfig(saved)
        uiConfig = UiConfigCore.parse(saved)
        PcTheme.apply(uiConfig)
        dialog.dispose()
        JOptionPane.showMessageDialog(this, "界面配置已保存，重启后完全生效")
    }

    private fun memorySettings(): JPanel {
        val file = File(System.getProperty("user.home"), ".kami-pc/memory.json")
        val text = JTextArea(if (file.exists()) file.readText(Charsets.UTF_8) else "[]", 12, 40)
        val input = JTextField("要记住的事实")
        return JPanel(BorderLayout(4, 4)).apply {
            add(JScrollPane(text), BorderLayout.CENTER)
            add(JPanel(BorderLayout(4, 0)).apply {
                add(input, BorderLayout.CENTER)
                add(JButton("添加").apply {
                    addActionListener {
                        val arr = runCatching { JSONArray(text.text) }.getOrDefault(JSONArray())
                        arr.put(input.text.trim())
                        file.parentFile.mkdirs()
                        file.writeText(arr.toString(2), Charsets.UTF_8)
                        text.text = arr.toString(2)
                    }
                }, BorderLayout.EAST)
            }, BorderLayout.SOUTH)
        }
    }

    private fun openArchive() {
        val archived = JSONArray()
        for (i in 0 until sessions.length()) {
            val s = sessions.getJSONObject(i)
            if (s.optBoolean("archived")) archived.put(s)
        }
        if (archived.length() == 0) {
            JOptionPane.showMessageDialog(this, "归档为空")
            return
        }
        val labels = (0 until archived.length()).map { archived.getJSONObject(it).optString("title") }.toTypedArray()
        val picked = JOptionPane.showInputDialog(this, "选择归档会话", "归档", JOptionPane.PLAIN_MESSAGE, null, labels, labels[0]) as? String
        val index = labels.indexOf(picked)
        if (index >= 0) {
            val s = archived.getJSONObject(index)
            s.put("archived", false)
            activeId = s.optString("id")
            Store.saveSessions(sessions)
            refreshSessions()
            renderHistory()
        }
    }

    private fun appendTranscript(value: String) = appendCapped(transcript, value)

    private fun appendTerminal(value: String) = appendCapped(terminalArea, value)

    private fun appendCapped(area: JTextArea, value: String) {
        area.append(value)
        if (area.document.length > BUFFER_CAP) {
            area.document.remove(0, area.document.length - BUFFER_CAP)
        }
        area.caretPosition = area.document.length
    }

    companion object {
        private const val BUFFER_CAP = 40_000
    }
}
