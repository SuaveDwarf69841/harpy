package app.harpy.ui

import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.offset
import androidx.core.view.WindowCompat
import java.util.WeakHashMap

/**
 * Every screen uses this frame. Pass [onBack] on all screens except the five tabs. [cover] puts the
 * top bar on the harp-case green, for a screen that opens with it. With [onTitle], the title can be tapped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingAction: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    cover: Boolean = false,
    onTitle: TitleAction? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val hero = MaterialTheme.strings.hero
    val onHero = MaterialTheme.strings.onHero
    if (cover) LightStatusBarIcons()
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    val inset = Modifier.padding(start = if (onBack == null) titleInset(cover) else 0.dp)
                    if (onTitle == null) BarTitle(title, big = onBack == null, inset) else Row(
                        inset.clip(MaterialTheme.shapes.small).clickable(onClickLabel = onTitle.label, role = Role.Button, onClick = onTitle.onClick).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BarTitle(title, big = onBack == null, Modifier.weight(1f, fill = false))
                        Icon(Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = actions,
                expandedHeight = barHeight(),
                colors = if (cover) {
                    TopAppBarDefaults.topAppBarColors(containerColor = hero, scrolledContainerColor = hero, titleContentColor = onHero, actionIconContentColor = onHero)
                } else {
                    TopAppBarDefaults.topAppBarColors(scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer)
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = { LimitTextSize(1.3f, floatingAction) },
        bottomBar = bottomBar,
        content = content,
    )
}

/** What tapping a screen's title does, and what a screen reader calls that. */
class TitleAction(val label: String, val onClick: () -> Unit)

/** The clock and battery sit on dark green while this is shown, so they have to be pale even in the light theme. */
@Composable
fun LightStatusBarIcons() {
    val view = LocalView.current
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(view, window) {
        val bars = WindowCompat.getInsetsController(window, view)
        val here = covers.getOrPut(window) { Covers(before = bars.isAppearanceLightStatusBars) }
        here.shown++
        bars.isAppearanceLightStatusBars = false
        onDispose {
            here.shown--
            if (here.shown == 0) {
                bars.isAppearanceLightStatusBars = here.before
                covers.remove(window)
            }
        }
    }
}

/** One screen slides in before the last has gone, so two covers can be up at once. The icons go back after the last one. */
private class Covers(val before: Boolean, var shown: Int = 0)
private val covers = WeakHashMap<Window, Covers>()

/** Above this text size, things that sit side by side go one under the other. */
internal const val LARGE_TEXT = 1.4f

/** A top bar has one line, so its title follows the phone's text size only part of the way, and a long one shrinks to fit. */
private const val BAR_TEXT_LIMIT = 1.4f

@Composable
internal fun barHeight(): Dp = 64.dp * minOf(LocalDensity.current.fontScale, BAR_TEXT_LIMIT).coerceAtLeast(1f)

@Composable
internal fun BarTitle(title: String, big: Boolean, modifier: Modifier = Modifier) = LimitTextSize(BAR_TEXT_LIMIT) {
    val style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge
    Text(
        title, modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style,
        autoSize = TextAutoSize.StepBased(minFontSize = 15.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** For the few places with no room to grow, such as a bar. Everything else follows the phone's text size in full. */
@Composable
fun LimitTextSize(most: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, most)), content = content)
}

/** Lines of text stop being comfortable to read past this width, so tablets get margins instead. */
internal val READING_WIDTH = 680.dp

/** Scrolling body for forms and detail pages, given the padding from [Screen]. [top] runs from edge to edge above the rest. */
@Composable
fun ScrollBody(padding: PaddingValues, top: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        top()
        InOrder {
            Column(
                Modifier.widthIn(max = READING_WIDTH).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp).then(it),
                verticalArrangement = Arrangement.spacedBy(ROW_GAP), content = content,
            )
        }
    }
}

/** Lines a tab's title up with what is under it. A cover runs the full width, so its margin barely grows. */
@Composable
private fun titleInset(cover: Boolean): Dp = (sideMargin() - 16.dp).let { if (cover) minOf(it, 8.dp) else it }

