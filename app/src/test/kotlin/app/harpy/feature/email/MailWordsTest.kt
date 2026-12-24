package app.harpy.feature.email

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailWordsTest {
    @Test fun htmlBecomesLinesOfText() {
        val html = """<html><head><style>p{color:red}</style><title>No</title></head><body><div style="display: none">Hidden teaser</div>
            <p>Hi   Kate,</p><p>Could you play <b>Clair de Lune</b>?<br>It's her <i>favourite</i>.</p>
            <ul><li>Ceremony 3 pm</li><li>Drinks 4 pm</li></ul><script>alert(1)</script><p>See <a href="https://example.com/run">the running sheet</a></p></body></html>"""
        assertEquals("Hi Kate,\n\nCould you play Clair de Lune?\nIt's her favourite.\n\n• Ceremony 3 pm\n• Drinks 4 pm\n\nSee the running sheet (https://example.com/run)", htmlToText(html))
    }

    @Test fun quotedHtmlIsMarkedAsQuoted() {
        val html = "<div>Yes please</div><div class=\"gmail_quote\"><div>On Tue, 1 Dec 2026 at 9:00 am, Kate &lt;kate@example.com&gt; wrote:<br></div><blockquote><div>Shall I bring the <b>big</b> harp?</div><div>Kate</div></blockquote></div>"
        val (words, earlier) = splitQuoted(htmlToText(html))
        assertEquals("Yes please", words)
        assertTrue(earlier, earlier.endsWith("> Shall I bring the big harp?\n> Kate"))
    }

    @Test fun endlessNestingDoesNotCrash() {
        val html = "<div>".repeat(20_000) + "deep" + "</div>".repeat(20_000)
        assertEquals("deep", htmlToText(html))
    }

    @Test fun repliesArePartedFromWhatTheyAnswer() {
        fun top(text: String) = splitQuoted(text).first
        assertEquals("Lovely.", top("Lovely.\n\nOn 1 Dec 2026, at 9:00 am, Kate <kate@example.com> wrote:\n> Hi\n> there"))
        assertEquals("Lovely.", top("Lovely.\n\nOn Tue, 1 Dec 2026 at 9:00 am, Somebody With A Long Name\n<somebody@example.com> wrote:\n\n> Hi"))
        assertEquals("Lovely.", top("Lovely.\n\n________________________________\nFrom: Kate <kate@example.com>\nSent: Tuesday, 1 December 2026 9:00 AM\nTo: Priya\nSubject: Harp\n\nHi"))
        assertEquals("Lovely.", top("Lovely.\n-----Original Message-----\nFrom: Kate"))
    }

    @Test fun nothingWorthReadingIsHidden() {
        val between = "On 1 Dec 2026, Kate wrote:\n> Which song?\nClair de Lune\n> What time?\n3 pm"
        assertEquals(between to "", splitQuoted(between))
        val forwarded = "See below\n\n---------- Forwarded message ---------\nFrom: Jo <jo@example.com>\nDate: Tue, 1 Dec 2026\nSubject: Parking\nTo: Priya\n\nUse the rear gate"
        assertEquals(forwarded to "", splitQuoted(forwarded))
        val onlyQuote = "> Hi\n> there"
        assertEquals(onlyQuote to "", splitQuoted(onlyQuote))
        assertEquals("From: the bottom of my heart, thank you", splitQuoted("From: the bottom of my heart, thank you").first)
    }

    @Test fun linesBrokenByAppleMailAreJoined() {
        assertEquals("One long line of words.\nNext line.\n\n> quoted words here\n-- \nJo", unwrapped("One long line \r\nof words.\r\nNext line.\r\n\r\n> quoted \r\n> words here\r\n-- \r\nJo", dropSpace = false))
        assertEquals("harpstrings", unwrapped("harp \nstrings", dropSpace = true))
    }

    @Test fun previewIsShortAndLeavesOutTheQuote() {
        assertEquals("Yes please, 3 pm works.", preview("Yes please,\n3 pm works.\n\nOn 1 Dec 2026, Kate wrote:\n> Is 3 pm fine?"))
        assertTrue(preview("word ".repeat(100)).length <= 140)
    }

    @Test fun aReplyCarriesTheEmailItAnswers() {
        assertEquals("Yes\n\nOn 1 December 2026 at 9:00 am, Priya wrote:\n> Hi\n>\n>> earlier", quoteUnder("Yes\n", quotation("1 December 2026 at 9:00 am, Priya", "Hi\n\n> earlier")))
    }

    @Test fun fileNamesCannotEscapeOrDisguiseThemselves() {
        assertEquals("passwd", safeFileName("../../etc/passwd"))
        assertEquals("evil.exe", safeFileName("C:\\temp\\evil.exe"))
        assertEquals("Attachment", safeFileName(".."))
        assertEquals("Attachment", safeFileName("  "))
        assertEquals("photogpj.exe", safeFileName("photo\u202Egpj.exe"))
        assertEquals("Réception plan (final).pdf", safeFileName("Réception plan (final).pdf"))
        assertEquals(84, safeFileName("a".repeat(300) + ".pdf").length)
    }

    @Test fun theOriginalLayoutCannotRunOrFetchAnything() {
        val html = """<html><head><script src="https://bad.example/x.js"></script><link rel="stylesheet" href="https://bad.example/a.css"><meta http-equiv="refresh" content="0;url=https://bad.example"><base href="https://bad.example/"></head>
            <body onload="go()"><table bgcolor="#eee"><tr><td style="color:red" onclick="go()">Hello</td></tr></table><img src="https://track.example/p.gif"><iframe src="https://bad.example"></iframe>
            <form action="https://bad.example"><input name="password"></form><a href="javascript:go()">x</a><a href="https://example.com/ok">ok</a><object data="x"></object><img src="file:///data/secret"></body></html>"""
        val page = safePage(html, pictures = false)
        listOf("<script", "bad.example", "onload", "onclick", "<iframe", "<form", "<input", "javascript:", "<object", "http-equiv=\"refresh\"", "file:").forEach { assertFalse(it, page.contains(it)) }
        assertTrue(page.contains("default-src 'none'"))
        assertTrue(page.contains("img-src data:;"))
        assertTrue(page.contains("https://example.com/ok"))
        assertTrue(page.contains("color:red"))
        assertTrue(safePage(html, pictures = true).contains("img-src data: https:;"))
        assertTrue(hasRemotePictures(html))
        assertFalse(hasRemotePictures("<img src=\"cid:logo\">"))
    }

    @Test fun webAddressesBecomeLinks() {
        val opened = mutableListOf<String>()
        val text = "Map (https://example.com/a_(b)), then www.example.com. Not kate@example.com"
        val linked = withLinks(text, TextLinkStyles()) { opened += it }
        assertEquals(text, linked.text)
        val links = linked.getLinkAnnotations(0, linked.length)
        assertEquals(listOf("https://example.com/a_(b)", "https://www.example.com"), links.map { (it.item as LinkAnnotation.Clickable).tag })
        assertEquals("www.example.com", linked.text.substring(links[1].start, links[1].end))
    }
}
