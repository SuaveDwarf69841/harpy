package app.harpy.feature.expenses

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harpy.domain.asMoney
import app.harpy.domain.gstIn
import app.harpy.domain.percentOf
import app.harpy.platform.Receipts
import app.harpy.ui.ChoiceChips
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.MoneyField
import app.harpy.ui.SectionTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/* The parts that an expense and a piece of equipment have in common: the receipt photo and the GST. */

/**
 * Looks after the photo files while a form is open, so that nothing is lost before the form is
 * saved and nothing is left behind after. [current] and [change] read and write the form's own
 * record, and [saved] is the photo it opened with.
 */
@Stable
class ReceiptEditor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val form: HarpyScope,
    private val saved: String?,
    private val current: () -> String?,
    private val change: (String?) -> Unit,
) {
    private var job by mutableStateOf<Job?>(null)
    var error by mutableStateOf("")
        private set
    val adding: Boolean get() = job != null

    /** [cameraFile] is a full-size photo to delete once it has been copied. */
    fun add(picture: Uri, cameraFile: String? = null) {
        error = ""
        job = scope.launch {
            val name = Receipts.import(context, picture)
            if (name == null) error = "That photo couldn't be read. Try another one." else {
                discard()
                change(name)
            }
            cameraFile?.let { Receipts.delete(context, it) }
            job = null
        }
    }

    fun remove() {
        discard()
        change(null)
    }

    /** Deletes a photo added on this form. The one it opened with stays until the change is saved. */
    fun discard() {
        val name = current() ?: return
        // Uses write only because it outlives the screen.
        if (name != saved) form.write { Receipts.delete(context, name) }
    }

    /** Waits for a photo still being copied. False when it failed, so nobody saves without noticing. */
    suspend fun settled(): Boolean {
        job?.join()
        return error.isEmpty()
    }

    /** Call once the record is saved with [kept], or with null once it is deleted. */
    suspend fun finish(kept: String?) {
        if (saved != null && saved != kept) Receipts.delete(context, saved)
    }
}

@Composable
fun HarpyScope.rememberReceiptEditor(saved: String?, current: () -> String?, change: (String?) -> Unit): ReceiptEditor {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { ReceiptEditor(context, scope, this, saved, current, change) }
}

@Composable
internal fun BusinessShareField(amountCents: Long, percent: Int, error: String, onChange: (Int) -> Unit) = IntField(
    "Business share", percent, onChange, range = 0..100, suffix = "%", error = error,
    help = if (percent in 1..99 && amountCents > 0) "${percentOf(amountCents, percent).asMoney()} of this is for the business" else "Lower this if you also use it privately",
)

/** Purchases above this need a tax invoice before the GST can be claimed back. Checked December 2026. */
private const val TAX_INVOICE_OVER_CENTS = 8_250L

@Composable
internal fun GstSection(gst: GstDraft, amountCents: Long, percent: Int, onChange: (GstDraft) -> Unit) {
    SectionTitle("GST")
    ChoiceChips(gst.on, GstOnReceipt.entries, { it.label }, { onChange(gst.copy(on = it)) })
    if (gst.on == GstOnReceipt.SOME) {
        MoneyField(
            "GST on the receipt", gst.receiptCents, { onChange(gst.copy(receiptCents = it)) },
            error = if (gst.tooMuch(amountCents)) "GST can't be more than ${gstIn(amountCents).asMoney()} on this price" else "",
        )
    }
    if (gst.on != GstOnReceipt.NONE) {
        SmallNote("You can claim back ${gst.claimable(amountCents, percent).asMoney()}." + if (amountCents > TAX_INVOICE_OVER_CENTS) " Over $82.50, you need a tax invoice to claim it." else "")
    }
}

@Composable
internal fun SmallNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Earlier entries that fill in the form with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Suggestions(options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option -> SuggestionChip(onClick = { onPick(option) }, label = { Text(text(option), maxLines = 1) }) }
    }
}
