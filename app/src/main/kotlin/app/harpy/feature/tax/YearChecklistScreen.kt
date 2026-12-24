package app.harpy.feature.tax

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.harpy.HarpyApp
import app.harpy.data.TaxYearDetails
import app.harpy.domain.FinancialYear
import app.harpy.domain.asLongDate
import app.harpy.ui.ConfirmDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.strings
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The checks for a year, with what Harpy knows about backups and the time now. */
@Composable
internal fun HarpyScope.rememberYearChecks(year: FinancialYear): List<Check> {
    val app = LocalContext.current.applicationContext as HarpyApp
    val backup by app.backups.state.collectAsStateWithLifecycle()
    return remember(data, year, today, backup.matchedAt) {
        val backedUpOn = backup.matchedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() }
        data.yearChecks(year, today, LocalTime.now().let { it.hour * 60 + it.minute }, backedUpOn)
    }
}

/** What to tidy up before the year goes to the accountant, sending it, and locking it afterwards. */
@Composable
fun HarpyScope.YearChecklistScreen(year: FinancialYear) {
    val checks = rememberYearChecks(year)
    val tax = remember(data, year) { data.taxYear(year) }
    val locked = data.isLocked(year)
    val over = today > year.lastDay
    var asking by rememberSaveable { mutableStateOf(false) }

    Screen("Checklist for ${year.label}", ::back) { padding ->
        ScrollBody(padding) {
            Text(
                when {
                    locked -> "This year is locked, so its figures can't change."
                    over -> "Go down the list, send it to your accountant, then lock the year."
                    else -> "The year runs until ${year.lastDay.asLongDate()}. Keeping up with these now saves a scramble later."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            checks.forEach { CheckRow(it) { go(it.route) } }

            SectionTitle("Send it to your accountant")
            ExportButton(tax, remember(data, year, today) { data.basQuarters(year, today) }, data.settings, today)

            SectionTitle(if (locked) "Locked" else "Lock the year")
            Panel {
                Text(
                    when {
                        locked -> "Payments, expenses, trips and hours from ${year.label} can't be added, changed or deleted. If your accountant finds a mistake, unlock it, fix it and lock it again."
                        over -> "Once your return is lodged, lock ${year.label} so that nothing in it changes by accident. You can unlock it again."
                        else -> "You can lock ${year.label} once it's over, so that nothing in it changes after your return is lodged."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (over || locked) {
                    OutlinedButton(onClick = { if (locked) setLocked(year, false) else asking = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Lock, null, Modifier.padding(end = 8.dp).size(18.dp))
                        Text(if (locked) "Unlock ${year.label}" else "Lock ${year.label}")
                    }
                }
            }
        }
    }

    if (asking) {
        val left = checks.toDo()
        ConfirmDialog(
            "Lock ${year.label}?",
            (if (left == 0) "" else "${count(left, "thing on the list isn't", "things on the list aren't")} done yet. ") + "Nothing in this year can change until you unlock it.",
            "Lock it", onConfirm = { asking = false; setLocked(year, true) }, onDismiss = { asking = false },
        )
    }
}

private fun HarpyScope.setLocked(year: FinancialYear, locked: Boolean) = write {
    val details = tax().taxYears().firstOrNull { it.financialYear == year.endYear } ?: TaxYearDetails(year.endYear)
    tax().save(details.copy(locked = locked))
}

@Composable
private fun CheckRow(check: Check, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).heightIn(min = 56.dp).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    when (check.state) {
        CheckState.DONE -> Icon(Icons.Filled.CheckCircle, "Done", Modifier.size(26.dp), tint = MaterialTheme.strings.good)
        CheckState.TO_DO -> Icon(Icons.Outlined.ErrorOutline, "To do", Modifier.size(26.dp), tint = MaterialTheme.strings.warning)
        CheckState.NOTE -> Icon(Icons.Outlined.Info, "Note", Modifier.size(26.dp), tint = MaterialTheme.colorScheme.outline)
    }
    Column(Modifier.weight(1f)) {
        Text(check.title, style = MaterialTheme.typography.titleSmall)
        if (check.detail.isNotBlank()) Text(check.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
}
