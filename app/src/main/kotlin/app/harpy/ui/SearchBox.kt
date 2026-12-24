package app.harpy.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction

/** Finds as you type. [hint] says what can be found. */
@Composable
fun SearchBox(text: String, onText: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    TextField(
        value = text, onValueChange = onText, modifier = modifier.fillMaxWidth(),
        placeholder = { Text(hint) }, singleLine = true, colors = fieldColors(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { onText("") }) { Icon(Icons.Filled.Close, "Clear search") } }),
    )
}
