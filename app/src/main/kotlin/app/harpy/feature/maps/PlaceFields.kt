package app.harpy.feature.maps

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harpy.HarpyApp
import app.harpy.data.Booking
import app.harpy.feature.expenses.onOneLine
import app.harpy.platform.placeOnMap
import app.harpy.ui.Field
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.Panel
import app.harpy.ui.ROW_GAP
import app.harpy.ui.Routes
import app.harpy.ui.rememberDraft
import app.harpy.ui.stop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** How long someone stops typing before Harpy asks Google. Every question counts towards their limit. */
private const val PAUSE = 400L
/** Fewer letters than this could be anywhere. */
private const val FEWEST = 3

@Composable
internal fun googleMaps(): GoogleMaps = (LocalContext.current.applicationContext as HarpyApp).maps

internal enum class PlaceLine { VENUE, ADDRESS }

/** Looks up the place and the drive for the booking on a form. Without a [key] to Google Maps it leaves everything to the harpist. */
@Stable
class PlaceLookup internal constructor(
    saved: MutableState<Lookup>, typed: MutableState<PlaceLine?>, internal val key: String, internal val start: String,
    private val booking: () -> Booking, private val needsDate: () -> Boolean, private val edit: (Booking) -> Unit, private val onFill: () -> Unit,
) {
    private var found by saved
    /** The field that suggestions are for. */
    internal var typing by typed
    /** Why the address or the drive didn't come. */
    internal var trouble by mutableStateOf<MapsTrouble?>(null); private set
    internal var tries by mutableIntStateOf(0); private set

    internal val form: PlaceForm get() = PlaceForm(booking(), found)
    internal val question: DriveQuestion? get() = if (key.isEmpty()) null else form.question(start, needsDate())

    /** Whether an address or a drive is still on its way. */
    val busy: Boolean get() = key.isNotEmpty() && trouble == null && (found.choosing != null || question.let { it != null && it != found.answer?.question })

    internal fun change(step: PlaceForm.() -> PlaceForm) {
        val before = form
        val after = before.step()
        if (after.lookup.choosing != before.lookup.choosing || after.lookup.to != before.lookup.to) trouble = null
        found = after.lookup
        if (after.booking == before.booking) return
        edit(after.booking)
        if (after.booking.travelMinutes != before.booking.travelMinutes || after.booking.returnKmTenths != before.booking.returnKmTenths) onFill()
    }

    fun typeVenue(text: String) {
        typing = PlaceLine.VENUE
        change { copy(booking = booking.copy(venue = text)) }
    }

    fun typeAddress(text: String) {
        typing = PlaceLine.ADDRESS
        change { PlaceForm(booking.copy(address = text), lookup.copy(choosing = null)) }
    }

    fun typeMinutes(minutes: Int) {
        found = found.copy(ownMinutes = true)
        edit(booking().copy(travelMinutes = minutes))
    }

    fun typeKm(tenths: Long) {
        found = found.copy(ownKm = true)
        edit(booking().copy(returnKmTenths = tenths))
    }

    /** The harpist has finished with whatever they were typing. */
    fun finish() {
        val was = typing
        // Suggestions for a venue stay for as long as it has no address.
        if (was == PlaceLine.ADDRESS || booking().address.isNotBlank()) typing = null
        if (was == PlaceLine.ADDRESS) change { typedAddress() }
    }

    /** Whether a save is waiting for the address or the travel to be filled in. */
    var waiting by mutableStateOf(false); private set
    private var gaveUp by mutableStateOf(false)

    /** Something to say above the button that saves. */
    val saveProblem: String get() = if (gaveUp && trouble != null) "Google Maps didn't fill in the travel. Check it, then press again to save." else ""

    /** Whether the form can be saved now. If not, [SaveWhenFound] does it in a moment. Pressing save again doesn't wait any longer. */
    fun readyToSave(): Boolean {
        finish()
        waiting = busy && !waiting
        return !waiting
    }

    /** Ends the wait, and says whether what it was for has come. Saved without, a booking would have travel that nobody worked out. */
    internal fun found(): Boolean {
        waiting = false
        gaveUp = trouble != null
        return !gaveUp
    }

    /** Another type of booking has its own usual travel, but it isn't further away. */
    fun keepTravel(changed: Booking): Booking = if (found.answer?.drive == null) changed else changed.copy(travelMinutes = booking().travelMinutes)

    fun usePast(past: Booking) {
        typing = if (past.address.isBlank()) PlaceLine.VENUE else null
        change { playedBefore(past) }
    }

    internal fun pick(place: FoundPlace) {
        val under = typing == PlaceLine.ADDRESS
        typing = null
        change { choose(place, under) }
    }

    fun tryAgain() {
        trouble = null
        tries++
    }

    internal suspend fun <T> ask(work: () -> T): T? = try {
        withContext(Dispatchers.IO) { work() }.also { trouble = null }
    } catch (e: MapsTrouble) {
        trouble = e
        null
    }
}

