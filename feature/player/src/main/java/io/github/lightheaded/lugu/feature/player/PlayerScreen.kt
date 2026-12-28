package io.github.lightheaded.lugu.feature.player

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.github.lightheaded.lugu.core.model.Bookmark
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.core.model.SleepTimerState
import io.github.lightheaded.lugu.core.model.formatClock
import io.github.lightheaded.lugu.core.model.formatLength
import io.github.lightheaded.lugu.core.model.formatSpeedNumber
import io.github.lightheaded.lugu.core.sync.PlayerSettings
import io.github.lightheaded.lugu.core.sync.SpeedSettings
import io.github.lightheaded.lugu.core.sync.TimeLabel
import io.github.lightheaded.lugu.core.sync.TransportButton
import io.github.lightheaded.lugu.core.ui.Status
import io.github.lightheaded.lugu.core.ui.StatusStrip
import io.github.lightheaded.lugu.playback.PlayerUiState
import io.github.lightheaded.lugu.playback.ScanJump
import io.github.lightheaded.lugu.playback.ScanSpeed
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    onBack: () -> Unit,
    onOpenLink: (PlayerLink) -> Unit = {},
    onOpenQueue: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    val starting by viewModel.starting.collectAsStateWithLifecycle()
    val startingDetails by viewModel.startingDetails.collectAsStateWithLifecycle()
    // The item that was asked for, not the one the player still holds while it loads.
    val narrator by viewModel.narrator.collectAsStateWithLifecycle()
    val header = playerHeader(nowPlaying, starting, startingDetails, narrator)
    val series by viewModel.seriesLine.collectAsStateWithLifecycle()
    val details by viewModel.details.collectAsStateWithLifecycle()
    val savedPage by viewModel.playerPage.collectAsStateWithLifecycle()
    val rewindNotice by viewModel.rewindNotice.collectAsStateWithLifecycle()
    val continuation by viewModel.continuation.collectAsStateWithLifecycle()
    val sleep by viewModel.sleepTimer.collectAsStateWithLifecycle()
    var showSleepSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    val history by viewModel.positionHistory.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by viewModel.settings.collectAsStateWithLifecycle(initialValue = PlayerSettings())
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showChapterSheet by remember { mutableStateOf(false) }
    var showBookmarkSheet by remember { mutableStateOf(false) }
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val canBookmark by viewModel.canBookmark.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // The transcoding notice does not take itself away. Its dismissal lives outside this
    // screen (see TranscodingNoticeDismissals), so it stays put away on the next visit.
    val transcodingNoticeGone by viewModel.transcodingNoticeGone.collectAsStateWithLifecycle()

    /*
     * The rewind notice is an overlay and never inline content, so announcing a
     * correction never reflows the screen. An inline banner made the cover art and the
     * whole transport shift down as it appeared and back up as it went — which is a
     * worse interruption than the thing being announced. The playback error and the
     * transcoding notice were the two that had stayed inline; they are overlays now too,
     * drawn by the strip at the top rather than as snackbars, because neither of them is
     * a passing event with an action attached. See [StatusStrip] for the whole rule.
     *
     * `Indefinite` plus an explicit timeout rather than a `SnackbarDuration`: the
     * built-in durations are four and ten seconds and neither is configurable, and a
     * notice carrying an Undo has to stay up long enough to read a timestamp and decide.
     * Cancelling the coroutine is what dismisses the snackbar.
     *
     * The trim-skip and large-seek undo used to be shown here too, from
     * `viewModel.pendingJump`. It is now shown once, by the shell's own snackbar host in
     * `MainActivity.kt`, so it reaches the mini player and every other screen and not
     * only this one. Showing it here as well would put two copies of the same notice on
     * screen at once while the full player is open.
     */
    val noticeMillis = settings.noticeSeconds.coerceAtLeast(1) * 1000L

    LaunchedEffect(rewindNotice, noticeMillis) {
        rewindNotice?.let {
            withTimeoutOrNull(noticeMillis) {
                snackbarHostState.showSnackbar(
                    message = it,
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            viewModel.dismissRewindNotice()
        }
    }

    /*
     * Something the listener did not choose is now loaded, and it says so.
     *
     * A cued suggestion carries a Play button, because a book waiting silently with no
     * explanation is indistinguishable from playback having stopped for a reason nobody
     * can see. One that started on its own carries only its reason — the transport
     * already offers the way to stop it.
     */
    LaunchedEffect(continuation, noticeMillis) {
        val notice = continuation ?: return@LaunchedEffect
        val text = when {
            notice.cued -> notice.reason?.let { "$it — ready to play" } ?: "Ready to play"
            else -> notice.reason ?: return@LaunchedEffect
        }
        val result = withTimeoutOrNull(noticeMillis) {
            snackbarHostState.showSnackbar(
                message = text,
                actionLabel = if (notice.cued) "Play" else null,
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        }
        if (result == SnackbarResult.ActionPerformed) viewModel.togglePlayPause()
        viewModel.dismissContinuationNotice()
    }

    var scrubbing by remember { mutableStateOf<Float?>(null) }

    if (showSpeedSheet) {
        SpeedSheet(
            current = state.speed,
            presets = settings.speed.presets,
            onPick = viewModel::setSpeed,
            onDismiss = { showSpeedSheet = false },
        )
    }

    if (showHistorySheet) {
        PositionHistorySheet(
            history = history,
            onRestore = {
                viewModel.restorePosition(it)
                showHistorySheet = false
            },
            onDismiss = { showHistorySheet = false },
        )
    }

    if (showSleepSheet) {
        SleepTimerSheet(
            hasChapters = state.chapterCount > 1,
            presets = viewModel.sleepPresets,
            timer = sleep,
            settings = settings.sleep,
            speed = state.speed,
            onPick = {
                viewModel.setSleepTimer(it)
                showSleepSheet = false
            },
            onExtend = viewModel::extendSleepTimer,
            onDismiss = { showSleepSheet = false },
        )
    }

    if (showChapterSheet) {
        ChapterSheet(
            chapters = nowPlaying?.chapters.orEmpty(),
            positionSec = state.positionSec,
            onSeek = {
                viewModel.seekTo(it)
                showChapterSheet = false
            },
            onDismiss = { showChapterSheet = false },
        )
    }

    if (showBookmarkSheet) {
        BookmarkSheet(
            bookmarks = bookmarks,
            speed = state.speed,
            onSeek = {
                viewModel.seekTo(it)
                showBookmarkSheet = false
            },
            onRename = viewModel::renameBookmark,
            // Deleted at once, with Undo, as every other change on this screen is.
            onDelete = { bookmark ->
                viewModel.removeBookmark(bookmark.timeSec)
                scope.launch {
                    // A second delete replaces the first notice rather than queueing behind
                    // it and timing out unseen. The first delete stays.
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = withTimeoutOrNull(noticeMillis) {
                        snackbarHostState.showSnackbar(
                            message = "Bookmark deleted",
                            actionLabel = "Undo",
                            withDismissAction = true,
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                    if (result == SnackbarResult.ActionPerformed) viewModel.restoreBookmark(bookmark)
                }
            },
            onDismiss = { showBookmarkSheet = false },
            snackbarHostState = snackbarHostState,
        )
    }

    // The bookmark the "Name" action opened, renamed here rather than in the sheet: the
    // listener should not have to find it in a list they did not open.
    var naming by remember { mutableStateOf<Bookmark?>(null) }
    naming?.let { bookmark ->
        RenameBookmarkDialog(
            bookmark = bookmark,
            onConfirm = { title ->
                viewModel.renameBookmark(bookmark.timeSec, title)
                naming = null
            },
            onDismiss = { naming = null },
        )
    }

    val addBookmark: () -> Unit = {
        val timeSec = viewModel.addBookmark()
        val itemId = nowPlaying?.libraryItemId.orEmpty()
        // The write lands in Room before the server hears about it, so the
        // confirmation is honest even with no signal.
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = withTimeoutOrNull(noticeMillis) {
                snackbarHostState.showSnackbar(
                    message = "Bookmarked at ${formatClock(timeSec.toDouble())}",
                    actionLabel = "Name",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            if (result == SnackbarResult.ActionPerformed) {
                // The stored row, if it has arrived, so the field starts with its name.
                naming = viewModel.bookmarks.value.firstOrNull { it.timeSec == timeSec }
                    ?: Bookmark(libraryItemId = itemId, timeSec = timeSec, title = "", createdAtMs = 0L)
            }
        }
    }

    // Landscape gets its own arrangement so the transport is never clipped, but every
    // sheet, snackbar and the status strip stay wired at this level and so work the same
    // in both: only which composables draw the cover, the seek bar and the transport
    // changes below, never how a chapter, the sleep timer, the speed sheet, the queue or
    // a notice is reached. Both layouts compose `PlayerActionRow`, which is the one place
    // that holds the queue button, so "Up next" is reachable in either orientation by
    // construction rather than by a second button that has to be kept in step.
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Now playing") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        // A Box, so the two things the player has to say are drawn over the top of the
        // screen and take no layout space at all. See [StatusStrip] for the rule.
        Box(Modifier.fillMaxSize()) {
            if (isLandscape) {
                LandscapePlayerContent(
                    padding = padding,
                    header = header,
                    series = series,
                    details = details,
                    savedPage = savedPage,
                    onPageChosen = viewModel::setPlayerPage,
                    state = state,
                    chapters = nowPlaying?.chapters.orEmpty(),
                    settings = settings,
                    sleep = sleep,
                    canBookmark = canBookmark,
                    scrubbing = scrubbing,
                    onScrub = { scrubbing = it },
                    onScrubFinished = {
                        scrubbing?.let { viewModel.seekTo(it.toDouble()) }
                        scrubbing = null
                    },
                    onOpenLink = onOpenLink,
                    onOpenChapters = { showChapterSheet = true },
                    viewModel = viewModel,
                    onSpeed = { showSpeedSheet = true },
                    onSleep = { showSleepSheet = true },
                    onAddBookmark = addBookmark,
                    onBookmarks = { showBookmarkSheet = true },
                    onHistory = { showHistorySheet = true },
                    onOpenQueue = onOpenQueue,
                )
            } else {
                PortraitPlayerContent(
                    padding = padding,
                    header = header,
                    series = series,
                    details = details,
                    savedPage = savedPage,
                    onPageChosen = viewModel::setPlayerPage,
                    state = state,
                    chapters = nowPlaying?.chapters.orEmpty(),
                    settings = settings,
                    sleep = sleep,
                    canBookmark = canBookmark,
                    scrubbing = scrubbing,
                    onScrub = { scrubbing = it },
                    onScrubFinished = {
                        scrubbing?.let { viewModel.seekTo(it.toDouble()) }
                        scrubbing = null
                    },
                    onOpenLink = onOpenLink,
                    onOpenChapters = { showChapterSheet = true },
                    viewModel = viewModel,
                    onSpeed = { showSpeedSheet = true },
                    onSleep = { showSleepSheet = true },
                    onAddBookmark = addBookmark,
                    onBookmarks = { showBookmarkSheet = true },
                    onHistory = { showHistorySheet = true },
                    onOpenQueue = onOpenQueue,
                )
            }

            StatusStrip(
                status = playerStatus(
                    error = state.error,
                    // The note is about the stream the player holds, so it waits until the
                    // requested item has replaced it.
                    transcoded = !header.isStarting && nowPlaying?.isTranscoded == true,
                    noticeGone = transcodingNoticeGone,
                ),
                onDismiss = {
                    if (state.error != null) {
                        viewModel.dismissError()
                    } else {
                        viewModel.dismissTranscodingNotice()
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = padding.calculateTopPadding()),
            )
        }
    }
}

/**
 * The portrait layout, unchanged from before the landscape layout existed: cover, title,
 * chapter readout, seek bar and transport in one centred column. Kept as one function, with
 * the same modifiers and the same order, so the committed screenshot baselines still match.
 */
@Composable
private fun PortraitPlayerContent(
    padding: PaddingValues,
    header: PlayerHeader,
    series: SeriesLine?,
    details: PlayerDetails?,
    savedPage: Int?,
    onPageChosen: (Int) -> Unit,
    state: PlayerUiState,
    chapters: List<Chapter>,
    settings: PlayerSettings,
    sleep: SleepTimerState,
    canBookmark: Boolean,
    scrubbing: Float?,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onOpenLink: (PlayerLink) -> Unit,
    onOpenChapters: () -> Unit,
    viewModel: PlayerViewModel,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onAddBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onHistory: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val timeLabel by viewModel.timeLabel.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverCarousel(
            header = header,
            details = details,
            savedPage = savedPage,
            onPageChosen = onPageChosen,
            onOpenLink = onOpenLink,
            /*
             * The cover is the one thing here that can give up space, so it does: it is
             * measured last, from the height the rest leaves, and stays square. On a
             * normal phone that height is more than 80% of the width, so the cover is the
             * same size as before. On a small phone or at a large font it shrinks, and
             * the transport stays on screen. The dots and the gap under them take 24 dp.
             */
            widthFraction = 0.8f,
            heightFraction = 1f,
            bleed = PORTRAIT_DETAILS_BLEED,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        )

        Spacer(Modifier.height(24.dp))
        TitleAndAuthor(
            title = header.title,
            author = header.credit,
            enabled = header.titleLink != null,
            onOpen = header.titleLink?.let { link -> { onOpenLink(link) } },
            openLabel = header.titleLink?.let(::itemPageLabel),
            onOpenAuthor = header.authorLink?.let { link -> { onOpenLink(link) } },
            narrator = header.narratorCredit,
            onOpenNarrator = header.narratorLink?.let { link -> { onOpenLink(link) } },
            creditPending = header.creditPending,
            series = series,
            onOpenSeries = { series?.link?.let(onOpenLink) },
        )

        chapterReading(state, chapters, scrubbing)?.let { reading ->
            /*
             * The readout is the way into the chapter list, because it is already
             * what someone is looking at when they wonder where they are. An item
             * with no chapters to choose between keeps the readout and loses the
             * tap: an affordance that opens an empty sheet is worse than none.
             */
            Spacer(Modifier.height(8.dp))
            ChapterReadout(
                title = reading.title,
                hasChapterList = state.chapterCount > 1,
                chapterIndex = reading.index,
                chapterCount = state.chapterCount,
                chapterPositionSec = reading.positionSec,
                chapterDurationSec = reading.durationSec,
                onOpen = onOpenChapters,
                hidden = header.isStarting,
            )
        }

        Spacer(Modifier.height(24.dp))
        SeekBar(
            scrubbing = scrubbing,
            positionSec = if (header.isStarting) 0.0 else state.positionSec,
            durationSec = if (header.isStarting) header.startingDurationSec else state.durationSec,
            onScrub = onScrub,
            onScrubFinished = onScrubFinished,
            enabled = !header.isStarting,
            chapters = chapters,
            speed = state.speed,
            timeLabel = timeLabel,
            onTimeLabel = viewModel::setTimeLabel,
        )

        Spacer(Modifier.height(24.dp))
        /*
         * Laid out by how often each control is actually used: seeking back to
         * re-hear a missed sentence dominates, finding a place is next, and chapter
         * skipping is occasional. So the seek pair flanks play/pause at full size
         * and the chapter pair sits outside it, smaller and dimmer.
         */
        TransportRow(
            isPlaying = state.isPlaying,
            isBuffering = state.isBuffering && state.isPlaying,
            chapterCount = state.chapterCount,
            playerButtons = settings.playerButtons,
            skipBackSec = settings.skipBackSec,
            skipForwardSec = settings.skipForwardSec,
            onPreviousChapter = viewModel::previousChapter,
            onNextChapter = viewModel::nextChapter,
            onSeekBack = { viewModel.seekBy(-settings.skipBackSec.toDouble()) },
            onSeekForward = { viewModel.seekBy(settings.skipForwardSec.toDouble()) },
            onScan = viewModel::startScan,
            onScanSpeed = viewModel::setScanSpeed,
            onScanEnd = viewModel::stopScan,
            scanJumps = viewModel.scanJumps,
            onTogglePlayPause = viewModel::togglePlayPause,
        )

        Spacer(Modifier.height(16.dp))
        PlayerActionRow(
            speed = state.speed,
            sleepArmed = sleep.isArmed,
            sleepMinutesLeft = sleepMinutesLeft(sleep, state.speed),
            canBookmark = canBookmark,
            onSpeed = onSpeed,
            onSleep = onSleep,
            onAddBookmark = onAddBookmark,
            onBookmarks = onBookmarks,
            onHistory = onHistory,
            onOpenQueue = onOpenQueue,
        )

        Spacer(Modifier.height(8.dp))
        // The playback error and the transcoding notice used to end this column, and
        // both of them moved it: the column is centred, so a line added at the bottom
        // lifted the cover art, the title and the whole transport. They are drawn by
        // the strip over the top of the screen instead, which is what the rewind
        // notice above already does. The trim-skip and large-seek undo used to be a
        // third such notice here; it is now the shell's, in `MainActivity.kt`, so it
        // reaches the mini player too.
    }
}

/**
 * The landscape layout: cover and titles on one side, seek bar and transport on the
 * other, so the transport is never clipped off the bottom of a phone turned sideways.
 *
 * Every sheet (chapters, sleep timer, speed, bookmarks, position history) and every
 * notice this screen still owns (rewind, continuation, the transcoding status) is wired
 * at the [PlayerScreen] level and drawn as an overlay or a bottom sheet, so all of them
 * stay reachable here exactly as they do in portrait — this function only rearranges the
 * cover, the titles, the seek bar and the transport. The trim-skip and large-seek undo
 * is the shell's notice now (`MainActivity.kt`), so it is not one of these.
 */
@Composable
private fun LandscapePlayerContent(
    padding: PaddingValues,
    header: PlayerHeader,
    series: SeriesLine?,
    details: PlayerDetails?,
    savedPage: Int?,
    onPageChosen: (Int) -> Unit,
    state: PlayerUiState,
    chapters: List<Chapter>,
    settings: PlayerSettings,
    sleep: SleepTimerState,
    canBookmark: Boolean,
    scrubbing: Float?,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onOpenLink: (PlayerLink) -> Unit,
    onOpenChapters: () -> Unit,
    viewModel: PlayerViewModel,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onAddBookmark: () -> Unit,
    onBookmarks: () -> Unit,
    onHistory: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val timeLabel by viewModel.timeLabel.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CoverCarousel(
                header = header,
                details = details,
                savedPage = savedPage,
                onPageChosen = onPageChosen,
                onOpenLink = onOpenLink,
                // Bounded by the row's height rather than by width, because width is the
                // scarce dimension in landscape and height is what a phone on its side
                // still has plenty of. The details page takes this half of the screen.
                widthFraction = 1f,
                heightFraction = 0.75f,
                bleed = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            TitleAndAuthor(
                title = header.title,
                author = header.credit,
                enabled = header.titleLink != null,
                onOpen = header.titleLink?.let { link -> { onOpenLink(link) } },
                openLabel = header.titleLink?.let(::itemPageLabel),
                onOpenAuthor = header.authorLink?.let { link -> { onOpenLink(link) } },
                narrator = header.narratorCredit,
                onOpenNarrator = header.narratorLink?.let { link -> { onOpenLink(link) } },
                creditPending = header.creditPending,
                series = series,
                onOpenSeries = { series?.link?.let(onOpenLink) },
            )
        }

        Spacer(Modifier.width(16.dp))

        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            chapterReading(state, chapters, scrubbing)?.let { reading ->
                ChapterReadout(
                    title = reading.title,
                    hasChapterList = state.chapterCount > 1,
                    chapterIndex = reading.index,
                    chapterCount = state.chapterCount,
                    chapterPositionSec = reading.positionSec,
                    chapterDurationSec = reading.durationSec,
                    onOpen = onOpenChapters,
                    hidden = header.isStarting,
                )
                Spacer(Modifier.height(4.dp))
            }

            SeekBar(
                scrubbing = scrubbing,
                positionSec = if (header.isStarting) 0.0 else state.positionSec,
                durationSec = if (header.isStarting) header.startingDurationSec else state.durationSec,
                onScrub = onScrub,
                onScrubFinished = onScrubFinished,
                enabled = !header.isStarting,
                chapters = chapters,
                speed = state.speed,
                timeLabel = timeLabel,
                onTimeLabel = viewModel::setTimeLabel,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(8.dp))
            TransportRow(
                isPlaying = state.isPlaying,
                isBuffering = state.isBuffering && state.isPlaying,
                chapterCount = state.chapterCount,
                playerButtons = settings.playerButtons,
                skipBackSec = settings.skipBackSec,
                skipForwardSec = settings.skipForwardSec,
                onPreviousChapter = viewModel::previousChapter,
                onNextChapter = viewModel::nextChapter,
                onSeekBack = { viewModel.seekBy(-settings.skipBackSec.toDouble()) },
                onSeekForward = { viewModel.seekBy(settings.skipForwardSec.toDouble()) },
                onScan = viewModel::startScan,
                onScanSpeed = viewModel::setScanSpeed,
                onScanEnd = viewModel::stopScan,
                scanJumps = viewModel.scanJumps,
                onTogglePlayPause = viewModel::togglePlayPause,
            )

            Spacer(Modifier.height(4.dp))
            PlayerActionRow(
                speed = state.speed,
                sleepArmed = sleep.isArmed,
                sleepMinutesLeft = sleepMinutesLeft(sleep, state.speed),
                canBookmark = canBookmark,
                onSpeed = onSpeed,
                onSleep = onSleep,
                onAddBookmark = onAddBookmark,
                onBookmarks = onBookmarks,
                onHistory = onHistory,
                onOpenQueue = onOpenQueue,
            )
        }
    }
}

/**
 * The cover and the details, as two pages side by side. A sideways swipe moves between them,
 * and two dots above them say which one is on screen.
 *
 * The dots are above and not under, in the space the cover always had above it, so the title
 * under the cover stays where it was.
 *
 * The page on screen is kept in the prefs, and the carousel opens at it the next time, also
 * after a restart: somebody who reads the details each time should not swipe to them each
 * time. Until the prefs answer, the space stays empty, so the cover does not show first and
 * then jump. With nothing playing there is no details page, and no dots.
 *
 * Both pages have the cover's height, so a swipe moves nothing under them. The cover is a
 * square of [widthFraction] of the width, or [heightFraction] of the height, whichever is
 * smaller. The details page is wider: it reaches [bleed] past the column's margin on each
 * side. The details scroll up and down inside their page. The pager takes only sideways
 * drags, so a scroll of the details does not turn the page.
 */
@Composable
private fun CoverCarousel(
    header: PlayerHeader,
    details: PlayerDetails?,
    savedPage: Int?,
    onPageChosen: (Int) -> Unit,
    onOpenLink: (PlayerLink) -> Unit,
    widthFraction: Float,
    heightFraction: Float,
    bleed: Dp,
    modifier: Modifier = Modifier,
) {
    val pageCount = if (header.titleLink != null) 2 else 1
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val side = min(maxWidth * widthFraction, (maxHeight - PAGE_DOTS_HEIGHT - PAGE_DOTS_GAP) * heightFraction)
            .coerceAtLeast(0.dp)
        val pagesWidth = maxWidth + bleed * 2
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (savedPage == null) {
                Spacer(Modifier.height(PAGE_DOTS_HEIGHT + PAGE_DOTS_GAP + side))
                return@Column
            }
            // A new state when the page count changes: an item that starts has one page
            // until it has loaded, and then it opens at the page that was kept.
            key(pageCount) {
                val pagerState = rememberPagerState(initialPage = savedPage.coerceAtMost(pageCount - 1)) { pageCount }
                val scope = rememberCoroutineScope()
                LaunchedEffect(pagerState, pageCount) {
                    if (pageCount < 2) return@LaunchedEffect
                    snapshotFlow { pagerState.settledPage }.drop(1).collect(onPageChosen)
                }
                PageDots(
                    count = pageCount,
                    current = pagerState.currentPage,
                    onSelect = { page -> scope.launch { pagerState.animateScrollToPage(page) } },
                    modifier = Modifier.height(PAGE_DOTS_HEIGHT),
                )
                Spacer(Modifier.height(PAGE_DOTS_GAP))
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.requiredWidth(pagesWidth).height(side),
                ) { page ->
                    if (page == 0) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CoverArt(
                                coverUrl = header.coverUrl,
                                title = header.title,
                                link = header.titleLink,
                                onOpen = { header.titleLink?.let(onOpenLink) },
                                modifier = Modifier.size(side),
                            )
                        }
                    } else {
                        PlayerDetailsPane(details = details, onOpenLink = onOpenLink, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/** The names of the two pages, for a screen reader. */
private val PAGE_NAMES = listOf("cover", "details")

/**
 * One dot for each page, the one on screen in the accent colour.
 *
 * Too small to tap, so they do not pretend to be buttons. A screen reader hears "Page 1 of 2,
 * cover", and gets an action for each other page, because a swipe is not how it turns one.
 * With one page there is nothing to say, so the row is empty and keeps its height.
 */
@Composable
internal fun PageDots(count: Int, current: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.semantics(mergeDescendants = true) {
            if (count < 2) return@semantics
            contentDescription = pageDotsDescription(current, count)
            customActions = (0 until count).filter { it != current }.map { page ->
                CustomAccessibilityAction("Show ${pageName(page)}") {
                    onSelect(page)
                    true
                }
            }
        },
    ) {
        if (count < 2) return@Row
        repeat(count) { page ->
            Box(
                Modifier
                    .size(PAGE_DOT_SIZE)
                    .clip(CircleShape)
                    .background(
                        if (page == current) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        },
                    ),
            )
        }
    }
}

/** "Page 1 of 2, cover". */
internal fun pageDotsDescription(current: Int, count: Int): String =
    "Page ${current + 1} of $count, ${pageName(current)}"

private fun pageName(page: Int): String = PAGE_NAMES.getOrElse(page) { "page ${page + 1}" }

/** The dots' row: the 16 dp that the cover always had above it. */
internal val PAGE_DOTS_HEIGHT = 16.dp

/** Space between the dots and the pages, so the dots do not sit on the cover. */
internal val PAGE_DOTS_GAP = 8.dp
private val PAGE_DOT_SIZE = 8.dp

/**
 * How far past the column's margin the details page reaches in portrait, on each side. The
 * margin is 24 dp, so the page stops 8 dp from the edge of the screen.
 */
private val PORTRAIT_DETAILS_BLEED = 16.dp

/** The cover art. The biggest thing on the screen, and it looks like the book, so it goes
 * where the book does: the book's page, or for a podcast the episode's page (see [titleLink]).
 * The title under it goes to the same page, as a link. Clipped first, so the ripple
 * follows the corners rather than the square behind them. [modifier] carries the size, which
 * differs between portrait and landscape. */
@Composable
private fun CoverArt(
    coverUrl: String?,
    title: String?,
    link: PlayerLink?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AsyncImage(
        model = coverUrl,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(
                enabled = link != null,
                onClickLabel = link?.let(::itemPageLabel),
                role = Role.Button,
                onClick = onOpen,
            ),
    )
}

/**
 * The title, the credit under it, and the series under that.
 *
 * The title leads to the thing that plays: the book, or for a podcast the episode — see
 * [titleLink]. The cover leads to the same page. The credit leads to the author's page, for a
 * book and for an episode (see [authorLink]). For a book the line under it opens the series
 * page. For an episode the line under it is the podcast's title, which opens the podcast page
 * with its list of episodes (see [podcastLine]). Each line
 * that leads somewhere is drawn as a [PlayerTextLink], in the primary colour with a chevron,
 * because nobody presses plain text to find out whether it does anything. The title is the
 * same kind of link in a larger size. With no destination a line is plain and does not take
 * a tap: the title in the text colour, the others in grey.
 *
 * For a book the [narrator] stands beside the author, on the same line, as a link of its own
 * (see [CreditPair]). A line of its own would push the controls down. While [creditPending] is
 * true the line is empty, so the author does not move aside when the narrator arrives.
 *
 * The credit line keeps its height when there is no credit, as `reservedSpace` does for a
 * message: the line under the title must not appear from nothing when "Starting…" fills it.
 * The line under the credit is left out for a book in no series, and for an episode while
 * the title of its podcast is not known.
 */
@Composable
internal fun TitleAndAuthor(
    title: String,
    author: String?,
    enabled: Boolean,
    onOpen: (() -> Unit)? = null,
    openLabel: String? = null,
    onOpenAuthor: (() -> Unit)? = null,
    narrator: String? = null,
    onOpenNarrator: (() -> Unit)? = null,
    creditPending: Boolean = false,
    series: SeriesLine? = null,
    onOpenSeries: () -> Unit = {},
) {
    PlayerTextLink(
        text = title,
        onClick = if (enabled) onOpen else null,
        style = MaterialTheme.typography.headlineSmall,
        maxLines = 2,
        textAlign = TextAlign.Center,
        plainColor = MaterialTheme.colorScheme.onSurface,
        onClickLabel = openLabel,
        chevronSize = 24.dp,
    )
    // The credit line is always one line tall. An item with no author keeps the empty
    // line, so "Starting…" can appear in it while the next item starts and push nothing
    // down. An empty line is not drawn, not read out and takes no tap. It holds real text,
    // because an empty string measures shorter than one line.
    val authorText = author?.takeIf { it.isNotBlank() && !creditPending }
    val narratorText = narrator?.takeIf { it.isNotBlank() && !creditPending }
    val openAuthor = if (enabled) onOpenAuthor else null
    val openNarrator = if (enabled) onOpenNarrator else null
    when {
        authorText != null && narratorText != null -> CreditPair(
            author = authorText,
            onOpenAuthor = openAuthor,
            narrator = narratorText,
            onOpenNarrator = openNarrator,
        )

        authorText != null ->
            PlayerTextLink(text = authorText, onClick = openAuthor, onClickLabel = OPEN_AUTHOR_LABEL)

        narratorText != null ->
            PlayerTextLink(text = narratorText, onClick = openNarrator, onClickLabel = OPEN_NARRATOR_LABEL)

        else -> PlayerTextLink(
            text = STARTING_LABEL,
            onClick = null,
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
    }
    series?.let { line ->
        PlayerTextLink(text = line.text, onClick = onOpenSeries, onClickLabel = line.label)
    }
}

/**
 * The author and the narrator on one line: two links, each with its own tap and its own label.
 *
 * Each takes the width of its text while both fit. When they do not, [shareWidth] divides the
 * line, and a name that is too long for its part ends in an ellipsis.
 */
@Composable
private fun CreditPair(
    author: String,
    onOpenAuthor: (() -> Unit)?,
    narrator: String,
    onOpenNarrator: (() -> Unit)?,
) {
    Layout(
        content = {
            PlayerTextLink(
                text = author,
                onClick = onOpenAuthor,
                onClickLabel = OPEN_AUTHOR_LABEL,
                chevronSize = 16.dp,
                horizontalPadding = 4.dp,
            )
            PlayerTextLink(
                text = narrator,
                onClick = onOpenNarrator,
                onClickLabel = OPEN_NARRATOR_LABEL,
                chevronSize = 16.dp,
                horizontalPadding = 4.dp,
            )
        },
    ) { (first, second), constraints ->
        val (firstWidth, secondWidth) = shareWidth(
            total = constraints.maxWidth,
            first = first.maxIntrinsicWidth(constraints.maxHeight),
            second = second.maxIntrinsicWidth(constraints.maxHeight),
        )
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val left = first.measure(loose.copy(maxWidth = firstWidth))
        val right = second.measure(loose.copy(maxWidth = secondWidth))
        val height = maxOf(left.height, right.height)
        layout(left.width + right.width, height) {
            left.placeRelative(0, (height - left.height) / 2)
            right.placeRelative(left.width, (height - right.height) / 2)
        }
    }
}

/**
 * Divides [total] between two texts that want [first] and [second].
 *
 * Both get what they want when it fits. If not, a short one keeps its full width and the long
 * one takes the rest. Two long ones get half each, so neither can push the other out.
 */
internal fun shareWidth(total: Int, first: Int, second: Int): Pair<Int, Int> {
    val half = total / 2
    return when {
        first <= total - second -> first to second
        first <= half -> first to total - first
        second <= half -> total - second to second
        else -> half to total - half
    }
}

/** What the cover and the title say they do to a screen reader: "Open book page". */
internal fun itemPageLabel(link: PlayerLink): String = when (link) {
    is PlayerLink.Episode -> "Open episode page"
    is PlayerLink.Item -> "Open book page"
    is PlayerLink.Group -> "Open page"
}

/** The height of one link line: more than the text, so a thumb can find it. */
private val LINK_LINE_HEIGHT = 36.dp

/**
 * One line of text that leads somewhere, or the same line as plain text.
 *
 * A link is in the primary colour with a chevron after it, and its whole line takes the tap.
 * Plain text is grey and has no chevron. Both have the same height, so a line that becomes
 * a link, or stops being one, moves nothing.
 */
@Composable
internal fun PlayerTextLink(
    text: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
    plainColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClickLabel: String? = null,
    chevronSize: Dp = 18.dp,
    minHeight: Dp = LINK_LINE_HEIGHT,
    horizontalPadding: Dp = 8.dp,
) {
    val color = if (onClick != null) MaterialTheme.colorScheme.primary else plainColor
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .heightIn(min = minHeight)
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = horizontalPadding),
    ) {
        Text(
            text,
            style = style,
            color = color,
            maxLines = maxLines,
            textAlign = textAlign,
            overflow = TextOverflow.Ellipsis,
            // Takes what is left after the chevron, so a long name ellipsizes and the
            // chevron stays on screen.
            modifier = Modifier.weight(1f, fill = false),
        )
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(chevronSize),
            )
        }
    }
}

