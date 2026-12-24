package app.harpy.feature.email

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import java.io.File

/** Which of the provider's folders a message was found in. [ARCHIVE] is anywhere else, found by looking for a client's older email. */
enum class MailFolder { INBOX, SENT, ARCHIVE }

/** One email, without its text. */
@Entity(tableName = "messages", indices = [Index("folder", "messageId", unique = true), Index("date")])
data class MailMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folder: MailFolder,
    /** The provider's number for it in that folder. 0 for one that has just been sent from here. */
    val uid: Long = 0,
    /** Its Message-ID, without the angle brackets. */
    val messageId: String,
    /** The Message-IDs it answers, oldest first, separated by spaces. */
    val answers: String = "",
    val subject: String = "",
    val fromName: String = "",
    /** In lower case. */
    val fromAddress: String = "",
    /** Where an answer should go, when that isn't [fromAddress]. Enquiry forms on a website use it for the person who filled them in. */
    val replyTo: String = "",
    /** Everyone it went to, in lower case, separated by spaces. */
    val toAddresses: String = "",
    /** Milliseconds since 1970. */
    val date: Long,
    /** Written by the harpist, here or in another app. */
    val mine: Boolean = false,
    /** Sent to a list, such as a newsletter. */
    val bulk: Boolean = false,
    val seen: Boolean = false,
    /** The first words, once the text has been downloaded. */
    val preview: String = "",
    /** Whether [MailText] and any [MailAttachment] are on this phone. */
    val downloaded: Boolean = false,
) {
    /** Who to answer. */
    val writer: String get() = replyTo.ifEmpty { fromAddress }
    val recipients: List<String> get() = toAddresses.split(' ').filter { it.isNotEmpty() }
}

/** What an email says. Kept apart from [MailMessage] so that a list never loads it. */
@Entity(tableName = "texts", foreignKeys = [ForeignKey(MailMessage::class, ["id"], ["id"], onDelete = ForeignKey.CASCADE)])
data class MailText(
    @PrimaryKey val id: Long,
    val text: String,
    /** The sender's own layout, when it has one. Untrusted: it is only ever shown through MailPage.kt. */
    val html: String? = null,
)

/** A file that came with an email. It stays with the provider until someone opens it. */
@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(MailMessage::class, ["id"], ["mailId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mailId")],
)
data class MailAttachment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mailId: Long,
    /** Where it is inside the email, such as "1.0". */
    val part: String,
    val name: String,
    val type: String,
    val bytes: Long,
)

enum class DraftState {
    WRITING, SENDING,
    /** The provider turned it down, or was never reached. It was certainly not sent. */
    FAILED,
    /** The connection was lost at the last moment, so it may or may not have gone. */
    UNSURE,
}

/** An email being written, or one that hasn't been confirmed as sent. */
@Entity(tableName = "drafts")
data class MailDraft(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** As typed, separated by commas. */
    val sendTo: String = "",
    val subject: String = "",
    val text: String = "",
    /** The Message-IDs this answers, oldest first. */
    val answers: String = "",
    /** The email this answers, quoted under the reply when it is sent. */
    val quoted: String = "",
    val state: DraftState = DraftState.WRITING,
    val problem: String = "",
    /** Given just before sending, so that the email can be recognised in the provider's Sent folder. */
    val messageId: String = "",
    val changedAt: Long = 0,
    /** The quote or invoice inside, to mark as sent once the email has gone. */
    val invoiceId: Long? = null,
)

