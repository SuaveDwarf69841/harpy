package app.harpy.feature.email

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.harpy.data.HarpyDb
import app.harpy.platform.newShareFile
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Everything the screens need to know about email. */
data class MailState(
    /** False only until the sign-in has been read from the phone. */
    val ready: Boolean = false,
    val account: MailAccount? = null,
    val messages: List<MailMessage> = emptyList(),
    val drafts: List<MailDraft> = emptyList(),
    val files: List<DraftFile> = emptyList(),
    val choices: List<BookingChoice> = emptyList(),
    val checking: Boolean = false,
    /** What went wrong the last time Harpy looked for email. */
    val trouble: MailTrouble? = null,
    val checkedAt: Long = 0,
    /** How signing in on Microsoft's page is going. */
    val signIn: SignIn = SignIn.Idle,
) {
    val connected: Boolean get() = account != null
    val own: String get() = account?.address?.lowercase().orEmpty()
    val conversations: List<Conversation> by lazy { conversationsOf(messages, own) }

    fun conversation(emailId: Long): Conversation? = conversations.firstOrNull { emailId in it }
        // The same email can be in two folders, and only one of them is in the conversation.
        ?: messages.firstOrNull { it.id == emailId }?.messageId?.let { same -> conversations.firstOrNull { c -> c.emails.any { it.messageId == same } } }

    fun filesOf(draftId: Long): List<DraftFile> = files.filter { it.draftId == draftId }

    /** Drafts worth showing. One that was opened and never touched isn't. */
    val waiting: List<MailDraft> get() = drafts.filter { it.changedAt > 0 }
}

/** Signing in on a page in the browser, which ends some time after the harpist left the screen that started it. */
sealed interface SignIn {
    data object Idle : SignIn
    data object Working : SignIn
    data class Failed(val trouble: MailTrouble) : SignIn
    /** [first] when no account was connected before. */
    data class Done(val first: Boolean) : SignIn
}

/** What to do when a file won't go in an email. */
enum class FileProblem(val text: String) {
    UNREADABLE("Harpy couldn't open that file."),
    TOO_BIG("That would make the email too big. Most providers stop at about 20 MB in all."),
}

/** Providers allow 20 to 25 MB, and files grow by a third on the way. */
private const val MOST_ATTACHED = 18_000_000L
private const val FIRST_LOOK = 60 * 86_400_000L
private const val STALE = 5 * 60_000L

/**
 * The harpist's email. It keeps recent email on the phone, fetches the text of what clients write so
 * it can be read without a signal, and sends. Nothing is ever sent except through [send], which only
 * the Send button calls. Harpy never deletes email from the provider.
 */
