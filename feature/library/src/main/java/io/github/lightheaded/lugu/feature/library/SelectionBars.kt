package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.ui.reservedSpace

/** One thing that can be done to a selection. */
data class SelectionAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
)

/** What the picked rows are, as far as the bar has to know. */
internal data class SelectionFacts(
    /** Something is picked that the common actions can act on. */
    val canAct: Boolean,
    /** The one marking action finishes, rather than takes the mark off. */
    val finishing: Boolean,
    val canRemoveDownloads: Boolean,
    val canAddToCollection: Boolean = false,
)

/**
 * The actions on a selection, with the same words, icons and order in every list.
 *
 * A list that has no use for an action leaves it null, and the others keep their order. An
 * action that is of no use to these rows only greys out, so the bar does not change shape
 * while the listener picks.
 *
 * Marking is one action rather than two. Which way it goes is in [SelectionFacts.finishing].
 */
internal fun selectionActions(
    facts: SelectionFacts,
    onSetFinished: (Boolean) -> Unit,
    onAddToQueue: () -> Unit,
    onPlayNext: () -> Unit,
    onRemoveDownloads: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onAddToCollection: (() -> Unit)? = null,
): List<SelectionAction> = listOfNotNull(
    SelectionAction(
        if (facts.finishing) "Mark as finished" else "Mark as not finished",
        if (facts.finishing) Icons.Default.DoneAll else Icons.Default.RemoveDone,
        { onSetFinished(facts.finishing) },
        facts.canAct,
    ),
    onDownload?.let { SelectionAction("Download", Icons.Default.Download, it, facts.canAct) },
    SelectionAction("Add to queue", Icons.AutoMirrored.Filled.PlaylistAdd, onAddToQueue, facts.canAct),
    SelectionAction("Play next", Icons.AutoMirrored.Filled.PlaylistPlay, onPlayNext, facts.canAct),
    onAddToCollection?.let {
        SelectionAction("Add to collection", Icons.Default.LibraryAdd, it, facts.canAddToCollection)
    },
    SelectionAction("Remove download", Icons.Default.Delete, onRemoveDownloads, facts.canRemoveDownloads),
)

/** The most action icons that leave the count its room on a narrow phone. */
private const val MAX_ICONS = 4

/**
 * Which actions the bar draws as icons. The rest go behind "More actions", with their names.
 * The menu takes the place of an icon, so the bar never holds more than [MAX_ICONS].
 */
internal fun <T> splitForBar(actions: List<T>): Pair<List<T>, List<T>> =
    if (actions.size <= MAX_ICONS) {
        actions to emptyList()
    } else {
        actions.take(MAX_ICONS - 1) to actions.drop(MAX_ICONS - 1)
    }

/**
 * The bar that appears once rows are selected, on a screen with no top bar of its own.
 *
 * Selection is a property of a *list*, not of one screen: downloading eight episodes,
 * clearing five queue entries and marking three books finished are the same interaction
 * wearing three hats. This is that interaction, once. A screen with a top bar puts
 * [SelectionTopBar] in its place.
 *
 * The count leads and the close button is on the left, where the back affordance lives —
 * getting out of selection mode has to be the easiest thing on the bar, because the most
 * common way into it is by accident.
 */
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LeaveSelection(onClear)
            SelectedCount(selectedCount, Modifier.weight(1f))
            SelectionIcons(actions, onSelectAll)
        }
    }
}

/**
 * [content], or [bar] drawn over it while a selection runs.
 *
 * The content keeps its space under the bar, so the start of a selection moves nothing, and
 * the row under the finger stays under the finger. The bar takes every touch meant for the
 * content, and a screen reader does not find the content under it. So only controls that
 * have no use during a selection go in here.
 */
@Composable
internal fun SelectionSlot(
    selectionActive: Boolean,
    bar: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Box(if (selectionActive) Modifier.reservedSpace(visible = false) else Modifier) { content() }
        if (selectionActive) bar(Modifier.matchParentSize())
    }
}

/**
 * The end of a list row: its own [controls], or a tick in the same space while a selection
 * runs.
 *
 * The space is fixed, so the text beside it never wraps in another way and no row changes
 * its height. The controls are not drawn during a selection at all: a bar that acts on eight
 * rows and a button that acts on one, side by side, is a trap. The tick is not clickable on
 * its own, because the whole row toggles.
 */
@Composable
internal fun RowTrailingSlot(
    selectionActive: Boolean,
    isSelected: Boolean,
    size: DpSize,
    modifier: Modifier = Modifier,
    controls: @Composable RowScope.() -> Unit,
) {
    Box(
        modifier = modifier.width(size.width).heightIn(min = size.height),
        contentAlignment = Alignment.CenterEnd,
    ) {
        if (selectionActive) {
            Checkbox(checked = isSelected, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, content = controls)
        }
    }
}

/**
 * The same bar in the place of a screen's top bar.
 *
 * It is a [TopAppBar] too, so it has the height and the insets of the bar it replaces, and
 * nothing under it moves when a selection starts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(
    selectedCount: Int,
    onClear: () -> Unit,
    actions: List<SelectionAction>,
    modifier: Modifier = Modifier,
    onSelectAll: (() -> Unit)? = null,
) {
    TopAppBar(
        title = { SelectedCount(selectedCount) },
        navigationIcon = { LeaveSelection(onClear) },
        actions = { SelectionIcons(actions, onSelectAll) },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
        modifier = modifier,
    )
}

@Composable
private fun LeaveSelection(onClear: () -> Unit) {
    IconButton(onClick = onClear) {
        Icon(Icons.Default.Close, contentDescription = "Leave selection")
    }
}

@Composable
private fun SelectedCount(count: Int, modifier: Modifier = Modifier) {
    Text(
        "$count selected",
        style = MaterialTheme.typography.titleSmall,
        // One line at every width: a wrapped count would make the bar taller.
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionIcons(actions: List<SelectionAction>, onSelectAll: (() -> Unit)?) {
    onSelectAll?.let {
        IconButton(onClick = it) {
            Icon(Icons.Default.SelectAll, contentDescription = "Select all")
        }
    }
    val (icons, more) = splitForBar(actions)
    icons.forEach { action ->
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
    if (more.isNotEmpty()) {
        var expanded by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { expanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "More actions")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                more.forEach { action ->
                    DropdownMenuItem(
                        text = { Text(action.label) },
                        leadingIcon = { Icon(action.icon, contentDescription = null) },
                        enabled = action.enabled,
                        onClick = {
                            expanded = false
                            action.onClick()
                        },
                    )
                }
            }
        }
    }
}
