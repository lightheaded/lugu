package io.github.lightheaded.lugu.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.download.DownloadRepository
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.sync.ActiveAccount
import io.github.lightheaded.lugu.core.sync.AuthRepository
import io.github.lightheaded.lugu.core.sync.CollectionRepository
import io.github.lightheaded.lugu.core.sync.ProgressRepository
import io.github.lightheaded.lugu.core.sync.QueueRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The selection of a grid of items, and everything that can be done to it.
 *
 * One class for the Library grid, the author, series and narrator pages and a collection, so
 * that a selection means the same in all of them.
 *
 * The actions act on books only. A podcast has no audio, no position and no place in the
 * queue of its own, only its episodes have. An action sent for the podcast itself would put
 * a row in the queue that cannot play.
 */
internal class ItemBatch(
    private val scope: CoroutineScope,
    private val authRepository: AuthRepository,
    private val progressRepository: ProgressRepository,
    private val downloadRepository: DownloadRepository,
    private val queueRepository: QueueRepository,
    private val collectionRepository: CollectionRepository,
    /** What an action did, or why it did not. The screen shows it and clears it. */
    val message: MutableStateFlow<String?> = MutableStateFlow(null),
    /** The rows on screen that are picked, so a filtered-out row is never acted on unseen. */
    private val chosenRows: () -> List<LibraryRow>,
) {
    private val undos = RowUndos(
        scope,
        authRepository,
        downloadRepository,
        progressRepository,
        onMessage = { message.value = it },
    )

    /** The last change that can be taken back, while it still can. */
    val undo: StateFlow<RowUndo?> = undos.current

    private val picked = MutableStateFlow(Selection())

    val selection: StateFlow<Selection> = picked

    fun toggle(itemId: String) = picked.update { it.toggle(itemId) }

    fun selectAll(visible: List<LibraryRow>) = picked.update { it.selectAll(visible.map { row -> row.item.id }) }

    fun clear() = picked.update { it.cleared() }

    /**
     * Only the first refusal is reported. The storage cap is the usual reason a batch stops,
     * and once it is reached every remaining book gives the same answer.
     */
    fun download() = onChosen { current, books ->
        var refusal: String? = null
        var waiting: String? = null
        books.forEach { row ->
            downloadRepository.download(current, row.item.id, null)
                .onSuccess { outcome -> waiting = waiting ?: queuedNote(outcome) }
                .onFailure { refusal = refusal ?: actionFailureText(it, "Could not start the download") }
        }
        message.value = refusal ?: waiting ?: "Downloading ${countOf(books)}"
    }

    fun addToQueue() = onChosen { current, books ->
        books.forEach { queueRepository.addLast(current, it.item.id, null) }
        message.value = "Added ${countOf(books)} to the queue"
    }

    /** Added back to front, because each one goes to the head of the queue. */
    fun playNext() = onChosen { current, books ->
        books.reversed().forEach { queueRepository.addNext(current, it.item.id, null) }
        message.value = "Playing ${countOf(books)} next"
    }

    /**
     * Marks the selection finished, or takes the mark off again.
     *
     * Un-finishing resets the position to the start rather than leaving it at the end,
     * which is what the server's own web client does: "not finished" there means the book
     * is waiting to be listened to, not parked one second from the last page.
     *
     * The item's own duration is the fallback because a book nobody has opened has no
     * progress row to read one from, and a finished position of zero seconds would sync a
     * completion the server then computes as nought per cent.
     *
     * One Undo covers the whole selection, and puts each position back too. A book that was
     * played or synced since keeps its newer state.
     */
    fun setFinished(isFinished: Boolean) = onChosen { current, books ->
        undos.setFinished(current, books.map { RowToMark(it.item.id, null, it.item.durationSec) }, isFinished)
    }

    /** One Undo for all of them. The files stay on the phone until it is gone. */
    fun removeDownloads() = onChosen { current, books ->
        undos.removeDownloads(
            current,
            books.filter { it.isDownloaded }.map { DownloadToRemove(it.item.id, null, isComplete = true) },
        )
    }

    /**
     * Re-mirrors the collections behind the picker.
     *
     * Called when the picker opens, as on the item page, and rate-limited by the repository
     * to one pass in five minutes. A failure says nothing: the picker still renders from
     * Room, and an add that the server refuses reports its own reason.
     */
    fun refreshCollections() {
        scope.launch {
            val current = authRepository.account() ?: return@launch
            collectionRepository.sync(current)
        }
    }

    /**
     * Puts the selected books into one collection, in one request.
     *
     * Nothing is shown before the server answers, for the reason the item page gives: a
     * collection is shared, and a change that appeared here and then failed would be a lie
     * about a list other people read. Offline, the repository refuses at once with a reason,
     * and nothing is queued.
     *
     * The selection stays when the add fails, so the same books can be sent again once the
     * server is back. It clears on success, like every other action on the bar.
     */
    fun addToCollection(collectionId: String, name: String?) {
        val plan = collectionAddPlan(chosenRows())
        if (plan.bookIds.isEmpty()) {
            if (plan.skippedPodcasts > 0) message.value = COLLECTIONS_HOLD_BOOKS
            return
        }
        scope.launch {
            val current = authRepository.account() ?: return@launch
            collectionRepository.addAll(current, collectionId, plan.bookIds).fold(
                onSuccess = { held ->
                    message.value = collectionBatchLine(name, plan, held)
                    clear()
                },
                onFailure = { message.value = actionFailureText(it, "Could not change the collection") },
            )
        }
    }

    /**
     * The collections of one library, for the picker. None while [libraryId] is null.
     *
     * Read from Room only. Opening the picker is what asks the server, through
     * [refreshCollections], because the listing is the heaviest request the app makes.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun collectionsOf(account: Flow<ActiveAccount?>, libraryId: Flow<String?>): Flow<List<CollectionChoice>> =
        combine(account, libraryId) { current, id -> current to id }
            .distinctUntilChanged()
            .flatMapLatest { (current, id) ->
                if (current == null || id == null) {
                    flowOf(emptyList())
                } else {
                    collectionRepository.observeCollections(current, id)
                        .map { collectionChoices(it, membership = emptySet()) }
                }
            }

    fun undo(shown: RowUndo) = undos.undo(shown)

    /** The listener closed the notice before its time was up. */
    fun dismissUndo(shown: RowUndo) = undos.dismiss(shown)

    /** See [RowUndos.endOffersAfter]. */
    suspend fun endOffersAfter(noticeMillis: Flow<Long>) = undos.endOffersAfter(noticeMillis)

    fun settleOnClose() = undos.settleOnClose()

    /** Leaves the selection, and runs [act] on the picked books that are on screen. */
    private fun onChosen(act: suspend (ActiveAccount, List<LibraryRow>) -> Unit) {
        val books = booksOf(chosenRows())
        if (books.isEmpty()) return
        // First, so that a second tap finds nothing picked: a batch that ran twice would
        // lose the Undo of the first run.
        clear()
        scope.launch {
            val current = authRepository.account() ?: return@launch
            act(current, books)
        }
    }

    private fun countOf(books: List<LibraryRow>): String = countOfRows(books.map { null })
}

