package app.harpy.feature.email

import java.io.File
import java.io.OutputStream

/** Why email didn't work, in words for the harpist. */
enum class MailProblem(val text: String, val needsSignIn: Boolean = false) {
    OFFLINE("Harpy couldn't reach your email. Check that you're online, then try again."),
    WRONG_PASSWORD("Your email provider didn't accept that address and password.", needsSignIn = true),
    SIGNED_OUT("Microsoft has signed Harpy out, which it does now and then.", needsSignIn = true),
    NOT_ALLOWED("Microsoft didn't let Harpy in. If you pressed Cancel or No, try again."),
    OTHER_ACCOUNT("That was a different Microsoft account, so nothing has changed."),
    NO_MAILBOX("That Microsoft account doesn't have an Outlook mailbox."),
    NOT_SAFE("Harpy couldn't be sure it was talking to your real email provider, so it stopped before sending your password."),
    NO_SERVER("Harpy couldn't find your email provider's server."),
    BUSY("Your email provider had a problem. Try again in a few minutes."),
    GONE("That email isn't in your mailbox any more."),
    REFUSED("Your email provider wouldn't send it."),
    UNSURE("The connection dropped just as it was being sent, so it may or may not have gone."),
    NO_ROOM("There isn't enough free space on this phone."),
    NOT_KEPT("This phone couldn't store your sign-in safely, so Harpy didn't keep it."),
    NO_ACCOUNT("No email account is connected."),
}

/** [detail] is the provider's own explanation, when it gave one worth reading. */
class MailTrouble(val problem: MailProblem, val detail: String = "", cause: Throwable? = null) : Exception(problem.name, cause)

/** What came into a folder since last time. A null [mark] means the provider doesn't have that folder. */
data class Arrivals(val messages: List<MailMessage>, val mark: FolderMark?, val startAgain: Boolean)

data class OutgoingMail(
    val messageId: String,
    val to: List<String>,
    val subject: String,
    val text: String,
    val answers: String,
    val files: List<OutgoingFile>,
)

data class OutgoingFile(val name: String, val type: String, val file: File)

/**
 * A connection to the harpist's email provider. Everything waits for the network, so it is only used
 * off the main thread, and everything can throw [MailTrouble].
 */
interface MailLink : AutoCloseable {
    /** Signs in, to prove that the account works. */
    fun checkIncoming()
    fun checkOutgoing()

    /** New email in [folder], or what has come since [since] when it hasn't been read before. Without text or files. */
    fun arrivals(folder: MailFolder, mark: FolderMark?, since: Long): Arrivals

    /** Whether each of [messages] has been read, by its number on this phone. One that is no longer in the folder is left out. */
    fun seen(folder: MailFolder, messages: List<MailMessage>): Map<Long, Boolean>

    fun isInBin(messageId: String): Boolean

    /** Everything to and from [address], newest last, however old. */
    fun allWith(address: String): List<MailMessage>

    fun body(message: MailMessage): MailBody
    fun save(message: MailMessage, part: String, out: OutputStream)
    fun markSeen(messages: List<MailMessage>, seen: Boolean)

    /** Hands over one email. If this throws anything but [MailProblem.UNSURE], it was certainly not sent. */
    fun send(mail: OutgoingMail)

    fun isInSent(messageId: String): Boolean

    /** Puts a copy of something just sent in the Sent folder, for providers that don't do it themselves. */
    fun keepInSent(mail: OutgoingMail)
}
