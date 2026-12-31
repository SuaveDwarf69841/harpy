package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.harpy.data.HarpType
import app.harpy.data.ServicePackage
import app.harpy.feature.expenses.SmallNote
import app.harpy.feature.expenses.Suggestions
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FieldPair
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Screen
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDraft

/** Price list: the packages, each with a price for each harp or one for both, and what the PA costs on top. */
@Composable
fun HarpyScope.PackagesScreen() {
    // The package being edited: null for none, 0 for a new one.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var addingPa by rememberSaveable { mutableStateOf(false) }
    val (pa, packages) = data.packages.partition { it.isPa }

    Screen(
        "Price list", ::back,
        floatingAction = {
            if (packages.isNotEmpty()) {
                ExtendedFloatingActionButton(text = { Text("Add package") }, icon = { Icon(Icons.Filled.Add, "Add package") }, onClick = { editing = 0 })
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            if (packages.isEmpty()) {
                item {
                    EmptyState(
                        if (pa.isEmpty()) "Your price list is empty" else "No packages yet",
                        "Add what you offer, such as a ceremony or a 45 minute lesson, with a price for each harp. Then choose it for a booking, or drop it into any quote or invoice.",
                        "Add package",
                    ) { editing = 0 }
                }
            }
            items(packages, key = { it.id }) { item ->
                ListRow(item.name, detail = item.description, trailing = item.priceText(), onClick = { editing = item.id })
            }
            item { SectionTitle("PA") }
            items(pa, key = { it.id }) { item ->
                ListRow(item.name, detail = item.description.ifBlank { PA_HELP }, trailing = item.priceText(), onClick = { editing = item.id })
            }
            if (pa.isEmpty()) item { ListRow("Add a price for your PA", detail = PA_HELP, onClick = { addingPa = true }) }
        }
    }

    editing?.let { id ->
        val stored = data.packages.firstOrNull { it.id == id }
        if (id == 0L || stored != null) PackageDialog(stored) { editing = null }
    }
    if (addingPa) PackageDialog(null, NEW_PA) { addingPa = false }
}

private const val PA_HELP = "Goes on top of the fee when a booking includes your PA"
private val IDEAS = listOf("Ceremony", "Ceremony and drinks", "Reception", "Funeral service", "45 minute lesson")

/** The PA before the harpist has put it on the price list. */
internal val NEW_PA = ServicePackage(name = PA_NAME, isPa = true)

/** Changes what is [stored] on the price list, or adds to it, starting with [new]. [onSaved] gets what was added. */
@Composable
internal fun HarpyScope.PackageDialog(stored: ServicePackage?, new: ServicePackage = ServicePackage(), onSaved: (ServicePackage) -> Unit = {}, onClose: () -> Unit) {
    val original by rememberDraft { stored?.let { if (it.isByHarp) it.byHarp(it.priceOn(HarpType.PEDAL), it.priceOn(HarpType.LEVER)) else it } ?: new }
    var draft by rememberDraft { original }
    val isNew = original.id == 0L
    val what = if (original.isPa) "PA" else "package"
    var byHarp by rememberSaveable { mutableStateOf(if (isNew) !original.isPa else original.isByHarp) }
    // Money fields keep their own text, so carrying a price over means starting them again.
    var refill by rememberSaveable { mutableIntStateOf(0) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val nameError = if (draft.name.isBlank()) "Give it a name" else ""
    val priceError = if (draft.priceCents <= 0) "Enter a price" else ""

    FormDialog(
        if (isNew) "Add $what" else "Edit $what",
        onSave = {
            tried = true
            if (nameError.isEmpty() && priceError.isEmpty()) {
                val saved = catchUp(original, draft, stored).let { it.copy(name = it.name.trim(), description = it.description.trim()) }
                write(then = { id: Long -> onSaved(saved.copy(id = id)) }) { invoices().save(saved) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("Package, ${stored.name}") { invoices().delete(stored) }; onClose() }),
    ) {
        Field("Name", draft.name, { draft = draft.copy(name = it) }, help = if (original.isPa) "Clients see this on quotes and invoices" else "", error = if (tried) nameError else "")
        if (isNew && draft.name.isBlank() && !original.isPa) {
            Suggestions(IDEAS.filter { idea -> data.packages.none { it.name.equals(idea, ignoreCase = true) } }, { it }) { draft = draft.copy(name = it) }
        }
        Field("What's included", draft.description, { draft = draft.copy(description = it) }, lines = 2)
        if (!original.isPa) SwitchRow("Different price for each harp", byHarp, { on ->
            byHarp = on
            refill++
            draft = if (on) draft.byHarp(draft.priceCents, draft.priceCents) else draft.copy(pedalCents = null, leverCents = null)
        })
        val gst = if (data.settings.gstRegistered) "Including GST" else ""
        key(refill) {
            if (byHarp) {
                FieldPair(
                    { MoneyField(HarpType.PEDAL.label, draft.pedalCents ?: 0, { cents -> draft = draft.byHarp(cents, draft.leverCents) }, it, error = if (tried) priceError else "") },
                    { MoneyField(HarpType.LEVER.label, draft.leverCents ?: 0, { cents -> draft = draft.byHarp(draft.pedalCents, cents) }, it) },
                )
                SmallNote((if (gst.isEmpty()) "" else "$gst. ") + "Leave one empty if you don't offer it on that harp.")
            } else MoneyField("Price", draft.priceCents, { draft = draft.copy(priceCents = it) }, help = gst, error = if (tried) priceError else "")
        }
        if (!isNew) SmallNote("Bookings, quotes and invoices you've already made won't change.")
    }
}
