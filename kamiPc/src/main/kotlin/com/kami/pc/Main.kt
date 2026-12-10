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
import javax.swing.BorderFactory
import javax.swing.ButtonGroup
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.JToggleButton
import javax.swing.ListSelectionModel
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
    private var currentAgent: Agent? = null

    private val chatView = ChatView()
    private val chatInput = JTextField()
    private val sendButton = JButton("发送")
    private val stopButton = JButton("■ 终止")
    private val sessionModel = DefaultListModel<String>()
    private val sessionList = JList(sessionModel)

    private val terminalArea = JTextArea()
    private val commandInput = JTextField()
    private val shellButton = JToggleButton("Shell", true)
    private val containerButton = JToggleButton("容器")
    private val containerCombo = JComboBox<String>()
    private var terminalMode = "shell"
    private val statusLabel = JLabel("Alpine: 按需检查")

    init {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        setSize(1180, 760)
        setLocationRelativeTo(null)
        layout = BorderLayout(10, 10)
        rootPane.contentPane.background = PcTheme.background

        add(topBar(), BorderLayout.NORTH)
        val center = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sidebar(), workspace())
        center.dividerLocation = 220
        val root = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, toolsPanel())
        root.resizeWeight = 0.25
        add(root, BorderLayout.CENTER)

        addWindowListener(object : WindowAdapter() {
            override fun windowClosed(e: WindowEvent?) {
                if (shellCreated) hostShell.killAll()
                Store.saveHistory(activeSession().optJSONArray("history") ?: JSONArray())
                Store.saveSessions(sessions)
            }
        })
        refreshSessions()
        renderBubbles()
        appendTerminal("Shell = 本地终端；容器 = WSL/Docker/Podman 按需启停。\n")
        isVisible = true
        root.dividerLocation = width - 360
    }

    private fun topBar(): JPanel = RoundPanel(10).apply {
        layout = BorderLayout(8, 0)
        add(JLabel("Kami Console").apply { font = Font(font.name, Font.BOLD, 16) }, BorderLayout.WEST)
        add(statusLabel, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
            add(JButton("归档").apply { addActionListener { openArchive() } })
            add(JButton("设置").apply { addActionListener { openSettings() } })
        }, BorderLayout.EAST)
    }

    private fun sidebar(): JPanel = RoundPanel().apply {
        layout = BorderLayout(6, 6)
        add(JLabel("会话"), BorderLayout.NORTH)
        sessionList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        sessionList.addListSelectionListener { e ->
            if (!e.valueIsAdjusting) {
                val i = sessionList.selectedIndex
                if (i in 0 until sessions.length()) {
                    activeId = sessions.getJSONObject(i).optString("id")
                    renderBubbles()
                }
            }
        }
        add(JScrollPane(sessionList), BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply {
            add(JButton("+ 新会话").apply { addActionListener { newSession() } })
            add(JButton("归档").apply { addActionListener { archiveActive() } })
        }, BorderLayout.SOUTH)
    }

    private fun workspace(): JPanel = RoundPanel().apply {
        layout = BorderLayout(8, 8)
        add(chatViewScroll(), BorderLayout.CENTER)
        add(composer(), BorderLayout.SOUTH)
    }

    private fun chatViewScroll(): JScrollPane {
        chatView.background = PcTheme.background
        return JScrollPane(chatView).apply {
            border = BorderFactory.createEmptyBorder()
            verticalScrollBar.unitIncrement = 24
        }
    }

    private fun composer(): JPanel = JPanel(BorderLayout(6, 0)).apply {
        add(JButton("附件").apply { addActionListener { attachFile() } }, BorderLayout.WEST)
        add(chatInput, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
            add(stopButton)
            add(sendButton)
        }, BorderLayout.EAST)
        sendButton.addActionListener { send() }
        stopButton.addActionListener { currentAgent?.cancel() }
    }

    private fun toolsPanel(): JPanel = RoundPanel().apply {
        layout = BorderLayout(6, 6)
        add(JLabel("终端 / 工具"), BorderLayout.NORTH)
        terminalArea.isEditable = false
        terminalArea.font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        val modePanel = JPanel(FlowLayout(FlowLayout.LEFT, 5, 0)).apply {
            add(shellButton)
            add(containerButton)
            add(containerCombo)
            add(JButton("↻").apply { addActionListener { ensureContainers(true) } })
        }
        ButtonGroup().apply { add(shellButton); add(containerButton) }
        shellButton.addActionListener { terminalMode = "shell" }
        containerButton.addActionListener { terminalMode = "container"; ensureContainers(false) }
        add(modePanel, BorderLayout.NORTH)
        add(JScrollPane(terminalArea), BorderLayout.CENTER)
        add(JPanel(BorderLayout(4, 0)).apply {
            add(commandInput, BorderLayout.CENTER)
            add(JButton("执行").apply { addActionListener { runCommand() } }, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
    }

    private fun activeSession(): JSONObject {
        if (sessions.length() == 0) sessions.put(newSessionObject("新会话"))
        for (i in 0 until sessions.length()) {
            val s = sessions.getJSONObject(i)
            if (s.optString("id") == activeId && !s.optBoolean("archived")) return s
        }
        val first = sessions.getJSONObject(0)
        activeId = first.optString("id")
        return first
    }

    private fun newSessionObject(title: String = "新会话"): JSONObject = JSONObject()
        .put("id", UUID.randomUUID().toString().take(8))
        .put("title", title)
        .put("history", Store.loadHistory())
        .put("archived", false)

    private fun newSession() {
        val s = newSessionObject()
        sessions.put(s)
        activeId = s.optString("id")
        Store.saveSessions(sessions)
        refreshSessions()
        renderBubbles()
    }

    private fun refreshSessions() {
        sessionModel.clear()
        for (i in 0 until sessions.length()) {
            val s = sessions.getJSONObject(i)
            if (!s.optBoolean("archived")) sessionModel.addElement(s.optString("title"))
        }
        if (sessionModel.size() > 0) sessionList.selectedIndex = 0
        activeId = sessions.getJSONObject(0).optString("id")
    }

    private fun archiveActive() {
        activeSession().put("archived", true)
        Store.saveSessions(sessions)
        newSession()
    }

    private fun renderBubbles() {
        val history = activeSession().optJSONArray("history") ?: JSONArray()
        val items = mutableListOf<ChatBubble>()
        for (i in 0 until history.length()) {
            val m = history.optJSONObject(i) ?: continue
            when (m.optString("role")) {
                "user" -> items.add(ChatBubble("user", m.optString("content")))
                "assistant" -> if (m.optString("content").isNotBlank()) {
                    items.add(ChatBubble("assistant", m.optString("content")))
                }
                "tool" -> items.add(ChatBubble("tool", "▸ ${m.optString("content").take(180)}"))
            }
        }
        if (items.isEmpty()) items.add(ChatBubble("assistant", "我是 Kami PC harness。输入任务，我会在本机 Shell 或容器中执行。"))
        chatView.setBubbles(items)
    }

    private fun send() {
        val text = chatInput.text.trim()
        if (text.isEmpty() || !sendButton.isEnabled) return
        chatInput.text = ""
        val bubbles = mutableListOf<ChatBubble>()
        activeSession().optJSONArray("history")?.let { history ->
            for (i in 0 until history.length()) {
                val m = history.optJSONObject(i) ?: continue
                if (m.optString("role") == "user") bubbles.add(ChatBubble("user", m.optString("content")))
                if (m.optString("role") == "assistant" && m.optString("content").isNotBlank()) {
                    bubbles.add(ChatBubble("assistant", m.optString("content")))
                }
            }
        }
        bubbles.add(ChatBubble("user", text))
        chatView.setBubbles(bubbles)
        val session = activeSession()
        val history = session.optJSONArray("history") ?: JSONArray().also { session.put("history", it) }
        val agent = Agent(settings, WslToolExecutor(alpine) { hostShell })
        currentAgent = agent
        sendButton.isEnabled = false
        object : SwingWorker<String, String>() {
            override fun doInBackground(): String = agent.turn(history, text) { publish(it) }

            override fun process(chunks: MutableList<String>?) {
                chunks?.forEach { bubbles.add(ChatBubble("tool", "▸ ${it.take(180)}")); chatView.setBubbles(bubbles) }
            }

            override fun done() {
                try {
                    bubbles.add(ChatBubble("assistant", get()))
                    chatView.setBubbles(bubbles)
                } catch (t: Exception) {
                    bubbles.add(ChatBubble("error", "错误：${t.message}"))
                    chatView.setBubbles(bubbles)
                }
                if (session.optString("title") == "新会话") {
                    session.put("title", text.replace(Regex("\\s+"), " ").take(14))
                }
                Store.saveSessions(sessions)
                refreshSessions()
                sendButton.isEnabled = true
                chatInput.requestFocus()
            }
        }.execute()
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
        if (command.isEmpty()) return
        if (terminalMode == "container") ensureContainers(false)
        val selected = containerCombo.selectedItem as? String
        appendTerminal("> [${if (terminalMode == "shell") "shell" else selected}] $command\n")
        commandInput.text = ""
        object : SwingWorker<String, Void>() {
            override fun doInBackground(): String = if (terminalMode == "shell") {
                hostShell.run(command)
            } else if (selected.isNullOrBlank() || selected.startsWith("(")) {
                "请先选择容器（WSL / Docker / Podman）"
            } else {
                ContainerRegistry.runOnce(selected, command)
            }

            override fun done() {
                runCatching { appendTerminal("${get()}\n") }
                    .onFailure { appendTerminal("错误：${it.message}\n") }
            }
        }.execute()
    }

    private fun openSettings() {
        val dialog = JDialog(this, "设置", true)
        dialog.setSize(620, 540)
        val tabs = JTabbedPane()
        tabs.addTab("Agent", agentSettings(dialog))
        tabs.addTab("系统提示词", promptSettings())
        tabs.addTab("沙箱", sandboxSettings())
        tabs.addTab("界面", uiSettings(dialog))
        tabs.addTab("记忆", memorySettings())
        dialog.add(tabs)
        dialog.setLocationRelativeTo(this)
        dialog.isVisible = true
    }

    private fun agentSettings(dialog: JDialog): JPanel {
        val base = JTextField(settings.base)
        val model = JTextField(settings.model)
        val key = JPasswordField(settings.key)
        return JPanel(java.awt.GridLayout(0, 2, 6, 6)).apply {
            add(JLabel("端点")); add(base)
            add(JLabel("模型")); add(model)
            add(JLabel("API Key")); add(key)
            add(JLabel(""))
            add(JButton("保存").apply {
                addActionListener {
                    settings = PcSettings(base.text.trim(), model.text.trim(), String(key.password).trim(), settings.system)
                    Store.saveSettings(settings)
                    dialog.dispose()
                }
            })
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
        return JPanel(BorderLayout(4, 4)).apply {
            add(status, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(JButton("初始化 Alpine").apply {
                    addActionListener { status.text = alpine.setup(); statusLabel.text = alpine.status() }
                })
            }, BorderLayout.SOUTH)
        }
    }

    private fun uiSettings(dialog: JDialog): JPanel {
        val text = JTextArea(uiRaw, 14, 40)
        return JPanel(BorderLayout(4, 4)).apply {
            add(JScrollPane(text), BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(JButton("深色").apply { addActionListener { saveUi("dark", text.text, dialog) } })
                add(JButton("浅色").apply { addActionListener { saveUi("light", text.text, dialog) } })
                add(JButton("保存").apply { addActionListener { saveUi("", text.text, dialog) } })
            }, BorderLayout.SOUTH)
        }
    }

    private fun saveUi(forceDark: String, text: String, dialog: JDialog) {
        val root = runCatching { JSONObject(text) }.getOrElse {
            JOptionPane.showMessageDialog(this, "JSON 无效：${it.message}")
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

    private var uiConfig = UiConfigCore.parse(uiRaw)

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
        val picked = JOptionPane.showInputDialog(
            this, "选择归档会话", "归档", JOptionPane.PLAIN_MESSAGE, null, labels, labels[0],
        ) as? String
        val index = labels.indexOf(picked)
        if (index >= 0) {
            val s = archived.getJSONObject(index)
            s.put("archived", false)
            activeId = s.optString("id")
            Store.saveSessions(sessions)
            refreshSessions()
            renderBubbles()
        }
    }

    private fun appendTerminal(value: String) {
        terminalArea.append(value)
        if (terminalArea.document.length > BUFFER_CAP) {
            terminalArea.document.remove(0, terminalArea.document.length - BUFFER_CAP)
        }
        terminalArea.caretPosition = terminalArea.document.length
    }

    companion object {
        private const val BUFFER_CAP = 40_000
    }
}
