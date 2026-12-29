package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.download.formatBytes
import io.github.lightheaded.lugu.core.model.StorageCapText
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.ui.OTHER_CAP_LABEL
import io.github.lightheaded.lugu.core.ui.StorageCapDialog

/**
 * How much room the downloads take, and the button that changes the cap.
 *
 * The cap is what refuses or stops a download, so the fix is on the screen that shows the
 * refusal. It is the same setting as Settings → Downloads → Storage cap, with the same
 * choices and the same field for any other number, and it is here before the first download too. A cap below the space in use
 * deletes nothing: new downloads wait until there is room.
 */
@Composable
internal fun StorageHeader(
    state: DownloadsUiState,
    onSetCap: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${formatBytes(state.bytesUsed)} of ${formatBytes(state.settings.storageCapBytes)}",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            CapButton(state.settings.storageCapBytes, onSetCap)
        }
        LinearProgressIndicator(
            progress = { state.fractionOfCap },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "${state.complete.size} ready to play offline",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        // On its own line, below the bar, and never inside the cap figure.
        // This is audio kept from streaming: it was not asked for, it does not
        // count against the allowance, and it is dropped oldest-first on its
        // own bound. Putting it inside the cap total would be a number beside
        // the allowance that the allowance does not govern.
        if (state.retainedStreamBytes > 0) {
            Text(
                "${formatBytes(state.retainedStreamBytes)} kept from streaming, outside the cap",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CapButton(capBytes: Long, onSetCap: (Long) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("Change cap") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            StorageCapText.choices(DownloadSettings.CAP_CHOICES_BYTES, capBytes).forEach { choice ->
                val isCurrent = choice == capBytes
                DropdownMenuItem(
                    text = { Text(StorageCapText.label(choice)) },
                    onClick = {
                        expanded = false
                        onSetCap(choice)
                    },
                    // The tick is for the eye. A screen reader hears "selected" instead.
                    trailingIcon = if (isCurrent) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = isCurrent },
                )
            }
            DropdownMenuItem(
                text = { Text(OTHER_CAP_LABEL) },
                onClick = {
                    expanded = false
                    typing = true
                },
            )
        }
    }
    if (typing) StorageCapDialog(capBytes, onSetCap, onDismiss = { typing = false })
}