/** The rows that a batch can act on. */
internal fun booksOf(rows: List<LibraryRow>): List<LibraryRow> = rows.filter { it.item.mediaType == MediaType.BOOK }

/**
 * The library whose collections can hold the picked books, or null when there is none.
 *
 * The server refuses a book in a collection of another library, and an author's page can hold
 * books of two libraries. Such a mix has no collection to offer.
 */
internal fun collectionLibraryOf(rows: List<LibraryRow>): String? =
    booksOf(rows).map { it.item.libraryId }.distinct().singleOrNull()

/** What the bar has to know about a selection of items. */
internal fun itemSelectionFacts(rows: List<LibraryRow>): SelectionFacts {
    val books = booksOf(rows)
    return SelectionFacts(
        canAct = books.isNotEmpty(),
        finishing = markBooksFinishedTarget(books),
        canRemoveDownloads = books.any { it.isDownloaded },
        canAddToCollection = collectionLibraryOf(rows) != null,
    )
}

/**
 * Whether the bar's one marking action should finish the picked books or un-finish them.
 *
 * The rule of the episode list's [markFinishedTarget]: finishing is the offer unless every
 * book picked is already finished, the only selection where it would do nothing. An empty
 * selection reads as finishing too, because the button is disabled there, and a disabled
 * "Mark as not finished" invites the wrong guess.
 */
