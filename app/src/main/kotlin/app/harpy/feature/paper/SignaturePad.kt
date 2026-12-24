package app.harpy.feature.paper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The pad is white paper with dark ink in dark mode too, so it looks the way it will print. */
private val PAPER = Color.White
private val INK = Color(0xFF17212B)

@Composable
fun SignaturePad(signature: Signature, onChange: (Signature) -> Unit, error: String = "") {
    val latest by rememberUpdatedState(signature)
    val change by rememberUpdatedState(onChange)
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(Signature.WIDTH / Signature.HEIGHT.toFloat()).clip(MaterialTheme.shapes.medium).background(PAPER)
                .border(1.dp, if (error.isBlank()) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error, MaterialTheme.shapes.medium)
                .semantics { contentDescription = if (signature.isEmpty) "Signing pad, empty" else "Signing pad, signed" }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        // Taking the touch here stops the page scrolling while someone signs.
                        val down = awaitFirstDown().also { it.consume() }
                        var drawing = latest.startStroke(padDot(down.position.x, down.position.y, size.width))
                        change(drawing)
                        drag(down.id) { move ->
                            move.historical.forEach { drawing = drawing.extend(padDot(it.position.x, it.position.y, size.width)) }
                            drawing = drawing.extend(padDot(move.position.x, move.position.y, size.width))
                            move.consume()
                            change(drawing)
                        }
                    }
                }
                .drawBehind {
                    val line = size.height * 0.78f
                    drawLine(INK.copy(alpha = 0.25f), Offset(size.width * 0.06f, line), Offset(size.width * 0.94f, line), 1.dp.toPx())
                    drawIntoCanvas { it.nativeCanvas.drawSignature(signature, 0f, 0f, size.width, 0xFF17212B.toInt()) }
                },
        ) {
            if (signature.isEmpty) Text("Sign here with a finger", Modifier.align(Alignment.Center), color = INK.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyLarge)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(error, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { onChange(Signature()) }, enabled = !signature.isEmpty) { Text("Clear") }
        }
    }
}
