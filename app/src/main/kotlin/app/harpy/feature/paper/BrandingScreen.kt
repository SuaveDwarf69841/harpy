package app.harpy.feature.paper

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.harpy.data.Branding
import app.harpy.data.HarpyData
import app.harpy.data.PaperStyle
import app.harpy.domain.asLongDate
import app.harpy.ui.Field
import app.harpy.ui.HarpyScope
import app.harpy.ui.SaveBar
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDiscardGuard
import app.harpy.ui.rememberDraft
import kotlinx.coroutines.launch

/** All dark enough for white text. */
private val COLOURS = listOf(
    0xFF17493F to "Harp green", 0xFF1E4E86 to "Blue", 0xFF1F6B6B to "Teal", 0xFF7A5A12 to "Gold", 0xFFA6452E to "Terracotta",
    0xFF8E2F45 to "Burgundy", 0xFF9A3F72 to "Rose", 0xFF5D4A8A to "Violet", 0xFF3A4652 to "Charcoal",
).map { (colour, name) -> colour.toInt() to name }

/** The look of quotes, invoices and contracts: logo, colour and layout. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.BrandingScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val original by rememberDraft { data.branding }
    var draft by rememberDraft { original }
    var adding by remember { mutableStateOf(false) }
    var logoError by rememberSaveable { mutableStateOf("") }
    val logo = rememberLogo(draft.logoFile)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            adding = true
            val file = Logo.import(context, uri)
            adding = false
            logoError = if (file == null) "That picture can't be opened. Try a PNG or JPEG." else ""
            if (file != null) draft = draft.copy(logoFile = file)
        }
    }

    fun save() {
        val saved = catchUp(original, draft, data.branding).let { it.copy(tagline = it.tagline.trim()) }
        write(then = { _: Unit -> back() }) {
            contracts().save(saved)
            Logo.keepOnly(context, saved.logoFile)
        }
    }

    Screen("Look of your paperwork", rememberDiscardGuard(draft != original, ::back), bottomBar = { SaveBar { save() } }) { padding ->
        ScrollBody(padding) {
            Text(
                "Quotes, invoices and contracts all use this look.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Layouts(data.samplePaper(draft, today), logo, draft.style) { draft = draft.copy(style = it) }

            SectionTitle("Logo")
            LogoField(logo, draft.logoFile != null, adding, logoError, { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                draft = draft.copy(logoFile = null)
            }

            SectionTitle("Colour")
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                COLOURS.forEach { (colour, name) -> Swatch(colour, name, colour == draft.colour) { draft = draft.copy(colour = colour) } }
            }
            val fromLogo = remember(logo) { logo?.let(::coloursOf).orEmpty() }
            if (fromLogo.isNotEmpty()) {
                Text("From your logo", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    fromLogo.forEachIndexed { i, colour -> Swatch(colour, "Logo colour ${i + 1}", colour == draft.colour) { draft = draft.copy(colour = colour) } }
                }
            }

            SectionTitle("Line under your name")
            Field("Tagline", draft.tagline, { draft = draft.copy(tagline = it) }, help = "Such as “Harp for weddings and events”")
        }
    }
}

private val THUMB = 156.dp

/** Every layout with the person's own details, side by side. */
@Composable
private fun Layouts(paper: Paper, logo: Bitmap?, chosen: PaperStyle, onChoose: (PaperStyle) -> Unit) {
    // Starts with the chosen layout in view.
    val scroll = rememberScrollState(with(LocalDensity.current) { ((THUMB + 12.dp) * chosen.ordinal).roundToPx() })
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PaperStyle.entries.forEach { style ->
            val selected = style == chosen
            val page = rememberPages(paper.copy(brand = paper.brand.copy(style = style)), logo).first()
            Column(
                Modifier.width(THUMB).clip(MaterialTheme.shapes.medium).selectable(selected, role = Role.RadioButton) { onChoose(style) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PageView(
                    page, "${style.label} layout",
                    Modifier.clip(MaterialTheme.shapes.small)
                        .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
                )
                Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (selected) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(style.label, style = MaterialTheme.typography.labelLarge, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun LogoField(logo: Bitmap?, hasLogo: Boolean, adding: Boolean, error: String, onChoose: () -> Unit, onRemove: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (hasLogo) {
            Box(Modifier.size(84.dp).clip(MaterialTheme.shapes.medium).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium).padding(8.dp)) {
                logo?.let { Image(it.asImageBitmap(), "Your logo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
        }
        Column {
            FilledTonalButton(onChoose, Modifier.heightIn(min = 48.dp), enabled = !adding) {
                Icon(Icons.Outlined.AddPhotoAlternate, null, Modifier.size(20.dp))
                Text(if (adding) "Adding" else if (hasLogo) "Choose another" else "Add your logo", Modifier.padding(start = 8.dp))
            }
            if (hasLogo) TextButton(onRemove) { Text("Remove logo") }
        }
    }
    if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Swatch(colour: Int, name: String, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(
        Modifier.size(48.dp).border(2.dp, ring, CircleShape).padding(5.dp).clip(CircleShape).background(Color(colour))
            .selectable(selected, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) { if (selected) Icon(Icons.Filled.Check, null, tint = Color.White) }
}

/** A made-up invoice carrying the real business details, to try a look on. */
fun HarpyData.samplePaper(branding: Branding, today: Long): Paper {
    val brand = copy(branding = branding).paperBrand()
    return Paper(
        title = if (settings.gstRegistered) "Tax invoice" else "Invoice",
        number = "INV-0024",
        brand = brand.copy(name = brand.name.ifEmpty { "Your business name" }, tagline = branding.tagline.trim(), details = brand.details.ifEmpty { listOf("Your ABN, phone and email") }),
        facts = listOf(PaperFact("Date", today.asLongDate()), PaperFact("Due", (today + settings.paymentTermDays).asLongDate())),
        client = listOf("Alex Example", "alex@example.com"),
        occasion = "Wedding on ${(today + 40).asLongDate()}",
        rows = listOf(PaperRow("Ceremony and drinks\nUp to 3 hours", "1", "$1,100.00", "$1,100.00"), PaperRow("Travel, 60 km", "1", "$90.00", "$90.00")),
        totals = listOf(PaperFact("Total", "$1,190.00", strong = true)) + if (settings.gstRegistered) listOf(PaperFact("Includes GST of", "$108.18")) else emptyList(),
        sections = listOf(PaperSection("How to pay", settings.paymentDetails.trim().ifEmpty { "Your bank details" })),
    )
}