/** The space either side of a screen's content: 16 dp, or more on a window wider than [READING_WIDTH]. */
@Composable
internal fun sideMargin(): Dp {
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } - LocalRailWidth.current
    return maxOf(16.dp, (window - READING_WIDTH) / 2 + 16.dp)
}

/** Padding for a LazyColumn inside [Screen]: leaves room to scroll past a floating button. */
@Composable
fun listPadding(padding: PaddingValues) = PaddingValues(
    start = sideMargin(), end = sideMargin(), top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 96.dp,
)

/** Save button that stays in reach at the bottom of a form. Pass it as [Screen]'s bottomBar. */
@Composable
fun SaveBar(label: String = "Save", onSave: () -> Unit) = SaveBar(label, problem = "", onSave = onSave)

/** With the [problem] that stopped the last save above the button, if there was one, and something else to do [beside] it. */
@Composable
fun SaveBar(label: String = "Save", problem: String, beside: QuickAction? = null, onSave: () -> Unit) = Column {
    if (problem.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) {
        Text(problem, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    Surface(Modifier.testTag(BOTTOM_BAR), color = MaterialTheme.colorScheme.surfaceContainer) {
        Box(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(Modifier.align(Alignment.Center).widthIn(max = READING_WIDTH - 32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (beside != null) BesideButton(beside)
                Button(onClick = onSave, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(label, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** Large text leaves no room for two buttons with words on, so this one goes down to its icon. */
@Composable
private fun BesideButton(action: QuickAction) {
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    OutlinedButton(
        onClick = action.onClick, Modifier.heightIn(min = 52.dp).widthIn(min = 52.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary), contentPadding = PaddingValues(horizontal = if (large) 12.dp else 18.dp),
    ) {
        Icon(action.icon, if (large) action.label else null)
        if (!large) Text(action.label, Modifier.padding(start = 8.dp))
    }
}

/** A heading, with an [action] such as a text button beside it, or under it when the text is large. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    val heading: @Composable (Modifier) -> Unit = {
        Text(text, it.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    }
    if (LocalDensity.current.fontScale > LARGE_TEXT) {
        Column(modifier.fillMaxWidth().padding(top = 16.dp)) { heading(Modifier); action() }
    } else {
        Row(modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) { heading(Modifier.weight(1f)); action() }
    }
}

/** Plain card for a group of related facts. [onClick] is for facts that have a screen of their own. */
@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) { Column(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) } }
}

/**
 * List row, ruled off from the next one like a line in a programme. Cards are for facts; rows are for
 * going somewhere. [string] hangs the row on a harp string in that colour, used for bookings and for
 * things that need attention; [open] leaves its bead hollow, for a booking that isn't confirmed.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String = "",
    trailing: String = "",
    trailingDetail: String = "",
    trailingDetailColor: Color = Color.Unspecified,
    string: Color? = null,
    open: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val rule = MaterialTheme.colorScheme.outlineVariant
    val hasTrailing = trailing.isNotBlank() || trailingDetail.isNotBlank()
    // Beside large text a second column leaves no room for the first, so it goes underneath.
    val stacked = hasTrailing && LocalDensity.current.fontScale > LARGE_TEXT
    Row(
        modifier.fillMaxWidth()
            .drawBehind {
                val y = size.height + ROW_GAP.toPx() / 2
                val from = if (string != null) 23.dp.toPx() else 0f
                drawLine(rule, Offset(from, y), Offset(size.width, y), 1.dp.toPx())
            }
            .outset(8.dp).clip(MaterialTheme.shapes.medium)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 52.dp).height(IntrinsicSize.Min).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (string != null) StringBead(string, open = open)
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (stacked) Trailing(trailing, trailingDetail, trailingDetailColor, TextAlign.Start)
        }
        if (hasTrailing && !stacked) {
            Column(horizontalAlignment = Alignment.End) { Trailing(trailing, trailingDetail, trailingDetailColor, TextAlign.End) }
        } else if (!hasTrailing && onClick != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun Trailing(text: String, detail: String, detailColor: Color, align: TextAlign) {
    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.titleSmall, textAlign = align)
    if (detail.isNotBlank()) {
        Text(detail, style = MaterialTheme.typography.labelMedium, color = detailColor.takeOrElse { MaterialTheme.colorScheme.onSurfaceVariant }, textAlign = align)
    }
}

/** Lets a row's touch highlight reach past its text without moving the text out of line. */
private fun Modifier.outset(by: Dp) = layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val placeable = measurable.measure(constraints.offset(horizontal = extra))
    layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
}

private const val FEW = 5

/** A year of weekly lessons would push everything else off the screen, so long lists start short. */
@Composable
fun <T> FirstFew(items: List<T>, more: String, row: @Composable (T) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    // Hiding only one or two would be more trouble than showing them.
    val short = !all && items.size > FEW + 2
    (if (short) items.take(FEW) else items).forEach { row(it) }
    if (short) TextButton(onClick = { all = true }) { Text(more) }
}

/** An amount or count worth seeing from across the room, over what it is. */
@Composable
fun Figure(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Color.Unspecified, inButton: Boolean = false) {
    Column(if (inButton) modifier else modifier.semantics(mergeDescendants = true) {}) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = valueColor)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

class QuickAction(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * Two to four things to do or places to go, side by side with a string between each. They change to
 * a list when the labels don't fit, so nothing is cut off at large text sizes.
 */
@Composable
fun QuickActions(actions: List<QuickAction>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val rule = MaterialTheme.colorScheme.outlineVariant
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        BoxWithConstraints {
            val widest = with(LocalDensity.current) { actions.maxOf { measurer.measure(it.label, style, softWrap = false).size.width }.toDp() }
            if (widest + 12.dp <= maxWidth / actions.size) {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    actions.forEachIndexed { i, action ->
                        if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(rule))
                        Column(
                            Modifier.weight(1f).clickable(role = Role.Button, onClick = action.onClick).heightIn(min = 72.dp).padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        ) {
                            Icon(action.icon, null, tint = MaterialTheme.colorScheme.primary)
                            Text(action.label, style = style, maxLines = 1)
                        }
                    }
                }
            } else {
                Column {
                    actions.forEachIndexed { i, action ->
                        if (i > 0) Box(Modifier.height(1.dp).fillMaxWidth().background(rule))
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action.onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Icon(action.icon, null, tint = MaterialTheme.colorScheme.primary)
                            Text(action.label, style = style)
                        }
                    }
                }
            }
        }
    }
}

/** A label with its value on the right, such as a total. With large text the value drops to its own line if it has to. */
@Composable
fun FactRow(label: String, value: String, strong: Boolean = false, valueColor: Color = Color.Unspecified, labelColor: Color = Color.Unspecified) {
    val style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    Layout(
        content = {
            Text(label, style = style, color = labelColor.takeOrElse { if (strong) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant })
            Text(value, style = style, color = valueColor, textAlign = TextAlign.End)
        },
    ) { (labelPart, valuePart), constraints ->
        val gap = 16.dp.roundToPx()
        val width = constraints.maxWidth
        val valueBox = valuePart.measure(Constraints(maxWidth = width))
        val beside = (width - valueBox.width - gap).coerceAtLeast(0)
        val stack = large && labelPart.maxIntrinsicWidth(Constraints.Infinity) > beside || beside < width / 5
        val labelBox = labelPart.measure(Constraints(maxWidth = if (stack) width else beside))
        val height = if (stack) labelBox.height + valueBox.height else maxOf(labelBox.height, valueBox.height)
        layout(width, height) {
            labelBox.place(0, 0)
            valueBox.place(width - valueBox.width, if (stack) labelBox.height else 0)
        }
    }
}

/** A small label over longer text, such as a dress code. Shows nothing when blank. */
@Composable
fun LabelledText(label: String, text: String) {
    if (text.isBlank()) return
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The text of a dialog that may be longer than the screen. */
@Composable
fun ScrollColumn(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** Shown when a list has nothing in it: say what belongs here and offer the way to add it. */
@Composable
fun EmptyState(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Octave(Modifier.padding(bottom = 8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) Button(onClick = onAction, Modifier.padding(top = 8.dp)) { Text(action) }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String = "Cancel") {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
    )
}
