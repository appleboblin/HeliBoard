// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

/**
 * Joins the hard-wrapped lines of each paragraph in [text], for display only.
 * The licence files themselves stay unchanged.
 *
 * Only an ordinary prose line is joined to the previous one. Blank lines, list
 * items, headings, rules, comments, labels, URLs and centred lines keep their
 * own lines, so the text's structure survives the reflow.
 */
fun reflowLicenceText(text: String): String {
    val reflowed = mutableListOf<String>()
    var open: LineKind? = null
    var openIndent = 0
    text.split('\n').forEach { line ->
        val kind = kindOf(line)
        if (kind == LineKind.Blank) {
            reflowed += line
            open = null
            return@forEach
        }
        val indent = indentOf(line)
        val joins = kind == LineKind.Prose && when (open) {
            LineKind.Prose -> indent >= openIndent
            LineKind.ListItem -> indent > openIndent
            else -> false
        }
        if (joins) {
            reflowed[reflowed.lastIndex] = reflowed.last() + " " + line.trim()
        } else {
            reflowed += line
            open = if (kind == LineKind.Prose || kind == LineKind.ListItem) kind else null
            openIndent = indent
        }
    }
    return reflowed.joinToString("\n")
}

private enum class LineKind { Blank, Prose, ListItem, Other }

// Lines that are not prose: their leading spaces are part of the layout, or
// their text is a record of its own rather than a wrapped paragraph.
private val RULE = Regex("""^[=_*\-]{3,}$""")
private val COMMENT = Regex("""^(?:/\*|\*/|\*(?:\s|$))""")
private val URL = Regex("""^(?:https?|ftp)://\S+$""")
private val LIST_ITEM = Regex("""^(?:[-+*]|\(?[0-9A-Za-z]{1,3}[.)]|\.)\s+""")
private val LABEL = Regex("""^[A-Z][A-Za-z0-9 _/&'\-]{0,40}:(?:\s|$)""")
private val EMAIL = Regex("""^\S+@\S+\.\S+""")
private const val CENTRED_INDENT = 20

private fun kindOf(line: String): LineKind {
    if (line.isBlank()) return LineKind.Blank
    val trimmed = line.trim()
    return when {
        RULE.matches(trimmed) -> LineKind.Other
        trimmed.startsWith("#") -> LineKind.Other
        COMMENT.containsMatchIn(trimmed) -> LineKind.Other
        URL.matches(trimmed) -> LineKind.Other
        LIST_ITEM.containsMatchIn(trimmed) -> LineKind.ListItem
        LABEL.containsMatchIn(trimmed) -> LineKind.Other
        indentOf(line) >= CENTRED_INDENT -> LineKind.Other
        EMAIL.containsMatchIn(trimmed) -> LineKind.Other
        else -> LineKind.Prose
    }
}

private fun indentOf(line: String): Int = line.takeWhile { it == ' ' }.length
