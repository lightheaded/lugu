package io.github.lightheaded.lugu.core.download

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.api.AbsClient
import io.github.lightheaded.lugu.core.api.AbsJson
import io.github.lightheaded.lugu.core.api.toDomain
import io.github.lightheaded.lugu.core.db.DownloadDao
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadSeriesPlace
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.db.EpisodeDao
import io.github.lightheaded.lugu.core.db.LibraryItemDao
import io.github.lightheaded.lugu.core.db.ProgressDao
import io.github.lightheaded.lugu.core.db.QueueDao
import io.github.lightheaded.lugu.core.db.episodeKeyOf
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.Clock
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import io.github.lightheaded.lugu.core.sync.NewEpisodeRule
import io.github.lightheaded.lugu.core.sync.SettledQueueKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** What a screen needs to know about one item's download. */
data class DownloadStatus(
    val libraryItemId: String,
    val episodeId: String?,
    val title: String,
    val author: String?,
    val state: String,
    val percent: Float,
    val bytesDownloaded: Long,
    val bytesTotal: Long,
    val error: String?,
    /** False while a row queued with no network still waits for its manifest. */
    val hasManifest: Boolean = true,
    /** The place in the download queue. Only the order has a meaning. */
    val queuePosition: Long = 0,
    val durationSec: Double = 0.0,
) {
    val isComplete: Boolean get() = state == DownloadState.COMPLETED

    /** Media3 holds it: it downloads now, or it waits for the network or for power. */
    val isActive: Boolean get() = state == DownloadState.DOWNLOADING || state == DownloadState.QUEUED
    val isFailed: Boolean get() = state == DownloadState.FAILED

    /** In lugu's own queue, and waiting for its turn. */
    val isWaiting: Boolean get() = state == DownloadState.WAITING

    /** Queued while the server could not be reached. It starts when the network comes back. */
    val waitsForNetwork: Boolean get() = isWaiting && !hasManifest
    val isPaused: Boolean get() = state == DownloadState.PAUSED

    /** Not complete and not failed: the item is somewhere in the queue. */
    val isQueued: Boolean get() = isActive || isWaiting || isPaused
}

/** What a download tap did. */
enum class DownloadQueued {
    /** The item is in the queue with its manifest. It starts when its turn comes. */
    QUEUED,

    /** The server could not be reached. The item waits in the queue for the network. */
    WAITING_FOR_NETWORK,

    /** The session ended. The item waits in the queue for the next sign-in. */
    WAITING_FOR_SIGN_IN,
}

/** What [DownloadRepository.downloadEpisodes] did with each episode it was given, by id. */
data class EpisodeBatch(
    val queued: List<String>,
    /** On the phone or in the queue before the call. */
    val alreadyThere: List<String> = emptyList(),
    /** Can never be downloaded: no audio files, or a format this phone cannot play. */
    val refused: List<String> = emptyList(),
    /** Left out, because they do not fit under [capBytes] with what the queue holds already. */
    val noRoom: List<String> = emptyList(),
    val outcome: DownloadQueued = DownloadQueued.QUEUED,
    val capBytes: Long = 0,
)

/** What one pass of the queue pump did. */
enum class PumpResult {
    /** Nothing to start, or an item was given to Media3. */
    DONE,

    /** The head of the queue needs the server, and the server could not be reached. */
    WAITING_FOR_NETWORK,
}

/** Refused before anything is enqueued, so the reason can be shown rather than guessed at. */
sealed interface DownloadRefusal {
    data class OverStorageCap(val usedBytes: Long, val capBytes: Long, val neededBytes: Long) : DownloadRefusal

    data object NoAudioFiles : DownloadRefusal

    /**
     * The item's audio is in a format this device cannot decode, so the server would only
     * ever serve it as a transcode — and a transcode is not a thing that can be kept.
     *
     * ## Why HLS downloading is not implemented
     *
     * Media3 can download HLS: [androidx.media3.exoplayer.offline.DownloadHelper] walks a
     * playlist and fetches its segments, and on paper that closes this gap. It is not
     * done here, and the reasons are worth writing down once so the question does not
     * have to be reopened from nothing.
     *
     * The playlist is not addressable. Audiobookshelf mints a transcode against a play
     * session, and the session expires and takes its segment URLs with it. Every other
     * download in lugu is keyed by item and track index precisely so that the bytes
     * survive a changed server address; an HLS download would instead be pinned to a
     * session id that is dead within the hour, which is the shape of the orphaned-download
     * bug the whole cache-key scheme exists to avoid.
     *
     * It cannot be verified. Every other download is checked by byte count against a size
     * the server reported before the first request. A transcode has no size until it has
     * been produced, so a truncated one is indistinguishable from a complete one — and a
     * download that cannot be told apart from a broken download is worse than no download,
     * because the failure surfaces in a tunnel rather than on the Downloads screen.
     *
     * It is the wrong copy. The result would be a re-encode, at a bitrate the server
     * chose, of a file the server already holds intact. Storing a worse copy of something
     * that exists is an odd thing for an offline mode to spend a phone's storage on, and
     * seeking within it is limited to the six-second segment grid.
     *
     * The direction that actually helps is the other one: making fewer items transcode in
     * the first place, which is what [DirectPlay.SUPPORTED_MIME_TYPES] is for. What is
     * left after that is a genuinely undecodable file, and the honest answer to it is to
     * say so rather than to keep a copy that cannot be played.
     */
    data class TranscodeOnly(val mimeTypes: List<String>) : DownloadRefusal
}

