package app.harpy.feature.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class VaultTest {
    private val key = BackupKey.from("Clair de Lune")
    private val piece = 64 * 1024

    private fun seal(plain: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> SealedOutput(out, key).use { it.write(plain) } }.toByteArray()
    private fun open(sealed: ByteArray, key: BackupKey = this.key): ByteArray = unseal(sealed.inputStream(), key).readBytes()
    private fun problem(work: () -> Unit) = assertThrows(UnreadableBackup::class.java) { work() }.problem

    @Test fun whatGoesInComesOut() {
        for (size in listOf(0, 1, piece - 1, piece, piece + 1, 3 * piece, 200_000)) {
            val plain = Random(size).nextBytes(size)
            assertArrayEquals("$size bytes", plain, open(seal(plain)))
        }
    }

    @Test fun nothingReadableIsLeftInTheFile() {
        val sealed = seal("Priya Nair, 0400 000 001".repeat(50).toByteArray())
        assertFalse("Priya" in sealed.toString(Charsets.ISO_8859_1))
        assertFalse("the same content never looks the same twice", sealed.contentEquals(seal("Priya Nair, 0400 000 001".repeat(50).toByteArray())))
    }

    @Test fun onlyTheRightPasswordOpensIt() {
        val header = SealedHeader.read(seal(byteArrayOf(1)).inputStream())!!
        assertNull(header.unlock("clair de lune"))
        assertNull(header.unlock(""))
        val opened = header.unlock("Clair de Lune ")
        assertNotNull("a space added by the keyboard doesn't matter", opened)
        assertArrayEquals(key.secret, opened!!.secret)
        assertEquals(ReadProblem.DAMAGED, problem { open(seal(byteArrayOf(1)), BackupKey.from("something else")) })
    }

    @Test fun anyChangeIsNoticed() {
        val sealed = seal(Random(1).nextBytes(piece + 500))
        // One bit in the iterations, the file salt, the first piece's length and content, and the last piece.
        for (at in listOf(10, 40, 93, 5_000, sealed.size - 1)) {
            val damaged = sealed.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertEquals("byte $at", ReadProblem.DAMAGED, problem { open(damaged) })
        }
    }

    @Test fun aShortenedFileIsNoticed() {
        val sealed = seal(Random(1).nextBytes(2 * piece))
        for (size in listOf(8, 50, 93, 100, 93 + 4 + piece + 16, sealed.size - 1)) assertEquals("$size bytes", ReadProblem.DAMAGED, problem { open(sealed.copyOf(size)) })
    }

    @Test fun leftoversFromALongerOldFileAreIgnored() {
        val plain = Random(1).nextBytes(1000)
        assertArrayEquals(plain, open(seal(plain) + seal(Random(2).nextBytes(5000))))
    }

    @Test fun aLaterFormatAsksForAnUpdate() {
        val later = seal(byteArrayOf(1)).also { it[8] = 2 }
        assertEquals(ReadProblem.TOO_NEW, problem { open(later) })
        assertTrue(SealedHeader.read("PK something else".byteInputStream()) == null)
    }
}
