package io.github.lightheaded.lugu.feature.library

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/** The touch target of the drag handle, which is the first thing in a queue row. */
internal val QUEUE_HANDLE_SIZE = 48.dp

internal const val QUEUE_HANDLE_TAG = "queue-drag-handle"

/** How near an edge the held row starts to scroll the list. */
private val EDGE_ZONE = 72.dp

/** The scroll speed at the edge itself, for each second. About twelve rows. */
private val EDGE_SPEED = 800.dp

/** A late frame must not throw the list further than the listener can follow. */
private const val LONGEST_FRAME_SEC = 0.032f

/** One laid-out row: its index in the list, and its place in the viewport. */
internal data class RowSlot(val index: Int, val top: Int, val size: Int) {
    val centre: Float get() = top + size / 2f
}

/**
 * The index that the held row takes when its top is drawn at [heldTop].
 *
 * The row passes another one when its leading edge crosses the middle of that one. With
 * rows of different heights, a rule on the middle of the held row could swap a pair back
 * and forth while the finger holds still. This one can not.
 */
internal fun dragTargetIndex(held: RowSlot, heldTop: Float, rows: List<RowSlot>): Int {
    val heldBottom = heldTop + held.size
    val below = rows.filter { it.index > held.index && it.centre < heldBottom }.maxOfOrNull { it.index }
    val above = rows.filter { it.index < held.index && it.centre > heldTop }.minOfOrNull { it.index }
    return below ?: above ?: held.index
}

/**
 * Where the rows of [order] are, from the rows that the list drew last: their [sizes] by
 * key, from [firstIndex] at [firstTop].
 *
 * The list draws a new order one frame late, and the finger can send more than one event
 * in a frame. So the places come from the order as it is now, and not from the drawing.
 */
internal fun slotsOf(
    order: List<String>,
    firstIndex: Int,
    firstTop: Int,
    sizes: List<Pair<Any, Int>>,
): List<RowSlot> {
    val byKey = sizes.toMap()
    var top = firstTop
    return sizes.mapIndexedNotNull { offset, (_, drawnSize) ->
        val index = firstIndex + offset
        val key = order.getOrNull(index) ?: return@mapIndexedNotNull null
        RowSlot(index, top, byKey[key] ?: drawnSize).also { top += it.size }
    }
}

/**
 * How fast the list scrolls while a row is held, in the unit of [maxSpeed]. Below zero is
 * towards the top. Zero outside the [zone] at each edge, and faster nearer the edge.
 */
internal fun edgeScrollSpeed(
    heldTop: Float,
    heldBottom: Float,
    viewportStart: Float,
    viewportEnd: Float,
    zone: Float,
    maxSpeed: Float,
): Float {
    if (zone <= 0f) return 0f
    val up = (1f - (heldTop - viewportStart) / zone).coerceIn(0f, 1f)
    val down = (1f - (viewportEnd - heldBottom) / zone).coerceIn(0f, 1f)
    return (down - up) * maxSpeed
}

/**
 * The [working] order of a drag after the queue changed to [live] under it. What left the
 * queue goes, and what arrived goes after the row that it follows in the queue.
 */
internal fun reconcileOrder(working: List<String>, live: List<String>): List<String> {
    val queued = live.toSet()
    val result = working.filterTo(mutableListOf()) { it in queued }
    val known = result.toMutableSet()
    live.forEachIndexed { index, key ->
        if (known.add(key)) {
            result.add(if (index == 0) 0 else result.indexOf(live[index - 1]) + 1, key)
        }
    }
    return result
}

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
    toMutableList().apply { add(to, removeAt(from)) }

/**
 * The drag of one queue row.
 *
 * Rows are named by key throughout. An index is only right for one layout of the list, and
 * the queue can lose or gain an entry while a row is held.
 *
 * The place of the held row is kept as the place of the finger, not as a sum of movements.
 * So the row stays under the finger when the list scrolls or changes below it.
 */
@Stable
internal class QueueReorder(private val listState: LazyListState) {

    /** An [order] that is ahead of the database, and the queue it was made from. */
    private data class Working(val order: List<String>, val queued: List<String>)