class DownloadRefusedException(val refusal: DownloadRefusal) : Exception(describe(refusal)) {
    private companion object {
        /**
         * A refusal states its arithmetic.
         *
         * "You are over your cap" with no numbers is unfalsifiable: it reads as a setting
         * the listener chose badly, when it can just as easily be the app's own estimate
         * being wrong. Printing all three numbers makes a bad estimate visible as a bad
         * estimate — which is exactly how the podcast feed-size bug was reported.
         */
        fun describe(refusal: DownloadRefusal): String = when (refusal) {
            is DownloadRefusal.OverStorageCap ->
                "Needs ${formatBytes(refusal.neededBytes)}, and " +
                    "${formatBytes(refusal.usedBytes)} of the " +
                    "${formatBytes(refusal.capBytes)} cap is already used. Raise the cap " +
                    "on the Downloads page, or remove a download."

            DownloadRefusal.NoAudioFiles -> "The server lists no audio files for this item."

            // Named formats rather than "unsupported", for the same reason the cap
            // refusal prints its numbers: the listener can go and look at the file. It
            // does not say the download failed, because nothing was attempted and nothing
            // went wrong — the item is simply not one that can be kept.
            is DownloadRefusal.TranscodeOnly ->
                "The server would send this as a transcoded stream rather than as a " +
                    "file, because its audio is ${andList(refusal.mimeTypes.map(DirectPlay::describe))} " +
                    "and this device has no decoder for it. A transcode is made for one " +
                    "play session and expires with it, so there is nothing stable to " +
                    "keep. Converting the file on the server to a format this device " +
                    "decodes — MP3, M4B, FLAC, Opus or WAV — is what would make it " +
                    "downloadable."
        }

        /** "a", "a and b", "a, b and c" — a sentence, not a debug dump. */
        fun andList(parts: List<String>): String = when (parts.size) {
            0, 1 -> parts.joinToString()
            else -> parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        }
    }
}

/** Bytes as a listener would say them. Binary units, because that is what the cap is set in. */
fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val gb = bytes / (1024.0 * 1024 * 1024)
    if (gb >= 1) return "%.1f GB".format(gb)
    val mb = bytes / (1024.0 * 1024)
    if (mb >= 1) return "%.0f MB".format(mb)
    return "%.0f KB".format(bytes / 1024.0)
}

/**
 * Downloading, as the rest of the app sees it.
 *
 * The manifest is resolved from the item payload rather than from a play session, so
 * downloading never starts a listening session on the server — downloading a book is not
 * listening to it, and the stats should not say otherwise.
 */
