package io.github.lightheaded.lugu.core.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * Lets a cover travel from the card that was tapped to the page it opens, and back.
 *
 * Put it around the `NavHost`, and [CoverTravelScreen] around each destination that takes
 * part. A card then says that it [leaves][coverLeaves], and a page that the cover
 * [arrives][coverArrives]. Outside this host, in a test or a preview, both do nothing.
 */
@Composable
fun CoverTravelHost(content: @Composable () -> Unit) {
    SharedTransitionLayout {
        val travel = remember(this) { CoverTravel(this) }
        CompositionLocalProvider(LocalCoverTravel provides travel, content = content)
    }
}

/**
 * One destination of the `NavHost`.
 *
 * [entryId] is the id of its back stack entry, which makes a card on this screen different
 * from the same card on another copy of the screen. [arrivingItemId] is the item whose page
 * this is, or null for a screen of cards.
 *
 * With "remove animations" on, covers do not travel. The system then ends every timed
 * animation at once by itself, but a predictive back follows the finger and not a clock.
 */
@Composable
fun AnimatedContentScope.CoverTravelScreen(
    entryId: String,
    arrivingItemId: String? = null,
    content: @Composable () -> Unit,
) {
    val travel = LocalCoverTravel.current
    // Kept with the entry, so that Back finds the card again after a rotation too.
    val cameFrom = rememberSaveable { arrivingItemId?.let { travel?.departure?.takeFor(it) }.orEmpty() }
        .ifEmpty { null }
    // Asked again at each transition, because the setting can change while the app runs.
    val animates = remember(transition.targetState) { ValueAnimator.areAnimatorsEnabled() }
    val stop = remember(travel, animates, cameFrom, entryId) {
        if (travel == null || !animates) null else CoverStop(travel, this, entryId, cameFrom)
    }
    CompositionLocalProvider(LocalCoverStop provides stop, content = content)
}

/** What a tap on a card must do before it opens the page. */
@Composable
fun rememberCoverDeparture(slot: String?, itemId: String): () -> Unit {
    val stop = LocalCoverStop.current
    return remember(stop, slot, itemId) {
        { if (stop != null && slot != null) stop.travel.departure.set(itemId, stop.keyOf(slot, itemId)) }
    }
}

/**
 * Marks the cover of [itemId] on a card.
 *
 * [slot] is the place on the screen: the name of the shelf, or the grid. One book can be on
 * several shelves at once, and two covers with one key would fight for the same journey. Null
 * for a card that opens something other than the item's own page.
 */
@Composable
fun Modifier.coverLeaves(slot: String?, itemId: String): Modifier {
    val stop = LocalCoverStop.current ?: return this
    return if (slot == null) this else travels(stop, stop.keyOf(slot, itemId))
}

/** Marks the cover on the item's own page. It travels only if a card opened the page. */
@Composable
fun Modifier.coverArrives(): Modifier {
    val stop = LocalCoverStop.current ?: return this
    return stop.cameFrom?.let { travels(stop, it) } ?: this
}

@Composable
private fun Modifier.travels(stop: CoverStop, key: String): Modifier = with(stop.travel.scope) {
    this@travels.sharedElement(
        sharedContentState = rememberSharedContentState(key),
        animatedVisibilityScope = stop.visibility,
        boundsTransform = COVER_PATH,
    )
}

/**
 * The card that was tapped last.
 *
 * The page that opens takes it, one time. A tap that opened no page leaves it here, so it
 * counts only for a page of the same item.
 */
internal class CoverDeparture {
    private var itemId: String? = null
    private var key: String? = null

    fun set(itemId: String, key: String) {
        this.itemId = itemId
        this.key = key
    }

    fun takeFor(itemId: String): String? {
        val found = key.takeIf { this.itemId == itemId }
        this.itemId = null
        key = null
        return found
    }
}

private class CoverTravel(val scope: SharedTransitionScope) {
    val departure = CoverDeparture()
}

private class CoverStop(
    val travel: CoverTravel,
    val visibility: AnimatedVisibilityScope,
    val entryId: String,
    /** The key of the card that opened this page. */
    val cameFrom: String?,
) {
    fun keyOf(slot: String, itemId: String): String = "$entryId/$slot/$itemId"
}

private val LocalCoverTravel = staticCompositionLocalOf<CoverTravel?> { null }
private val LocalCoverStop = staticCompositionLocalOf<CoverStop?> { null }

/** As long as the pages take to change, so the cover and its page arrive together. */
private const val COVER_TRAVEL_MS = 230
private val COVER_PATH = BoundsTransform { _, _ -> tween(COVER_TRAVEL_MS) }