/** The look-ups for a form. [edit] puts a changed booking on it, and [onFill] says that the travel changed without being typed. */
@Composable
fun HarpyScope.rememberPlaceLookup(booking: () -> Booking, needsDate: () -> Boolean, onFill: () -> Unit = {}, edit: (Booking) -> Unit): PlaceLookup {
    val saved = rememberDraft { Lookup() }
    val typing = rememberSaveable { mutableStateOf<PlaceLine?>(null) }
    val maps = googleMaps()
    val key = data.settings.mapsKey
    val start = data.driveStart()
    val lookup = remember(key, start) { PlaceLookup(saved, typing, key, start, booking, needsDate, edit, onFill) }
    val choosing = saved.value.choosing
    LaunchedEffect(lookup, choosing, lookup.tries) {
        if (choosing != null && key.isNotEmpty()) lookup.ask { maps.address(key, choosing.id) }?.let { lookup.change { found(it) } }
    }
    val question = lookup.question
    LaunchedEffect(lookup, question, lookup.tries) {
        if (question == null || question == saved.value.answer?.question) return@LaunchedEffect
        delay(PAUSE)
        lookup.ask { maps.answer(key, question) }?.let { lookup.change { answered(it) } }
    }
    return lookup
}

/** Presses [save] once a [lookup] that it was waiting for is done. */
@Composable
fun SaveWhenFound(lookup: PlaceLookup, save: () -> Unit) =
    LaunchedEffect(lookup.waiting, lookup.busy) { if (lookup.waiting && !lookup.busy && lookup.found()) save() }

/** What the button that saves says while it waits. */
const val WAITING_LABEL = "Waiting for Google Maps"

/** The venue and its address, which Google Maps fills in from what is typed. [under] goes below the venue. */
@Composable
fun HarpyScope.PlaceFields(lookup: PlaceLookup, venueHelp: String = "", under: @Composable () -> Unit = {}) {
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val (booking, found) = lookup.form
    val connected = lookup.key.isNotEmpty()
    fun pick(place: FoundPlace) { lookup.pick(place); focus.clearFocus() }

    WithPlaces(booking.venue, connected && lookup.typing == PlaceLine.VENUE, ::pick) {
        Field(
            "Venue", booking.venue, lookup::typeVenue, Modifier.onFocusChanged { if (!it.isFocused && lookup.typing == PlaceLine.VENUE) lookup.finish() },
            capitals = KeyboardCapitalization.Words, help = venueHelp,
        )
        under()
    }
    if (!connected && booking.address.isBlank()) TextButton(onClick = { go(Routes.MAPS) }) { Text("Connect Google Maps to fill in the address and travel") }
    WithPlaces(booking.address, connected && lookup.typing == PlaceLine.ADDRESS, ::pick) {
        Field(
            "Address", booking.address, lookup::typeAddress, Modifier.onFocusChanged { if (!it.isFocused && lookup.typing == PlaceLine.ADDRESS) lookup.finish() },
            lines = 2, capitals = KeyboardCapitalization.Words, help = if (found.choosing != null && lookup.busy) "Looking up the address on Google Maps" else "",
        )
    }
    if (found.choosing != null) lookup.trouble?.let { MapsTroubleText(it, lookup::tryAgain) }
    if (found.placeAddress.isNotEmpty() && found.placeAddress in booking.address) {
        TextButton(onClick = { context.placeOnMap(listOf(booking.venue, booking.address).filter { it.isNotBlank() }.joinToString(", "), found.place) }) { Text("See it on Google Maps") }
    }
}

