package com.kami.app.core

import org.json.JSONArray
import org.json.JSONObject

object UiConfigCore {
    data class Widget(
        val type: String,
        val text: String = "",
        val url: String = "",
        val target: String = "",
        val toast: String = "",
        val key: String = "",
        val default: Boolean = false,
    )

    data class Page(
        val id: String,
        val title: String,
        val widgets: List<Widget>,
    )

    data class Theme(
        val primary: String = "",
        val onPrimary: String = "",
        val background: String = "",
        val onBackground: String = "",
        val surface: String = "",
        val onSurface: String = "",
        val surfaceVariant: String = "",
    )

    data class Config(
        val theme: Theme? = null,
        val darkTheme: String = "",
        val home: List<Widget> = emptyList(),
        val hidden: List<String> = emptyList(),
        val pages: List<Page> = emptyList(),
    )

    const val DEFAULT_SAMPLE =
        "{\n" +
            "  \"theme\": {\"primary\":\"\",\"onPrimary\":\"\",\"background\":\"\",\"onBackground\":\"\",\"surface\":\"\",\"onSurface\":\"\",\"surfaceVariant\":\"\"},\n" +
            "  \"darkTheme\": \"\",\n" +
            "  \"home\": [],\n" +
            "  \"hidden\": [],\n" +
            "  \"pages\": []\n" +
            "}"

    fun parse(text: String): Config {
        val root = JSONObject(text)
        val theme = root.optJSONObject("theme")?.let {
            Theme(
                primary = it.optString("primary"),
                onPrimary = it.optString("onPrimary"),
                background = it.optString("background"),
                onBackground = it.optString("onBackground"),
                surface = it.optString("surface"),
                onSurface = it.optString("onSurface"),
                surfaceVariant = it.optString("surfaceVariant"),
            )
        }
        fun widgets(arr: JSONArray?): List<Widget> = arr?.let { wa ->
            (0 until wa.length()).map { j ->
                val w = wa.getJSONObject(j)
                Widget(
                    type = w.optString("type", "text"),
                    text = w.optString("text"),
                    url = w.optString("url"),
                    target = w.optString("target"),
                    toast = w.optString("toast"),
                    key = w.optString("key"),
                    default = w.optBoolean("default", false),
                )
            }
        } ?: emptyList()
        val home = widgets(root.optJSONArray("home"))
        val hidden = root.optJSONArray("hidden")?.let { ha ->
            (0 until ha.length()).map { ha.optString(it) }.filter { it.isNotBlank() }
        } ?: emptyList()
        val pages = root.optJSONArray("pages")?.let { arr ->
            (0 until arr.length()).map { i ->
                val p = arr.getJSONObject(i)
                Page(
                    id = p.optString("id").ifBlank { "p$i" },
                    title = p.optString("title").ifBlank { "自定义页" },
                    widgets = widgets(p.optJSONArray("widgets")),
                )
            }
        } ?: emptyList()
        return Config(
            theme,
            root.optString("darkTheme").let { if (it == "dark" || it == "light") it else "" },
            home,
            hidden,
            pages,
        )
    }
}
