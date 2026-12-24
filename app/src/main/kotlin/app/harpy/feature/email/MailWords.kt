package app.harpy.feature.email

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/*
 * Turning what arrives into plain words. Everything here is from strangers, so nothing in it is run,
 * followed or fetched.
 */

/** What an email says and what came with it. */
data class MailBody(val text: String, val html: String? = null, val attachments: List<FoundFile> = emptyList())

data class FoundFile(val part: String, val name: String, val type: String, val bytes: Long)

private val BLOCKS = setOf("p", "div", "table", "tr", "ul", "ol", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "section", "article", "header", "footer", "pre", "dl", "dt", "dd", "center", "address")
private val PARAGRAPHS = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol")
private val SILENT = setOf("head", "style", "script", "title", "template", "noscript", "object", "svg")

/** A long link is nearly always for counting clicks, and would bury the words around it. */
private const val LONGEST_LINK = 100

/** The words of an HTML email, laid out in lines. Quoted emails start with "> ", as they do in plain ones. */
fun htmlToText(html: String): String = lines(Jsoup.parse(html).body()).joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim()

private fun lines(root: Element): List<String> {
    val out = StringBuilder()
    fun newLine() { if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n') }
    fun blankLine() { newLine(); if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n') }
    fun add(node: Node, depth: Int) {
        if (node is TextNode) {
            val words = node.wholeText.replace(Regex("[\\s\u200B\u200C\u200D\uFEFF\u034F\u00AD]+"), " ")
            out.append(if (out.isEmpty() || out.last().isWhitespace()) words.trimStart(' ') else words)
            return
        }
        if (node !is Element) return
        val tag = node.normalName()
        // Preview text for the inbox is hidden this way, and repeats what follows.
        if (tag in SILENT || node.attr("style").replace(" ", "").contains("display:none", ignoreCase = true)) return
        // Nesting this deep is not a letter.
        if (depth > 200) { out.append(node.text()); return }
        when (tag) {
            "br" -> out.append('\n')
            "hr" -> newLine()
            "blockquote" -> {
                blankLine()
                lines(node).dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.forEach { out.append("> ").append(it.trimEnd()).append('\n') }
                out.append('\n')
            }
            else -> {
                if (tag in PARAGRAPHS) blankLine() else if (tag in BLOCKS || tag == "li") newLine()
                if (tag == "li") out.append("• ")
                if (tag == "td" && out.isNotEmpty() && !out.last().isWhitespace()) out.append(' ')
                node.childNodes().forEach { add(it, depth + 1) }
                if (tag == "a") {
                    val link = node.attr("href").trim()
                    val shown = node.text().trim()
                    if (shown.isNotEmpty() && isWebLink(link) && link.length <= LONGEST_LINK && shown.simpleLink() != link.simpleLink()) out.append(" ($link)")
                }
                if (tag in PARAGRAPHS) blankLine() else if (tag in BLOCKS || tag == "li") newLine()
            }
        }
    }
    root.childNodes().forEach { add(it, 0) }
    return out.split('\n')
}

fun isWebLink(link: String): Boolean = link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true)

private fun String.simpleLink() = lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

/** Joins the lines that some apps, such as Apple Mail, break at 72 letters and mark with a space at the end. */
fun unwrapped(text: String, dropSpace: Boolean): String {
    val out = StringBuilder()
    var joining = false
    var depth = 0
    text.split('\n').forEach { raw ->
        val line = raw.trimEnd('\r')
        val quotes = line.takeWhile { it == '>' }.length
        val words = line.drop(quotes).removePrefix(" ")
        if (joining && quotes == depth && words != "-- ") out.append(words) else {
            if (out.isNotEmpty() || depth != 0 || joining) out.append('\n')
            out.append(">".repeat(quotes)).append(if (quotes > 0) " " else "").append(words)
        }
        depth = quotes
        joining = words.endsWith(' ') && words != "-- "
        if (joining && dropSpace) out.setLength(out.length - 1)
    }
    return out.toString()
}

private val WROTE = Regex("^(On|El|Le|Am|Il|Op) .{4,200}(wrote|escribió|a écrit|schrieb|ha scritto|schreef) ?:\\s*$", RegexOption.IGNORE_CASE)
private val ORIGINAL = Regex("^\\s*-{2,}\\s*(Original Message|Original Appointment)\\s*-{2,}\\s*$", RegexOption.IGNORE_CASE)
private val FROM = Regex("^\\*?From:\\*? ?.+", RegexOption.IGNORE_CASE)
private val HEADER = Regex("^\\*?(Sent|Date|To|Subject):\\*? ?.*", RegexOption.IGNORE_CASE)

/**
 * Parts what someone wrote from the earlier emails under it. The second part is empty when there are
 * none, or when they wrote between the lines of the earlier one and it is needed to follow them.
 */
fun splitQuoted(text: String): Pair<String, String> {
    val lines = text.trim().split('\n')
    val start = lines.indices.firstOrNull { i ->
        val line = lines[i].trim()
        when {
            ORIGINAL.matches(line) -> true
            WROTE.matches(line) -> true
            // Long names push "wrote:" to the next line.
            line.startsWith("On ") && i + 1 < lines.size && WROTE.matches("$line ${lines[i + 1].trim()}") -> true
            FROM.matches(line) -> lines.subList(i + 1, minOf(i + 5, lines.size)).count { HEADER.matches(it.trim()) } >= 2 && !lines.isForwardedAt(i)
            line.startsWith(">") -> lines.subList(i, lines.size).all { it.isBlank() || it.startsWith(">") }
            else -> false
        }
    } ?: return text.trim() to ""
    val above = lines.subList(0, start).dropLastWhile { it.isBlank() || it.trim().all { c -> c == '_' || c == '-' } }.joinToString("\n").trim()
    val below = lines.subList(start, lines.size)
    val answersBetween = below.dropWhile { !it.startsWith(">") }.let { rest -> rest.isNotEmpty() && rest.any { it.isNotBlank() && !it.startsWith(">") } }
    return if (above.isEmpty() || answersBetween) text.trim() to "" else above to below.joinToString("\n").trim()
}

/** A forwarded email is what the person wants read, not something to fold away. */
private fun List<String>.isForwardedAt(index: Int) = subList(maxOf(0, index - 2), index).any { it.contains("forwarded message", ignoreCase = true) }

/** The first words, for a list. */
fun preview(text: String): String = splitQuoted(text).first.replace(Regex("\\s+"), " ").trim().let { if (it.length <= 140) it else it.take(139).substringBeforeLast(' ') + "…" }

/** How the email being answered goes under the reply. */
fun quoteUnder(reply: String, quoted: String): String = if (quoted.isBlank()) reply.trimEnd() else reply.trimEnd() + "\n\n" + quoted

fun quotation(whenAndWho: String, text: String): String = "On $whenAndWho wrote:\n" + text.trim().split('\n').joinToString("\n") { if (it.startsWith(">")) ">$it" else "> $it".trimEnd() }

/** A file name that can't climb out of its folder, hide what it is, or be too long to save. */
fun safeFileName(name: String): String {
    // Characters that change the direction of text can make "photo-gpj.exe" read as a picture.
    val clean = name.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
        .replace(Regex("[^\\p{L}\\p{N}\\p{Pd} ._()'&+]"), "_").trim().trimStart('.').trim()
    if (clean.isEmpty()) return "Attachment"
    val end = clean.substringAfterLast('.', "").takeIf { it.length in 1..8 && it.length < clean.length }?.let { ".$it" }.orEmpty()
    return clean.removeSuffix(end).take(80).trim().ifEmpty { "Attachment" } + end
}
