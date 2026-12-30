package io.github.lightheaded.lugu.core.download

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.lightheaded.lugu.core.api.AbsJson
import io.github.lightheaded.lugu.core.db.DownloadDao
import io.github.lightheaded.lugu.core.db.DownloadEntity
import io.github.lightheaded.lugu.core.db.DownloadState
import io.github.lightheaded.lugu.core.sync.Clock
import io.github.lightheaded.lugu.core.sync.DownloadPrefs
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the Media3 [DownloadManager] and keeps Room's view of it honest.
 *
 * Media3 tracks downloads one file at a time; a listener thinks in books. This class is
 * the translation: each file's progress is folded back into the item row that a screen
 * can render, and that row carries the manifest, so an item stays playable offline even
 * after this process has died and the download index is all that survived.
 */
@OptIn(UnstableApi::class)
@Singleton
class DownloadEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadCache: DownloadCache,
    private val downloadDao: DownloadDao,
    private val downloadPrefs: DownloadPrefs,
    private val clock: Clock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Serialises recomputation so two file events for one book cannot interleave. */
    private val refreshLock = Mutex()

    /** Serialises [applyRules]. */
    private val rulesLock = Mutex()

    private val waitState = MutableStateFlow(DownloadWait())

    /** What the network and power rules wait for now, whether or not something is queued. */
    val wait: StateFlow<DownloadWait> = waitState

    /** Runs only while something is downloading; see [startTicking]. */
    private var tickerJob: Job? = null

    private val fileEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Fires after a file event has been folded into its row.
     *
     * The download queue listens: a row that has completed, failed or been stopped makes
     * room for the next one. The engine does not start the next one itself, because the
     * queue needs the server for a row that waits with no manifest, and the engine has no
     * client. One buffered value is enough, since a listener reads the whole queue each time.
     */
    val settled: SharedFlow<Unit> = fileEvents

    private val downloadManagerLazy = lazy {
        DownloadManager(
            context,
            downloadCache.databaseProvider,
            downloadCache.cache,
            downloadCache.httpDataSourceFactory(),
            Executors.newFixedThreadPool(MAX_PARALLEL_DOWNLOADS),
        ).apply {
            maxParallelDownloads = MAX_PARALLEL_DOWNLOADS
            addListener(ProgressListener())
        }
    }

    val downloadManager: DownloadManager by downloadManagerLazy

    init {
        // Requirements follow settings live, so turning Wi-Fi-only on mid-download pauses
        // what is running rather than waiting until the next download to take effect.
        scope.launch {
            combine(downloadPrefs.settings, downloadPrefs.onceKeys, ::Pair).collect {
                // Only if something has already needed the manager: constructing it here
                // would open the download database on every cold start, for everyone,
                // including people who have never downloaded anything.
                if (downloadManagerLazy.isInitialized()) {
                    applyRules()
                }
            }
        }
    }

    /**
     * Applies the network and power rules to what Media3 holds now; safe to call at any time.
     *
     * Reads everything inside the lock, so that two callers cannot leave the older rules in
     * place. See [DownloadOnce] for the items that may pass the rules one time.
     */
    suspend fun applyRules() = rulesLock.withLock {
        val rules = DownloadOnce.effective(downloadPrefs.current(), downloadDao.queue(), downloadPrefs.onceKeys.first())
        var flags = if (rules.wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK
        if (rules.requiresCharging) flags = flags or Requirements.DEVICE_CHARGING
        downloadManager.requirements = Requirements(flags)
        // The listener reports each later change. It says nothing if the rules are the ones
        // that Media3 had already, so the first answer is read here.
        waitState.value = DownloadWait.of(downloadManager.notMetRequirements)
    }

    /**
     * Rebuilds every unfinished row from the download index.
     *
     * Called at startup because downloads outlive the app: a book can finish while the
     * process is dead, and without this the UI would still show it at 40% forever.
     */
    suspend fun reconcile() {
        applyRules()
        downloadDao.unfinished().forEach { refresh(it) }
        startTicking()
    }

    private inner class ProgressListener : DownloadManager.Listener {
        override fun onRequirementsStateChanged(
            downloadManager: DownloadManager,
            requirements: Requirements,
            notMetRequirements: Int,
        ) {
            waitState.value = DownloadWait.of(notMetRequirements)
        }

        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?,
        ) {
            onFileEvent(download.request.id, finalException?.message)
        }

        override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
            onFileEvent(download.request.id, null)
        }
    }

    private fun onFileEvent(fileId: String, error: String?) {
        val (itemId, episodeKey, _) = DownloadKeys.parse(fileId) ?: return
        scope.launch {
            refreshLock.withLock {
                enforceStorageCap()
                downloadDao.findAny(itemId, episodeKey)?.let { refresh(it, error) }
            }
            fileEvents.tryEmit(Unit)
        }
        startTicking()
    }

    /**
     * Polls while bytes are actually moving, because nothing else will.
     *
     * [DownloadManager.Listener] fires when a download changes *state* — queued,
     * downloading, completed — and never once in between, so a row written at "queued"
     * stayed at 0% until the file finished. The notification looked fine throughout,
     * because [DownloadService] polls on its own timer, and the app looked frozen next
     * to it: a 629 MB book with a visible bar in the shade and nothing moving in the
     * screen that started it.
     *
     * The tick stops as soon as no file is downloading, so a download parked waiting for
     * Wi-Fi costs nothing; the state change that resumes it starts the tick again.
     */
    private fun startTicking() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (downloadManager.currentDownloads.any { it.state == Download.STATE_DOWNLOADING }) {
                delay(PROGRESS_TICK_MS)
                refreshLock.withLock {
                    // Before the fold rather than after: the sweep that notices the cap has
                    // been reached is the same sweep that writes the rows, so a stop decided
                    // here lands in the same pass rather than a second later.
                    enforceStorageCap()
                    downloadDao.unfinished().forEach { refresh(it) }
                }
            }
        }
    }

    /**
     * Stops everything in flight once the bytes on disk reach the storage cap.
     *
     * The reasoning — why in flight and not only before, when exactly it fires, and why the
     * partial bytes are kept rather than reclaimed — is in [StorageCap], which is also where
     * the words the listener reads are written. This is only the part that has a database and
     * a download service to act on.
     *
     * The row is written before the stop is sent. Stopping produces a state change, which
     * comes back through [ProgressListener] and refreshes the row again — and that refresh
     * carries `error = null`, keeping whatever the row already held. Written the other way
     * round, the explanation would be overwritten by the event it caused.
     */
    private suspend fun enforceStorageCap() {
        val inFlight = downloadDao.unfinished().filter {
            it.state == DownloadState.DOWNLOADING || it.state == DownloadState.QUEUED
        }
        val capBytes = downloadPrefs.current().storageCapBytes
        val bytesOnDisk = downloadCache.bytesUsed()
        val action = StorageCap.actionFor(
            bytesOnDisk = bytesOnDisk,
            capBytes = capBytes,
            anythingInFlight = inFlight.isNotEmpty(),
        )
        if (action == CapAction.CARRY_ON) return

        val message = StorageCap.stoppedMessage(bytesOnDisk, capBytes)
        inFlight.forEach { row ->
            downloadDao.updateFold(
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

        // A null id stops every download, which is what a cap that applies to the whole
        // phone means: stopping only the item whose bytes happened to cross the line would
        // leave the others racing each other past it.
        runCatching {
            DownloadService.sendSetStopReason(
                context,
                LuguDownloadService::class.java,
                /* id = */ null,
                STOP_REASON_OVER_CAP,
                /* foreground = */ false,
            )
        }
    }

    /** Folds every file of one item into the single row the UI reads. */
    private suspend fun refresh(row: DownloadEntity, error: String? = null) {
        // The queue owns these rows, not Media3. A waiting row has no file in the index, and
        // the files of a paused row read as stopped: a fold would call either one a failure.
        if (row.state in QUEUE_ONLY_STATES) return
        val manifest = runCatching {
            AbsJson.decodeFromString(DownloadManifest.serializer(), row.tracksJson)
        }.getOrNull() ?: return

        // Media3's own Download objects stop at this line; everything past it works on
        // plain values, so the fold can be exercised without a DownloadManager.
        val index = downloadManager.downloadIndex
        val files = manifest.tracks.map { track ->
            val download = runCatching { index.getDownload(track.cacheKey) }.getOrNull()
            track to download?.let {
                FileProgress(
                    state = it.state,
                    bytesDownloaded = it.bytesDownloaded,
                    contentLength = it.contentLength,
                    percentDownloaded = it.percentDownloaded,
                )
            }
        }

        val folded = DownloadAggregation.fold(files, row.bytesTotal)

        downloadDao.updateFold(
            serverId = row.serverId,
            userId = row.userId,
            itemId = row.libraryItemId,
            episodeKey = row.episodeKey,
            state = folded.state,
            bytesDownloaded = folded.bytesDownloaded,
            bytesTotal = folded.bytesTotal,
            percent = folded.percent,
            completedAtMs = if (folded.state == DownloadState.COMPLETED) clock.nowMs() else row.completedAtMs,
            error = if (folded.state == DownloadState.FAILED) error ?: row.error else null,
        )
    }

    internal companion object {
        /** See [refresh]. Also the pending-delete rows, whose files must not be touched. */
        private val QUEUE_ONLY_STATES = setOf(DownloadState.WAITING, DownloadState.PAUSED, DownloadState.PENDING_DELETE)

        /**
         * The stop reason of a file that the listener paused, or whose item was cancelled
         * and can still be undone. Not [STOP_REASON_OVER_CAP]: the fold reads that one as
         * the storage cap, and the row of a paused file never reaches the fold.
         */
        const val STOP_REASON_PAUSED = 2

        /**
         * Three at a time. Higher numbers do not finish a book sooner on a phone
         * connection and do make the progress bar jump around between files.
         */
        private const val MAX_PARALLEL_DOWNLOADS = 3

        /** Matches the download notification's own update interval; a bar that moves once a second reads as alive. */
        private const val PROGRESS_TICK_MS = 1_000L

        /**
         * The only stop reason lugu ever sets, which is what lets [DownloadAggregation] read
         * a stopped file as "ran into the storage cap" with no ambiguity. Any value but zero
         * would do; a recognisable one makes a dump of the download index legible.
         */
        private const val STOP_REASON_OVER_CAP = 1
    }
}
