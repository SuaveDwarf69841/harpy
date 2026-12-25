package app.harpy.feature.tax

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.DepreciationRules
import app.harpy.data.kindName
import app.harpy.domain.FinancialYear
import app.harpy.domain.asMoney
import app.harpy.ui.ChoiceField
import app.harpy.ui.FactRow
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings

/** What can be claimed this year for harps and other gear. */
@Composable
internal fun HarpyScope.EquipmentClaims(tax: TaxYear) {
    val depreciation = tax.depreciation
    // Something written off in full years ago has nothing more to say.
    val items = depreciation.items.filter { it.claimCents != 0L || it.incomeCents != 0L || it.closingCents != 0L || it.missing != null }
    if (items.isEmpty()) return
    SectionTitle("Harps and equipment") { TextButton(onClick = { go(Routes.EQUIPMENT) }) { Text("Equipment") } }
    Panel {
        items.forEach { claim -> ItemClaimRow(claim, tax.year) { go(Routes.editEquipment(claim.item.id)) } }
        FactRow("Claim for ${tax.year.label}", depreciation.claimCents.asMoney(), strong = true)
        ChoiceField("Worked out with", depreciation.rules, DepreciationRules.entries, { it.label }, { rules -> write { settings().get()?.let { settings().update(it.copy(depreciation = rules)) } } })
        Note(depreciation.rules.explanation + " It is an estimate, so ask your accountant which rules you use.")
    }
}

@Composable
private fun ItemClaimRow(claim: ItemClaim, year: FinancialYear, onFillIn: () -> Unit) = Column(Modifier.padding(bottom = 4.dp)) {
    FactRow(claim.item.name.ifBlank { claim.item.kindName }, if (claim.missing == null) claim.claimCents.asMoney() else "Not claimed")
    if (claim.missing == null) {
        claim.outcome(year)?.let { Note(it) }
    } else {
        Note(claim.request(claim.missing), MaterialTheme.strings.warning)
        TextButton(onClick = onFillIn, contentPadding = PaddingValues(0.dp)) { Text(if (claim.missing == Missing.LIFE) "Add effective life" else "Add value left") }
    }
}

/** What to do about it, under an item with nothing claimed. */
private fun ItemClaim.request(missing: Missing): String =
    when (missing) {
        Missing.LIFE if item.privateFirst -> "You used this privately first, so only what was left when the business began using it can be claimed. Harpy needs its effective life, in years, to work that out."
        Missing.LIFE -> "These rules need its effective life, in years. The ATO publishes a list, or your accountant can tell you."
        Missing.LAST_VALUE -> "You used this before July 2023. Add the value left on your last tax return, or $0 if it was claimed in full."
    }

private fun ItemClaim.outcome(year: FinancialYear): String? = when {
    item.soldDate != null && item.soldDate < year.firstDay ->
        if (claimCents < 0) "Sold earlier, for more than its part of the pool. The difference comes off your claims until it's used up."
        else "Sold earlier. The rest of its part of the pool is still being claimed."
    incomeCents > 0 -> "Sold, which adds ${incomeCents.asMoney()} to your income."
    soldForCents > 0 -> "Sold for ${soldForCents.asMoney()}."
    closingCents > 0 -> "${closingCents.asMoney()} left to claim in later years."
    claimCents > 0 -> "Claimed in full."
    else -> null
}

private val DepreciationRules.explanation: String
    get() = when (this) {
        DepreciationRules.SMALL_BUSINESS -> "Anything under $20,000 is claimed in full in the first year. Dearer things share a pool, claimed at 15% in their first year and 30% after that."
        DepreciationRules.DIMINISHING -> "Each thing is claimed over its effective life, with more in the early years."
        DepreciationRules.PRIME_COST -> "Each thing is claimed over its effective life, in equal parts."
    }