@OptIn(UnstableApi::class)
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: AbsClient,
    private val downloadDao: DownloadDao,
    private val progressDao: ProgressDao,
    private val downloadCache: DownloadCache,
    private val downloadPrefs: DownloadPrefs,
    private val engine: DownloadEngine,
    private val coverStore: CoverStore,
    private val clock: Clock,
    private val authRepository: AuthRepository,
    private val itemDao: LibraryItemDao,
    private val episodeDao: EpisodeDao,
    private val queueDao: QueueDao,
) {
    /**
     * Outlives every screen: for [finalizeDeferredLater], and for the queue pump that each
     * settled file starts. A screen closed inside its undo window still owes the delete, and
     * its own scope is already cancelled by then.
     */
    private val lateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One pump at a time, so two events cannot give Media3 two items. */
    private val pumpLock = Mutex()

    /**
     * Runs the pump without waiting for it. For the taps: a pump can wait for the server, and
     * the Undo offer or the note of a tap must not wait with it.
     */
    private fun pumpLater() {
        lateScope.launch { runCatching { pumpQueue() } }
    }

    init {
        // When an item completes, fails or stops, the next one in the queue starts.
        lateScope.launch {
            engine.settled.conflate().collect { runCatching { pumpQueue() } }
        }
    }

    fun observeAll(account: ActiveAccount): Flow<List<DownloadStatus>> =
        downloadDao.observeAll(account.serverId, account.userId).map { rows -> rows.map { it.toStatus() } }

    /** The series place of each downloaded book of [account], by item id. */
    fun observeSeriesPlaces(account: ActiveAccount): Flow<Map<String, DownloadSeriesPlace>> =
        downloadDao.observeSeriesPlaces(account.serverId, account.userId).map { rows -> rows.associateBy { it.libraryItemId } }

    /** The narrator of each downloaded or queued book, by item id. */
    fun observeNarrators(account: ActiveAccount): Flow<Map<String, String>> =
        downloadDao.observeNarrators(account.serverId, account.userId)
            .map { rows -> rows.associate { it.libraryItemId to it.narratorName } }

    /** The download queue of [account]: what Media3 holds first, then what waits, in order. */
    fun observeQueue(account: ActiveAccount): Flow<List<DownloadStatus>> =
        downloadDao.observeQueue(account.serverId, account.userId).map { rows -> rows.map { it.toStatus() } }

    /** What the network and power rules hold the downloads for now. */
    val wait: StateFlow<DownloadWait> = engine.wait

    /** True while an item in the queue of [account] may pass the rules. See [DownloadOnce]. */
    fun observeDownloadsNow(account: ActiveAccount): Flow<Boolean> =
        combine(downloadDao.observeQueue(account.serverId, account.userId), downloadPrefs.onceKeys) { rows, once ->
            rows.any { it.state != DownloadState.FAILED && DownloadOnce.key(it) in once }
        }.distinctUntilChanged()

    /**
     * Lets what is in the queue of [account] now download at once, on any network and
     * without a charger. The settings stay as they are. See [DownloadOnce].
     */
    suspend fun downloadNow(account: ActiveAccount) {
        val keys = downloadDao.queue()
            .filter { it.serverId == account.serverId && it.userId == account.userId }
            .mapTo(mutableSetOf()) { DownloadOnce.key(it) }
        downloadPrefs.updateOnceKeys { it + keys }
        engine.applyRules()
        // The rules can change while no service runs, and the download needs its notification
        // to go on after the app leaves the screen.
        runCatching { DownloadService.start(context, LuguDownloadService::class.java) }
        pumpLater()
    }

    /** Takes [downloadNow] back. The bytes that arrived stay, and the rest waits. */
    suspend fun followRulesAgain(account: ActiveAccount) {
        val prefix = SettledQueueKey.prefix(account.serverId, account.userId)
        downloadPrefs.updateOnceKeys { keys -> keys.filterNotTo(mutableSetOf()) { it.startsWith(prefix) } }
        engine.applyRules()
    }

    /**
     * Forgets "Download now" for each item that left the queue. Without this, the same item
     * downloaded again next month would use mobile data and not ask.
     */
    private suspend fun forgetSettledOnce() {
        if (downloadPrefs.onceKeys.first().isEmpty()) return
        val queued = downloadDao.queue().mapTo(mutableSetOf()) { DownloadOnce.key(it) }
        downloadPrefs.updateOnceKeys { it intersect queued }
    }

    fun observeForItem(account: ActiveAccount, itemId: String): Flow<List<DownloadStatus>> =
        downloadDao.observeForItem(account.serverId, account.userId, itemId)
            .map { rows -> rows.map { it.toStatus() } }

    /**
     * What the storage readout shows — and deliberately the same number the cap check
     * reads, rather than the sum of the rows.
     *
     * They can disagree: the cache holds bytes for a download whose row was deleted
     * while the service was dead, and the rows are per account while the cache and the
     * cap are per device. A readout that says 600 MB while the check says the phone is
     * full is how a correct refusal ends up reported as a bug. Room's own sum is kept as
     * the change signal, since it is what moves when a download does.
     *
     * Bytes behind a pending-delete row are subtracted, for the same reason the cap
     * check in [download] subtracts them: the delete is the outcome a tap already
     * asked for, so the readout should say so at once rather than waiting for the
     * undo window to close.
     */
    fun observeBytesUsed(account: ActiveAccount): Flow<Long> =
        downloadDao.observeBytesUsed(account.serverId, account.userId)
            .map { StorageCap.chargeableBytes(downloadCache.bytesUsed(), downloadDao.pendingDeleteBytes()) }
            // Off the main thread: reading the cache blocks until it has finished
            // indexing, which on a phone full of books is not instant.
            .flowOn(Dispatchers.IO)

    /**
     * Bytes held by audio that was streamed rather than downloaded.
     *
     * Deliberately its own figure, never added to [observeBytesUsed]. The two are different
     * kinds of thing: a download was asked for, counts against the cap and is never evicted,
     * while retained streamed audio is disposable and is dropped oldest-first the moment it
     * reaches its own bound. Summing them would put a number next to the cap that the cap
     * does not govern, which is exactly the two-numbers-for-one-quantity mistake that once
     * made a correct storage refusal look like a lie.
     */
    suspend fun retainedStreamBytes(): Long =
        withContext(Dispatchers.IO) { downloadCache.retainedStreamBytes() }

    suspend fun status(account: ActiveAccount, itemId: String, episodeId: String?): DownloadStatus? =
        downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId))
            ?.takeIf { it.state != DownloadState.PENDING_DELETE }
            ?.toStatus()

    /**
     * The manifest for an item whose bytes are all on disk, or null.
     *
     * This is what makes offline playback possible, and the null case is what stops lugu
     * pretending a half-finished download is playable.
     */
    suspend fun completedManifest(
        account: ActiveAccount,
        itemId: String,
        episodeId: String?,
    ): DownloadManifest? {
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId))
            ?: return null
        if (row.state != DownloadState.COMPLETED) return null
        return runCatching { AbsJson.decodeFromString(DownloadManifest.serializer(), row.tracksJson) }.getOrNull()
    }

    suspend fun completedRow(account: ActiveAccount, itemId: String, episodeId: String?): DownloadEntity? =
        downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId))
            ?.takeIf { it.state == DownloadState.COMPLETED }

    /**
     * Queues an item, or one podcast episode, for download.
     *
     * Fails loudly on the storage cap rather than silently filling a phone: the estimate
     * is the item's own reported size, checked before a single byte is fetched.
     *
     * With no network, or with a session that ended, the tap is not a failure. The item goes
     * into the queue with no manifest, and the queue asks the server for it when the network
     * comes back ([DownloadScheduler.resumeQueue]). The network stack's own words, such as
     * an unresolved host name, never reach the screen for this case.
     */
    suspend fun download(account: ActiveAccount, itemId: String, episodeId: String?): Result<DownloadQueued> = runCatching {
        // A finished download, or one already in the queue, stays as it is. A second tap,
        // or a batch that holds an item that is downloaded already, must not reset it to the
        // end of the queue, nor take its manifest away. A failed row is the exception: the
        // tap is its retry.
        val before = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId))
        if (before != null && before.state != DownloadState.FAILED &&
            (before.state == DownloadState.COMPLETED || before.isInQueue())
        ) {
            return@runCatching DownloadQueued.QUEUED
        }
        val dto = try {
            client.item(itemId, expanded = true)
        } catch (failure: Exception) {
            if (DownloadQueue.isWaitForNetwork(failure)) {
                queueWithoutManifest(account, itemId, episodeId)
                return@runCatching DownloadQueued.WAITING_FOR_NETWORK
            }
            if (DownloadQueue.isSessionEnded(failure)) {
                queueWithoutManifest(account, itemId, episodeId)
                return@runCatching DownloadQueued.WAITING_FOR_SIGN_IN
            }
            throw failure
        }
        enqueue(account, itemId, episodeId, prepare(account, dto, itemId, episodeId))
        pumpLater()

        // The picture, kept for as long as the audio is. Last, and unable to fail the
        // download: a cover is how a book is recognised offline, but a book with no cover
        // still plays, and an item whose server simply has no artwork is an ordinary state
        // rather than an error. Doing it here rather than in the engine is deliberate — this
        // is the one place that already holds the item id and knows a download was accepted.
        runCatching { coverStore.fetch(itemId) }
        DownloadQueued.QUEUED
    }

    /**
     * Queues many episodes of one podcast, in the order of [episodeIds].
     *
     * One question to the server serves them all, because its answer holds the files of every
     * episode. [download] in a loop would ask for the whole feed again for each one.
     *
     * The cap counts what the queue still has to fetch, which a single tap does not. A batch
     * that ignored it would put hundreds of episodes into the queue that fail one by one. The
     * first episode that does not fit ends the batch, so what comes down has no gaps.
     *
     * It runs on a scope that outlives the screen: somebody who asks for a whole podcast and
     * leaves the page still gets the whole podcast.
     */
    suspend fun downloadEpisodes(
        account: ActiveAccount,
        itemId: String,
        episodeIds: List<String>,
    ): Result<EpisodeBatch> = lateScope.async { runCatching { queueEpisodes(account, itemId, episodeIds) } }.await()

    private suspend fun queueEpisodes(account: ActiveAccount, itemId: String, episodeIds: List<String>): EpisodeBatch {
        val capBytes = downloadPrefs.current().storageCapBytes
        val (alreadyThere, wanted) = episodeIds.partition { id ->
            val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(id))
            row != null && row.state != DownloadState.FAILED &&
                (row.state == DownloadState.COMPLETED || row.isInQueue())
        }
        if (wanted.isEmpty()) return EpisodeBatch(queued = emptyList(), alreadyThere = alreadyThere, capBytes = capBytes)

        var outcome = DownloadQueued.QUEUED
        val dto = try {
            client.item(itemId, expanded = true)
        } catch (failure: Exception) {
            outcome = when {
                DownloadQueue.isWaitForNetwork(failure) -> DownloadQueued.WAITING_FOR_NETWORK
                DownloadQueue.isSessionEnded(failure) -> DownloadQueued.WAITING_FOR_SIGN_IN
                else -> throw failure
            }
            null
        }

        var reserved = downloadDao.queue()
            .filter { it.state != DownloadState.FAILED }
            .sumOf { (it.bytesTotal - it.bytesDownloaded).coerceAtLeast(0) }
        val queued = mutableListOf<String>()
        val refused = mutableListOf<String>()
        var noRoom = emptyList<String>()
        for ((index, id) in wanted.withIndex()) {
            try {
                if (dto != null) {
                    val prepared = prepare(account, dto, itemId, id, reserved)
                    enqueue(account, itemId, id, prepared)
                    reserved += prepared.estimatedBytes
                } else {
                    // No sizes without the server, so the length stands in for them.
                    val length = episodeDao.byId(account.serverId, account.userId, id)?.durationSec ?: 0.0
                    val estimate = (length * ASSUMED_BYTES_PER_SECOND).toLong()
                    checkCap(estimate + reserved, capBytes)
                    queueWithoutManifest(account, itemId, id)
                    reserved += estimate
                }
                queued += id
            } catch (refusal: DownloadRefusedException) {
                if (refusal.refusal is DownloadRefusal.OverStorageCap) {
                    noRoom = wanted.drop(index)
                    break
                }
                refused += id
            }
        }
        if (dto != null && queued.isNotEmpty()) {
            pumpLater()
            runCatching { coverStore.fetch(itemId) }
        }
        return EpisodeBatch(queued, alreadyThere, refused, noRoom, outcome, capBytes)
    }

    /** Whether this podcast's new episodes download by themselves. */
    fun observeDownloadsNewEpisodes(account: ActiveAccount, itemId: String): Flow<Boolean> =
        downloadPrefs.observeNewEpisodeRules(account.serverId, account.userId)
            .map { itemId in it }
            .distinctUntilChanged()

    /**
     * Switches the download of new episodes on or off for one podcast.
     *
     * New starts after the newest episode that the phone knows now. The feed's dates set that
     * line and not the phone's clock, because an episode from yesterday that the server gets
     * tomorrow is new here. A date in the future does not count for the line, or one wrong
     * date in a feed would keep every later episode away.
     */
    suspend fun setDownloadsNewEpisodes(account: ActiveAccount, itemId: String, enabled: Boolean) {
        val rule = if (enabled) {
            val now = clock.nowMs()
            val known = episodeDao.forItem(account.serverId, account.userId, itemId)
            val sinceMs = known.map { it.publishedAtMs }.filter { it <= now }.maxOrNull() ?: now
            NewEpisodeRule(sinceMs, known.filter { it.publishedAtMs > sinceMs }.mapTo(mutableSetOf()) { it.id })
        } else {
            null
        }
        downloadPrefs.setNewEpisodeRule(account.serverId, account.userId, itemId, rule)
    }

    private suspend fun enqueue(account: ActiveAccount, itemId: String, episodeId: String?, prepared: Prepared) {
        val episodeKey = episodeKeyOf(episodeId)
        val existing = downloadDao.get(account.serverId, account.userId, itemId, episodeKey)

        // The row lands before the requests do, so a screen shows "queued" the instant
        // the button is pressed rather than after the first byte arrives. A retry keeps the
        // place that the row had in the queue.
        downloadDao.upsert(
            DownloadEntity(
                serverId = account.serverId,
                userId = account.userId,
                libraryItemId = itemId,
                episodeKey = episodeKey,
                title = prepared.title,
                author = prepared.author,
                mediaType = prepared.mediaType,
                state = DownloadState.WAITING,
                tracksJson = AbsJson.encodeToString(DownloadManifest.serializer(), prepared.manifest),
                durationSec = prepared.durationSec,
                bytesTotal = prepared.estimatedBytes,
                bytesDownloaded = 0,
                percent = 0f,
                requestedAtMs = clock.nowMs(),
                completedAtMs = 0,
                error = null,
                queuePosition = existing?.takeIf { it.isInQueue() }?.queuePosition ?: downloadDao.nextQueuePosition(),
            ),
        )
    }

    /** The manifest and the facts of a row, after every refusal has been checked. */
    private class Prepared(
        val manifest: DownloadManifest,
        val title: String,
        val author: String?,
        val mediaType: String,
        val durationSec: Double,
        val estimatedBytes: Long,
    )

    /**
     * Builds the manifest from the server's answer, and refuses an item that cannot be kept.
     *
     * Used at the tap and again when the queue resolves a row that was queued with no
     * network, so both paths refuse for the same reasons.
     */
    private suspend fun prepare(
        account: ActiveAccount,
        dto: io.github.lightheaded.lugu.core.api.LibraryItemDto,
        itemId: String,
        episodeId: String?,
        /** Bytes that a batch has promised to other downloads, and that are not on disk yet. */
        reservedBytes: Long = 0,
    ): Prepared {
        val settings = downloadPrefs.current()
        val domain = dto.toDomain()

        val manifest = if (episodeId != null) {
            ManifestBuilder.forEpisode(dto, episodeId, account.baseUrl)
        } else {
            ManifestBuilder.forBook(dto, account.baseUrl)
        }
        if (manifest == null || manifest.tracks.isEmpty()) {
            throw DownloadRefusedException(DownloadRefusal.NoAudioFiles)
        }

        // Before the cap, deliberately. The file endpoint would hand over the original
        // bytes of a transcode-only item quite happily, and they would sit there charged
        // against the cap until someone pressed play in a tunnel and found the item
        // silent. Refusing on format first also keeps the cap message honest: "there is
        // no room for this" would be the wrong reason.
        val transcodeOnly = DirectPlay.transcodeOnlyMimeTypes(manifest)
        if (transcodeOnly.isNotEmpty()) {
            throw DownloadRefusedException(DownloadRefusal.TranscodeOnly(transcodeOnly))
        }

        val estimatedBytes = estimateBytes(manifest, domain.durationSec)
        checkCap(estimatedBytes + reservedBytes, settings.storageCapBytes)

        val durationSec = if (episodeId != null) {
            manifest.tracks.sumOf { it.durationSec }
        } else {
            domain.durationSec
        }
        return Prepared(
            manifest = manifest,
            title = titleFor(dto, episodeId) ?: domain.title,
            author = domain.authorName,
            mediaType = if (episodeId != null) MediaType.PODCAST.name else domain.mediaType.name,
            durationSec = durationSec,
            estimatedBytes = estimatedBytes,
        )
    }

    /**
     * Refuses a download that does not fit under the cap.
     *
     * Checked at the tap, and again when the item's turn in the queue comes: the bytes of
     * the items before it were not on disk yet at the tap.
     */
    private suspend fun checkCap(estimatedBytes: Long, capBytes: Long) {
        // Pending-delete bytes are not charged: those files are on their way out, and a
        // download waiting on the same space a delete just freed must not be refused for
        // bytes that are, in effect, already gone.
        val usedBytes = StorageCap.chargeableBytes(downloadCache.bytesUsed(), downloadDao.pendingDeleteBytes())
        if (usedBytes + estimatedBytes > capBytes) {
            throw DownloadRefusedException(DownloadRefusal.OverStorageCap(usedBytes, capBytes, estimatedBytes))
        }
    }

    /**
     * Puts a tap that could not reach the server into the queue.
     *
     * The title and the author come from the library mirror, so the queue can name the item
     * before the server answers. The manifest, the size and the refusals come later, when
     * the queue resolves the row.
     */
    private suspend fun queueWithoutManifest(account: ActiveAccount, itemId: String, episodeId: String?) {
        val episodeKey = episodeKeyOf(episodeId)
        val existing = downloadDao.get(account.serverId, account.userId, itemId, episodeKey)
        // A row in the queue already is in the queue. A second tap must not reset it. A
        // failed row is the exception: the tap is its retry.
        if (existing != null && existing.isInQueue() && existing.state != DownloadState.FAILED) return
        val item = runCatching { itemDao.byId(account.serverId, account.userId, itemId) }.getOrNull()
        val episode = episodeId?.let { runCatching { episodeDao.byId(account.serverId, account.userId, it) }.getOrNull() }
        downloadDao.upsert(
            DownloadEntity(
                serverId = account.serverId,
                userId = account.userId,
                libraryItemId = itemId,
                episodeKey = episodeKey,
                title = episode?.title?.takeIf { it.isNotBlank() } ?: item?.title ?: "",
                author = item?.authorName,
                mediaType = if (episodeId != null) MediaType.PODCAST.name else MediaType.BOOK.name,
                state = DownloadState.WAITING,
                tracksJson = "",
                durationSec = episode?.durationSec ?: item?.durationSec ?: 0.0,
                bytesTotal = 0,
                bytesDownloaded = 0,
                percent = 0f,
                requestedAtMs = clock.nowMs(),
                completedAtMs = 0,
                error = null,
                queuePosition = existing?.takeIf { it.state == DownloadState.FAILED }?.queuePosition
                    ?: downloadDao.nextQueuePosition(),
            ),
        )
        DownloadScheduler.resumeQueue(context)
    }

    /**
     * Gives Media3 the next item of the queue, when Media3 holds no unfinished item.
     *
     * A row that was queued with no network first gets its manifest from the server. A row
     * that the server refuses, or that does not fit under the cap now, fails with the
     * refusal in its row, because no screen waits for the answer; the pump then goes on to
     * the next row. If the server cannot be reached, the pump stops and asks
     * [DownloadScheduler.resumeQueue] to run it again when the network comes back.
     *
     * Safe to call at any time and from anywhere: it reads the whole queue each time.
     */
    suspend fun pumpQueue(): PumpResult = pumpLock.withLock {
        forgetSettledOnce()
        var result: PumpResult? = null
        while (result == null) {
            val active = authRepository.account()
            val canAsk = active != null && authRepository.lapsedAccount() == null
            val step = DownloadQueue.nextStep(downloadDao.queue()) { row ->
                active != null && canAsk && row.serverId == active.serverId && row.userId == active.userId
            }
            when (step) {
                DownloadQueue.Step.Idle -> result = PumpResult.DONE
                is DownloadQueue.Step.Resolve -> {
                    // The step is Resolve only for a row of the active account.
                    if (active == null) {
                        result = PumpResult.DONE
                    } else if (!resolve(active, step.row)) {
                        DownloadScheduler.resumeQueue(context)
                        result = PumpResult.WAITING_FOR_NETWORK
                    }
                }
                is DownloadQueue.Step.Start -> {
                    // Loop once more: a row that failed the cap check goes on to the next one,
                    // and a row that started makes the next step Idle. A row that Android did
                    // not let start ends the pass, and the queue job tries again later.
                    if (!start(step.row)) {
                        DownloadScheduler.resumeQueue(context)
                        result = PumpResult.WAITING_FOR_NETWORK
                    }
                }
            }
        }
        result
    }

    /**
     * Asks the server for the manifest of a row that was queued with no network.
     *
     * Returns false only if the server could not be reached. A refusal fails the row, with
     * its reason, and returns true so that the pump goes on.
     */
    private suspend fun resolve(account: ActiveAccount, row: DownloadEntity): Boolean {
        val episodeId = row.episodeKey.ifEmpty { null }
        val prepared = try {
            prepare(account, client.item(row.libraryItemId, expanded = true), row.libraryItemId, episodeId)
        } catch (failure: Exception) {
            if (DownloadQueue.isWaitForNetwork(failure) || DownloadQueue.isSessionEnded(failure)) return false
            fail(row, failure.message ?: "The server did not send this item.")
            return true
        }
        // The row can have been cancelled while the server answered.
        val current = downloadDao.get(row.serverId, row.userId, row.libraryItemId, row.episodeKey)
        if (current?.state != DownloadState.WAITING || current.hasManifest) return true
        downloadDao.attachManifest(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            tracksJson = AbsJson.encodeToString(DownloadManifest.serializer(), prepared.manifest),
            title = prepared.title,
            author = prepared.author,
            mediaType = prepared.mediaType,
            durationSec = prepared.durationSec,
            bytesTotal = prepared.estimatedBytes,
        )
        runCatching { coverStore.fetch(row.libraryItemId) }
        return true
    }

    /**
     * Hands the files of one waiting row to Media3, after a last check of the cap.
     *
     * Returns false only if the download service could not be started. Then the row goes
     * back to waiting, because a row marked queued with no file in Media3 would hold the
     * queue for ever.
     */
    private suspend fun start(row: DownloadEntity): Boolean {
        // Re-read, as the delete sweep does: a cancel can land between the query and here.
        val current = downloadDao.get(row.serverId, row.userId, row.libraryItemId, row.episodeKey) ?: return true
        if (current.state != DownloadState.WAITING) return true
        val manifest = runCatching {
            AbsJson.decodeFromString(DownloadManifest.serializer(), current.tracksJson)
        }.getOrNull()
        if (manifest == null || manifest.tracks.isEmpty()) {
            fail(current, DownloadRefusedException(DownloadRefusal.NoAudioFiles).message.orEmpty())
            return true
        }
        val settings = downloadPrefs.current()
        // The bytes that this row already holds, after a pause, are on disk and counted.
        val stillNeeded = (current.bytesTotal - current.bytesDownloaded).coerceAtLeast(0)
        try {
            checkCap(stillNeeded, settings.storageCapBytes)
        } catch (refused: DownloadRefusedException) {
            fail(current, refused.message.orEmpty())
            return true
        }

        downloadDao.updateState(
            serverId = current.serverId,
            userId = current.userId,
            itemId = current.libraryItemId,
            episodeKey = current.episodeKey,
            state = DownloadState.QUEUED,
            bytesDownloaded = current.bytesDownloaded,
            bytesTotal = current.bytesTotal,
            percent = current.percent,
            completedAtMs = 0,
            error = null,
        )
        val sent = runCatching {
            // Before the files go to Media3: the item before this one can have had "Download
            // now", and this one must not use mobile data because of it.
            engine.applyRules()
            manifest.tracks.forEach { track ->
                // With no stop reason, which also clears the one that a pause or a cancel set,
                // so that a file stopped part way continues from its bytes.
                val request = DownloadRequest.Builder(track.cacheKey, android.net.Uri.parse(track.url))
                    .setCustomCacheKey(track.cacheKey)
                    .setMimeType(track.mimeType)
                    .build()
                val none = androidx.media3.exoplayer.offline.Download.STOP_REASON_NONE
                try {
                    DownloadService.sendAddDownload(context, LuguDownloadService::class.java, request, none, false)
                } catch (refused: IllegalStateException) {
                    // Android refuses a plain service start while the app is in the background,
                    // which is where the queue job runs. A foreground start is the way in then.
                    DownloadService.sendAddDownload(context, LuguDownloadService::class.java, request, none, true)
                }
            }
        }.isSuccess
        if (!sent) {
            downloadDao.updateState(
                serverId = current.serverId,
                userId = current.userId,
                itemId = current.libraryItemId,
                episodeKey = current.episodeKey,
                state = DownloadState.WAITING,
                bytesDownloaded = current.bytesDownloaded,
                bytesTotal = current.bytesTotal,
                percent = current.percent,
                completedAtMs = 0,
                error = null,
            )
        }
        return sent
    }

    private suspend fun fail(row: DownloadEntity, message: String) {
        downloadDao.updateState(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            state = DownloadState.FAILED,
            bytesDownloaded = row.bytesDownloaded,
            bytesTotal = row.bytesTotal,
            percent = row.percent,
            completedAtMs = row.completedAtMs,
            error = message,
        )
    }

    /** Stops the files of a row that Media3 holds. The bytes stay, so the row can continue. */
    private fun stopFiles(row: DownloadEntity) {
        val manifest = runCatching {
            AbsJson.decodeFromString(DownloadManifest.serializer(), row.tracksJson)
        }.getOrNull() ?: return
        manifest.tracks.forEach { track ->
            runCatching {
                DownloadService.sendSetStopReason(
                    context,
                    LuguDownloadService::class.java,
                    track.cacheKey,
                    DownloadEngine.STOP_REASON_PAUSED,
                    /* foreground = */ false,
                )
            }
        }
    }

    /**
     * Pauses one item of the queue. Its bytes stay on disk, and the next item starts.
     *
     * Returns false if the row was not in a state that can pause.
     */
    suspend fun pause(account: ActiveAccount, itemId: String, episodeId: String?): Boolean {
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId)) ?: return false
        if (!DownloadQueue.canPause(row.state)) return false
        // The row first, then the stop: the stop comes back as a file event, and the engine
        // leaves a paused row alone.
        downloadDao.updateState(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            state = DownloadState.PAUSED,
            bytesDownloaded = row.bytesDownloaded,
            bytesTotal = row.bytesTotal,
            percent = row.percent,
            completedAtMs = row.completedAtMs,
            error = null,
        )
        if (row.state != DownloadState.WAITING) stopFiles(row)
        pumpLater()
        return true
    }

    /**
     * Puts a paused item back into the queue, in its old place.
     *
     * It does not jump ahead of the item that downloads now. It starts when its turn comes,
     * from the bytes that it already has.
     */
    suspend fun resume(account: ActiveAccount, itemId: String, episodeId: String?) {
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId)) ?: return
        if (row.state != DownloadState.PAUSED) return
        downloadDao.updateState(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            state = DownloadState.WAITING,
            bytesDownloaded = row.bytesDownloaded,
            bytesTotal = row.bytesTotal,
            percent = row.percent,
            completedAtMs = row.completedAtMs,
            error = null,
        )
        if (!row.hasManifest) DownloadScheduler.resumeQueue(context)
        pumpLater()
    }

    /**
     * Moves one item of [account]'s queue from [from] to [to].
     *
     * The indices count only the rows that wait their turn (waiting, paused and failed), in
     * the order [observeQueue] gives them. The rows that Media3 holds already run, and a move
     * does not stop them.
     */
    suspend fun moveInQueue(account: ActiveAccount, from: Int, to: Int) {
        val movable = downloadDao.queue().filter {
            it.serverId == account.serverId && it.userId == account.userId && !it.isHeldByMedia3()
        }
        val changed = DownloadQueue.reorder(movable, from, to)
        if (changed.isNotEmpty()) downloadDao.setQueuePositions(changed)
    }

    /**
     * Cancels an item of the queue, and keeps what Undo needs.
     *
     * The row is only marked pending-delete, as [deferDelete] marks a completed one: it
     * leaves every screen at once, and its files, partial or none, stay on disk until
     * [finalizeDeferred]. A row that Media3 held is stopped first, so it does not go on
     * downloading during the undo window, and the next item starts. Returns the row as it
     * stood, for [restoreDeferred], or null if there was no row in the queue.
     */
    suspend fun deferCancel(account: ActiveAccount, itemId: String, episodeId: String?): DownloadEntity? {
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKeyOf(episodeId)) ?: return null
        if (row.state == DownloadState.COMPLETED || row.state == DownloadState.PENDING_DELETE) return null
        downloadDao.updateState(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            state = DownloadState.PENDING_DELETE,
            bytesDownloaded = row.bytesDownloaded,
            bytesTotal = row.bytesTotal,
            percent = row.percent,
            completedAtMs = row.completedAtMs,
            error = row.error,
        )
        settleInQueue(row)
        if (row.isHeldByMedia3()) stopFiles(row)
        pumpLater()
        return row
    }

    /**
     * Removes the bytes and the row at once, with no way back. Progress is untouched —
     * deleting a file is not forgetting a book.
     *
     * Screens that offer no undo of their own call this directly, which is correct: a
     * download still running has no finished file to defer in the first place, so
     * cancelling one goes through here too, immediately. A completed download's own
     * delete control instead goes through [deferDelete], and this is only reached for it
     * once [finalizeDeferred] decides the undo window has closed with no undo taken.
     */
    suspend fun remove(account: ActiveAccount, itemId: String, episodeId: String?) {
        val episodeKey = episodeKeyOf(episodeId)
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKey) ?: return
        settleInQueue(row)
        removeRow(row)
        // A cancelled item makes room for the next one.
        pumpLater()
    }

    /**
     * Marks a completed download pending-delete, in place of removing it.
     *
     * Nothing leaves disk here — the row keeps its bytes and its manifest, only its
     * `state` changes. That is what lets [restoreDeferred] put it back exactly and at
     * once if the undo window is used, and it is why the item stops appearing as
     * downloaded on every screen the instant this returns: [observeAll] and
     * [observeForItem] both exclude a pending-delete row.
     *
     * Returns the row as it stood before the mark, which is the caller's only copy of it
     * — the one thing [restoreDeferred] needs. Returns null when there was nothing
     * complete to defer, which the caller should not see: an active download has no
     * pending-delete state to enter and cancels through [remove] instead.
     */
    suspend fun deferDelete(account: ActiveAccount, itemId: String, episodeId: String?): DownloadEntity? {
        val episodeKey = episodeKeyOf(episodeId)
        val row = downloadDao.get(account.serverId, account.userId, itemId, episodeKey) ?: return null
        if (row.state != DownloadState.COMPLETED) return null
        downloadDao.updateState(
            serverId = account.serverId,
            userId = account.userId,
            itemId = itemId,
            episodeKey = episodeKey,
            state = DownloadState.PENDING_DELETE,
            bytesDownloaded = row.bytesDownloaded,
            bytesTotal = row.bytesTotal,
            percent = row.percent,
            completedAtMs = row.completedAtMs,
            error = null,
        )
        settleInQueue(row)
        return row
    }

    /**
     * Tells the queue rule that the listener has decided about this download.
     *
     * Every removal by hand comes through here, from any screen. Without it, an item that
     * was downloaded and removed before the rule's first pass, for example away from Wi-Fi,
     * came back when that pass ran. Only for an entry that is queued now: a mark on anything
     * else would stop its download when somebody queues it later.
     */
    private suspend fun settleInQueue(row: DownloadEntity) {
        if (!downloadPrefs.current().autoDownloadQueue) return
        if (queueDao.count(row.serverId, row.userId, row.libraryItemId, row.episodeKey) == 0) return
        val key = SettledQueueKey.of(row.serverId, row.userId, row.libraryItemId, row.episodeKey)
        downloadPrefs.updateSettledQueueKeys { it + key }
    }

    /**
     * Undoes [deferDelete]: puts [snapshot] back exactly, because nothing about it was
     * ever touched but its `state`.
     *
     * Guarded against the row having moved on: if it is no longer pending-delete — a
     * fresh download landed on the same item and episode while the undo was on offer,
     * or the window already closed and [finalizeDeferred] beat this call to it — this
     * does nothing, rather than resurrecting a row a newer one has replaced.
     */
    suspend fun restoreDeferred(account: ActiveAccount, snapshot: DownloadEntity) {
        val current = downloadDao.get(account.serverId, account.userId, snapshot.libraryItemId, snapshot.episodeKey)
        if (current?.state != DownloadState.PENDING_DELETE) return
        // A cancelled row that Media3 held was stopped, so it goes back as waiting, in its
        // old place, and the pump gives it to Media3 again. A completed row is put back as
        // it was. See [DownloadQueue.restoredState].
        val restored = snapshot.copy(state = DownloadQueue.restoredState(snapshot.state))
        downloadDao.upsert(restored)
        if (restored.state == DownloadState.WAITING) {
            if (!restored.hasManifest) DownloadScheduler.resumeQueue(context)
            pumpLater()
        }
    }

    /**
     * Finishes what [deferDelete] deferred, once the undo window has closed with no undo.
     *
     * Guarded the same way [restoreDeferred] is, and for the same reason: only a row
     * still pending-delete is this call's to remove. A row a fresh download has since
     * reused belongs to that download, not to the one this window was offering to undo.
     */
    suspend fun finalizeDeferred(account: ActiveAccount, snapshot: DownloadEntity) {
        val current = downloadDao.get(account.serverId, account.userId, snapshot.libraryItemId, snapshot.episodeKey)
        if (current?.state != DownloadState.PENDING_DELETE) return
        removeRow(current)
    }

    /**
     * [finalizeDeferred] for a screen that is going away with its undo still on offer.
     *
     * The undo dies with the screen, so the delete is due now. People remove downloads to
     * free space and then leave, and waiting for the next cold start would keep the files.
     */
    fun finalizeDeferredLater(account: ActiveAccount, snapshots: List<DownloadEntity>) {
        if (snapshots.isEmpty()) return
        lateScope.launch {
            snapshots.forEach { runCatching { finalizeDeferred(account, it) } }
        }
    }

    /**
     * Finalises every pending-delete row still on the device, and returns how many.
     *
     * Meant for startup, not for the undo path -- [finalizeDeferred] is what a live undo
     * window uses. A row still pending-delete when the app starts has already lost its undo
     * by definition: the snackbar that offered it cannot have survived the process dying or
     * the screen that held it being left, so nothing here can still be waiting on a tap.
     *
     * Left stranded, such a row would stay invisible in three places at once -- excluded
     * from [observeAll] and [observeForItem] so no screen offers it back, excluded from the
     * engine's `unfinished` so the download engine never revisits it, and subtracted from
     * the storage readout so its bytes read as free when they are still on disk. This is the
     * one pass that actually removes them.
     *
     * Takes no [ActiveAccount]: a stranded row can belong to any account on the device, and
     * [removeRow] needs nothing from one that the row itself does not already carry.
     */
    suspend fun sweepPendingDeletes(): Int {
        var swept = 0
        for (row in downloadDao.pendingDelete()) {
            // Re-read before the delete, and guard exactly as restoreDeferred and
            // finalizeDeferred do. The query above is a snapshot, and a fresh download can
            // claim the same key between that snapshot and this iteration -- a cold start
            // is precisely when a listener reopens an item and taps download again. Without
            // this check the sweep matches by key and removes a row that belongs to the new
            // download, and cancels the Media3 requests it just issued.
            val current = downloadDao.get(row.serverId, row.userId, row.libraryItemId, row.episodeKey)
            if (current?.state != DownloadState.PENDING_DELETE) continue
            removeRow(current)
            swept += 1
        }
        return swept
    }

    /**
     * Removes every download of one account, bytes and rows together.
     *
     * For signing out of an account while another stays signed in. It goes through the
     * same [removeRow] as a single delete, so the engine's bytes, the row and the cover
     * all go the way they always do — a purge that used its own deletion path would be a
     * second thing to keep correct.
     *
     * No undo, and no deferral. The undo window exists so a mistaken tap on one book can
     * be taken back; a sign-out is confirmed before it starts, and holding bytes for an
     * account that no longer exists on the device would leave them unreachable and
     * uncountable against the storage cap.
     *
     * Returns how many rows went, so the screen can say what it reclaimed.
     */
    suspend fun removeAllFor(serverId: String, userId: String): Int {
        val rows = downloadDao.allForAccount(serverId, userId)
        rows.forEach { removeRow(it) }
        downloadPrefs.clearNewEpisodeRules(serverId, userId)
        return rows.size
    }

    /** The actual deletion: the engine's bytes for every track, then the row, then the cover. */
    private suspend fun removeRow(row: DownloadEntity) {
        val manifest = runCatching {
            AbsJson.decodeFromString(DownloadManifest.serializer(), row.tracksJson)
        }.getOrNull()
        manifest?.tracks?.forEach { track ->
            runCatching {
                DownloadService.sendRemoveDownload(
                    context,
                    LuguDownloadService::class.java,
                    track.cacheKey,
                    /* foreground = */ false,
                )
            }
        }
        downloadDao.delete(row.serverId, row.userId, row.libraryItemId, row.episodeKey)
        if (downloadDao.countForItem(row.libraryItemId) == 0) coverStore.remove(row.libraryItemId)
    }

    /**
     * Reclaims downloads for books finished long enough ago.
     *
     * Opt-in and off by default: an app that deletes something the user did not ask it
     * to delete has to be very sure, and "finished" is a flag the server can set from
     * another device.
     */
    suspend fun sweepFinished(account: ActiveAccount): Int {
        val days = downloadPrefs.current().autoDeleteFinishedAfterDays
        if (days <= 0) return 0

        val cutoff = clock.nowMs() - days * MILLIS_PER_DAY
        var removed = 0
        for (row in downloadDao.completed(account.serverId, account.userId)) {
            val progress = progressDao.get(
                account.serverId,
                account.userId,
                row.libraryItemId,
                row.episodeKey,
            ) ?: continue
            if (!progress.isFinished || progress.lastUpdateMs > cutoff) continue
            // Not [remove], which is for a removal by hand.
            removeRow(row)
            removed += 1
        }
        if (removed > 0) pumpLater()
        return removed
    }

    /**
     * Drops cover files whose downloads are gone, and returns how many.
     *
     * Run at startup rather than at every deletion, because the deletions worth catching are
     * the ones that do not go through [remove] at all — a sign-out, or anything cascading from
     * the server row. Costs a directory listing and one query.
     */
    suspend fun sweepCovers(): Int = coverStore.retainOnly(downloadDao.itemsWithDownloads().toSet())

    /**
     * Size to charge against the cap: the files about to be fetched, and only those.
     *
     * This used to prefer the item's own `media.size`, which is a different number than
     * it looks. On a podcast it is the entire feed — one 56 MB episode of an 18 GB show
     * was charged the whole 18 GB, so an empty 8 GB cap refused the first episode
     * anyone tapped. On a book it also counts the ebook and any file flagged `exclude`,
     * neither of which is downloaded. The manifest already knows what is coming down;
     * asking it is both correct and narrower.
     *
     * Per track, the fallback ladder runs size → bitrate (both resolved when the
     * manifest was built) → duration at a typical spoken-word bitrate.
     */
    private fun estimateBytes(manifest: DownloadManifest, durationSec: Double): Long {
        val total = manifest.tracks.sumOf { track ->
            track.sizeBytes?.takeIf { it > 0 }
                ?: (track.durationSec * ASSUMED_BYTES_PER_SECOND).toLong()
        }
        if (total > 0) return total
        return (durationSec * ASSUMED_BYTES_PER_SECOND).toLong().coerceAtLeast(1)
    }

    private fun titleFor(dto: io.github.lightheaded.lugu.core.api.LibraryItemDto, episodeId: String?): String? {
        if (episodeId == null) return null
        return dto.media?.episodes.orEmpty().firstOrNull { it.id == episodeId }?.title
    }

    private fun DownloadEntity.toStatus() = DownloadStatus(
        libraryItemId = libraryItemId,
        episodeId = episodeKey.ifEmpty { null },
        title = title,
        author = author,
        state = state,
        percent = percent,
        bytesDownloaded = bytesDownloaded,
        bytesTotal = bytesTotal,
        error = error,
        hasManifest = hasManifest,
        queuePosition = queuePosition,
        durationSec = durationSec,
    )

    private fun DownloadEntity.isHeldByMedia3() =
        state == DownloadState.QUEUED || state == DownloadState.DOWNLOADING

    /** Waiting, paused, held by Media3 or failed: not complete and not on its way out. */
    private fun DownloadEntity.isInQueue() =
        state != DownloadState.COMPLETED && state != DownloadState.PENDING_DELETE

    private companion object {
        /** ~64 kbps, the usual ballpark for a spoken-word m4b. */
        const val ASSUMED_BYTES_PER_SECOND = 8_000

        const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
    }
}
