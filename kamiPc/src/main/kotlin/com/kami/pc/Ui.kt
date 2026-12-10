package com.kami.pc

import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JPanel

data class ChatBubble(val role: String, val text: String)

class RoundPanel(private val arc: Int = 12) : JPanel() {
    init {
        isOpaque = false
        border = BorderFactory.createEmptyBorder(12, 12, 12, 12)
        background = PcTheme.surface
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.color = background
        g2.fillRoundRect(0, 0, width - 1, height - 1, arc, arc)
        g2.color = PcTheme.variant
        g2.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
        g2.dispose()
        super.paintComponent(g)
    }
}

class ChatView : JComponent() {
    private val bubbles = mutableListOf<ChatBubble>()
    private val bodyFont: Font get() = Font(Font.SANS_SERIF, Font.PLAIN, 13)
    private val lineHeight get() = getFontMetrics(bodyFont).height + 4

    fun setBubbles(items: List<ChatBubble>) {
        bubbles.clear()
        bubbles.addAll(items.takeLast(MAX_BUBBLES))
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val w = width.coerceAtLeast(360)
        val fm = getFontMetrics(bodyFont)
        var lines = 0
        bubbles.forEach { lines += wrap(it.text, w - 100, fm).size + 1 }
        return Dimension(w, (lines * lineHeight + 16).coerceAtMost(80_000))
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.font = bodyFont
        val fm = g2.fontMetrics
        val maxWidth = (width - 100).coerceAtLeast(160)
        var y = 8
        bubbles.forEach { bubble ->
            val wrapped = wrap(bubble.text, maxWidth, fm)
            val textWidth = wrapped.maxOfOrNull { fm.stringWidth(it) } ?: 0
            val boxW = (textWidth + 28).coerceAtMost(maxWidth + 28)
            val boxH = wrapped.size * lineHeight + 16
            val x = if (bubble.role == "user") width - boxW - 16 else 16
            val bg: Color
            val fg: Color
            when (bubble.role) {
                "user" -> { bg = PcTheme.primary; fg = PcTheme.onPrimary }
                "tool" -> { bg = PcTheme.surface; fg = PcTheme.secondary }
                "error" -> { bg = PcTheme.variant; fg = PcTheme.danger }
                else -> { bg = PcTheme.variant; fg = PcTheme.foreground }
            }
            g2.color = bg
            g2.fillRoundRect(x, y, boxW, boxH, 14, 14)
            g2.color = fg
            var ty = y + lineHeight + 2
            wrapped.forEach { line ->
                g2.drawString(line, x + 14, ty)
                ty += lineHeight
            }
            y += boxH + 10
        }
        g2.dispose()
    }

    private fun wrap(text: String, maxWidth: Int, fm: java.awt.FontMetrics): List<String> {
        if (text.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        text.lineSequence().forEach { raw ->
            var line = ""
            raw.forEach { ch ->
                val next = line + ch
                if (fm.stringWidth(next) > maxWidth && line.isNotEmpty()) {
                    out.add(line)
                    line = ch.toString()
                } else {
                    line = next
                }
            }
            out.add(line)
        }
        return out
    }

    companion object {
        private const val MAX_BUBBLES = 60
    }
}
