package io.github.lightheaded.lugu.feature.library

import io.github.lightheaded.lugu.core.model.LibraryItem
import io.github.lightheaded.lugu.core.model.MediaType

/**
 * "Read by Jefferson Vale", or null when there is nothing to say.
 *
 * The one place that decides it, so that two recordings of one book look different in every
 * list. A podcast never has the line: its feed names no narrator. A book with no narrator on
 * the server has none either, because a list is no place to report a gap. The book page does
 * that.
 */
internal fun narratorLine(item: LibraryItem): String? =
    if (item.mediaType == MediaType.BOOK) readBy(item.narratorName) else null

internal fun readBy(narrator: String?): String? =
    narrator?.trim()?.takeIf { it.isNotEmpty() }?.let { "Read by $it" }