    private var working by mutableStateOf<Working?>(null)

    var heldKey by mutableStateOf<String?>(null)
        private set

    private var fingerY by mutableFloatStateOf(0f)
    private var highestY = 0f
    private var lowestY = 0f

    /** Where in the row the finger took it. */
    private var grab = 0f
    private var heldSize = 0

    /**
     * What the list shows. After a drop the working order stays until the database answers,
     * so that the row does not jump back for a moment.
     */
    fun shown(queued: List<String>): List<String> {
        val now = working
        return when {
            now == null -> queued
            now.queued == queued -> now.order
            heldKey in queued -> reconcileOrder(now.order, queued)
            else -> queued
        }
    }

    fun onQueueChanged(queued: List<String>) {
        val now = working ?: return
        if (now.queued == queued) return
        // The held row can be the one that left. Then there is nothing to drag any more.
        if (heldKey in queued) working = Working(reconcileOrder(now.order, queued), queued) else cancel()
    }

    /** Takes the row at [y]. Returns false if there is none. */
    fun pickUp(y: Float, queued: List<String>): Boolean {
        val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
        val key = hit?.key as? String ?: return false
        if (key !in queued) return false
        working = Working(shown(queued), queued)
        fingerY = y
        highestY = y
        lowestY = y
        grab = y - hit.offset
        heldSize = hit.size
        heldKey = key
        return true
    }

    fun dragTo(y: Float) {
        fingerY = y
        highestY = minOf(highestY, y)
        lowestY = maxOf(lowestY, y)
    }

    /** Moves the held row in the order to where it is drawn. True if it passed another row. */
    fun settle(): Boolean {
        val key = heldKey ?: return false
        val now = working ?: return false
        val from = now.order.indexOf(key)
        if (from < 0) return false
        val visible = listState.layoutInfo.visibleItemsInfo
        val rows = slotsOf(
            order = now.order,
            firstIndex = visible.firstOrNull()?.index ?: return false,
            firstTop = visible.first().offset,
            sizes = visible.map { it.key to it.size },
        )
        val held = rows.firstOrNull { it.index == from }
        val to = if (held != null) {
            dragTargetIndex(held, heldTop(), rows)
        } else {
            // A change of the queue put the row out of sight: bring it back to the finger.
            rows.firstOrNull { fingerY >= it.top && fingerY < it.top + it.size }?.index ?: return false
        }
        if (to == from) return false
        // The list keeps its first visible row in place by key. If that row is one of those
        // that move, the list would scroll after it, so hold the place by index instead.
        if (minOf(from, to) <= listState.firstVisibleItemIndex) {
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        working = now.copy(order = now.order.moved(from, to))
        return true
    }

    /** Something that changes with each drawing of the list, or null while no row is held. */
    fun drawnWhileHeld(): Any? = if (heldKey == null) null else listState.layoutInfo

    /** The top of the held row as drawn. It follows the finger, and stays in the list. */
    private fun heldTop(): Float {
        val info = listState.layoutInfo
        val first = info.viewportStartOffset.toFloat()
        val last = (info.viewportEndOffset - heldSize).toFloat().coerceAtLeast(first)
        return (fingerY - grab).coerceIn(first, last)
    }

    /** How far the held row is drawn from its slot in the list. */
    fun heldTranslation(): Float {
        val slot = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == heldKey } ?: return 0f
        return heldTop() - slot.offset
    }

    /**
     * The scroll speed that the held row asks for now, zero at the end of the list.
     *
     * Only towards an edge that the finger moved to by [slop]. The first row in view is at
     * the edge already when it is picked up, and that alone must not scroll the list.
     */
    fun scrollSpeed(zone: Float, maxSpeed: Float, slop: Float): Float {
        if (heldKey == null) return 0f
        val info = listState.layoutInfo
        val top = heldTop()
        val start = info.viewportStartOffset.toFloat()
        val end = info.viewportEndOffset.toFloat()
        // In a low window the two zones must not meet.
        val speed = edgeScrollSpeed(top, top + heldSize, start, end, minOf(zone, (end - start) / 4), maxSpeed)
        return when {
            speed < 0f && listState.canScrollBackward && fingerY < lowestY - slop -> speed
            speed > 0f && listState.canScrollForward && fingerY > highestY + slop -> speed
            else -> 0f
        }
    }

