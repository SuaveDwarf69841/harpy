package app.harpy.feature.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val files get() = File(folder.root, "app")
    private val database get() = File(folder.root, "live.db")
    private val target get() = Unpacked(File(folder.root, "out"))
    private val info = BackupInfo(schema = 1, madeAt = 5, records = mapOf("clients" to 3))

    @Before fun fill() {
        put("receipts/a.jpg", "photo a")
        put("receipts/b.jpg", "photo b")
        put("sheets/set/clair.pdf", "music")
        put("datastore/widget.preferences_pb", "not ours")
        put("profileInstalled", "not ours")
        database.writeText("records")
    }

    private fun put(path: String, text: String) = File(files, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun backup(paths: List<String> = attachments(files)) = ByteArrayOutputStream().also { writeArchive(it, info, database, files, paths) }.toByteArray()
    private fun problem(bytes: ByteArray, target: Unpacked? = null) = assertThrows(UnreadableBackup::class.java) { readArchive(bytes.inputStream(), target) }.problem

    @Test fun everyFolderIsIncludedWithoutBeingNamedAnywhere() {
        assertEquals(listOf("receipts/a.jpg", "receipts/b.jpg", "sheets/set/clair.pdf"), attachments(files))
        assertEquals(info, readArchive(backup().inputStream(), target))
        assertEquals("records", target.database.readText())
        assertEquals("music", File(target.files, "sheets/set/clair.pdf").readText())
        assertEquals(attachments(files), attachments(target.files))
    }

    @Test fun aPhotoDeletedMeanwhileDoesNotSpoilTheBackup() {
        val paths = attachments(files)
        File(files, "receipts/a.jpg").delete()
        readArchive(backup(paths).inputStream(), target)
        assertEquals(paths - "receipts/a.jpg", attachments(target.files))
    }

    @Test fun aBackupCutShortAnywhereIsRefused() {
        val whole = backup()
        val afterEnd = whole.toString(Charsets.ISO_8859_1).indexOf("PK\u0001\u0002")
        for (size in 1 until afterEnd step 7) {
            val problem = problem(whole.copyOf(size))
            if (size > 200) assertEquals("$size bytes", ReadProblem.DAMAGED, problem)
        }
    }

    @Test fun aChangedByteIsRefused() {
        val whole = backup()
        val photo = whole.toString(Charsets.ISO_8859_1).indexOf("files/receipts/a.jpg") + 25
        assertEquals(ReadProblem.DAMAGED, problem(whole.also { it[photo] = (it[photo].toInt() xor 1).toByte() }))
    }

    @Test fun otherFilesAreRefused() {
        assertEquals(ReadProblem.NOT_A_BACKUP, problem("a letter to a client".toByteArray()))
        assertEquals(ReadProblem.NOT_A_BACKUP, problem(ByteArray(0)))
        assertEquals("another app's zip", ReadProblem.NOT_A_BACKUP, problem(zip("holiday.jpg" to "x")))
        assertEquals(ReadProblem.TOO_NEW, problem(zip("backup.json" to """{"format":2,"schema":9,"madeAt":1,"extra":true}""")))
    }

    @Test fun aMadeUpBackupCannotWriteElsewhere() {
        for (path in listOf("../../databases/harpy.db", "loose", "a/../../x", "a//b", "a/./b", "a/..\\b")) {
            val bytes = zip("backup.json" to """{"schema":1,"madeAt":1}""", "harpy.db" to "x", "files/$path" to "bad", "end.json" to """{"files":1}""")
            assertEquals(path, ReadProblem.DAMAGED, problem(bytes, target))
        }
        assertFalse(File(folder.root, "databases").exists())
    }

    private fun zip(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() } }
    }.toByteArray()
}
