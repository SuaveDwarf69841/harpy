package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.harpy.data.ServicePackage
import app.harpy.domain.asMoney
import app.harpy.feature.expenses.Suggestions
import app.harpy.ui.EmptyState
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Screen
import app.harpy.ui.catchUp
import app.harpy.ui.listPadding
import app.harpy.ui.rememberDraft

/** Price list. */
@Composable
fun HarpyScope.PackagesScreen() {
    // The package being edited: null for none, 0 for a new one.
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }

    Screen(
        "Price list", ::back,
        floatingAction = {
            if (data.packages.isNotEmpty()) {
                ExtendedFloatingActionButton(text = { Text("Add package") }, icon = { Icon(Icons.Filled.Add, "Add package") }, onClick = { editing = 0 })
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding(padding), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            if (data.packages.isEmpty()) {
                item {
                    EmptyState(
                        "Your price list is empty", "Add what you offer, such as a ceremony or a 45 minute lesson, then drop it into any quote or invoice.",
                        "Add package",
                    ) { editing = 0 }
                }
            }
            items(data.packages, key = { it.id }) { item ->
                ListRow(item.name, detail = item.description, trailing = item.priceCents.asMoney(), onClick = { editing = item.id })
            }
        }
    }

    editing?.let { id ->
        val stored = data.packages.firstOrNull { it.id == id }
        if (id == 0L || stored != null) PackageDialog(stored) { editing = null }
    }
}

private val IDEAS = listOf("Ceremony", "Ceremony and drinks", "Reception", "Funeral service", "45 minute lesson")

@Composable
private fun HarpyScope.PackageDialog(stored: ServicePackage?, onClose: () -> Unit) {
    val original by rememberDraft { stored ?: ServicePackage() }
    var draft by rememberDraft { original }
    var tried by rememberSaveable { mutableStateOf(false) }
    val nameError = if (draft.name.isBlank()) "Give it a name" else ""
    val priceError = if (draft.priceCents <= 0) "Enter a price" else ""

    FormDialog(
        if (original.id == 0L) "Add package" else "Edit package",
        onSave = {
            tried = true
            if (nameError.isEmpty() && priceError.isEmpty()) {
                val saved = catchUp(original, draft, stored).let { it.copy(name = it.name.trim(), description = it.description.trim()) }
                write { invoices().save(saved) }
                onClose()
            }
        },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("Package, ${stored.name}") { invoices().delete(stored) }; onClose() }),
    ) {
        Field("Name", draft.name, { draft = draft.copy(name = it) }, error = if (tried) nameError else "")
        if (original.id == 0L && draft.name.isBlank()) {
            Suggestions(IDEAS.filter { idea -> data.packages.none { it.name.equals(idea, ignoreCase = true) } }, { it }) { draft = draft.copy(name = it) }
        }
        Field("What's included", draft.description, { draft = draft.copy(description = it) }, lines = 2)
        MoneyField(
            "Price", draft.priceCents, { draft = draft.copy(priceCents = it) },
            help = if (data.settings.gstRegistered) "Including GST" else "", error = if (tried) priceError else "",
        )
        if (original.id != 0L) {
            Text(
                "Quotes and invoices you've already made won't change.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