internal fun markBooksFinishedTarget(rows: List<LibraryRow>): Boolean =
    rows.isEmpty() || rows.any { !it.isFinished }

/** The bar's actions for a grid of items. */
internal fun itemSelectionActions(
    selected: List<LibraryRow>,
    actions: LibrarySelectionActions,
    onOpenCollectionPicker: () -> Unit,
): List<SelectionAction> = selectionActions(
    facts = itemSelectionFacts(selected),
    onSetFinished = actions.onSetFinished,
    onDownload = actions.onDownload,
    onAddToQueue = actions.onAddToQueue,
    onPlayNext = actions.onPlayNext,
    onAddToCollection = onOpenCollectionPicker,
    onRemoveDownloads = actions.onRemoveDownloads,
)

/**
 * The collection picker of a selection.
 *
 * The collections pull is the heaviest request the app makes, so it is tied to opening the
 * picker rather than to entering selection mode.
 */
@Composable
internal fun SelectionCollectionPicker(
    collections: List<CollectionChoice>,
    actions: LibrarySelectionActions,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) { actions.onCollectionPickerOpened() }
    CollectionPickerDialog(
        collections = collections,
        title = "Add to collection",
        showTicks = false,
        dismissLabel = "Cancel",
        onPick = { choice ->
            onDismiss()
            actions.onAddToCollection(choice.id)
        },
        onDismiss = onDismiss,
    )
}

/**
 * The frame of a page that is one grid of items: an author, a series, a narrator or a
 * collection. It holds the top bar, the selection bar that takes its place, the snackbars
 * and the collection picker, so that these pages cannot differ in them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemGroupPage(
    title: String,
    onBack: () -> Unit,
    rows: List<LibraryRow>,
    selection: Selection,
    collections: List<CollectionChoice>,
    batch: ItemBatch,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val message by batch.message.collectAsStateWithLifecycle()
    val pendingUndo by batch.undo.collectAsStateWithLifecycle()
    // Not saveable: it lists what Room holds now, and a rotation that closes it loses a tap.
    var showCollectionPicker by remember { mutableStateOf(false) }

    // Back leaves the selection first, as in every list.
    BackHandler(enabled = selection.active) { batch.clear() }

    LaunchedEffect(message) {
        val note = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(note)
        batch.message.value = null
    }
    UndoNotice(pendingUndo, snackbarHostState, onUndo = batch::undo, onDismiss = batch::dismissUndo)

    val actions = LibrarySelectionActions(
        onToggle = batch::toggle,
        onClear = batch::clear,
        onSelectAll = { batch.selectAll(rows) },
        onDownload = batch::download,
        onAddToQueue = batch::addToQueue,
        onSetFinished = batch::setFinished,
        onPlayNext = batch::playNext,
        onRemoveDownloads = batch::removeDownloads,
        onAddToCollection = { id -> batch.addToCollection(id, collections.firstOrNull { it.id == id }?.name) },
        onCollectionPickerOpened = batch::refreshCollections,
    )

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (selection.active) {
                val selected = rows.filter { it.item.id in selection.ids }
                SelectionTopBar(
                    selectedCount = selected.size,
                    onClear = actions.onClear,
                    onSelectAll = actions.onSelectAll,
                    actions = itemSelectionActions(selected, actions) { showCollectionPicker = true },
                )
            } else {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
            }
        },
    ) { padding ->
        content(Modifier.fillMaxSize().padding(padding))
    }

    // A picker left open after the selection has gone would add nothing to somewhere.
    LaunchedEffect(selection.active) {
        if (!selection.active) showCollectionPicker = false
    }
    if (showCollectionPicker) {
        SelectionCollectionPicker(collections, actions, onDismiss = { showCollectionPicker = false })
    }
}
