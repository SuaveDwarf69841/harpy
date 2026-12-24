package app.harpy

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harpy.data.DeletedRecord
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.domain.FinancialYear
import app.harpy.feature.invoices.sentCopies
import app.harpy.feature.tax.YearLocked
import app.harpy.feature.tax.keepingLockedYears
import app.harpy.feature.undo.CantPutBack
import app.harpy.feature.undo.deleting
import app.harpy.feature.undo.droppingFile
import app.harpy.feature.undo.forgetDeleted
import app.harpy.feature.undo.putBack as putBackInto
import app.harpy.feature.widget.NextUpWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Something to say over whichever screen is showing once a change has been made, or refused. */
sealed interface ScreenNotice {
    /** [record] can still be put back. */
    data class Deleted(val record: DeletedRecord) : ScreenNotice
    data class Said(val text: String) : ScreenNotice
    data class Locked(val year: FinancialYear) : ScreenNotice
}

class HarpyViewModel(app: Application) : AndroidViewModel(app) {
    private val db = (app as HarpyApp).db

    /** Null only until the first load finishes. */
    val data: StateFlow<HarpyData?> = db.observe().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val current = MutableStateFlow<ScreenNotice?>(null)
    val notice: StateFlow<ScreenNotice?> = current.asStateFlow()

    private val copies = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val sentCopies: StateFlow<Map<Long, Int>> = copies.asStateFlow()

    init {
        viewModelScope.launch { data.filterNotNull().collect { NextUpWidget.refresh(app) } }
        viewModelScope.launch(Dispatchers.Default) { data.filterNotNull().collect { now -> copies.update { now.sentCopies(it) } } }
    }

    /** The client is about to get this one as it is now. */
    fun sentAgain(invoiceId: Long) = copies.update { data.value?.sentCopies(it - invoiceId) ?: it }

    fun noticeSeen(seen: ScreenNotice) {
        current.compareAndSet(seen, null)
    }

    fun say(text: String) {
        current.value = ScreenNotice.Said(text)
    }

    /** Changes are made one at a time and in the order they were asked for, so the last one is what stays. */
    private val writing = Mutex()

    /** Runs a write that outlives the screen, then calls [then] on the main thread with its result, or [refused] if it would have changed a locked year. */
    fun <T> write(then: (T) -> Unit = {}, refused: () -> Unit = {}, block: suspend HarpyDb.() -> T) {
        viewModelScope.launch {
            val result = try {
                // Away from the main thread, so a change is never left half done while the screen is busy.
                writing.withLock { withContext(Dispatchers.IO) { db.keepingLockedYears(block) } }
            } catch (e: YearLocked) {
                current.value = ScreenNotice.Locked(e.year)
                return@launch refused()
            }
            then(result)
        }
    }

    /**
     * Runs something that outlives the screen and changes only files, such as copying in sheet music
     * from the internet. It holds up no other change, and isn't checked against locked years.
     */
    fun <T> keepFile(then: (T) -> Unit = {}, block: suspend HarpyDb.() -> T) {
        viewModelScope.launch { then(db.block()) }
    }

    /** Deletes something in a way that can be undone for a week. [files] are paths inside filesDir that belong to it. */
    fun delete(title: String, files: List<String> = emptyList(), then: () -> Unit = {}, block: suspend HarpyDb.() -> Unit) =
        write(then = { gone: DeletedRecord? -> current.value = gone?.let(ScreenNotice::Deleted); then() }) { deleting(title, files, block = block) }

    /** Saves a record that no longer uses [file], which can be put back for a week too. Without a [file] it is a plain write. */
    fun dropFile(title: String, file: String?, then: () -> Unit = {}, refused: () -> Unit = {}, block: suspend HarpyDb.() -> Unit) =
        write(then = { _: Unit -> then() }, refused) { if (file == null) block() else droppingFile(title, file, block = block) }

    fun putBack(record: DeletedRecord) = write(then = { problem: String? -> current.value = ScreenNotice.Said(problem ?: "Put back") }) {
        try { putBackInto(record); null } catch (e: CantPutBack) { e.message }
    }

    /** Deletes [records] for good, with their files. */
    fun forget(records: List<DeletedRecord>) = write { forgetDeleted(getApplication(), records) }
}
