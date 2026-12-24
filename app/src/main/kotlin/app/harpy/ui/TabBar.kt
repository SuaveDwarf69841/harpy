package app.harpy.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

class Tab(val route: String, val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/** How much of the window the tabs take at the side. */
internal val LocalRailWidth = compositionLocalOf { 0.dp }
private val RAIL_WIDTH = 92.dp

/** A window at least this wide has room for things side by side. */
internal val WIDE = 600.dp

/** Puts the tabs around [content] while it shows one of them: along the bottom, or down the side when there is width to spare. */
@Composable
fun TabFrame(tabs: List<Tab>, current: String?, onOpen: (String) -> Unit, notices: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    val atTab = tabs.any { it.route == current }
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= WIDE
    Row(Modifier.fillMaxSize()) {
        if (wide && atTab) TabRail(tabs, current, onOpen)
        CompositionLocalProvider(LocalRailWidth provides if (wide && atTab) RAIL_WIDTH else 0.dp) {
            Scaffold(
                Modifier.weight(1f), contentWindowInsets = WindowInsets(0),
                bottomBar = { if (!wide && atTab) TabBar(tabs, current, onOpen) }, snackbarHost = notices, content = content,
            )
        }
    }
}

/**
 * The five tabs under one string. The string is pressed down where you are, and choosing another
 * tab plucks it there.
 */
@Composable
private fun TabBar(tabs: List<Tab>, current: String?, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pluck = rememberPluck(tabs.indexOfFirst { it.route == current }.coerceAtLeast(0))
    BoxWithConstraints(Modifier.testTag(BOTTOM_BAR).fillMaxWidth()) {
        val width = maxWidth / tabs.size
        Row(
            Modifier.fillMaxWidth()
                .drawBehind {
                    drawRect(colors.surfaceContainer)
                    string(tabs.size, pluck.position, pluck.depth, vertical = false, colors.outline, colors.primary, size.width)
                }
                .windowInsetsPadding(WindowInsets.navigationBars).selectableGroup(),
        ) {
            FitLabels(tabs.map { it.label }, (width - 2.dp)) {
                tabs.forEach { tab -> TabItem(tab, tab.route == current, Modifier.weight(1f).heightIn(min = 68.dp).padding(top = 12.dp, bottom = 6.dp)) { onOpen(tab.route) } }
            }
        }
    }
}

/** The same tabs down the side, for a phone on its side or a tablet. */
@Composable
private fun TabRail(tabs: List<Tab>, current: String?, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pluck = rememberPluck(tabs.indexOfFirst { it.route == current }.coerceAtLeast(0))
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxHeight().drawBehind { drawRect(colors.surfaceContainer) }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)),
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            Modifier.width(RAIL_WIDTH)
                .drawBehind {
                    translate(top = -scroll.value.toFloat()) {
                        string(tabs.size, pluck.position, pluck.depth, vertical = true, colors.outline, colors.primary, size.height + scroll.maxValue)
                    }
                }
                .verticalScroll(scroll).selectableGroup(),
        ) {
            FitLabels(tabs.map { it.label }, RAIL_WIDTH - 4.dp) {
                tabs.forEach { tab -> TabItem(tab, tab.route == current, Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp)) { onOpen(tab.route) } }
            }
        }
    }
}

private class Pluck(val position: Float, val depth: Float)

@Composable
private fun rememberPluck(index: Int): Pluck {
    val position by animateFloatAsState(index.toFloat(), spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "tab string position")
    val depth = remember { Animatable(1f) }
    LaunchedEffect(index) {
        if (position != index.toFloat()) {
            depth.snapTo(0f)
            depth.animateTo(1f, spring(dampingRatio = 0.22f, stiffness = Spring.StiffnessMedium))
        }
    }
    return Pluck(position, depth.value)
}

/** Draws the string along the top edge, or down the right edge, bent toward the chosen tab. */
private fun DrawScope.string(count: Int, position: Float, depth: Float, vertical: Boolean, rest: Color, pressed: Color, length: Float) {
    val edge = if (vertical) size.width - 1.dp.toPx() else 1.dp.toPx()
    val inward = if (vertical) -1f else 1f
    val at = length * (position + 0.5f) / count
    val reach = minOf(length / count * 0.62f, 56.dp.toPx())
    val dip = 7.dp.toPx() * depth * inward
    fun point(along: Float, across: Float) = if (vertical) Offset(across, along) else Offset(along, across)
    fun Path.to(along: Float, across: Float) = point(along, across).let { lineTo(it.x, it.y) }
    fun Path.curve(a1: Float, c1: Float, a2: Float, c2: Float, a3: Float, c3: Float) {
        val (p, q, r) = listOf(point(a1, c1), point(a2, c2), point(a3, c3))
        cubicTo(p.x, p.y, q.x, q.y, r.x, r.y)
    }
    // Down the side the tabs sit in the middle, and the string runs on past them to the top and bottom of the window.
    val past = if (vertical) 2_000.dp.toPx() else 0f
    drawLine(rest, point(-past, edge), point(at - reach, edge), 1.dp.toPx())
    drawLine(rest, point(at + reach, edge), point(length + past, edge), 1.dp.toPx())
    val bent = Path().apply {
        point(at - reach, edge).let { moveTo(it.x, it.y) }
        curve(at - reach * 0.45f, edge, at - reach * 0.35f, edge + dip, at, edge + dip)
        curve(at + reach * 0.35f, edge + dip, at + reach * 0.45f, edge, at + reach, edge)
    }
    drawPath(bent, pressed, style = Stroke(2.dp.toPx()))
    bead(point(at, edge + dip), pressed, radius = 4.dp)
}

@Composable
private fun TabItem(tab: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = if (selected) colors.primary else colors.onSurfaceVariant
    Column(
        Modifier.selectable(selected, remember { MutableInteractionSource() }, ripple(bounded = false, radius = 40.dp), role = Role.Tab, onClick = onClick).then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Icon(if (selected) tab.selectedIcon else tab.icon, null, Modifier.size(24.dp), tint = color)
        Text(tab.label, color = color, style = labelStyle(), fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun labelStyle(): TextStyle = MaterialTheme.typography.labelMedium

/** Labels grow with the phone's text size, but only as far as the longest one still fits in [width]. */
@Composable
private fun FitLabels(labels: List<String>, width: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = labelStyle().copy(fontWeight = FontWeight.Bold)
    val scale = remember(labels, width, density, style) {
        val plain = Density(density.density, 1f)
        val longest = labels.maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1, density = plain).size.width }
        minOf(density.fontScale, with(density) { width.toPx() } / longest)
    }
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale), content = content)
}
