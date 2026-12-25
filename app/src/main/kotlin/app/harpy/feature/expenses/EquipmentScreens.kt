package app.harpy.feature.expenses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.harpy.data.Equipment
import app.harpy.data.EquipmentKind
import app.harpy.data.kindName
import app.harpy.data.ownWords
import app.harpy.data.pastEquipmentKinds
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.domain.gstIn
import app.harpy.feature.undo.DELETED_NOTE
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.DateField
import app.harpy.ui.EmptyState
import app.harpy.ui.FactRow
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.IntField
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.OtherField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings
import kotlinx.coroutines.launch

/** Harps and other gear the business owns, with what is gone listed last. */
@Composable
fun HarpyScope.EquipmentScreen() = Screen("Equipment", ::back, floatingAction = { AddButton("Add equipment") { go(Routes.editEquipment()) } }) { padding ->
    val (owned, gone) = data.equipment.partition { it.soldDate == null }
    LazyColumn(contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (data.equipment.isEmpty()) {
            item { EmptyState("No equipment yet", "Add your harps, amps, stands and other gear. The Tax tab uses it to work out depreciation, and serial numbers help with insurance.") }
        }
        if (owned.any { it.amountCents > 0 }) {
            item {
                Panel {
                    FactRow("What you paid", owned.sumOf { it.amountCents }.asMoney(), strong = true)
                    SmallNote("For the gear you still own.")
                }
            }
        }
        section("Harps", owned.filter { it.kind == EquipmentKind.HARP }) { EquipmentRow(it) }
        section("Other gear", owned.filter { it.kind != EquipmentKind.HARP }) { EquipmentRow(it) }
        section("Sold or gone", gone.sortedByDescending { it.soldDate }) { EquipmentRow(it) }
    }
}

private fun LazyListScope.section(title: String, gear: List<Equipment>, row: @Composable (Equipment) -> Unit) {
    if (gear.isEmpty()) return
    item(key = title) { SectionTitle(title) }
    items(gear, key = { it.id }) { row(it) }
}

@Composable
private fun HarpyScope.EquipmentRow(gear: Equipment) = ListRow(
    gear.name,
    detail = when {
        gear.soldDate != null -> "Gone since ${gear.soldDate.asShortDate(today)}"
        else -> listOfNotNull(
            gear.kindName.takeIf { gear.kind != EquipmentKind.HARP && (gear.kind != EquipmentKind.OTHER || gear.otherKind.isNotBlank()) },
            gear.serial.takeIf { it.isNotBlank() }?.let { "Serial $it" },
            "${gear.businessPercent}% business".takeIf { gear.businessPercent < 100 },
        ).joinToString(", ")
    },
    trailing = if (gear.amountCents > 0) gear.amountCents.asMoney() else "",
    trailingDetail = if (gear.amountCents > 0 && gear.receiptFile == null) "No receipt" else "",
    trailingDetailColor = MaterialTheme.strings.warning,
    onClick = { go(Routes.editEquipment(gear.id)) },
)

