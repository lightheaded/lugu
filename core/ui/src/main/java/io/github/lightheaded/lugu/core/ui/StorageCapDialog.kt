package io.github.lightheaded.lugu.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.StorageCapText

/** The last choice of both cap pickers. It opens [StorageCapDialog]. */
const val OTHER_CAP_LABEL = "Other…"

/**
 * Any number of gigabytes for the storage cap. Settings and the Downloads page both open it.
 *
 * The number in use starts selected, so typing replaces it. A text that is no cap is not
 * saved, and the reserved line under the field says what is.
 */
@Composable
fun StorageCapDialog(capBytes: Long, onSetCap: (Long) -> Unit, onDismiss: () -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val number = StorageCapText.number(capBytes)
        mutableStateOf(TextFieldValue(number, selection = TextRange(0, number.length)))
    }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }

    fun save() {
        val bytes = StorageCapText.parse(field.text)
        if (bytes == null) {
            message = "Type a number, ${StorageCapText.number(StorageCapText.MIN_BYTES)} or more"
        } else {
            onSetCap(bytes)
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Storage cap") },
        text = {
            // From inside the dialog, because the field is not attached before its window is.
            LaunchedEffect(Unit) { focus.requestFocus() }
            Column {
                OutlinedTextField(
                    value = field,
                    onValueChange = {
                        field = it
                        message = null
                    },
                    label = { Text("Most space for downloads") },
                    suffix = { Text("GB") },
                    singleLine = true,
                    isError = message != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.focusRequester(focus),
                )
                ReservedMessage(message = message, lines = 1, modifier = Modifier.padding(top = 4.dp))
            }
        },
        confirmButton = { TextButton(onClick = { save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
