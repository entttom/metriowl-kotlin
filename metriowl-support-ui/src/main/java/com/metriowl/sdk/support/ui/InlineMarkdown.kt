package com.metriowl.sdk.support.ui

/**
 * The small subset of Markdown that announcements use: `**bold**`, `*italic*` / `_italic_`, `` `code` `` and
 * `[label](https://link)`. Everything else stays plain text. Kept free of Android classes so that it is easy to test.
 */
object InlineMarkdown {
    enum class Style { Plain, Bold, Italic, Code, Link }

    data class Span(val text: String, val style: Style = Style.Plain, val url: String? = null)

    fun parse(source: String): List<Span> {
        val spans = ArrayList<Span>()
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) {
                spans.add(Span(plain.toString()))
                plain.setLength(0)
            }
        }
        var i = 0
        while (i < source.length) {
            val c = source[i]
            when {
                source.startsWith("**", i) -> {
                    val end = source.indexOf("**", i + 2)
                    if (end > i + 2) { flush(); spans.add(Span(source.substring(i + 2, end), Style.Bold)); i = end + 2 } else { plain.append(c); i++ }
                }
                c == '`' -> {
                    val end = source.indexOf('`', i + 1)
                    if (end > i + 1) { flush(); spans.add(Span(source.substring(i + 1, end), Style.Code)); i = end + 1 } else { plain.append(c); i++ }
                }
                (c == '*' || c == '_') && wordStart(source, i) -> {
                    val end = source.indexOf(c, i + 1)
                    if (end > i + 1 && source[i + 1] != ' ') { flush(); spans.add(Span(source.substring(i + 1, end), Style.Italic)); i = end + 1 } else { plain.append(c); i++ }
                }
                c == '[' -> {
                    val close = source.indexOf(']', i + 1)
                    val link = if (close > i && source.startsWith("(", close + 1)) source.indexOf(')', close + 2) else -1
                    val url = if (link > 0) source.substring(close + 2, link) else null
                    if (url != null && isSafeUrl(url)) {
                        flush(); spans.add(Span(source.substring(i + 1, close), Style.Link, url)); i = link + 1
                    } else { plain.append(c); i++ }
                }
                else -> { plain.append(c); i++ }
            }
        }
        flush()
        return spans
    }

    /** Only web links are followed. */
    fun isSafeUrl(url: String): Boolean = url.startsWith("https://") || url.startsWith("http://")

    private fun wordStart(source: String, index: Int): Boolean = index == 0 || !source[index - 1].isLetterOrDigit()
}
