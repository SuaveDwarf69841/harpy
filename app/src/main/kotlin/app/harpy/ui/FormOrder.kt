package app.harpy.ui

import android.view.View
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction

/**
 * Where everything in one form is, so that the keyboard's corner button can go to the next field.
 *
 * Compose can do that by itself, but it stops at fields that only open a picker, which leaves the
 * keyboard typing into nothing, and it goes back to the top after the last one. Here the button is an
 * arrow while another field to type in comes next. Before a date or another choice it is a tick that
 * closes the keyboard, so the choice is seen and not jumped over.
 */
internal class FormOrder(val view: View) {
    /** @property focus null for something to choose, not type in */
    class Place(val focus: FocusRequester?, val arrive: () -> Unit) { var at = Offset.Zero }

    private val places = mutableListOf<Place>()
    private var form: LayoutCoordinates? = null
    /** The fields that another field to type in comes straight after, with that one. */
    var next by mutableStateOf(emptyMap<Place, Place>()); private set

    fun placed(coordinates: LayoutCoordinates) { form = coordinates }

    fun put(place: Place, coordinates: LayoutCoordinates) {
        // Measured inside the form, so scrolling changes nothing.
        val at = form?.takeIf { it.isAttached && coordinates.isAttached }?.localPositionOf(coordinates, Offset.Zero) ?: return
        if (place in places && place.at == at) return
        place.at = at
        if (place !in places) places += place
        sort()
    }

    fun remove(place: Place) { places -= place; sort() }

    private fun sort() {
        next = places.sortedWith(compareBy({ it.at.y }, { it.at.x })).zipWithNext().filter { (_, after) -> after.focus != null }.toMap()
    }
}

private val LocalFormOrder = compositionLocalOf<FormOrder?> { null }

/** Goes around the fields of one form. The modifier it gives belongs on the layout they are in. */
@Composable
internal fun InOrder(content: @Composable (Modifier) -> Unit) {
    val view = LocalView.current
    val order = remember(view) { FormOrder(view) }
    CompositionLocalProvider(LocalFormOrder provides order) { content(Modifier.onPlaced(order::placed)) }
}

/** What a field to type in needs to take its place in the form. A field with several lines keeps Enter on its keyboard. */
internal class Step(val modifier: Modifier, val button: ImeAction, val actions: KeyboardActions)

/** [arrive] runs just before the keyboard's button brings someone to this field. */
@Composable
internal fun step(arrive: () -> Unit = {}): Step {
    val focus = remember { FocusRequester() }
    val latest by rememberUpdatedState(arrive)
    val place = remember { FormOrder.Place(focus) { latest() } }
    val order = placeIn(place) ?: return Step(Modifier, ImeAction.Default, KeyboardActions.Default)
    // The keyboard may still show the button from before the form changed, so both do the same.
    val go: KeyboardActionScope.() -> Unit = {
        order.next[place]?.let { it.arrive(); it.focus?.requestFocus() } ?: defaultKeyboardAction(ImeAction.Done)
    }
    return Step(
        Modifier.focusRequester(focus).onGloballyPositioned { order.put(place, it) },
        if (place in order.next) ImeAction.Next else ImeAction.Done, KeyboardActions(onNext = go, onDone = go),
    )
}

/** For something to choose between the fields: the keyboard's button stops before it. */
@Composable
internal fun stop(): Modifier {
    val place = remember { FormOrder.Place(null) {} }
    val order = placeIn(place) ?: return Modifier
    return Modifier.onGloballyPositioned { order.put(place, it) }
}

/** The form this is in, if it is in one. A dialog over a form has a window of its own, and isn't. */
@Composable
private fun placeIn(place: FormOrder.Place): FormOrder? {
    val view = LocalView.current
    val order = LocalFormOrder.current?.takeIf { it.view === view }
    DisposableEffect(order, place) { onDispose { order?.remove(place) } }
    return order
}