class Mailbox(
    private val app: Context,
    lock: MailLock,
    private val records: () -> HarpyDb,
    private val lookup: MailServerLookup = PhoneLookup(),
    private val microsoft: Microsoft = Microsoft(),
    private val connect: (MailLogin) -> MailLink = { ProviderLink(it) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loginFile = LockedFile(File(mailFolder(app), "login"), MailLogin.serializer(), lock)
    private val requestFile = LockedFile(File(mailFolder(app), "sign-in"), SignInRequest.serializer(), lock)
    private val db by lazy { MailDb.open(app) }
    private val current = MutableStateFlow(MailState())
    val state: StateFlow<MailState> = current.asStateFlow()

    @Volatile private var login: MailLogin? = null
    private var watching: Job? = null

    /** One conversation with the provider at a time. Sending has its own turn, so it never waits for a slow check. */
    private val turn = Mutex()
    private val sending = Mutex()
    private val leaving = mutableMapOf<Long, Deferred<MailTrouble?>>()

    /** Called when the app starts. */
    suspend fun start() {
        val saved = withContext(Dispatchers.IO) { loginFile.read() }
        login = saved
        if (saved != null) {
            // Harpy was stopped while these were on their way, so nobody knows how it ended.
            db.mail().drafts().forEach { if (it.state == DraftState.SENDING) db.mail().setState(it.id, DraftState.UNSURE, "") else if (it.changedAt == 0L) discard(it.id) }
            watch()
        }
        current.update { it.copy(ready = true, account = saved?.account) }
        MailCheck.sync(app, saved?.account)
    }

    private suspend fun load() {
        val mail = db.mail()
        // Drafts first: one that is sent meanwhile is then in both lists for a moment, and never in neither.
        val drafts = mail.drafts()
        val messages = mail.messages()
        val files = mail.files()
        val choices = mail.choices()
        current.update { if (login == null) it else it.copy(messages = messages, drafts = drafts, files = files, choices = choices) }
    }

    private suspend fun watch() {
        load()
        watching?.cancel()
        watching = scope.launch { db.invalidationTracker.createFlow(*MailDb.TABLES).conflate().collect { load() } }
    }

    // The account

    /** Changes the sign-in, unless it has gone or now belongs to another account. Null if it wasn't changed. */
    private fun changeLogin(address: String, edit: (MailLogin) -> MailLogin): MailLogin? = synchronized(loginFile) {
        login?.takeIf { it.account.address == address }?.let(edit)?.also { login = it }
    }

    /** Keeps the sign-in as it is now. If the phone can't, it lasts until Harpy is next opened. */
    private fun keepLogin() = synchronized(loginFile) {
        try { login?.let(loginFile::write) } catch (_: IOException) { }
    }

    /** Whether Harpy can connect to [provider]. Microsoft has to know about Harpy first. */
    fun offers(provider: MailProvider): Boolean = provider != MailProvider.MICROSOFT || microsoft.registered

    /** Who runs the email at [address], and how to reach them when that is known. */
    suspend fun identify(address: String): MailProvider {
        val known = MailProvider.of(address)
        return if (known != MailProvider.OTHER) known else MailProvider.behind(withContext(Dispatchers.IO) { lookup.find(domainOf(address)) })
    }

    /** Signs in and remembers the account. Tries the usual server names when [incoming] and [outgoing] aren't given. Null when it worked. */
    suspend fun connect(address: String, password: String, provider: MailProvider, name: String, incoming: MailHost? = null, outgoing: MailHost? = null, username: String = ""): MailTrouble? = withContext(Dispatchers.IO) {
        val domain = domainOf(address)
        val account = MailAccount(address.trim(), provider, MailHost("", 0), MailHost("", 0), username.trim().ifEmpty { address.trim() }, name.trim())
        val ins = listOfNotNull(incoming ?: provider.incoming).ifEmpty { likelyIncoming(domain, lookup.find(domain)) }
        try {
            // The first server that answers as itself is the right one, so a wrong password isn't tried on the others.
            val reached = firstThat(ins) { host -> MailLogin(account.copy(incoming = host, outgoing = host), password).also { login -> connect(login).use { it.checkIncoming() } } }
            val outs = listOfNotNull(outgoing ?: provider.outgoing).ifEmpty { likelyOutgoing(domain, reached.account.incoming.host) }
            val works = firstThat(outs) { host -> MailLogin(reached.account.copy(outgoing = host), password).also { login -> connect(login).use { it.checkOutgoing() } } }
            remember(works)
            null
        } catch (e: MailTrouble) {
            e
        } catch (e: IOException) {
            MailTrouble(MailProblem.NOT_KEPT, cause = e)
        }
    }

    private fun <T> firstThat(hosts: List<MailHost>, work: (MailHost) -> T): T {
        var worst: MailTrouble? = null
        hosts.forEach { host ->
            try {
                return work(host)
            } catch (e: MailTrouble) {
                // Being answered and turned away says more than not being answered.
                if (e.problem == MailProblem.WRONG_PASSWORD) throw e
                if (worst == null || e.problem != MailProblem.OFFLINE) worst = e
            }
        }
        val trouble = worst ?: MailTrouble(MailProblem.NO_SERVER)
        throw if (hosts.size > 1) MailTrouble(MailProblem.NO_SERVER, cause = trouble) else trouble
    }

    // Microsoft's own sign-in page

    /** Starts signing in to [address]. Gives back the page to open, or null if this phone can't keep a secret. */
    suspend fun startSignIn(address: String, name: String): String? = withContext(Dispatchers.IO) {
        val request = SignInRequest.to(address.trim(), name.trim())
        try {
            requestFile.write(request)
            current.update { it.copy(signIn = SignIn.Idle) }
            microsoft.page(request)
        } catch (e: IOException) {
            current.update { it.copy(signIn = SignIn.Failed(MailTrouble(MailProblem.NOT_KEPT, cause = e))) }
            null
        }
    }

    /** Microsoft's page sent the harpist back with [answer]. Any app can pretend to be that page, so only the answer to our own question counts, and only once. */
    fun returned(answer: Uri): Job = scope.launch {
        ready()
        val request = requestFile.read() ?: return@launch
        if (answer.isOpaque || answer.getQueryParameter("state") != request.state) return@launch
        requestFile.delete()
        val before = login?.account
        current.update { it.copy(signIn = SignIn.Working) }
        val end = try {
            finishSignIn(request, answer, before)
            SignIn.Done(first = before == null)
        } catch (e: MailTrouble) {
            SignIn.Failed(e)
        } catch (e: IOException) {
            SignIn.Failed(MailTrouble(MailProblem.NOT_KEPT, cause = e))
        }
        current.update { it.copy(signIn = end) }
    }

    private suspend fun finishSignIn(request: SignInRequest, answer: Uri, before: MailAccount?) {
        val code = answer.getQueryParameter("code") ?: throw MailTrouble(MailProblem.NOT_ALLOWED, microsoftWords(answer.getQueryParameter("error_description").orEmpty()))
        val keys = microsoft.keys(code, request)
        val host = MailHost("graph.microsoft.com", 443)
        val account = MailAccount(request.address, MailProvider.MICROSOFT, host, host, name = request.name)
        val address = microsoft.link(account) { keys.short }.use { link -> link.checkIncoming(); link.whose() }.ifEmpty { request.address }
        // Signing in again must not swap the account, which would throw away its email and drafts.
        if (before != null && before.provider == MailProvider.MICROSOFT && before.address.equals(request.address, ignoreCase = true) && !before.address.equals(address, ignoreCase = true)) {
            throw MailTrouble(MailProblem.OTHER_ACCOUNT, "Sign in as ${before.address}. You signed in as $address.")
        }
        synchronized(keyTurn) { opened = address to keys }
        remember(MailLogin(account.copy(address = address, username = address), keys.long))
    }

    /** The screen has shown how signing in ended. */
    fun signInSeen() = current.update { it.copy(signIn = SignIn.Idle) }

    private val keyTurn = Any()
    /** The short key in use, and whose mailbox it opens. Never written down. */
    private var opened: Pair<String, MicrosoftKeys>? = null

    private fun keyTo(account: MailAccount, fresh: Boolean): String = synchronized(keyTurn) {
        opened?.takeIf { (whose, keys) -> !fresh && whose == account.address && keys.until > System.currentTimeMillis() + 60_000 }?.let { return it.second.short }
        val long = login?.takeIf { it.account.address == account.address }?.password ?: throw MailTrouble(MailProblem.NO_ACCOUNT)
        val keys = microsoft.renew(long)
        opened = account.address to keys
        // The new long key lasts longer than the old one, which goes on working if this one is lost.
        if (keys.long != long && changeLogin(account.address) { if (it.password == long) it.copy(password = keys.long) else it } != null) keepLogin()
        return keys.short
    }

    private fun link(login: MailLogin): MailLink =
        if (login.account.provider == MailProvider.MICROSOFT) microsoft.link(login.account) { fresh -> keyTo(login.account, fresh) } else connect(login)

    private suspend fun remember(works: MailLogin) {
        val before = login?.account?.address
        // Email from another account has no place in this one.
        if (before != null && !before.equals(works.account.address, ignoreCase = true)) forgetEverything()
        val kept = works.copy(account = works.account.copy(alerts = login?.account?.alerts ?: MailAlerts.NEVER))
        synchronized(loginFile) {
            loginFile.write(kept)
            login = kept
        }
        watch()
        current.update { it.copy(ready = true, account = kept.account, trouble = null) }
        MailCheck.sync(app, kept.account)
        check()
    }

    fun change(edit: (MailAccount) -> MailAccount) {
        val new = login?.account?.address?.let { address -> changeLogin(address) { it.copy(account = edit(it.account)) } } ?: return
        current.update { it.copy(account = new.account) }
        scope.launch { keepLogin() }
        MailCheck.sync(app, new.account)
    }

    /** Forgets the account and takes its email off this phone. The provider still has all of it. */
    suspend fun disconnect() = withContext(Dispatchers.IO) {
        MailCheck.sync(app, null)
        turn.withLock {
            synchronized(loginFile) {
                loginFile.delete()
                login = null
            }
            requestFile.delete()
            synchronized(keyTurn) { opened = null }
            watching?.cancel()
            forgetEverything()
            current.value = MailState(ready = true)
        }
    }

    private suspend fun forgetEverything() = withContext(Dispatchers.IO) {
        db.clearAllTables()
        MailDb.outbox(app).deleteRecursively()
    }

    /** Booking and invoice numbers mean something else once other records have been restored. */
    suspend fun afterRestore() {
        if (login == null) return
        db.mail().forgetChoices()
        db.mail().forgetInvoices()
    }

    // Looking for email

    fun checkIfStale() {
        val now = current.value
        if (now.connected && !now.checking && System.currentTimeMillis() - now.checkedAt > STALE) check()
    }

    fun check(): Deferred<List<MailMessage>> = scope.async { checkNow() }

    /** Brings in what is new and follows what changed. Gives back the new, unread email for the notifications. */
    suspend fun checkNow(): List<MailMessage> = withContext(Dispatchers.IO) {
        val login = login ?: return@withContext emptyList()
        current.update { it.copy(checking = true) }
        val fresh = mutableListOf<MailMessage>()
        var trouble: MailTrouble? = MailTrouble(MailProblem.BUSY)
        try {
            trouble = lookWith(login, fresh)
        } finally {
            current.update { it.copy(checking = false, trouble = trouble, checkedAt = if (trouble == null) System.currentTimeMillis() else it.checkedAt) }
        }
        fresh.filter { !it.seen && !it.mine }
    }

    private suspend fun lookWith(login: MailLogin, fresh: MutableList<MailMessage>): MailTrouble? = talk(login) { link ->
        listOf(MailFolder.INBOX, MailFolder.SENT).forEach { folder -> fresh += bringIn(link, folder) }
        followChanges(link)
        settleUnsure(link)
        // After everything else, so that slow downloads don't hold up the list.
        val theirs = clientAddresses()
        db.mail().messages().filter { email -> !email.downloaded && (email.writer in theirs || email.fromAddress in theirs || email.mine && email.recipients.any { it in theirs }) }.take(MOST_TEXTS).forEach { download(link, it) }
    }

    /** Takes a turn with the provider. The sign-in may have changed while waiting for it. */
    private suspend fun talk(login: MailLogin, work: suspend (MailLink) -> Unit): MailTrouble? = turn.withLock {
        val now = this.login
        if (now == null || now.account.address != login.account.address) return@withLock null
        try {
            link(now).use { work(it) }
            null
        } catch (e: MailTrouble) {
            e
        }
    }

    private suspend fun bringIn(link: MailLink, folder: MailFolder): List<MailMessage> {
        val mail = db.mail()
        val before = mail.mark(folder)
        val arrived = link.arrivals(folder, before, System.currentTimeMillis() - FIRST_LOOK)
        if (arrived.startAgain) mail.forgetNumbers(folder)
        val new = arrived.messages.mapNotNull { message ->
            val known = mail.find(folder, message.messageId)
            if (known == null) message.copy(id = mail.insert(message)).takeIf { it.id > 0 } else {
                // What was sent from here is fetched back once, because the provider's copy lists its files.
                mail.update(known.copy(uid = message.uid, seen = message.seen, date = message.date, downloaded = known.downloaded && (known.uid > 0 || arrived.startAgain)))
                null
            }
        }
        arrived.mark?.let { mail.save(it) }
        // The first look isn't news.
        return if (before == null) emptyList() else new
    }

    /** Where every client writes from, and everybody else there is to reach about them. */
    private suspend fun clientAddresses(): Set<String> =
        records().clients().run { all().flatMap { it.addresses() } + contacts().flatMap { it.email.addresses() } }.map { it.lowercase() }.toSet()

    /** Email read, moved or deleted in another app. */
    private suspend fun followChanges(link: MailLink) {
        val mail = db.mail()
        val theirs = clientAddresses()
        mail.messages().filter { it.uid > 0 && it.folder != MailFolder.ARCHIVE }.groupBy { it.folder }.forEach { (folder, all) ->
            val recent = all.take(MOST_FOLLOWED)
            val there = link.seen(folder, recent)
            listOf(true, false).forEach { seen -> recent.filter { there[it.id] == seen && it.seen != seen }.map { it.id }.ifEmpty { null }?.let { mail.setSeen(it, seen) } }
            val (keep, drop) = recent.filter { it.id !in there }.partition { email ->
                // Tidied away isn't thrown away: a client's email stays here unless it is in the bin.
                (email.recipients + email.fromAddress + email.writer).any { it.lowercase() in theirs } && !link.isInBin(email.messageId)
            }
            keep.forEach { if (mail.find(MailFolder.ARCHIVE, it.messageId) == null) mail.archive(it.id) }
            mail.deleteMessages(drop.map { it.id })
        }
    }

    /** An email that may or may not have gone has gone if the provider kept a copy. */
    private suspend fun settleUnsure(link: MailLink) = db.mail().drafts().filter { it.state == DraftState.UNSURE && it.messageId.isNotEmpty() }.forEach {
        if (link.isInSent(it.messageId)) finish(it)
    }

    private suspend fun download(link: MailLink, message: MailMessage) {
        try {
            db.mail().saveBody(message.id, link.body(message))
        } catch (e: MailTrouble) {
            // One that has just been moved is no reason to stop.
            if (e.problem != MailProblem.GONE) throw e
        }
    }

    /** Fetches the text of emails that aren't on the phone yet. */
    suspend fun download(messages: List<MailMessage>): MailTrouble? = withContext(Dispatchers.IO) {
        val login = login ?: return@withContext null
        val missing = messages.filter { !it.downloaded }
        if (missing.isEmpty()) return@withContext null
        var gone: MailTrouble? = null
        talk(login) { link -> missing.forEach { try { db.mail().saveBody(it.id, link.body(it)) } catch (e: MailTrouble) { if (e.problem == MailProblem.GONE) gone = e else throw e } } } ?: gone
    }

    suspend fun texts(ids: List<Long>): Map<Long, MailText> = db.mail().texts(ids).associateBy { it.id }
    suspend fun attachments(ids: List<Long>): Map<Long, List<MailAttachment>> = db.mail().attachments(ids).groupBy { it.mailId }

    /** Everything to and from a client's address, however old. How many were new to this phone, or what went wrong. */
    suspend fun findOlder(addresses: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        val login = login ?: return@withContext Result.success(0)
        var found = 0
        val trouble = talk(login) { link ->
            val mail = db.mail()
            val known = mail.messages().map { it.messageId }.toMutableSet()
            addresses.map { it.lowercase() }.flatMap(link::allWith).filter { known.add(it.messageId) }.forEach { message ->
                val id = mail.insert(message)
                if (id > 0) { download(link, message.copy(id = id)); found++ }
            }
        }
        if (trouble == null) Result.success(found) else Result.failure(trouble)
    }

    /** Marks emails here at once, then with the provider so that other apps agree. */
    fun markSeen(messages: List<MailMessage>, seen: Boolean) = scope.launch {
        val login = login ?: return@launch
        val changing = messages.filter { !it.mine && it.seen != seen }
        if (changing.isEmpty()) return@launch
        db.mail().setSeen(changing.map { it.id }, seen)
        talk(login) { it.markSeen(changing, seen) }
    }

    /** Brings an attached file onto the phone, ready to open or share. */
    suspend fun fetch(attachment: MailAttachment): Result<File> = withContext(Dispatchers.IO) {
        val login = login ?: return@withContext Result.failure(MailTrouble(MailProblem.NO_ACCOUNT))
        val message = db.mail().message(attachment.mailId) ?: return@withContext Result.failure(MailTrouble(MailProblem.GONE))
        val file = app.newShareFile(attachment.name)
        if (file.parentFile!!.usableSpace < attachment.bytes * 2) return@withContext Result.failure(MailTrouble(MailProblem.NO_ROOM))
        val trouble = talk(login) { link -> file.outputStream().use { link.save(message, attachment.part, it) } }
        if (trouble == null) Result.success(file) else { file.delete(); Result.failure(trouble) }
    }

    fun choose(conversation: Conversation, bookingId: Long?) = scope.launch {
        db.mail().save(BookingChoice(conversation.choice(current.value.choices)?.messageId ?: conversation.emails.first().messageId, bookingId))
    }

    // Writing

    /** Keeps a new draft, with copies of [files]. It is forgotten if the harpist leaves without changing it. */
    suspend fun startDraft(draft: MailDraft, files: List<OutgoingFile> = emptyList()): Long = withContext(Dispatchers.IO) {
        val id = db.mail().insert(draft)
        files.forEach { file -> file.file.inputStream().use { keepFile(id, file.name, file.type, it) } }
        load()
        id
    }

    private suspend fun keepFile(draftId: Long, name: String, type: String, from: java.io.InputStream): FileProblem? {
        val room = MOST_ATTACHED - db.mail().filesOf(draftId).sumOf { it.bytes }
        val copy = File(MailDb.outbox(app), UUID.randomUUID().toString())
        val bytes = copy.outputStream().use { out ->
            val buffer = ByteArray(65_536)
            var total = 0L
            while (total <= room) { val count = from.read(buffer); if (count < 0) break; out.write(buffer, 0, count); total += count }
            total
        }
        if (bytes > room) { copy.delete(); return FileProblem.TOO_BIG }
        db.mail().insert(DraftFile(0, draftId, safeFileName(name), type, bytes, copy.name))
        return null
    }

    /** Attaches a file that the harpist picked in another app. */
    suspend fun attach(draftId: Long, uri: Uri): FileProblem? = withContext(Dispatchers.IO) {
        try {
            val name = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            val input = app.contentResolver.openInputStream(uri) ?: return@withContext FileProblem.UNREADABLE
            input.use { keepFile(draftId, name ?: "Attachment", app.contentResolver.getType(uri) ?: "application/octet-stream", it) }
        } catch (_: IOException) {
            FileProblem.UNREADABLE
        } catch (_: RuntimeException) {
            // The app that holds the file can fail in ways that arrive here as almost anything.
            FileProblem.UNREADABLE
        }
    }

    suspend fun attach(draftId: Long, file: OutgoingFile): FileProblem? = withContext(Dispatchers.IO) { file.file.inputStream().use { keepFile(draftId, file.name, file.type, it) } }

    fun detach(file: DraftFile) = scope.launch {
        db.mail().deleteFile(file.id)
        File(MailDb.outbox(app), file.file).delete()
    }

    suspend fun save(draftId: Long, sendTo: String, subject: String, text: String) {
        val draft = db.mail().draft(draftId) ?: return
        // An email that may already have gone keeps saying so until the harpist decides.
        db.mail().update(draft.copy(sendTo = sendTo, subject = subject, text = text, changedAt = System.currentTimeMillis()))
        load()
    }

    suspend fun discard(draftId: Long) = withContext(Dispatchers.IO) {
        db.mail().filesOf(draftId).forEach { File(MailDb.outbox(app), it.file).delete() }
        db.mail().deleteDraft(draftId)
        load()
    }

    /**
     * Sends a draft, once. It goes on even if the screen is closed. Whatever happens, nothing here tries
     * again by itself, and pressing Send twice gives the answer to the first press. Null when it was sent.
     */
    fun send(draftId: Long): Deferred<MailTrouble?> = synchronized(leaving) {
        leaving[draftId]?.takeIf { it.isActive } ?: scope.async { sendNow(draftId) }.also { leaving[draftId] = it }
    }

    private suspend fun sendNow(draftId: Long): MailTrouble? = sending.withLock {
        val login = login ?: return MailTrouble(MailProblem.NO_ACCOUNT)
        // Nothing left to send means that it went.
        val draft = db.mail().draft(draftId) ?: return null
        val outbox = MailDb.outbox(app)
        // The same email keeps the same id, so a second try can be told from a second email.
        val ready = draft.copy(state = DraftState.SENDING, problem = "", messageId = draft.messageId.ifEmpty { "${UUID.randomUUID()}@${domainOf(login.account.address)}" }, changedAt = System.currentTimeMillis())
        db.mail().update(ready)
        load()
        val mail = OutgoingMail(
            ready.messageId, ready.sendTo.addresses(), ready.subject.trim(), quoteUnder(ready.text, ready.quoted), ready.answers,
            db.mail().filesOf(draftId).map { OutgoingFile(it.name, it.type, File(outbox, it.file)) },
        )
        val trouble = try {
            link(login).use { it.send(mail) }
            null
        } catch (e: MailTrouble) {
            e
        }
        if (trouble != null) {
            db.mail().setState(draftId, if (trouble.problem == MailProblem.UNSURE) DraftState.UNSURE else DraftState.FAILED, listOf(trouble.problem.text, trouble.detail).filter { it.isNotBlank() }.joinToString("\n"))
            load()
            return trouble
        }
        finish(ready)
        if (!login.account.provider.keepsSent) scope.launch { talk(login) { if (!it.isInSent(mail.messageId)) it.keepInSent(mail) } }
        null
    }

    /** The harpist looked, and it had gone after all. */
    fun wasSent(draft: MailDraft) = scope.launch { finish(draft) }

    /** Moves a sent draft into its conversation, and marks the quote or invoice inside it as sent. */
    private suspend fun finish(draft: MailDraft) {
        val login = login ?: return
        val text = quoteUnder(draft.text, draft.quoted)
        val mail = db.mail()
        if (mail.find(MailFolder.SENT, draft.messageId) == null) {
            val id = mail.insert(
                MailMessage(
                    folder = MailFolder.SENT, messageId = draft.messageId, answers = draft.answers, subject = draft.subject.trim(), fromName = login.account.name,
                    fromAddress = login.account.address.lowercase(), toAddresses = draft.sendTo.addresses().joinToString(" ") { it.lowercase() }, date = System.currentTimeMillis(), mine = true, seen = true,
                ),
            )
            if (id > 0) mail.saveBody(id, MailBody(text, attachments = emptyList()))
        }
        draft.invoiceId?.let { records().invoices().markSent(it) }
        discard(draft.id)
    }

    /** Waits for the sign-in to be read, for work that Android starts by itself. */
    suspend fun ready(): MailState = state.first { it.ready }

    private companion object {
        const val MOST_FOLLOWED = 300
        const val MOST_TEXTS = 60
    }
}
