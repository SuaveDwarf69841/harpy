package app.harpy.feature.email

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import app.harpy.TestHarpyApp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Opens the email database exactly as a released version left it. Unsent drafts exist nowhere else, so they must survive. */
@RunWith(RobolectricTestRunner::class)
class MailDbTest {
    private val app: TestHarpyApp = ApplicationProvider.getApplicationContext()

    private companion object {
        /** The schemas people have on their phones, which must never change. Version 1 is frozen once Harpy with email is released. */
        val RELEASED = mapOf(1 to "5c4b4329a5eb92715a2bcdbab079f0e6")
    }

    /** Builds the tables from the schema Room exported for [version]. */
    private fun oldDatabase(version: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = Json.parseToJsonElement(File("schemas/app.harpy.feature.email.MailDb/$version.json").readText()).jsonObject.getValue("database").jsonObject
        RELEASED[version]?.let { assertEquals(it, schema.getValue("identityHash").jsonPrimitive.content) }
        SQLiteDatabase.openOrCreateDatabase(File(mailFolder(app), "mail.db"), null).use { db ->
            schema.getValue("entities").jsonArray.map { it.jsonObject }.forEach { table ->
                val name = table.getValue("tableName").jsonPrimitive.content
                fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", name))
                run(table.getValue("createSql").jsonPrimitive.content)
                table["indices"]?.jsonArray?.forEach { run(it.jsonObject.getValue("createSql").jsonPrimitive.content) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.fill()
            db.version = version
        }
    }

    @Test fun version1KeepsDraftsAndEmail() = runBlocking {
        oldDatabase(1) {
            execSQL("INSERT INTO messages VALUES (1, 'INBOX', 7, 'a@x', '', 'Harp', 'Priya', 'priya@example.com', '', 'hello@example.com', 1700000000000, 0, 0, 1, 'Hi', 1)")
            execSQL("INSERT INTO texts VALUES (1, 'Hi there', NULL)")
            execSQL("INSERT INTO attachments VALUES (1, 1, '1', 'plan.pdf', 'application/pdf', 900)")
            execSQL("INSERT INTO drafts VALUES (3, 'priya@example.com', 'Re: Harp', 'Yes', 'a@x', 'Hi there', 'UNSURE', '', 'b@x', 1700000000001, 4)")
            execSQL("INSERT INTO draft_files VALUES (1, 3, 'quote.pdf', 'application/pdf', 1200, 'copy')")
            execSQL("INSERT INTO booking_choices VALUES ('a@x', NULL)")
            execSQL("INSERT INTO folders VALUES ('INBOX', 5, 7)")
        }
        val db = MailDb.open(app)
        with(db.mail()) {
            assertEquals(MailMessage(1, MailFolder.INBOX, 7, "a@x", "", "Harp", "Priya", "priya@example.com", "", "hello@example.com", 1700000000000, seen = true, preview = "Hi", downloaded = true), messages().single())
            assertEquals("Hi there", texts(listOf(1)).single().text)
            assertEquals("plan.pdf", attachments(listOf(1)).single().name)
            assertEquals(MailDraft(3, "priya@example.com", "Re: Harp", "Yes", "a@x", "Hi there", DraftState.UNSURE, "", "b@x", 1700000000001, 4), drafts().single())
            assertEquals("quote.pdf", filesOf(3).single().name)
            assertNull(choices().single().bookingId)
            assertEquals(7L, mark(MailFolder.INBOX)!!.lastUid)
        }
        db.close()
    }
}