/** What Google Maps says about the drive, beside the figures it filled in. It [offers] to work out one to an address that was there already. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HarpyScope.TravelNote(lookup: PlaceLookup, offers: Boolean = true) {
    if (lookup.key.isEmpty()) return
    var asking by rememberSaveable { mutableStateOf(false) }
    val form = lookup.form
    val trouble = lookup.trouble
    when {
        form.lookup.choosing != null -> {}
        form.lookup.to.isEmpty() ->
            if (offers && form.booking.address.isNotBlank() && lookup.typing != PlaceLine.ADDRESS) TextButton(onClick = { lookup.change { typedAddress() } }) { Text("Work out the drive with Google Maps") }
        lookup.start.isEmpty() -> Panel {
            Text("Harpy can work out the drive once it knows where you set off from.", style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { asking = true }) { Text("Add where you set off from") }
        }
        trouble != null -> MapsTroubleText(trouble, lookup::tryAgain)
        lookup.busy -> Quiet("Working out the drive with Google Maps")
        else -> Panel {
            Text(form.lookup.words(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (form.differs) TextButton(onClick = { lookup.change { useGoogles() } }) { Text("Use Google's figures") }
                TextButton(onClick = { asking = true }) { Text("Set off from somewhere else") }
            }
        }
    }
    if (asking) StartDialog { asking = false }
}

/** Asks where the harpist sets off from, for every drive from now on. */
@Composable
internal fun HarpyScope.StartDialog(onClose: () -> Unit) {
    val maps = googleMaps()
    val key = data.settings.mapsKey
    var address by rememberSaveable { mutableStateOf(data.driveStart()) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<FoundPlace?>(null) }
    var trouble by remember { mutableStateOf<MapsTrouble?>(null) }
    LaunchedEffect(choosing) {
        val place = choosing ?: return@LaunchedEffect
        try { address = withContext(Dispatchers.IO) { maps.address(key, place.id) }; trouble = null } catch (e: MapsTrouble) { trouble = e }
        choosing = null
    }
    FormDialog("Where do you set off from?", onSave = { write { settings().setStartAddress(address.onOneLine()) }; onClose() }, onClose = onClose, canSave = choosing == null) {
        Text("Harpy works out every drive from here. It isn't printed on your invoices.", style = MaterialTheme.typography.bodyLarge)
        WithPlaces(address, key.isNotEmpty() && typing, { typing = false; choosing = it }) {
            Field("Start address", address, { address = it; typing = true }, lines = 2, capitals = KeyboardCapitalization.Words, help = if (choosing != null) "Looking up the address on Google Maps" else "")
        }
        trouble?.let { MapsTroubleText(it) }
    }
}

/** A field that is [typed] in, with the places on Google Maps that match it underneath while they are [wanted]. */
@Composable
private fun HarpyScope.WithPlaces(typed: String, wanted: Boolean, onPick: (FoundPlace) -> Unit, field: @Composable () -> Unit) {
    val maps = googleMaps()
    val key = data.settings.mapsKey
    val start = data.driveStart()
    val text = if (wanted) typed.onOneLine() else ""
    var places by remember { mutableStateOf(emptyList<FoundPlace>()) }
    var nowhere by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<MapsTrouble?>(null) }
    LaunchedEffect(text, key) {
        nowhere = false
        if (text.length < FEWEST) {
            places = emptyList()
            trouble = null
            return@LaunchedEffect
        }
        delay(PAUSE)
        try {
            places = withContext(Dispatchers.IO) { maps.places(key, text, maps.near(key, start)) }
            nowhere = places.isEmpty()
            trouble = null
        } catch (e: MapsTrouble) {
            places = emptyList()
            trouble = e
        }
    }
    // Under the field would be behind the keyboard, so the form moves up for as many as fit above it.
    val view = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val most = with(LocalDensity.current) { IN_VIEW.toPx() }
    LaunchedEffect(places, size) { if (places.isNotEmpty()) view.bringIntoView(Rect(0f, 0f, size.width.toFloat(), minOf(size.height.toFloat(), most))) }
    Column(Modifier.bringIntoViewRequester(view).onSizeChanged { size = it }, verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
        field()
        if (wanted && places.isNotEmpty()) FoundPlaces(places, onPick)
        if (wanted && nowhere) Quiet("Google Maps doesn't know a place like that. You can type the address yourself.")
        if (wanted) trouble?.let { MapsTroubleText(it) }
    }
}

/** A field and its first three suggestions, which is about what a small phone has room for above the keyboard. */
private val IN_VIEW = 240.dp

@Composable
private fun FoundPlaces(places: List<FoundPlace>, onPick: (FoundPlace) -> Unit) = Surface(
    Modifier.fillMaxWidth().then(stop()), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(Modifier.padding(vertical = 4.dp)) {
        places.forEach { place ->
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(place) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center,
            ) {
                Text(place.name, style = MaterialTheme.typography.titleSmall)
                if (place.area.isNotBlank()) Text(place.area, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Google's rules: its places are never listed without its name, in these words, letters and colours.
        Text(
            "Google Maps", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color.White else Color(0xFF5E5E5E),
            style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp),
        )
    }
}

/** What went wrong, with what to do about it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HarpyScope.MapsTroubleText(trouble: MapsTrouble, onAgain: (() -> Unit)? = null) = Column {
    Text(trouble.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onAgain != null) TextButton(onClick = onAgain) { Text("Try again") }
        if (trouble.problem.needsKey) TextButton(onClick = { go(Routes.MAPS) }) { Text("Google Maps settings") }
    }
}

@Composable
internal fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
