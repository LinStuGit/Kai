package com.kami.pc

import com.kami.app.core.UiConfigCore
import java.awt.Color
import javax.swing.UIManager

object PcTheme {
    @Volatile var dark = true
    @Volatile var background = Color.decode("#101418")
    @Volatile var surface = Color.decode("#181E24")
    @Volatile var variant = Color.decode("#242B33")
    @Volatile var primary = Color.decode("#9BD1FF")
    @Volatile var onPrimary = Color.decode("#101418")
    @Volatile var foreground = Color.decode("#D5E0EA")
    @Volatile var secondary = Color.decode("#8A97A3")
    @Volatile var danger = Color.decode("#FFB4A9")

    fun apply(config: UiConfigCore.Config) {
        dark = when (config.darkTheme) {
            "dark" -> true
            "light" -> false
            else -> true
        }
        val bg = if (dark) "#101418" else "#F7F9FB"
        val sf = if (dark) "#181E24" else "#FFFFFF"
        val va = if (dark) "#242B33" else "#E9EEF3"
        val pr = if (dark) "#9BD1FF" else "#2E6DE6"
        val fg = if (dark) "#D5E0EA" else "#101418"
        theme = config.theme
        background = pick(theme?.background, bg)
        surface = pick(theme?.surface, sf)
        variant = pick(theme?.surfaceVariant, va)
        primary = pick(theme?.primary, pr)
        onPrimary = pick(theme?.onPrimary, if (dark) bg else "#FFFFFF")
        foreground = pick(theme?.onSurface, fg)

        UIManager.put("Panel.background", background)
        UIManager.put("OptionPane.background", background)
        UIManager.put("Button.background", variant)
        UIManager.put("Button.foreground", foreground)
        UIManager.put("TextField.background", variant)
        UIManager.put("TextField.foreground", foreground)
        UIManager.put("TextArea.background", background)
        UIManager.put("TextArea.foreground", foreground)
        UIManager.put("ComboBox.background", variant)
        UIManager.put("ComboBox.foreground", foreground)
        UIManager.put("TabbedPane.background", background)
        UIManager.put("TabbedPane.foreground", foreground)
        UIManager.put("Label.foreground", foreground)
    }

    private var theme: UiConfigCore.Theme? = null

    private fun pick(value: String?, fallback: String): Color {
        val hex = value?.trim()?.trimStart('#')
        if (hex?.length != 6) return Color.decode(fallback)
        return runCatching { Color.decode("#$hex") }.getOrDefault(Color.decode(fallback))
    }
}
