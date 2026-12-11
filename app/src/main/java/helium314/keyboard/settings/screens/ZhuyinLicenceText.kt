// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

/**
 * Joins the hard-wrapped lines of each paragraph in [text], for display only.
 * The licence files themselves stay unchanged.
 *
 * Only an ordinary prose line is joined to the previous one. Blank lines, list
 * items, headings, rules, labels, URLs and centred lines keep their own lines,
 * so the text's structure survives the reflow. C comment blocks lose their
 * opening, closing and leading-star markers and are joined like the rest of
 * the text, so the libtabe licence reads as paragraphs rather than one line
 * per line.
 */
fun reflowLicenceText(text: String): String {
    val reflowed = mutableListOf<String>()
    var open: LineKind? = null
    var openIndent = 0

    fun append(line: String) {
        val kind = kindOf(line)
        if (kind == LineKind.Blank) {
            reflowed += line
            open = null
            return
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

    val lines = text.split('\n')
    var index = 0
    while (index < lines.size) {
        val block = commentBlockAt(lines, index)
        if (block == null) {
            append(lines[index])
            index++
        } else {
            // The comment's markers are not text: drop them, but keep the
            // content from running into the paragraphs on either side.
            open = null
            block.content.forEach(::append)
            open = null
            index = block.end + 1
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

// A C comment block whose delimiters sit alone on their lines, with every body
// line starting with `*` as in the libtabe licence. Anything less regular is
// left as it is, so a block the parser misreads keeps its own lines.
private class CommentBlock(val end: Int, val content: List<String>)

private val COMMENT_OPEN = Regex("""^/\*+$""")
private val COMMENT_CLOSE = Regex("""^\*+/$""")

private fun commentBlockAt(lines: List<String>, start: Int): CommentBlock? {
    if (!COMMENT_OPEN.matches(lines[start].trim())) return null
    var end = start + 1
    while (end < lines.size && !COMMENT_CLOSE.matches(lines[end].trim())) {
        if (!isCommentBodyLine(lines[end])) return null
        end++
    }
    if (end >= lines.size) return null
    return CommentBlock(end, lines.subList(start + 1, end).map(::stripCommentMark))
}

private fun isCommentBodyLine(line: String): Boolean {
    val trimmed = line.trimStart()
    return trimmed.isEmpty() || (trimmed.startsWith("*") && !trimmed.startsWith("*/"))
}

private fun stripCommentMark(line: String): String {
    if (line.isBlank()) return ""
    val afterStar = line.substring(line.indexOf('*') + 1)
    return if (afterStar.startsWith(" ")) afterStar.substring(1) else afterStar
}