    /** Scrolls the list under the held row. True if the row passed another one. */
    fun scrollBy(delta: Float): Boolean {
        val key = heldKey ?: return false
        val index = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.index
        // Not while the last move waits to be drawn: the list would anchor to its old order.
        if (index != null && index != working?.order?.indexOf(key)) return false
        listState.dispatchRawDelta(delta)
        return settle()
    }

    /** Lets the row go. Returns its key and the new order, or null if nothing moved. */
    fun drop(): Pair<String, List<String>>? {
        val key = heldKey
        val now = working
        heldKey = null
        if (key == null || now == null || now.order == now.queued) {
            working = null
            return null
        }
        return key to now.order
    }

    /** Lets the row go and shows the order of the queue again. */
    fun cancel() {
        heldKey = null
        working = null
    }
}

/**
 * Picks up a row by its handle at once, or by a long press anywhere on it.
 *
 * One detector for both, on the list and not on the rows. Two detectors would compete for
 * the same finger, and a row that scrolls out of view would take its detector with it. It
 * reads each event before the list and the rows do: a held row must not scroll the list,
 * and the release must not count as a tap.
 */
@Composable
internal fun Modifier.reorderByDrag(
    reorder: QueueReorder,
    enabled: Boolean,
    queued: List<String>,
    onMove: (key: String, order: List<String>) -> Unit,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val currentQueued by rememberUpdatedState(queued)
    val currentOnMove by rememberUpdatedState(onMove)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = LocalDensity.current

    LaunchedEffect(reorder, density) {
        val zone = with(density) { EDGE_ZONE.toPx() }
        val maxSpeed = with(density) { EDGE_SPEED.toPx() }
        val slop = with(density) { 8.dp.toPx() }
        // Frames run only while there is something to scroll.
        snapshotFlow { reorder.scrollSpeed(zone, maxSpeed, slop) != 0f }.distinctUntilChanged().collectLatest { scrolls ->
            if (!scrolls) return@collectLatest
            var last = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    val seconds = ((now - last) / 1e9f).coerceAtMost(LONGEST_FRAME_SEC)
                    last = now
                    val passed = reorder.scrollBy(reorder.scrollSpeed(zone, maxSpeed, slop) * seconds)
                    if (passed) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
        }
    }

    // A queue change moves the rows under a finger that holds still.
    LaunchedEffect(reorder) {
        snapshotFlow { reorder.drawnWhileHeld() }.collect { if (it != null) reorder.settle() }
    }

    if (!enabled) return this
    return pointerInput(reorder, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val fromStart = if (rtl) size.width - down.position.x else down.position.x
            if (!awaitPickUp(down, onHandle = fromStart < QUEUE_HANDLE_SIZE.toPx())) return@awaitEachGesture
            if (!reorder.pickUp(down.position.y, currentQueued)) return@awaitEachGesture
            // Felt, so the finger knows the row is held before it moves.
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    // Consumed before it came here: the system took the gesture away.
                    val taken = change.isConsumed
                    event.changes.forEach { it.consume() }
                    if (taken) break
                    if (change.changedToUpIgnoreConsumed()) {
                        released = true
                        break
                    }
                    reorder.dragTo(change.position.y)
                    if (reorder.settle()) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
                if (released) reorder.drop()?.let { (key, order) -> currentOnMove(key, order) }
            } finally {
                // Also when the detector itself goes, as it does when selection starts.
                if (!released) reorder.cancel()
            }
        }
    }
}

/** True when the finger [down] picks a row up: a movement on the handle, or a long press. */
private suspend fun AwaitPointerEventScope.awaitPickUp(down: PointerInputChange, onHandle: Boolean): Boolean =
    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var picked: Boolean? = null
        while (picked == null) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
            if (change == null || change.isConsumed || !change.pressed) {
                picked = false
            } else if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                if (onHandle) change.consume()
                picked = onHandle
            }
        }
        picked
    } ?: true