/** [kind] starts off a new record. Only a name is needed, so a harp can be added just for its care log. */
@Composable
fun HarpyScope.EditEquipmentScreen(id: Long, kind: EquipmentKind?, fix: PurchaseGap? = null) {
    val stored = data.equipment(id)
    if (id != 0L && stored == null) return

    val scope = rememberCoroutineScope()
    val registered = data.settings.gstRegistered
    val thisYear = FinancialYear.of(today).endYear
    val original by rememberDraft { stored ?: Equipment(kind = kind ?: EquipmentKind.HARP) }
    var draft by rememberDraft { original }
    val originalGst = remember { if (id == 0L && registered) GstDraft(GstOnReceipt.ALL) else GstDraft.from(original.amountCents, original.businessPercent, original.gstCents) }
    var gst by rememberDraft { originalGst }
    var filledIn by rememberSaveable { mutableIntStateOf(0) }

    fun fill(rows: List<ReceiptRow>): ReceiptFacts {
        val new = readReceipt(rows, today, data.equipment.map { it.supplier } + data.suppliers().map { it.supplier }).toFill(
            draft.amountCents.takeIf { it > 0 }, supplierTouched = draft.supplier.isNotBlank(), dayTouched = draft.boughtDate != null, gstTouched = !registered || gst != originalGst, categoryTouched = true,
        )
        draft = draft.copy(amountCents = new.amountCents ?: draft.amountCents, boughtDate = new.day ?: draft.boughtDate, supplier = new.supplier ?: draft.supplier)
        new.gstCents?.let { gst = GstDraft.printed(draft.amountCents, it) }
        val abn = if (registered && draft.supplierAbn.isBlank()) abnOn(rows, data.settings.abn) ?: data.abnOf(draft.supplier).ifEmpty { null } else null
        if (abn != null) draft = draft.copy(supplierAbn = abn)
        filledIn++
        return new.copy(abn = abn)
    }
    val receipt = rememberReceiptEditor(original.receiptFile, { draft.receiptFile }, { draft = draft.copy(receiptFile = it) }, ::fill)

    var checked by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val shareError = if (checked && draft.businessPercent == 0) "Enter a number from 1 to 100" else ""

    val gapsAfter = if (fix == null || stored?.boughtDate == null) emptyList() else data.gapsAfter(GapItem(stored.boughtDate, true, id), fix)

    fun save() {
        checked = true
        if (saving || draft.name.isBlank() || draft.businessPercent == 0 || gst.tooMuch(draft.amountCents)) return
        saving = true
        scope.launch {
            if (!receipt.settled()) {
                saving = false
                return@launch
            }
            val now = catchUp(original, draft, stored)
            val edited = now.copy(
                name = now.name.trim(), serial = now.serial.trim(), supplier = now.supplier.trim(), notes = now.notes.trim(), supplierAbn = now.supplierAbn.trim(),
                gstCents = catchUp(originalGst, gst, stored?.let { GstDraft.from(it.amountCents, it.businessPercent, it.gstCents) }).claimable(now.amountCents, now.businessPercent),
                otherKind = ownWords(now.kind == EquipmentKind.OTHER, now.otherKind),
            )
            dropFile("Receipt photo, ${original.name}", receipt.leftBehind(edited.receiptFile), then = { if (gapsAfter.isEmpty()) back() else replaceWith(gapsAfter.first().route(fix!!)) }, refused = { saving = false }) { expenses().save(edited) }
        }
    }

    Screen(
        if (id == 0L) "New equipment" else "Edit equipment",
        rememberDiscardGuard(draft != original || gst != originalGst) { receipt.discard(); back() },
        actions = { if (id != 0L) IconButton(onClick = { asking = true }) { Icon(Icons.Outlined.Delete, "Delete equipment") } },
        bottomBar = { SaveBar(if (gapsAfter.isNotEmpty()) "Save and next" else "Save equipment") { save() } },
    ) { padding ->
        ScrollBody(padding) {
            if (fix != null) FixingNote(fix, gapsAfter.size)
            ChoiceChips(draft.kind, EquipmentKind.entries, { it.label }, { draft = draft.copy(kind = it) })
            if (draft.kind == EquipmentKind.OTHER) OtherField("What kind of equipment", draft.otherKind, { draft = draft.copy(otherKind = it) }, data.pastEquipmentKinds(), example = "a tuner")
            Field(
                "Name", draft.name, { draft = draft.copy(name = it) }, capitals = KeyboardCapitalization.Words,
                help = "Such as the make and model", error = if (checked && draft.name.isBlank()) "Give it a name" else "",
            )
            Field("Serial number", draft.serial, { draft = draft.copy(serial = it) }, capitals = KeyboardCapitalization.Characters, help = "Handy for insurance")

            if (id != 0L && original.kind == EquipmentKind.HARP && original.soldDate == null) {
                ListRow("Care log", detail = "String changes, servicing and reminders", onClick = { go(Routes.harp(id)) })
            }

            SectionTitle("Buying it")
            ReceiptPhotoField(draft.receiptFile, receipt)
            key(filledIn) {
                MoneyField(
                    "Amount paid", draft.amountCents, { draft = draft.copy(amountCents = it) },
                    help = if (registered) "Including GST. Leave empty if you don't own it." else "Leave empty if you don't own it",
                )
            }
            Field("Bought from", draft.supplier, { draft = draft.copy(supplier = it) }, capitals = KeyboardCapitalization.Words)
            OptionalDate("Date bought", draft.boughtDate, today) { draft = draft.copy(boughtDate = it, businessFrom = draft.businessFrom.takeIf { _ -> it != null }) }
            if (draft.amountCents > 0 && draft.boughtDate == null) SmallNote("Depreciation can't be worked out without this date.")
            BusinessShareField(draft.amountCents, draft.businessPercent, shareError) { draft = draft.copy(businessPercent = it) }
            if (draft.amountCents > 0 && (registered || original.gstCents > 0)) key(filledIn) { GstSection(gst, draft.amountCents, draft.businessPercent) { gst = it } }
            if (draft.amountCents > 0 && (registered || original.supplierAbn.isNotBlank())) {
                SupplierAbnField(draft.supplierAbn, draft.amountCents, gst.on != GstOnReceipt.NONE) { draft = draft.copy(supplierAbn = it) }
            }

            if (draft.amountCents > 0) {
                SectionTitle("Tax history")
                draft.boughtDate?.let { bought ->
                    SwitchRow(
                        "I used it privately first", draft.businessFrom != null, { draft = draft.copy(businessFrom = if (it) bought else null) },
                        help = "Depreciation starts when you began using it for the business.",
                    )
                    draft.businessFrom?.let { from -> DateField("First used for the business", from, { draft = draft.copy(businessFrom = it) }) }
                }
                val lastYear = draft.lastValueYear
                SwitchRow(
                    "Already on an earlier tax return", lastYear != null,
                    { draft = if (it) draft.copy(lastValueYear = thisYear - 1, lastValueCents = 0) else draft.copy(lastValueYear = null, lastValueCents = null) },
                    help = "Your accountant can tell you how much is left to claim.",
                )
                if (lastYear != null) {
                    ChoiceField("As at", lastYear, (thisYear - 1 downTo minOf(thisYear - 5, lastYear)).toList(), { "30 June $it" }, { draft = draft.copy(lastValueYear = it) })
                    MoneyField("Value left for your business", draft.lastValueCents ?: 0, { draft = draft.copy(lastValueCents = it) }, help = "The business share only, at 30 June $lastYear")
                }
                IntField(
                    "Effective life", draft.lifeYears ?: 0, { draft = draft.copy(lifeYears = it.takeIf { years -> years > 0 }) }, range = 0..100, suffix = "years",
                    help = if (draft.businessFrom != null) "Needed to work out what was left to claim when you began using it for the business. The ATO publishes a life for each kind of gear."
                    else "Only needed if your accountant uses effective life. Otherwise leave it at 0.",
                )
            }

            if (id != 0L) SoldSection(draft, registered) { draft = it }
            Field("Notes", draft.notes, { draft = draft.copy(notes = it) }, lines = 2)
        }
    }

    if (asking) {
        ConfirmDialog(
            "Delete this equipment?",
            (if (draft.kind == EquipmentKind.HARP) "Its receipt photo and care log go too. " else "Its receipt photo goes too. ") +
                "If you sold it or no longer have it, mark that instead, so your tax records stay complete. $DELETED_NOTE",
            confirm = "Delete", onDismiss = { asking = false },
            onConfirm = {
                asking = false
                receipt.discard()
                delete("Equipment, ${original.name}", listOfNotNull(receipt.leftBehind(null)), then = ::back) { expenses().delete(original) }
            },
        )
    }
}

