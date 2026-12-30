package app.harpy.feature.gigs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.harpy.data.CountSource
import app.harpy.data.Gig
import app.harpy.data.GigCount
import app.harpy.domain.asMoney
import app.harpy.domain.asRelativeDate
import app.harpy.domain.asShortDate
import app.harpy.feature.backup.asMoment
import app.harpy.feature.email.openWebLink
import app.harpy.ui.Field
import app.harpy.ui.Figure
import app.harpy.ui.FirstFew
import app.harpy.ui.FormDialog
import app.harpy.ui.HarpyScope
import app.harpy.ui.ListRow
import app.harpy.ui.MoneyField
import app.harpy.ui.Panel
import app.harpy.ui.Routes
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody
import app.harpy.ui.SectionTitle
import app.harpy.ui.catchUp
import app.harpy.ui.rememberDraft
import kotlinx.coroutines.launch

/** How ticket sales and interest in a gig are going, website by website. */
@Composable
fun HarpyScope.GigCountsScreen(gigId: Long) {
    val gig = data.gig(gigId) ?: return
    val booking = data.booking(gig.bookingId) ?: return
    /** The website whose form is open, and the day it is for. */
    var counting by rememberSaveable { mutableStateOf<CountSource?>(null) }
    var day by rememberSaveable { mutableLongStateOf(0) }
    var linking by rememberSaveable { mutableStateOf<CountSource?>(null) }
    var choosing by rememberSaveable { mutableStateOf<CountSource?>(null) }
    val links = gigLinks()
    val scope = rememberCoroutineScope()
    val online by links.state.collectAsState()
    LaunchedEffect(online.ready) { if (online.ready && System.currentTimeMillis() - online.checked > GigLinks.FRESH) links.check(gigId) }

    Screen("Tickets and engagement", ::back) { padding ->
        ScrollBody(padding) {
            Text("${data.titleOf(booking)}, ${booking.date.asShortDate(today)}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CountSource.entries.forEach { source ->
                Website(gig, source, online, onLink = { linking = source }, onChoose = { choosing = source }) { counting = source; day = it }
            }
            val taken = data.countsFrom(gigId, CountSource.HUMANITIX).firstNotNullOfOrNull { it.takenCents }
            if (taken != null && booking.date <= today) {
                SectionTitle("Ticket money")
                ListRow("Add it to your income", detail = "Harpy only counts it once you do. Check the amount against what Humanitix paid you.", onClick = { go(Routes.editOtherIncome(date = today, cents = taken)) })
            }
        }
    }
    counting?.let { CountDialog(gig, it, day) { counting = null } }
    linking?.let { LinkDialog(gig, it) { linking = null } }
    choosing?.let { ChooseDialog(gig, it, onClose = { choosing = null }) { choosing = null; scope.launch { links.check(gigId) } } }
}

@Composable
private fun HarpyScope.Website(gig: Gig, source: CountSource, online: GigLinksState, onLink: () -> Unit, onChoose: () -> Unit, onCount: (Long) -> Unit) {
    val context = LocalContext.current
    val links = gigLinks()
    val scope = rememberCoroutineScope()
    /** Whether Harpy fills these in by itself. */
    val reads = online.has(source) && if (source == CountSource.HUMANITIX) gig.humanitixEvent.isNotEmpty() else postName(gig.instagramLink) != null
    val trouble = online.trouble[source].takeIf { online.has(source) && (reads || it?.problem?.needsKey == true) }
    val link = gig.linkTo(source)
    val counts = data.countsFrom(gig.id, source)
    SectionTitle(source.label) { TextButton(onClick = onLink) { Text(if (link.isBlank()) "Add its link" else "Change link") } }
    val known = source.measures.filter { measure -> counts.any { measure.get(it) != null } }
    if (known.isNotEmpty() || counts.isNotEmpty()) Panel {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            known.forEach { measure ->
                val now = counts.firstNotNullOf { measure.get(it) }
                val change = counts.change(measure) { it.asShortDate(today) }
                val room = if (source == CountSource.HUMANITIX && measure == source.measures.first() && gig.tickets > 0) " of ${gig.tickets}" else ""
                Figure(listOf(measure.label, change).filter { it.isNotEmpty() }.joinToString("\n"), "${now.asNumber()}$room")
            }
            counts.firstNotNullOfOrNull { it.takenCents }?.let { Figure("Ticket sales", it.asMoney()) }
        }
        known.firstOrNull()?.let { Trend(counts, it) }
    }
    val doneToday = counts.any { it.day == today }
    if (trouble != null) TroubleText(source, trouble)
    else if (reads) Text(
        if (online.checking) "Checking ${source.label}" else if (online.checked > 0) "Checked ${online.checked.asMoment()}" else "Harpy checks this twice a day",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (trouble?.problem?.needsKey == true) TextButton(onClick = { go(Routes.GIG_LINKS) }) { Text("Use another key") }
        if (reads) TextButton(onClick = { scope.launch { links.check(gig.id) } }, enabled = !online.checking) { Text("Check now") }
        else TextButton(onClick = { onCount(today) }) { Text(if (doneToday) "Change today's numbers" else "Add today's numbers") }
        if (online.has(source)) TextButton(onClick = onChoose) { Text((if (reads) "Choose another " else "Choose the ") + if (source == CountSource.HUMANITIX) "event" else "post") }
        else if (online.ready && source != CountSource.FACEBOOK) TextButton(onClick = { go(Routes.GIG_LINKS) }) { Text("Connect ${source.label}") }
        if (link.isNotBlank()) TextButton(onClick = { context.openWebLink(link) }) { Text("Open ${source.label}") }
    }
    if (counts.size > 1 || counts.isNotEmpty() && !doneToday) FirstFew(counts, "Show all ${counts.size} days") { count ->
        ListRow(count.day.asRelativeDate(today), detail = count.inWords, onClick = { onCount(count.day) })
    }
}