/** The current chapter, and the way into the chapter list. */
@Composable
private fun ChapterReadout(
    title: String,
    hasChapterList: Boolean,
    chapterIndex: Int,
    chapterCount: Int,
    chapterPositionSec: Double,
    chapterDurationSec: Double,
    onOpen: () -> Unit,
    hidden: Boolean = false,
) {
    // Hidden, not removed, while another item starts: the chapter is the old item's, but
    // the space it takes stays, so the seek bar and the transport do not move.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .then(if (hidden) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = hasChapterList && !hidden,
                onClickLabel = "Show chapters",
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The link colour only when it opens the list. An item with one chapter has
            // nothing to open, and a coloured title that takes no tap is a broken promise.
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = if (hasChapterList) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Takes what is left after the chevron, so a long title ellipsizes
                // and the chevron stays on screen.
                modifier = Modifier.weight(1f, fill = false),
            )
            // Says the readout opens something. 16 dp is less than the title's line
            // height, so the line is as tall with the chevron as without it.
            if (hasChapterList) {
                Icon(
                    Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (hasChapterList) {
            Text(
                "Chapter ${chapterIndex + 1} of $chapterCount · " +
                    "${formatClock(chapterPositionSec)} / " +
                    formatClock(chapterDurationSec),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The seek slider, with a tick at each chapter, and the elapsed/remaining readout beside it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekBar(
    scrubbing: Float?,
    positionSec: Double,
    durationSec: Double,
    onScrub: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    modifier: Modifier = Modifier,
    // Off while an item is starting: a drag then would seek the item the listener left.
    enabled: Boolean = true,
    chapters: List<Chapter> = emptyList(),
    speed: Float = 1f,
    timeLabel: TimeLabel = TimeLabel.REMAINING,
    onTimeLabel: (TimeLabel) -> Unit = {},
) {
    Slider(
        value = scrubbing ?: positionSec.toFloat(),
        onValueChange = onScrub,
        onValueChangeFinished = onScrubFinished,
        enabled = enabled,
        valueRange = 0f..(durationSec.toFloat().coerceAtLeast(1f)),
        modifier = modifier.semantics {
            contentDescription = "Playback position"
            // Without this a Slider announces a percentage, which on a forty-hour
            // book is the least useful number available: "43 percent" is four
            // hours wide. The two figures either side of the bar are what a
            // sighted listener reads, so they are what this says.
            stateDescription = "${formatLength(scrubbing?.toDouble() ?: positionSec)} " +
                "of ${formatLength(durationSec)}"
        },
        track = { ChapterTrack(it, chapters, durationSec, enabled) },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            formatClock(scrubbing?.toDouble() ?: positionSec),
            style = MaterialTheme.typography.labelMedium,
        )
        TimeLeftLabel(
            remainingSec = durationSec - (scrubbing?.toDouble() ?: positionSec),
            speed = speed,
            chosen = timeLabel,
            onChoose = onTimeLabel,
            enabled = enabled,
        )
    }
}

/**
 * Previous chapter, seek back, play/pause, seek forward, next chapter.
 *
 * A tap on a seek button skips. A hold scans, with the audio playing, until it is let go;
 * sliding up while holding picks a longer step. See [HoldToScanButton].
 */
@Composable
private fun TransportRow(
    isPlaying: Boolean,
    isBuffering: Boolean,
    chapterCount: Int,
    playerButtons: Set<TransportButton>,
    skipBackSec: Int,
    skipForwardSec: Int,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onScan: (forward: Boolean) -> Unit,
    onScanSpeed: (ScanSpeed) -> Unit,
    onScanEnd: () -> Unit,
    scanJumps: Flow<ScanJump>,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showPrevious = TransportButton.PREVIOUS_CHAPTER in playerButtons
    val showNext = TransportButton.NEXT_CHAPTER in playerButtons
    BoxWithConstraints(modifier) {
        /*
         * On a narrow width (a small phone, half of a landscape screen, a large display
         * size) every size here shrinks by one factor, so nothing is clipped and the order
         * and the proportions stay. Where the row fits, the factor is 1 and nothing changes.
         */
        val chapterButtons = listOf(showPrevious, showNext).count { it }
        val naturalWidth = 76.dp + 60.dp * 2 + 40.dp * chapterButtons + 8.dp * (2 + chapterButtons)
        val scale = if (constraints.hasBoundedWidth) (maxWidth / naturalWidth).coerceAtMost(1f) else 1f
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp * scale),
        ) {
            if (showPrevious) {
                IconButton(
                    onClick = onPreviousChapter,
                    enabled = chapterCount > 1,
                    modifier = Modifier.size(40.dp * scale),
                ) {
                    Icon(
                        Icons.Default.SkipPrevious,
                        contentDescription = "Previous chapter",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HoldToScanButton(
                onClick = onSeekBack,
                onScan = { onScan(false) },
                onScanSpeed = onScanSpeed,
                onScanEnd = onScanEnd,
                scanJumps = scanJumps,
                size = 60.dp * scale,
            ) {
                SeekIcon(
                    seconds = skipBackSec,
                    forward = false,
                    description = "Back $skipBackSec seconds",
                )
            }

            // The box has the button's size, so the ring below cannot make the row grow.
            Box(Modifier.size(76.dp * scale), contentAlignment = Alignment.Center) {
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(76.dp * scale),
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(38.dp * scale),
                    )
                }
                // Waiting for data: a thin ring just outside the button. requiredSize lets
                // it draw past the box.
                if (isBuffering) {
                    CircularProgressIndicator(
                        strokeWidth = 3.dp,
                        modifier = Modifier
                            .requiredSize(84.dp * scale)
                            .clearAndSetSemantics { contentDescription = "Loading" },
                    )
                }
            }

            HoldToScanButton(
                onClick = onSeekForward,
                onScan = { onScan(true) },
                onScanSpeed = onScanSpeed,
                onScanEnd = onScanEnd,
                scanJumps = scanJumps,
                size = 60.dp * scale,
            ) {
                SeekIcon(
                    seconds = skipForwardSec,
                    forward = true,
                    description = "Forward $skipForwardSec seconds",
                )
            }

            if (showNext) {
                IconButton(
                    onClick = onNextChapter,
                    enabled = chapterCount > 1,
                    modifier = Modifier.size(40.dp * scale),
                ) {
                    Icon(
                        Icons.Default.SkipNext,
                        contentDescription = "Next chapter",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * The one thing worth saying about playback right now.
 *
 * A failure outranks the transcoding notice: a stream that will not play at all makes the
 * precision of a seek beside the point.
 */
private fun playerStatus(error: String?, transcoded: Boolean, noticeGone: Boolean): Status? = when {
    error != null -> Status.Problem(error)
    // The consequence, not the mechanism: a listener acts on where a jump lands, and
    // "transcoding" names server work they cannot change.
    transcoded && !noticeGone ->
        Status.Note("Converted for streaming — jumps may land a few seconds off")
    else -> null
}

/**
 * The bottom of a screen: the compact bar that keeps playback one tap away, and whatever
 * the screen puts under it.
 *
 * ## One bar, one call, every screen
 *
 * This is the only composable that draws the mini player, and it is the only one that
 * decides where the bar sits and which side of it takes the gesture inset. It used to have
 * two paths. The shell drew the bar in its own bottom bar for every route, and Home drew a
 * second copy through a slot of its own, because Home has a tab bar and the tab bar must
 * stay the floor of the screen. One component in two places is one component that drifts,
 * so the difference is a parameter now instead of a second call site.
 *
 * [floor] is what sits under the bar. A screen with a bottom bar of its own hands it in —
 * Home hands in its tab bar — and that floor keeps the bottom of the screen, so it takes
 * the gesture inset the way it always did. A screen with no floor passes nothing, the bar
 * itself is the lowest thing on the screen, and the bar takes the inset. Neither case is
 * expressed at a call site, and no screen has to know the order the two are stacked in.
 *
 * The floor draws whether or not anything is playing, because Home's tab bar cannot
 * disappear while nothing is loaded. With nothing playing and no floor there is nothing to
 * draw at all, and this composable then emits no layout node — not a node of zero height.
 * A `Scaffold` reads the bottom padding for its content from the bar it measured, and falls
 * back to the system bar inset only where it measured no bar at all, so a zero-height bar
 * would leave the content of every other screen under the gesture bar.
 *
 * ## Why the bar has no show and hide animation
 *
 * Decided 27 August 2026. `docs/UX-FIX-PLAN.md` item 1 said to keep the existing animation.
 * There was none — in this composable, in [MiniPlayerBar] or in `HomeScreen` — and none was
 * added, on purpose.
 *
 * The bar holds layout space. It is a bottom bar, so the content above it is measured
 * against what is left. That makes an animated arrival the one thing the project's hardest
 * law forbids: **a message may appear, and nothing else may move.** A bar that grows from
 * nothing to its full height reflows every screen under it once per frame of the animation,
 * where the plain appearance reflows it once. See [StatusStrip] for the whole rule and for
 * the two mechanisms that keep it. The bar is neither of them: it is not a message, so an
 * overlay would cover content it must not cover, and it is not attached to an input, so
 * reserved space would mean a permanently empty band at the bottom of every screen to pay
 * for a bar that is absent until somebody presses play.
 *
 * A fade in place — no height change, only opacity — is the one shape that would obey the
 * law. It is not worth it: the bar appears because the listener pressed play, so it is the
 * answer to something they just did and needs no easing to be understood, and a bar that
 * fades in over content that has already moved reads as a slower version of the same jump.
 */
@Composable
fun MiniPlayer(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    floor: @Composable (() -> Unit)? = null,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    val starting by viewModel.starting.collectAsStateWithLifecycle()
    val startingDetails by viewModel.startingDetails.collectAsStateWithLifecycle()

    // Nothing playing and no floor to draw: emit no node at all, so a Scaffold measures no
    // bottom bar here and gives its content the system bar inset instead.
    val current = nowPlaying
    val isStarting = startsSomethingElse(current, starting)
    if (current == null && !isStarting && floor == null) return

    Column(modifier) {
        if (current != null || isStarting) {
            // The same slots as a loaded item: the title of the requested item, and
            // "Starting…" where the chapter or the author goes. See [playerHeader].
            val header = playerHeader(current, starting, startingDetails)
            MiniPlayerBar(
                title = header.title,
                subtitle = if (header.isStarting) {
                    STARTING_LABEL
                } else {
                    state.chapter?.title ?: current?.author.orEmpty()
                },
                coverUrl = header.coverUrl,
                progress = if (header.isStarting) 0f else miniProgress(state),
                progressOf = if (header.isStarting || state.chapter == null) null else "the chapter",
                isPlaying = state.isPlaying,
                isBuffering = state.isBuffering && state.isPlaying,
                onOpen = onOpen,
                onPlayPause = viewModel::togglePlayPause,
                // The inset belongs to whatever is lowest on the screen.
                modifier = if (floor == null) Modifier.navigationBarsPadding() else Modifier,
            )
        }
        floor?.invoke()
    }
}

/**
 * How full the mini player's bar is. It answers for the thing the second line names: the
 * chapter when there is one, else the whole item.
 */
internal fun miniProgress(state: PlayerUiState): Float {
    val inChapter = state.chapter != null
    val position = if (inChapter) state.chapterPositionSec else state.positionSec
    val duration = if (inChapter) state.chapterDurationSec else state.durationSec
    return if (duration > 0) (position / duration).toFloat().coerceIn(0f, 1f) else 0f
}

/**
 * The mini player as it is drawn, with no player attached.
 *
 * Split from [MiniPlayer] so the bar can be photographed sitting on the tab bar, which is
 * the whole subject of the separation below and is not testable through a bound media
 * session.
 *
 * On telling it apart from the tab bar. The two used to read as one slab, and honestly so:
 * `NavigationBar` fills itself with `surfaceContainer` and this bar was painted with the
 * same colour, so there was no edge between them in either theme. Two things are done
 * about it, because either alone is thin. The bar is lifted one step to
 * `surfaceContainerHigh`, which separates it from the tab bar in the direction each theme
 * expects — lighter in the dark, darker in the light. And a hairline of `outlineVariant`
 * closes the bottom edge, which is the part that survives an unusual palette: a tonal step
 * is one step of whatever the scheme happens to be, and dynamic colour can make that step
 * almost nothing, whereas an outline colour is specified to be visible against the
 * surfaces around it. The divider belongs to this bar rather than to the shell so that it
 * appears and disappears with the bar; a line the shell drew would sit above the tab bar
 * with nothing over it whenever nothing was playing.
 */
@Composable
internal fun MiniPlayerBar(
    title: String,
    subtitle: String,
    coverUrl: String?,
    progress: Float,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    isBuffering: Boolean = false,
    /** What [progress] is a share of, for a screen reader. Null for the whole item. */
    progressOf: String? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                // Read as a share of something, not a bare percent with no subject.
                .semantics {
                    val percent = (progress.coerceIn(0f, 1f) * 100).toInt()
                    stateDescription = if (progressOf == null) "$percent% played" else "$percent% of $progressOf played"
                },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Open player", onClick = onOpen)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onPlayPause) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                    )
                    // The same waiting ring as the full player, inside the button's
                    // touch area, so the bar keeps its height.
                    if (isBuffering) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier
                                .requiredSize(36.dp)
                                .clearAndSetSemantics {},
                        )
                    }
                }
            }
        }
        HorizontalDivider(thickness = Dp.Hairline, color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/**
 * A seek button labelled with its own duration.
 *
 * Media3's stock icons are baked with "10" and "30" on them, which would lie as soon as
 * the durations became configurable. [drawSkipGlyph] draws a digit-free arc-and-arrowhead
 * glyph instead, and the configured seconds are the only number drawn on top of it.
 */
@Composable
internal fun SeekIcon(seconds: Int, forward: Boolean, description: String) {
    val tint = LocalContentColor.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.semantics { contentDescription = description },
    ) {
        Canvas(modifier = Modifier.size(30.dp)) {
            drawSkipGlyph(forward = forward, tint = tint)
        }
        // Sized in dp, not sp: the number lives inside a drawn arc of fixed size, and a
        // larger font setting would push it into the arc. 11 dp fits two digits inside it.
        val numberSize = with(LocalDensity.current) { 11.dp.toSp() }
        Text(
            seconds.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontSize = numberSize,
            lineHeight = numberSize,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Draws a three-quarter arc open at the top with an arrowhead at its start, in the canvas's
 * own local coordinates. The drawing sweeps clockwise, which reads as forward, so the back
 * button is the mirrored one. Both directions share this single drawing and can never drift
 * apart.
 */
private fun DrawScope.drawSkipGlyph(forward: Boolean, tint: Color) {
    scale(scaleX = if (forward) 1f else -1f, scaleY = 1f, pivot = Offset(size.width / 2f, size.height / 2f)) {
        val strokeWidth = size.minDimension * 0.09f
        val radius = size.minDimension * 0.42f
        // Concentric with the Box, so the seconds drawn on top land in the middle of the
        // arc rather than above it.
        val arcCenter = Offset(size.width / 2f, size.height / 2f)
        val startAngleDeg = 35f
        val sweepAngleDeg = 265f

        drawArc(
            color = tint,
            startAngle = startAngleDeg,
            sweepAngle = sweepAngleDeg,
            useCenter = false,
            topLeft = Offset(arcCenter.x - radius, arcCenter.y - radius),
            size = Size(radius * 2f, radius * 2f),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )

        // The arrowhead sits at the arc's start point and points along the arc's own
        // direction of travel there, so it reads as "the arc keeps going this way."
        val startRad = Math.toRadians(startAngleDeg.toDouble())
        val arcStart = Offset(
            arcCenter.x + (radius * cos(startRad)).toFloat(),
            arcCenter.y + (radius * sin(startRad)).toFloat(),
        )
        val tangent = Offset((-sin(startRad)).toFloat(), (cos(startRad)).toFloat())
        val perpendicular = Offset(-tangent.y, tangent.x)
        val arrowLength = strokeWidth * 2.2f
        val arrowHalfWidth = strokeWidth * 1.25f
        val tip = arcStart + tangent * (arrowLength * 0.55f)
        val baseCenter = arcStart - tangent * (arrowLength * 0.45f)
        val baseLeft = baseCenter + perpendicular * arrowHalfWidth
        val baseRight = baseCenter - perpendicular * arrowHalfWidth

        val arrowPath = Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(baseLeft.x, baseLeft.y)
            lineTo(baseRight.x, baseRight.y)
            close()
        }
        drawPath(arrowPath, color = tint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedSheet(
    current: Float,
    presets: List<Float>,
    onPick: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text("Playback speed", style = MaterialTheme.typography.titleMedium)
            Text(
                "Remembered for this title",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { speed ->
                    FilterChip(
                        selected = kotlin.math.abs(current - speed) < 0.01f,
                        // A preset is a whole choice, so it closes the sheet. The stepper
                        // below is a fine adjustment and leaves the sheet open.
                        onClick = {
                            onPick(speed)
                            onDismiss()
                        },
                        label = { Text("${formatSpeedNumber(speed)}x", maxLines = 1, softWrap = false) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            // The fine adjustment. It steps on a grid and stops at the ends rather than
            // accepting presses that change nothing: a button that responds to nothing is
            // read as the sheet having stopped working, not as a limit having been reached.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val slower = SpeedSettings.stepped(current, -1)
                val faster = SpeedSettings.stepped(current, 1)
                IconButton(
                    onClick = { onPick(slower) },
                    enabled = slower < current,
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "Slower")
                }
                Text(
                    "${formatSpeedNumber(current)}x",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .semantics { contentDescription = "Speed ${formatSpeedNumber(current)} times" },
                )
                IconButton(
                    onClick = { onPick(faster) },
                    enabled = faster > current,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Faster")
                }
            }
        }
    }
}

