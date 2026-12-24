package app.harpy.feature.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailProviderTest {
    @Test fun knownFromTheAddress() {
        assertEquals(MailProvider.GOOGLE, MailProvider.of("Harpist@Gmail.com"))
        assertEquals(MailProvider.MICROSOFT, MailProvider.of("harpist@hotmail.com"))
        assertEquals(MailProvider.TELSTRA, MailProvider.of("harpist@bigpond.net.au"))
        assertEquals(MailProvider.OTHER, MailProvider.of("hello@willowharp.example"))
    }

    @Test fun knownFromTheServersBehindADomain() {
        assertEquals(MailProvider.GOOGLE, MailProvider.behind(listOf("aspmx.l.google.com")))
        assertEquals(MailProvider.GOOGLE, MailProvider.behind(listOf("smtp.google.com")))
        assertEquals(MailProvider.MICROSOFT, MailProvider.behind(listOf("willowharp-example.mail.protection.outlook.com")))
        assertEquals(MailProvider.OTHER, MailProvider.behind(listOf("mail.notgoogle.com")))
        assertEquals(MailProvider.OTHER, MailProvider.behind(emptyList()))
    }

    @Test fun addresses() {
        listOf("a@b.co", "first.last+tag@sub.example.com.au").forEach { assertTrue(it, isAddress(it)) }
        listOf("", "a", "a@b", "a b@c.com", "a@b.com,", "a@@b.com").forEach { assertFalse(it, isAddress(it)) }
        assertEquals(listOf("a@b.co", "c@d.co"), "a@b.co, <c@d.co>;".addresses())
    }

    /** A real answer has the question repeated in it, and names that point back to earlier ones. */
    private fun reply(vararg records: ByteArray): ByteArray {
        val question = mxQuestion("willow.example")!!
        return byteArrayOf(0, 0, 0x81.toByte(), 0x80.toByte(), 0, 1, 0, records.size.toByte(), 0, 0, 0, 0) + question.drop(12).toByteArray() + records.fold(ByteArray(0)) { all, it -> all + it }
    }

    private fun record(preference: Int, name: ByteArray) = byteArrayOf(0xC0.toByte(), 12, 0, 15, 0, 1, 0, 0, 1, 0, 0, (name.size + 2).toByte(), 0, preference.toByte()) + name
    private fun label(text: String) = byteArrayOf(text.length.toByte()) + text.toByteArray()

    @Test fun readsServersFromADnsReplyBestFirst() {
        val backup = record(20, label("Backup") + byteArrayOf(0xC0.toByte(), 12))
        val main = record(10, label("mx1") + label("host") + label("example") + byteArrayOf(0))
        val alias = byteArrayOf(0xC0.toByte(), 12, 0, 5, 0, 1, 0, 0, 1, 0, 0, 2, 0xC0.toByte(), 12)
        assertEquals(listOf("mx1.host.example", "backup.willow.example"), mxAnswers(reply(alias, backup, main)))
    }

    @Test fun aBrokenDnsReplyIsNoAnswer() {
        assertEquals(emptyList<String>(), mxAnswers(ByteArray(0)))
        assertEquals(emptyList<String>(), mxAnswers(ByteArray(40) { -1 }))
        val round = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0.toByte(), 12)
        assertEquals(emptyList<String>(), mxAnswers(round))
        assertNull(mxQuestion("a..b"))
        assertNull(mxQuestion("x".repeat(64) + ".com"))
    }
}
