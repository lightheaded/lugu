package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lightheaded.lugu.core.ui.Status
import io.github.lightheaded.lugu.core.model.GroupSort
import io.github.lightheaded.lugu.core.model.ItemSort
import io.github.lightheaded.lugu.core.model.ListFilter
import io.github.lightheaded.lugu.core.model.MediaType
import io.github.lightheaded.lugu.core.ui.StatusStrip

/**
 * The collections of the library in view.
 *
 * A fourth way into the library, alongside author, series and narrator — and the one most
 * likely to be what somebody is actually looking for, because it is the only grouping a
 * person made rather than one the metadata implies.
 *
 * The list draws from the mirror, so it is here on a cold start with no network. Only the
 * refresh behind it needs the server, and when that fails it says so in the status line
 * under the top bar rather than by emptying the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionsScreen(
    onBack: () -> Unit,
    onOpenCollection: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CollectionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val queryText by viewModel.queryText.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Collections") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // A button rather than a pull gesture, because the list is often only a
                    // few rows tall and there is nothing to pull. It stands in for the
                    // refresh the app has just declined to make on its own: opening this
                    // screen twice in a minute does not re-fetch several megabytes.
                    //
                    // It stays put while the refresh runs, greyed rather than replaced by a
                    // spinner. Swapping the two moved the button — they are not the same
                    // width — so the control someone had just pressed jumped under their
                    // finger. That a refresh is running is said under the bar instead.
                    IconButton(
                        onClick = { viewModel.refresh(force = true) },
                        enabled = !state.isSyncing,
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                },
            )
        },
    ) { padding ->
        CollectionsList(
            state = state,
            queryText = queryText,
            onQueryChange = viewModel::setQuery,
            onSortSelected = viewModel::setSort,
            onOpenCollection = onOpenCollection,
            status = state.error?.let { Status.Problem(it) }
                ?: Status.Working("Refreshing collections").takeIf { state.isSyncing },
            onDismissStatus = viewModel::dismissError,
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

@Composable
private fun CollectionsList(
    state: CollectionsUiState,
    queryText: String,
    onQueryChange: (String) -> Unit,
    onSortSelected: (GroupSort) -> Unit,
    onOpenCollection: (String) -> Unit,
    status: Status?,
    onDismissStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        // The box is offered only once the list is long enough to need it, which is the
        // opposite of the author page: there are hundreds of authors and rarely more
        // than a few collections. The sort chip shows whenever there are two to order.
        // A collection has no filter: the filters ask about the listening state of one
        // book, and a collection holds many. They are on the collection's own page.
        if (state.total > 1 || queryText.isNotEmpty()) {
            ListControlsBar(
                query = queryText,
                onQueryChange = onQueryChange,
                searchPlaceholder = "Search collections",
                sortOptions = groupListSortOptions(MediaType.BOOK),
                selectedSortId = state.sort.id,
                onSortSelected = { onSortSelected(GroupSort.fromId(it)) },
                filters = emptyList(),
                selectedFilter = ListFilter.ALL,
                onFilterSelected = {},
                showSearch = searchEarnsItsPlace(state.total) || queryText.isNotEmpty(),
            )
        }

        // The status line covers the list only, not the controls above it: a strip that
        // shows a failure is clickable, and over the search box it would take its touches.
        // Overlaid rather than placed in the column, so that a refresh starting and a
        // failure appearing do not shift the list underneath.
        Box(Modifier.fillMaxSize()) {
            if (state.collections.isEmpty()) {
                Box(
                    Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Text(
                        emptyCollectionsLine(state.total, state.query),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 32.dp),
                ) {
                    items(state.collections, key = { it.id }) { collection ->
                        ListItem(
                            headlineContent = {
                                Text(collection.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = { Text(collectionCountLine(collection.itemCount)) },
                            modifier = Modifier.clickable { onOpenCollection(collection.id) },
                        )
                    }
                }
            }

            StatusStrip(
                status = status,
                onDismiss = onDismissStatus,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

/**
 * One collection, as a grid of the same cards the library grid uses.
 *
 * The cover is how people recognise a book they own, and a page that looked nothing like
 * the grid it was reached from would have to be learned separately — the same reasoning as
 * the author and series pages, and the same [ItemGroupContent].
 *
 * It opens in the collection's own order, and the sort chip says so: "Collection order".
 * The other orders change only the view on this phone. The app cannot save an order back
 * to the server, so none of them claims to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionScreen(
    onBack: () -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CollectionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val queryText by viewModel.queryText.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        CollectionContent(
            state = state,
            queryText = queryText,
            onQueryChange = viewModel::setQuery,
            onSortSelected = viewModel::setSort,
            onFilterSelected = viewModel::setFilter,
            coverUrlFor = { viewModel.coverUrl(it) },
            onOpenItem = onOpenItem,
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/** The page under its top bar, from plain state, so that a screenshot test can draw it. */
@Composable
internal fun CollectionContent(
    state: CollectionUiState,
    queryText: String,
    onQueryChange: (String) -> Unit,
    onSortSelected: (ItemSort) -> Unit,
    onFilterSelected: (ListFilter) -> Unit,
    coverUrlFor: (String) -> String?,
    onOpenItem: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ItemGroupContent(
        rows = state.rows,
        total = state.total,
        loaded = state.loaded,
        queryText = queryText,
        onQueryChange = onQueryChange,
        sortOptions = COLLECTION_SORT_OPTIONS,
        selectedSortId = state.sort.id,
        onSortSelected = { onSortSelected(ItemSort.fromId(it, ItemSort.ARRANGED)) },
        filter = state.filter,
        onFilterSelected = onFilterSelected,
        nothingThere = "Nothing in this collection. Add books from a book's page, or select " +
            "them in the Library tab.",
        coverUrlFor = coverUrlFor,
        onOpenItem = onOpenItem,
        modifier = modifier,
    )
}
