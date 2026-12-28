package app.harpy.feature.tax

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.MoneyField
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import app.harpy.ui.strings

/** The number to look at when money comes in: how much of it isn't really yours. */
@Composable
internal fun HarpyScope.SetAsideCard(setAside: SetAside) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val ink = MaterialTheme.strings.onHero
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.strings.hero, contentColor = ink),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Keep aside for tax", style = MaterialTheme.typography.titleSmall)
            Text(setAside.headline(), style = MaterialTheme.typography.headlineLarge)
            Text(setAside.nextText(data.settings.gstRegistered), style = MaterialTheme.typography.bodyLarge)
            lastPaymentText()?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = ink.copy(alpha = 0.3f))
            if (setAside.incomeTaxCents > 0) HeroRow("Income tax and Medicare so far", setAside.incomeTaxCents.asWholeDollars())
            if (setAside.alreadyPaidCents > 0) HeroRow("Instalments you've paid", (-setAside.alreadyPaidCents).asWholeDollars())
            if (setAside.gstCents != 0L) HeroRow(if (setAside.gstCents > 0) "GST not yet due" else "GST refund to come", setAside.gstCents.asWholeDollars())
            Text(
                "An estimate from this year's profit" + (if (setAside.hasRates) "." else ", using the rates for the closest year Harpy has.") + " It leaves out study loans" +
                    (if (!setAside.mayMissSales) "." else ", and anything you've earned that isn't in Harpy yet."),
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { editing = true }, Modifier.align(Alignment.End), colors = ButtonDefaults.textButtonColors(contentColor = ink)) {
                Text(if (data.detailsFor(setAside.year).let { it.otherIncomeCents == 0L && it.taxPaidCents == 0L }) "Add wages or instalments" else "Change wages or instalments")
            }
        }
    }
    if (editing) TaxDetailsDialog(setAside) { editing = false }
}

internal fun SetAside.headline(): String = when {
    totalCents >= 1_00 -> "About ${totalCents.asWholeDollars()}"
    alreadyPaidCents > 0 -> "Nothing more yet"
    else -> "Nothing yet"
}

internal fun SetAside.nextText(gstRegistered: Boolean): String = when {
    nextPercent == 0 -> "You haven't earned enough this year to owe income tax yet." + if (gstRegistered) " Keep the GST from each payment." else ""
    gstRegistered -> "From your next payment, keep the GST and about $nextPercent% of the rest."
    else -> "Keep about $nextPercent% of your next payment."
}

/** "Of the $650.00 you were paid on 12 December 2026, that's about $190." Null when there is nothing to keep. */
private fun HarpyScope.lastPaymentText(): String? {
    val last = data.payments.filter { it.amountCents > 0 && it.creditInvoiceId == null && it.date <= today }.maxWithOrNull(compareBy({ it.date }, { it.id })) ?: return null
    val share = data.setAsideFrom(last, today)?.totalCents ?: return null
    return if (share < 1_00) null else "About ${share.asWholeDollars()} of the ${last.amountCents.asMoney()} you got on ${last.date.asLongDate()} is for tax."
}

@Composable
private fun HeroRow(label: String, value: String) = FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(label, Modifier.padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
    Text(value, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun HarpyScope.TaxDetailsDialog(setAside: SetAside, onDone: () -> Unit) {
    val original by rememberDraft { data.detailsFor(setAside.year) }
    var draft by rememberDraft { original }
    FormDialog("Your ${setAside.year.label} tax", onSave = { val saved = catchUp(original, draft, data.detailsFor(setAside.year)); write { tax().save(saved) }; onDone() }, onClose = onDone) {
        Text("Income from outside your harp business decides which tax rate your harp income falls into.", style = MaterialTheme.typography.bodyMedium)
        MoneyField("Wages and other income", draft.otherIncomeCents, { draft = draft.copy(otherIncomeCents = it) }, help = "Before tax, for the whole year")
        MoneyField("Tax instalments paid", draft.taxPaidCents, { draft = draft.copy(taxPaidCents = it) }, help = "PAYG instalments for this year, if the ATO asks you for them")
    }
}

/** Estimates don't deserve cents. */
internal fun Long.asWholeDollars(): String = (Math.floorDiv(this + 50, 100L) * 100).asMoney().removeSuffix(".00")