private const val POINTS_FOR_A_LINE = 3

/** The website's main number over time. The days under it say the same in words, so there is no more to find by touching it. */
@Composable
private fun HarpyScope.Trend(counts: List<GigCount>, measure: Measure) {
    val points = counts.mapNotNull { count -> measure.get(count)?.let { count.day to it } }.sortedBy { it.first }
    if (points.size < POINTS_FOR_A_LINE) return
    val line = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    val ground = MaterialTheme.colorScheme.surfaceContainerLow
    val (first, last) = points.first() to points.last()
    val most = points.maxOf { it.second }.coerceAtLeast(1)
    Column(Modifier.padding(top = 8.dp).clearAndSetSemantics {
        contentDescription = "${measure.label} went from ${first.second.asNumber()} on ${first.first.asShortDate(today)} to ${last.second.asNumber()} on ${last.first.asShortDate(today)}"
    }) {
        Text("${measure.label} over time", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Canvas(Modifier.fillMaxWidth().height(72.dp).padding(top = 8.dp)) {
            val dot = 4.dp.toPx()
            val ring = 2.dp.toPx()
            val floor = size.height - dot - ring
            fun at(point: Pair<Long, Int>) = Offset(
                dot + ring + (size.width - 2 * (dot + ring)) * (point.first - first.first) / (last.first - first.first).toFloat(),
                floor - (floor - dot - ring) * point.second / most,
            )
            drawLine(base, Offset(0f, floor), Offset(size.width, floor), 1.dp.toPx())
            val path = Path().apply { points.forEachIndexed { i, point -> at(point).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            points.forEach { drawCircle(ground, dot + ring, at(it)); drawCircle(line, dot, at(it)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(first, last).forEach { Text(it.first.asShortDate(today), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** What a website said on one [day]. */
@Composable
private fun HarpyScope.CountDialog(gig: Gig, source: CountSource, day: Long, onClose: () -> Unit) {
    val stored = data.countsFrom(gig.id, source).firstOrNull { it.day == day }
    val original by rememberDraft { stored ?: GigCount(gig.id, source, day) }
    var draft by rememberDraft { original }
    val before = data.countsFrom(gig.id, source).filter { it.day < day }
    FormDialog(
        "${source.label}, ${day.asRelativeDate(today).let { if (day == today) "today" else it }}", canSave = !draft.isEmpty,
        onSave = { val saved = catchUp(original, draft, stored); write<Unit> { gigs().save(saved) }; onClose() },
        onClose = onClose,
        onDelete = if (stored == null) null else ({ delete("${source.label} numbers, ${day.asShortDate(today)}") { gigs().delete(stored) }; onClose() }),
    ) {
        Text(source.whereToLook, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        source.measures.forEach { measure ->
            val last = before.firstOrNull { measure.get(it) != null }
            Field(
                measure.label, measure.get(draft)?.toString().orEmpty(), { typed -> draft = with(measure) { set(draft, typed.asCount()) } }, keyboard = KeyboardType.Number,
                help = if (last != null) "${measure.get(last)!!.asNumber()} on ${last.day.asShortDate(today)}" else "",
            )
        }
        if (source == CountSource.HUMANITIX) MoneyField("Ticket sales", draft.takenCents ?: 0, { draft = draft.copy(takenCents = it.takeIf { cents -> cents > 0 }) })
    }
}

@Composable
private fun HarpyScope.LinkDialog(gig: Gig, source: CountSource, onClose: () -> Unit) {
    var link by rememberSaveable { mutableStateOf(gig.linkTo(source)) }
    var tried by rememberSaveable { mutableStateOf(false) }
    FormDialog(
        "${source.label} link",
        onSave = {
            tried = true
            webLink(link)?.let { address -> write<Unit> { gigs().save(gig.withLink(source, address)) }; onClose() }
        },
        onClose = onClose,
    ) { LinkField("Link", link, { link = it }, tried, help = source.whichLink) }
}
