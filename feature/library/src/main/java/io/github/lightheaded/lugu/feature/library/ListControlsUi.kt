package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.ListFilter

/**
 * One choice in a sort menu, as the bar renders it.
 *
 * Deliberately not typed to `ItemSort` or `EpisodeSort`: the two lists sort by different
 * things, and a bar that knows about both would need a branch per screen. It takes ids
 * and labels, and the screen turns the id back into whatever enum it uses.
 */
data class SortOption(val id: String, val label: String)

/**
 * Search, sort and filter, in the one place every long list needs them.
 *
 * Built once and shared because these are the same three questions on every list in the
 * app: the library grid, the author, series and narrator pages, a collection, the episode
 * lists and the downloads screen. Separate implementations are how screens end up
 * disagreeing about what "in progress" means.
 *
 * Search is a plain box rather than an icon that expands: on a list you are filtering it
 * is the control used most, and hiding the most-used control behind a tap to save a row
 * of height is a bad trade.
 */
@Composable
fun ListControlsBar(
    query: String,
    onQueryChange: (String) -> Unit,
    searchPlaceholder: String,
    sortOptions: List<SortOption>,
    selectedSortId: String,
    onSortSelected: (String) -> Unit,
    filters: List<ListFilter>,
    selectedFilter: ListFilter,
    onFilterSelected: (ListFilter) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * What a filter is called *here*.
     *
     * The set is shared and the words are not always. "In progress" on a list of books
     * means part-listened; on the downloads screen the same filter is answering a question
     * about bytes, and a chip that reads the same and means something else is the kind of
     * ambiguity nobody reports and everybody misreads.
     */
    labelFor: (ListFilter) -> String = { it.label },
    /**
     * The full breadth of the search, for a reader who cannot see the box.
     *
     * [searchPlaceholder] must stay short, because the box is the one control in the row
     * that gives way. That leaves nothing on screen to say which fields a query reaches.
     * A screen reader has no width limit, so it gets the whole list here. Where this is
     * null, the label is the spoken name, which is correct for a box that searches the one
     * obvious thing.
     */
    searchDescription: String? = null,
    /** Side padding of the bar. A caller inside an already padded list passes 0. */
    horizontalPadding: Dp = 16.dp,
    /**
     * Whether the search box is drawn. A short list of names leaves it out, because a box
     * over a few rows finds nothing the eye does not (see [searchEarnsItsPlace]). The sort
     * chip then keeps its place at the end of the row.
     */
    showSearch: Boolean = true,
) {
    Column(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!showSearch) Spacer(Modifier.weight(1f))
            if (showSearch) OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                // Ellipsis, not the default hard clip. The label is the only text in this
                // row that must give way, because it is the only child with a weight: the
                // sort chip takes its natural width first, so a long ordering name makes
                // the box narrower. A clipped label ends in half a letter and reads as a
                // complete word, which is worse than a label that shows it was cut.
                label = { Text(searchPlaceholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search")
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .then(
                        searchDescription?.let { spoken ->
                            Modifier.semantics { contentDescription = spoken }
                        } ?: Modifier,
                    ),
            )
            SortMenu(
                options = sortOptions,
                selectedId = selectedSortId,
                onSelected = onSortSelected,
            )
        }

        // A list of names has no filter, and an empty row of chips would still take room.
        if (filters.isNotEmpty()) LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filters, key = { it.id }) { filter ->
                FilterChip(
                    selected = filter == selectedFilter,
                    onClick = { onFilterSelected(filter) },
                    label = {
                        Text(
                            labelFor(filter),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
    }
}

/** The current ordering is on the chip, so nobody has to open the menu to find out. */
@Composable
private fun SortMenu(options: List<SortOption>, selectedId: String, onSelected: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.id == selectedId } ?: options.firstOrNull()

    Box {
        AssistChip(
            onClick = { expanded = true },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = null) },
            label = {
                Text(
                    current?.label.orEmpty(),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                val isCurrent = option.id == current?.id
                DropdownMenuItem(
                    text = { Text(option.label) },
                    onClick = {
                        expanded = false
                        onSelected(option.id)
                    },
                    // The tick is for the eye; the reader hears "selected" instead.
                    trailingIcon = if (isCurrent) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = isCurrent },
                )
            }
        }
    }
}

/** One thing that can be done to a selection. */
data class SelectionAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

/**
 * The bar that appears once rows are selected.
 *
 * Selection is a property of a *list*, not of one screen: downloading eight episodes,
 * clearing five queue entries and marking three books finished are the same interaction
 * wearing three hats. This is that interaction, once.
 *
 * The count leads and the close button is on the left, where the back affordance lives —
 * getting out of selection mode has to be the easiest thing on the bar, because the most
 * common way into it is by accident.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(
    selectedCount: Int,
    onClear: () -> Unit,
    actions: List<SelectionAction>,
    modifier: Modifier = Modifier,
    onSelectAll: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClear) {
                Icon(Icons.Default.Close, contentDescription = "Leave selection")
            }
            Text(
                "$selectedCount selected",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            onSelectAll?.let {
                IconButton(onClick = it) {
                    Icon(Icons.Default.SelectAll, contentDescription = "Select all")
                }
            }
            actions.forEach { action ->
                // An icon alone does not say what it does; a long press shows the name.
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                        TooltipAnchorPosition.Above,
                    ),
                    tooltip = { PlainTooltip { Text(action.label) } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(onClick = action.onClick, enabled = action.enabled) {
                        Icon(action.icon, contentDescription = action.label)
                    }
                }
            }
        }
    }
}
