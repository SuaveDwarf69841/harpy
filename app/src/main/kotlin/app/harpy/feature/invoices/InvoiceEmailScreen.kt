package app.harpy.feature.invoices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.harpy.data.Settings
import app.harpy.feature.email.SignatureOffer
import app.harpy.feature.email.mailbox
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.fieldColors
import app.harpy.ui.rememberDiscardGuard

/** The harpist's own wording for the email that goes with every invoice. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.InvoiceEmailScreen() {
    val original by rememberSaveable { mutableStateOf(data.invoiceEmail) }
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(original, TextRange(original.length))) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val problem = invoiceEmailProblem(typed.text)

    fun save() {
        tried = true
        if (problem.isNotEmpty()) return
        val wording = invoiceEmailToSave(typed.text)
        write(then = { _: Unit -> back() }) { settings().update((settings().get() ?: Settings()).copy(invoiceEmail = wording)) }
    }

    /** Where the cursor is, with a space on each side where it needs one. */
    fun add(detail: EmailDetail) {
        val before = typed.text.take(typed.selection.min)
        val after = typed.text.drop(typed.selection.max)
        val put = (if (before.isEmpty() || before.last().isWhitespace()) "" else " ") + detail.token + if (after.firstOrNull()?.isLetterOrDigit() == true) " " else ""
        typed = TextFieldValue(before + put + after, TextRange(before.length + put.length))
    }

    Screen("Invoice email", rememberDiscardGuard(typed.text != original, ::back), bottomBar = { SaveBar(problem = if (tried) problem else "") { save() } }) { padding ->
        ScrollBody(padding) {
            Text("This goes with every invoice you email. You can still change each one before you send it.", style = MaterialTheme.typography.bodyLarge)
            TextField(
                typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Message") }, minLines = 7, maxLines = 16, colors = fieldColors(), isError = tried && problem.isNotEmpty(),
                visualTransformation = colouredDetails(), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            if (invoiceEmailToSave(typed.text).isNotEmpty()) TextButton(onClick = { typed = TextFieldValue(INVOICE_EMAIL, TextRange(INVOICE_EMAIL.length)) }) { Text("Go back to Harpy's wording") }

            Column {
                Quiet("Words in [brackets] are filled in for each invoice. Tap one to add it where you're typing.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EmailDetail.entries.forEach { detail -> SuggestionChip(onClick = { add(detail) }, label = { Text(detail.label) }) }
                }
            }

            val example = remember(data, typed.text) { data.invoiceEmailExample(typed.text, today) }
            SectionTitle(example.title)
            val sentHere = mailbox().state.collectAsState().value.connected
            Panel { Text(if (sentHere) data.withSignature(example.message) else example.message, style = MaterialTheme.typography.bodyLarge) }
            if (!sentHere) Quiet("Your email app puts your own signature under it.")
            else if (data.settings.emailSignature.isBlank()) SignatureOffer()

            SectionTitle("What each one says")
            val name = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            EmailDetail.entries.forEach { detail ->
                Text(buildAnnotatedString { withStyle(name) { append(detail.token) }; append("  ${detail.about}") }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Picks out the words in brackets while they are typed. */
@Composable
private fun colouredDetails(): VisualTransformation {
    val style = SpanStyle(MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    return remember(style) {
        VisualTransformation { text ->
            val found = IN_BRACKETS.findAll(text.text).map { AnnotatedString.Range(style, it.range.first, it.range.last + 1) }.toList()
            TransformedText(AnnotatedString(text.text, found), OffsetMapping.Identity)
        }
    }
}
