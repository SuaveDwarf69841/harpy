package app.harpy.feature.expenses

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.domain.asMoney
import app.harpy.domain.gstIn
import app.harpy.domain.percentOf
import app.harpy.feature.settings.isValidAbn
import app.harpy.platform.Receipts
import app.harpy.platform.TextReader
import app.harpy.ui.ChoiceChips
import app.harpy.ui.Field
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
    private val fill: ((List<ReceiptRow>) -> ReceiptFacts)?,
) {
    private var job by mutableStateOf<Job?>(null)
    private var reading by mutableStateOf<Job?>(null)
    var error by mutableStateOf("")
        private set

    /** What is happening, or what was filled in from the photo. */
    var note by mutableStateOf("")
        private set
    val adding: Boolean get() = job != null

    /** Adds a photo or PDF. [cameraFile] is a full-size photo to delete once it has been copied. */
    fun add(source: Uri, cameraFile: String? = null) {
        error = ""
        note = "Adding receipt"
        reading?.cancel()
        job = scope.launch {
            val name = Receipts.import(context, source)
            note = ""
            if (name == null) error = "That receipt couldn't be opened. Try a photo of it." else {
                discard()
                change(name)
                if (fill != null) reading = scope.launch { read(name, fill) }
            }
            cameraFile?.let { Receipts.delete(context, it) }
            job = null
        }
    }

    /** Only a shortcut: when nothing can be read, the form simply stays as it is. */
    private suspend fun read(name: String, fill: (List<ReceiptRow>) -> ReceiptFacts) {
        note = "Reading the receipt"
        val filled = Receipts.load(context, name, READABLE_SIDE)?.let { fill(rowsOf(TextReader.current.read(it))).names }.orEmpty()
        note = when (filled.size) {
            0 -> ""
            1 -> "Filled in the ${filled.single()} from the receipt. Please check it."
            else -> "Filled in the ${filled.dropLast(1).joinToString(", ")} and ${filled.last()} from the receipt. Please check them."
        }
    }

    fun remove() {
        reading?.cancel()
        note = ""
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
        // Nothing may change after the person has pressed Save.
        reading?.cancel()
        note = ""
        return error.isEmpty()
    }

    /** The photo that the record no longer has once it is saved with [kept], or deleted. For [HarpyScope.dropFile] or [HarpyScope.delete], which look after the file. */
    fun leftBehind(kept: String?): String? = saved?.takeIf { it != kept }?.let { "receipts/$it" }
}

/** Bigger pictures take longer to read and aren't read any better. */
private const val READABLE_SIDE = 1500

/** [fill] is given the text on a new receipt, and returns what it filled in. Leave it out for a form that is already complete. */
@Composable
fun HarpyScope.rememberReceiptEditor(saved: String?, current: () -> String?, change: (String?) -> Unit, fill: ((List<ReceiptRow>) -> ReceiptFacts)? = null): ReceiptEditor {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { ReceiptEditor(context, scope, this, saved, current, change, fill) }
}

@Composable
internal fun BusinessShareField(amountCents: Long, percent: Int, error: String, onChange: (Int) -> Unit) = IntField(
    "Business share", percent, onChange, range = 0..100, suffix = "%", error = error,
    help = if (percent in 1..99 && amountCents > 0) "${percentOf(amountCents, percent).asMoney()} of this is for the business" else "Lower this if you also use it privately",
)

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

/** Only shown to a business registered for GST, because nobody else needs it. */
@Composable
internal fun SupplierAbnField(abn: String, amountCents: Long, claimsGst: Boolean, onChange: (String) -> Unit) = Field(
    "Supplier's ABN", abn, onChange, keyboard = KeyboardType.Number,
    error = if (abn.isBlank() || isValidAbn(abn)) "" else "Check this ABN. It should have 11 digits.",
    help = if (claimsGst && amountCents > TAX_INVOICE_OVER_CENTS) "Needed to claim the GST. It's on the tax invoice." else "On their receipt or invoice",
)

/** Says how far through the gaps in the year-end checklist this is. [after] is how many come after this one. */
@Composable
internal fun FixingNote(gap: PurchaseGap, after: Int) = SmallNote(
    when (gap) {
        PurchaseGap.RECEIPT -> "This one has no receipt photo."
        PurchaseGap.SUPPLIER -> "This one doesn't say who it was bought from."
        PurchaseGap.ABN -> "This one needs the supplier's ABN."
    } + when (after) {
        0 -> " It's the last one."
        1 -> " There's 1 more after it."
        else -> " There are $after more after it."
    },
)

@Composable
internal fun SmallNote(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Earlier entries that fill in the form with one tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Suggestions(options: List<T>, text: (T) -> String, onPick: (T) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option -> SuggestionChip(onClick = { onPick(option) }, label = { Text(text(option), Modifier.padding(vertical = 6.dp)) }) }
    }
}
