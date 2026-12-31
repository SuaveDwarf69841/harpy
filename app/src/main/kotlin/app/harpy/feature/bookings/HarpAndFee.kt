package app.harpy.feature.bookings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.ServicePackage
import app.harpy.domain.asMoney
import app.harpy.feature.invoices.HARPS
import app.harpy.feature.invoices.NEW_PA
import app.harpy.feature.invoices.PackageDialog
import app.harpy.feature.invoices.Price
import app.harpy.feature.invoices.agreedCents
import app.harpy.feature.invoices.packagePrices
import app.harpy.feature.invoices.pa
import app.harpy.feature.invoices.pricesOn
import app.harpy.feature.invoices.withHarp
import app.harpy.feature.invoices.withPa
import app.harpy.feature.invoices.withPrice
import app.harpy.ui.ChoiceChips
import app.harpy.ui.ChoiceField
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.SectionTitle
import app.harpy.ui.SwitchRow
import app.harpy.ui.stop

/** Which harp it's on and whether the PA comes too. They are above the fee because the price list can have a price for each. */
@Composable
internal fun HarpyScope.HarpAndPa(booking: Booking, onChange: (Booking) -> Unit) {
    // Lessons rarely need a PA, but one that has it can still leave it at home.
    val asksPa = booking.type != BookingType.LESSON || booking.paCents != null
    SectionTitle(if (asksPa) "Harp and PA" else "Harp")
    // Tapping the chosen one again takes it off.
    ChoiceChips(booking.harp, HARPS, { it?.label.orEmpty() }, { onChange(data.withHarp(booking, it.takeIf { it != booking.harp })) })
    if (asksPa) SwitchRow("Include PA", booking.paCents != null, { onChange(data.withPa(booking, it)) }, help = data.pa()?.let { "${it.priceCents.asMoney()} on your price list" }.orEmpty())
}

/** In the menu of packages, to put another one on the price list. */
private val ADD = Price(ServicePackage(), null, 0)

/**
 * What the client pays. A package fills it in for the harp, and it's the harpist's to change from there. For an enquiry, it's
 * whose fee it is as well as what it is. [filled] counts the times it was filled in, as [onFill] does, and not typed.
 */
@Composable
internal fun HarpyScope.Fee(form: BookingForm, filled: Int, onFill: (Booking.() -> Booking) -> Unit, edit: (Booking.() -> Booking) -> Unit) {
    val booking = form.booking
    val enquiry = booking.status == BookingStatus.ENQUIRY
    val several = booking.id == 0L && form.everyWeeks > 0
    var addingPackage by rememberSaveable { mutableStateOf(false) }
    var addingPa by rememberSaveable { mutableStateOf(false) }

    SectionTitle("Fee")
    if (data.packages.all { it.isPa }) ListRow("Add a package", stop(), detail = "With a price for each harp, to fill in the fee", onClick = { addingPackage = true })
    else PackageField(booking, onAdd = { addingPackage = true }) { price -> onFill { data.withPrice(this, price) } }
    if (enquiry) ChoiceChips(booking.feeProposed, listOf(false, true), { if (it) "Proposed by the client" else "Quoted by me" }, { edit { copy(feeProposed = it) } })
    key(filled) {
        MoneyField(
            when { !enquiry -> "Fee"; booking.feeProposed -> "Fee the client proposed"; else -> "Fee I quoted" }, booking.feeCents ?: 0, { edit { copy(feeCents = it.takeIf { cents -> cents > 0 }) } },
            help = listOfNotNull(
                "For each one.".takeIf { several },
                if (enquiry && booking.feeCents == null) "Leave it empty if nobody has named a fee yet." else null,
                "Travel is extra.".takeIf { data.settings.travelFeeCentsPerKm > 0 && booking.returnKmTenths > 0 },
            ).joinToString(" "),
        )
        if (booking.paCents != null) MoneyField(
            "PA", booking.paCents, { edit { copy(paCents = it) } },
            help = when {
                booking.paCents == 0L -> "Leave it empty if it's part of the fee."
                booking.feeCents == null -> "On top of the fee."
                else -> "Makes it ${booking.agreedCents!!.asMoney()} " + if (several) "for each one." else "altogether."
            },
        )
    }
    if (booking.paCents != null && data.pa() == null) TextButton(onClick = { addingPa = true }) { Text("Add the PA to your price list") }

    if (addingPackage) PackageDialog(null, onSaved = { added ->
        // With a price for each harp, it takes a harp to know which.
        listOf(added).pricesOn(booking.harp).singleOrNull()?.let { price -> onFill { data.withPrice(this, price) } }
    }) { addingPackage = false }
    if (addingPa) PackageDialog(null, NEW_PA.copy(priceCents = booking.paCents ?: 0), onSaved = { added -> onFill { copy(paCents = added.priceCents) } }) { addingPa = false }
}

/** The packages with what they cost on this harp, or on each until one is chosen. */
@Composable
private fun HarpyScope.PackageField(booking: Booking, onAdd: () -> Unit, onChange: (Price?) -> Unit) {
    val prices = data.packagePrices(booking.harp)
    val chosen = data.packageOf(booking)?.let { item -> listOf(item).pricesOn(booking.harp).singleOrNull() ?: Price(item, null, 0) }
    ChoiceField(
        "Package", chosen, listOf(null) + listOfNotNull(chosen.takeIf { it !in prices }) + prices + ADD,
        { price -> when (price) { null -> "No package"; ADD -> "Add a package"; else -> price.name + if (price.cents > 0) ", ${price.cents.asMoney()}" else "" } },
        { price -> if (price == ADD) onAdd() else onChange(price) },
    )
}
