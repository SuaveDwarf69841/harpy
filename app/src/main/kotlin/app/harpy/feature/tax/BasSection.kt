package app.harpy.feature.tax

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.Settings
import app.harpy.domain.asMoney
import app.harpy.domain.asShortDate
import app.harpy.ui.FactRow
import app.harpy.ui.SectionTitle

/** One card for each quarter, with the figures for its boxes under it. The one to lodge next starts open. */
@Composable
internal fun BasSection(statements: List<Bas>, tax: TaxYear, settings: Settings, today: Long) {
    if (statements.isEmpty()) return
    val next = statements.lastOrNull { it.quarter.dueDay >= today } ?: statements.first()
    var open by rememberSaveable(next.quarter.year.endYear) { mutableIntStateOf(next.quarter.number) }
    SectionTitle("Activity statements (BAS)")
    statements.forEach { bas -> BasCard(bas, tax, settings, today, open == bas.quarter.number) { open = if (open == bas.quarter.number) 0 else bas.quarter.number } }
    Note("On a cash basis, in whole dollars with the cents left off, the way the form asks for them. G1 includes GST. If the ATO asks for a PAYG instalment on the same statement, add that yourself. Harpy doesn't know what you've lodged.")
}

@Composable
private fun BasCard(bas: Bas, tax: TaxYear, settings: Settings, today: Long, open: Boolean, onToggle: () -> Unit) = Card(
    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
) {
    Column(Modifier.animateContentSize()) {
        Row(
            Modifier.clickable(onClickLabel = if (open) "Hide the figures" else "Show the figures", onClick = onToggle).fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(bas.quarter.label, style = MaterialTheme.typography.titleSmall)
                Text(bas.quarter.dueText(today), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(kotlin.math.abs(bas.toPayCents).asWholeDollars(), style = MaterialTheme.typography.titleSmall)
                Text(if (bas.toPay < 0) "refund" else "to pay", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FactRow("G1  Total sales", (bas.g1 * 100).asWholeDollars())
                FactRow("1A  GST on sales", (bas.a1 * 100).asWholeDollars())
                FactRow("1B  GST on purchases", (bas.b1 * 100).asWholeDollars())
                QuarterButton(tax, bas, settings, today)
            }
        }
    }
}

internal fun Quarter.dueText(today: Long): String = when {
    today in this -> "So far. Due ${dueDay.asShortDate(today)}"
    dueDay >= today -> "Due ${dueDay.asShortDate(today)}"
    else -> "Was due ${dueDay.asShortDate(today)}"
}
