package io.github.lightheaded.lugu.core.download

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.scheduler.Requirements
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.sync.DownloadSettings
import io.github.lightheaded.lugu.core.sync.SettledQueueKey

/**
 * What the downloads wait for now. All false means that nothing holds them.
 *
 * Each cause is apart, because the words must name the one that holds: "Wi-Fi or power" told
 * a listener on mobile data nothing about what to do.
 */
data class DownloadWait(
    /** There is no working connection of any kind. */
    val network: Boolean = false,
    /** There is a connection, and it is metered, while the rule wants Wi-Fi. */
    val wifi: Boolean = false,
    val charger: Boolean = false,
) {
    val any: Boolean get() = network || wifi || charger

    /** True if the listener's own rule holds the downloads, so "Download now" can lift it. */
    val canDownloadAnyway: Boolean get() = any && !network

    /** The short words for a row and for the notification, or null if nothing holds. */
    val line: String?
        get() {
            val first = when {
                network -> "a network"
                wifi -> "Wi-Fi"
                else -> null
            }
            return when {
                first != null && charger -> "Waiting for $first, charger"
                first != null -> "Waiting for $first"
                charger -> "Waiting for a charger"
                else -> null
            }
        }

    companion object {
        /** From Media3's flags for the requirements that are not met. */
        @OptIn(UnstableApi::class)
        fun of(notMet: Int): DownloadWait {
            // With no connection at all Media3 reports both network flags, and with a metered
            // one only the unmetered flag. Thus NETWORK alone separates the two.
            val network = notMet and Requirements.NETWORK != 0
            return DownloadWait(
                network = network,
                wifi = !network && notMet and Requirements.NETWORK_UNMETERED != 0,
                charger = notMet and Requirements.DEVICE_CHARGING != 0,
            )
        }
    }
}

/**
 * "Download now", which lifts the Wi-Fi and the charging rule one time, for named items.
 *
 * It holds the items that were in the queue at the tap, and not a switch for the whole app.
 * An item that is added later, by hand or by an automatic rule, thus waits for Wi-Fi again,
 * and nobody has to remember to turn a setting back on.
 */
object DownloadOnce {
    fun key(row: DownloadEntity): String =
        SettledQueueKey.of(row.serverId, row.userId, row.libraryItemId, row.episodeKey)

    /**
     * The rules for what Media3 holds now.
     *
     * Media3 has one set of requirements for everything it holds. So the rules are lifted
     * only if every item that it holds has the permission.
     */
    fun effective(settings: DownloadSettings, queue: List<DownloadEntity>, once: Set<String>): DownloadSettings {
        val held = queue.filter { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING }
        val lifted = held.isNotEmpty() && held.all { key(it) in once }
        return if (lifted) settings.copy(wifiOnly = false, requiresCharging = false) else settings
    }
}