/** A file going out with a draft. The copy is in [MailDb.outbox]. */
@Entity(
    tableName = "draft_files",
    foreignKeys = [ForeignKey(MailDraft::class, ["id"], ["draftId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("draftId")],
)
data class DraftFile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val draftId: Long,
    val name: String,
    val type: String,
    val bytes: Long,
    /** File name inside the outbox. */
    val file: String,
)

/** The harpist moved a conversation to another booking. A null [bookingId] means none of them. */
@Entity(tableName = "booking_choices")
data class BookingChoice(
    /** Any email in the conversation. */
    @PrimaryKey val messageId: String,
    @ColumnInfo(name = "bookingId") val bookingId: Long?,
)

/** How far a folder has been read. The provider's numbers start again when [validity] changes. */
@Entity(tableName = "folders")
data class FolderMark(@PrimaryKey val folder: MailFolder, val validity: Long, val lastUid: Long)

@Dao
interface MailDao {
    @Query("SELECT * FROM messages ORDER BY date DESC, id DESC") suspend fun messages(): List<MailMessage>
    @Query("SELECT * FROM messages WHERE id = :id") suspend fun message(id: Long): MailMessage?
    @Query("SELECT * FROM messages WHERE folder = :folder AND messageId = :messageId") suspend fun find(folder: MailFolder, messageId: String): MailMessage?
    /** -1 when the folder already has it, which happens if an email is seen in the Sent folder just as it finishes sending. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(message: MailMessage): Long
    @Update suspend fun update(message: MailMessage)
    @Query("DELETE FROM messages WHERE id IN (:ids)") suspend fun deleteMessages(ids: List<Long>)
    @Query("UPDATE messages SET seen = :seen WHERE id IN (:ids)") suspend fun setSeen(ids: List<Long>, seen: Boolean)
    @Query("UPDATE messages SET folder = 'ARCHIVE', uid = 0, seen = 1 WHERE id = :id") suspend fun archive(id: Long)
    @Query("UPDATE messages SET uid = 0 WHERE folder = :folder") suspend fun forgetNumbers(folder: MailFolder)

    @Query("SELECT * FROM texts WHERE id IN (:ids)") suspend fun texts(ids: List<Long>): List<MailText>
    @Query("SELECT * FROM attachments WHERE mailId IN (:ids) ORDER BY id") suspend fun attachments(ids: List<Long>): List<MailAttachment>
    @Upsert suspend fun save(text: MailText)
    @Insert suspend fun insertAttachments(attachments: List<MailAttachment>)
    @Query("DELETE FROM attachments WHERE mailId = :id") suspend fun deleteAttachments(id: Long)
    @Query("UPDATE messages SET downloaded = 1, preview = :preview WHERE id = :id") suspend fun markDownloaded(id: Long, preview: String)

    @Transaction
    suspend fun saveBody(id: Long, body: MailBody) {
        // It may have been taken off the phone while its text was on the way.
        message(id) ?: return
        save(MailText(id, body.text, body.html))
        deleteAttachments(id)
        insertAttachments(body.attachments.map { MailAttachment(0, id, it.part, it.name, it.type, it.bytes) })
        markDownloaded(id, preview(body.text))
    }

    @Query("SELECT * FROM drafts ORDER BY changedAt DESC") suspend fun drafts(): List<MailDraft>
    @Query("SELECT * FROM drafts WHERE id = :id") suspend fun draft(id: Long): MailDraft?
    @Insert suspend fun insert(draft: MailDraft): Long
    @Update suspend fun update(draft: MailDraft)
    @Query("DELETE FROM drafts WHERE id = :id") suspend fun deleteDraft(id: Long)
    @Query("UPDATE drafts SET state = :state, problem = :problem WHERE id = :id") suspend fun setState(id: Long, state: DraftState, problem: String)
    @Query("UPDATE drafts SET invoiceId = NULL") suspend fun forgetInvoices()

    @Query("SELECT * FROM draft_files ORDER BY id") suspend fun files(): List<DraftFile>
    @Query("SELECT * FROM draft_files WHERE draftId = :draftId ORDER BY id") suspend fun filesOf(draftId: Long): List<DraftFile>
    @Insert suspend fun insert(file: DraftFile): Long
    @Query("DELETE FROM draft_files WHERE id = :id") suspend fun deleteFile(id: Long)

    @Query("SELECT * FROM booking_choices") suspend fun choices(): List<BookingChoice>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun save(choice: BookingChoice)
    @Query("DELETE FROM booking_choices") suspend fun forgetChoices()

    @Query("SELECT * FROM folders WHERE folder = :folder") suspend fun mark(folder: MailFolder): FolderMark?
    @Upsert suspend fun save(mark: FolderMark)
}

/**
 * Email on this phone, apart from the harpist's records on purpose: it is a copy of what the provider
 * has, so it is left out of backups and thrown away when the account is disconnected. Version 1
 * hasn't shipped yet. Once it has, changes need a migration, because drafts live only here.
 */
@Database(
    entities = [
        MailMessage::class, MailText::class, MailAttachment::class, MailDraft::class, DraftFile::class, BookingChoice::class, FolderMark::class,
    ],
    version = 1,
)
abstract class MailDb : RoomDatabase() {
    abstract fun mail(): MailDao

    companion object {
        val TABLES = arrayOf("messages", "drafts", "draft_files", "booking_choices")

        fun open(context: Context): MailDb = Room.databaseBuilder(context, MailDb::class.java, File(mailFolder(context), "mail.db").path).build()

        /** Copies of files waiting to be sent. */
        fun outbox(context: Context) = File(mailFolder(context), "outbox").apply { mkdirs() }
    }
}
