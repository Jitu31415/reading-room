package app.readingroom.util

import org.jsoup.parser.Parser

/**
 * Journals put HTML in their feed titles ("CO<sub>2</sub>", "<em>k</em>", symbols as <img alt="...">).
 * Lists show titles as plain text, so this turns the formatting into text: "CO₂", "k".
 *
 * Only known formatting tags are touched, and only in matching pairs, so a title such as
 * "Why Vec<T> is slow" or "a < b" is left alone.
 */
object TitleText {
    private const val NAMES = "em|i|b|strong|u|small|span|a|p|div|font|tt|code|sc|scp|italic|bold|" +
        "inline-formula|tex-math|(?:mml:)?(?:math|mrow|mi|mn|mo|mtext|mstyle|semantics)"
    private val PAIR = Regex("<($NAMES)(?:\\s[^<>]*)?>(.*?)</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SCRIPT = Regex("<(sub|sup)(?:\\s[^<>]*)?>(.*?)</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG = Regex("<img\\s[^<>]*>", RegexOption.IGNORE_CASE)
    private val ALT = Regex("\\balt\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val SPACE = Regex("\\s+")

    private const val PLAIN = "0123456789+-−=()"
    private const val SUB = "₀₁₂₃₄₅₆₇₈₉₊₋₋₌₍₎"
    private const val SUP = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁻⁼⁽⁾"

    fun clean(raw: String): String {
        if ('<' !in raw && '&' !in raw) return raw.replace(SPACE, " ").trim()
        // Unescaping first turns "&lt;sub&gt;" (escaped twice in the feed) into a tag we recognise.
        var s = Parser.unescapeEntities(raw, false)
        s = s.replace(BREAK, " ").replace(IMG) { m ->
            ALT.find(m.value)?.let { a -> a.groupValues[1].ifEmpty { a.groupValues[2] } }.orEmpty()
        }
        // Tags can be nested ("<em>k<sub>s</sub></em>"): repeat until nothing changes.
        repeat(MAX_DEPTH) {
            val next = s.replace(PAIR) { it.groupValues[2] }
                .replace(SCRIPT) { script(it.groupValues[2], it.groupValues[1].equals("sub", ignoreCase = true)) }
            if (next == s) return s.replace(SPACE, " ").trim()
            s = next
        }
        return s.replace(SPACE, " ").trim()
    }

    /** Real sub/superscript characters when every character has one; plain text otherwise. */
    private fun script(text: String, sub: Boolean): String {
        val t = text.trim()
        val to = if (sub) SUB else SUP
        return if (t.isNotEmpty() && t.all { it in PLAIN }) t.map { to[PLAIN.indexOf(it)] }.joinToString("") else text
    }

    private const val MAX_DEPTH = 8
}
