package org.enciyo.agentspawn.ui.features.chat

import agentspawn.composeapp.generated.resources.Res
import agentspawn.composeapp.generated.resources.input_place_holder
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.enciyo.agentspawn.ui.features.components.AppTextField
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun InputScreen(
    state: InputState,
    actions: InputActions,
    modifier: Modifier = Modifier,
    /** Changing it (e.g. opening another chat) moves the cursor back into the field. */
    focusKey: Any? = null,
) {
    val focusRequester = remember { FocusRequester() }
    // A disabled field drops focus while the agent runs; take it back on open and once input is allowed again
    LaunchedEffect(state.isEnabled, focusKey) {
        if (state.isEnabled) focusRequester.requestFocus()
    }

    // Local field value keeps the cursor, so Shift+Enter can insert the newline where the user is typing
    var field by remember { mutableStateOf(TextFieldValue(state.text)) }
    // The ViewModel may change the text itself (cleared after send, restored on error)
    LaunchedEffect(state.text) {
        if (field.text != state.text) field = TextFieldValue(state.text, TextRange(state.text.length))
    }

    fun update(value: TextFieldValue) {
        field = value
        if (value.text != state.text) actions.onInputChange(value.text)
    }

    AppTextField(
        value = field,
        isEnabled = state.isEnabled,
        onValueChange = ::update,
        placeholder = stringResource(Res.string.input_place_holder),
        line = 3,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            // Enter sends, Shift+Enter inserts a newline (the text field itself ignores Shift+Enter)
            .onPreviewKeyEvent { event ->
                val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                if (!isEnter) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    if (event.isShiftPressed) {
                        val selection = field.selection
                        val text = field.text.replaceRange(selection.min, selection.max, "\n")
                        update(TextFieldValue(text, TextRange(selection.min + 1)))
                    } else if (state.isVisibleSendButton) {
                        actions.onSendMessage()
                    }
                }
                true // swallow Enter (down and up) so the field never adds its own newline
            },
    )
}
