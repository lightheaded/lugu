package io.github.lightheaded.lugu.feature.player

import io.github.lightheaded.lugu.core.sync.BrowseKind
import io.github.lightheaded.lugu.playback.NowPlaying

/**
 * Where a tap on the player leads.
 *
 * The player knows what is playing but not the routes of the app, so it names a page and
 * the nav graph turns the name into a route. Kept as a value, not as a lambda call inside
 * the layout, so that a test can ask "where does this tap go" without a Hilt view model.
 */
sealed interface PlayerLink {
    /** The page of a book or of a podcast show. */
    data class Item(val itemId: String) : PlayerLink

    /** The page of one podcast episode. */
    data class Episode(val itemId: String, val episodeId: String) : PlayerLink

    /** A browse group: an author, a narrator or a series, by [BrowseKind.id]. */
    data class Group(val kind: String, val name: String) : PlayerLink
}

/**
 * The cover and the title lead to the thing that plays.
 *
 * For an episode that is the episode page, not the show. The show page made the listener
 * find the episode again in a list of hundreds (issue #2).
 */
internal fun titleLink(itemId: String, episodeId: String?): PlayerLink =
    if (episodeId != null) PlayerLink.Episode(itemId, episodeId) else PlayerLink.Item(itemId)

/**
 * The line under the title leads to the author's page, for a book and for an episode.
 *
 * For a book the line is the author. For an episode it is the podcast's author, the person
 * or the network that makes the show. Both open the same author page that the author link
 * on the item page opens, found by the same string. An author page holds podcasts too, so
 * for an episode it lists every podcast by that author. The podcast itself has its own line
 * under the credit (see [podcastLine]): each line leads to its own page.
 *
 * No line, no link.
 */
internal fun authorLink(author: String?): PlayerLink? =
    author?.takeIf { it.isNotBlank() }?.let { PlayerLink.Group(BrowseKind.AUTHORS.id, it) }

/**
 * The narrator of a book leads to the narrator's page.
 *
 * The link keeps the name exactly as the mirror holds it, because the page finds its books by
 * that string. A name with a space at the end is shown without it, but must be asked for with it.
 */
internal fun narratorLink(narrator: String?): PlayerLink? =
    narrator?.takeIf { it.isNotBlank() }?.let { PlayerLink.Group(BrowseKind.NARRATORS.id, it) }

/** What the author link on the credit line says it does to a screen reader. */
internal const val OPEN_AUTHOR_LABEL = "Open author page"

/** What the narrator link on the credit line says it does to a screen reader. */
internal const val OPEN_NARRATOR_LABEL = "Open narrator page"

internal val NowPlaying.titleLink: PlayerLink get() = titleLink(libraryItemId, episodeId)

internal val NowPlaying.authorLink: PlayerLink? get() = authorLink(author)