/** Marks gear as gone without losing its history. */
@Composable
private fun HarpyScope.SoldSection(gear: Equipment, registered: Boolean, onChange: (Equipment) -> Unit) {
    val soldDate = gear.soldDate
    if (soldDate == null) {
        OutlinedButton(onClick = { onChange(gear.copy(soldDate = today)) }) { Text("I sold it or no longer have it") }
        return
    }
    fun priced(cents: Long, gst: Boolean) = gear.copy(soldCents = cents, soldGstCents = if (gst) gstIn(cents) else 0)
    var withGst by rememberSaveable { mutableStateOf(if (gear.soldCents == 0L) registered else gear.soldGstCents > 0) }
    SectionTitle("Sold or gone") { TextButton(onClick = { onChange(gear.copy(soldDate = null, soldCents = 0, soldGstCents = 0)) }) { Text("I still have it") } }
    DateField("Date", soldDate, { onChange(gear.copy(soldDate = it)) })
    MoneyField("What you got for it", gear.soldCents, { onChange(priced(it, withGst)) }, help = "The sale price or insurance payout. Leave empty if nothing.")
    if (registered && gear.soldCents > 0) {
        SwitchRow(
            "The price includes GST", withGst, { withGst = it; onChange(priced(gear.soldCents, it)) },
            help = if (withGst) "${gear.soldGstCents.asMoney()} goes on your activity statement." else "Leave this off if it was lost or scrapped.",
        )
    }
}

/** A date that may be left out. */
@Composable
private fun OptionalDate(label: String, day: Long?, start: Long, onChange: (Long?) -> Unit) {
    if (day == null) {
        IconTextButton("Add date bought", Icons.Outlined.Event) { onChange(start) }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DateField(label, day, onChange, Modifier.weight(1f))
        IconButton(onClick = { onChange(null) }) { Icon(Icons.Outlined.Close, "Clear ${label.lowercase()}") }
    }
}
