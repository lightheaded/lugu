package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.download.DownloadStatus
import io.github.lightheaded.lugu.core.download.DownloadWait
import io.github.lightheaded.lugu.core.download.formatBytes
import io.github.lightheaded.lugu.core.sync.DownloadSettings

/** 64 kbps, as `DownloadRepository` assumes for a file whose size the server did not send. */
private const val ASSUMED_BYTES_PER_SECOND = 8_000

/** What the queue still has to fetch. */
internal data class QueueSize(
    val bytes: Long,
    /** True if an item was queued with no network, so its size comes from its length. */
    val isEstimate: Boolean,
) {
    /** "1.2 GB", "about 1.2 GB", or null if nothing is known. */
    val label: String?
        get() = when {
            bytes <= 0 -> null
            isEstimate -> "about ${formatBytes(bytes)}"
            else -> formatBytes(bytes)
        }
}

/**
 * The bytes that the queue still has to fetch. Bytes that arrived already do not count, so
 * the figure goes down while the queue runs. A failed row does not count either: it fetches
 * nothing until somebody tries it again.
 */
internal fun queueSizeOf(queue: List<DownloadStatus>): QueueSize {
    val rows = queue.filter { !it.isFailed }
    return QueueSize(
        bytes = rows.sumOf { row ->
            val total = if (row.bytesTotal > 0) row.bytesTotal else (row.durationSec * ASSUMED_BYTES_PER_SECOND).toLong()
            (total - row.bytesDownloaded).coerceAtLeast(0)
        },
        isEstimate = rows.any { it.bytesTotal <= 0 },
    )
}

/** What the line over the queue says, and what its button does. */
internal data class QueueRules(val line: String, val action: Action) {
    enum class Action { NONE, DOWNLOAD_NOW, UNDO }
}

/**
 * @param downloadsNow true while an item in the queue may pass the rules one time.
 */
internal fun queueRulesOf(
    queue: List<DownloadStatus>,
    wait: DownloadWait,
    settings: DownloadSettings,
    downloadsNow: Boolean,
): QueueRules {
    // Only an item that Media3 holds and has not started waits for a rule. With everything
    // paused, the rules hold nothing, whatever the network is.
    val isHeld = wait.any && queue.any { it.isActive }
    val hasRule = settings.wifiOnly || settings.requiresCharging
    return when {
        isHeld && wait.network -> QueueRules(
            if (wait.charger) "Waiting for a network and a charger" else "Waiting for a network",
            QueueRules.Action.NONE,
        )
        isHeld && wait.wifi && wait.charger ->
            QueueRules("Waiting for Wi-Fi and a charger", QueueRules.Action.DOWNLOAD_NOW)
        isHeld && wait.wifi ->
            QueueRules("Waiting for Wi-Fi. You are on mobile data.", QueueRules.Action.DOWNLOAD_NOW)
        isHeld -> QueueRules("Waiting for a charger", QueueRules.Action.DOWNLOAD_NOW)
        downloadsNow && hasRule ->
            QueueRules("This queue downloads now, on any network", QueueRules.Action.UNDO)
        settings.wifiOnly && settings.requiresCharging ->
            QueueRules("Downloads on Wi-Fi, while charging", QueueRules.Action.NONE)
        settings.wifiOnly -> QueueRules("Downloads on Wi-Fi only", QueueRules.Action.NONE)
        settings.requiresCharging -> QueueRules("Downloads while charging", QueueRules.Action.NONE)
        else -> QueueRules("Downloads on any network", QueueRules.Action.NONE)
    }
}

/** What "Download now" costs, before it costs it: spent mobile data has no Undo. */
internal fun downloadNowText(size: QueueSize, settings: DownloadSettings): String {
    val what = size.label?.let { "The queue has $it left. " }.orEmpty()
    val how = "It can use mobile data and the battery, one time. "
    val after = when {
        settings.wifiOnly && settings.requiresCharging -> "Items that you add later wait for Wi-Fi and a charger again."
        settings.wifiOnly -> "Items that you add later wait for Wi-Fi again."
        else -> "Items that you add later wait for a charger again."
    }
    return what + how + after
}

/**
 * The rule that the queue follows now, and the way past it.
 *
 * The line is there in every state, and the row keeps the height of the button, so the rows
 * under it do not move when the phone leaves Wi-Fi. The words have no line limit: a cut line
 * here made a listener turn the phone to read what the downloads waited for.
 */
@Composable
internal fun QueueRulesRow(
    rules: QueueRules,
    size: QueueSize,
    settings: DownloadSettings,
    onDownloadNow: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            rules.line,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        when (rules.action) {
            QueueRules.Action.NONE -> Unit
            QueueRules.Action.DOWNLOAD_NOW -> FilledTonalButton(onClick = { asking = true }) {
                Text("Download now", maxLines = 1, softWrap = false)
            }
            QueueRules.Action.UNDO -> TextButton(onClick = onUndo) { Text("Undo", maxLines = 1) }
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Download this queue now?") },
            text = { Text(downloadNowText(size, settings)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        onDownloadNow()
                    },
                ) { Text("Download now") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}
