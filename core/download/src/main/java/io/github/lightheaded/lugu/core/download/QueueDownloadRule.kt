package io.github.lightheaded.lugu.core.download

import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.SettledQueueKey

/**
 * What the queue rule still has to do, apart from Room and WorkManager so that a unit test
 * can reach it.
 *
 * ## One download for each time that something is queued
 *
 * The rule remembers the queue entries that it has settled: the ones it asked a download
 * for, the ones that had a download already, and the ones whose download the listener
 * removed or cancelled before the first pass. It leaves a settled entry alone. So a
 * download that the listener removes by hand stays away while the entry is still queued, on
 * the pass at once and on the periodic one. The memory of an entry ends when the entry
 * leaves the queue, so to queue the item again is to ask again. It also ends for the whole
 * queue when the setting is switched off.
 *
 * The same memory keeps a cold start cheap: a queue with nothing new starts no job.
 */
internal object QueueDownloadRule {

    /** One queue entry of one account. The memory is one set for the device. */
    fun key(account: ActiveAccount, itemId: String, episodeKey: String): String =
        SettledQueueKey.of(account.serverId, account.userId, itemId, episodeKey)

    /** The entries that need a pass: queued now, and not settled before. */
    fun fresh(queued: Set<String>, settled: Set<String>): Set<String> = queued - settled

    /**
     * The memory after a look at the queue of [account]: what left the queue is forgotten.
     * The entries of the other accounts stay, because nobody looked at their queues.
     */
    fun retained(settled: Set<String>, account: ActiveAccount, queued: Set<String>): Set<String> =
        settled.filterTo(mutableSetOf()) { !it.startsWith(prefix(account)) || it in queued }

    /**
     * True if a new attempt for the same entry gets the same answer: the item has no audio
     * files, or only a transcode. A full storage cap or a server fault can pass, so those
     * entries stay open for the next pass.
     */
    fun isFinalRefusal(failure: Throwable): Boolean = when ((failure as? DownloadRefusedException)?.refusal) {
        is DownloadRefusal.TranscodeOnly, DownloadRefusal.NoAudioFiles -> true
        is DownloadRefusal.OverStorageCap, null -> false
    }

    private fun prefix(account: ActiveAccount) = SettledQueueKey.prefix(account.serverId, account.userId)
}
