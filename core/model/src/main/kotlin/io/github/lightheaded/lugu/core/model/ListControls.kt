package io.github.lightheaded.lugu.core.model

/**
 * How a list is ordered and narrowed.
 *
 * Declared in the model rather than in a screen because the same two questions — what
 * order, and which subset — are asked of every list of things to listen to: the library
 * grid, the author, series and narrator pages and one collection ([ItemSort]), the episode
 * list of one podcast and the Episodes view ([EpisodeSort]), and the downloads screen (its
 * own pick of [ItemSort]). Building the answer per screen is how screens end up sorting by
 * different notions of "recent".
 *
 * A new sort or filter goes into every one of these lists, or the change says why one of
 * them cannot have it. "Recently played" first reached the grid alone, because the episode
 * lists read [EpisodeSort] and Downloads keeps its own list. The table in `CLAUDE.md`
 * ("Sorts and filters go into every list") names each list and what it offers.
 */

/** Ordering for a list of library items. */
enum class ItemSort(val id: String, val label: String) {
    TITLE("title", "Title"),
    AUTHOR("author", "Author"),
    ADDED("added", "Recently added"),
    DURATION("duration", "Length"),
    PROGRESS("progress", "Progress"),

    /** Only meaningful where rows have bytes on the phone — the downloads screen. */
    SIZE("size", "Largest first"),

    /**
     * Podcasts whose newest episode came out most recently, first.
     *
     * Only meaningful in a podcast library. A book has no episodes, so every book would tie
     * and the list would fall back to title order while the chip claimed otherwise.
     */
    LATEST_EPISODE("latest_episode", "Latest episode"),

    /**
     * What was listened to most recently, first. Offered for books and podcasts alike:
     * both have progress rows, so both have an answer.
     */
    RECENTLY_PLAYED("recently_played", "Recently played"),

    /**
     * Series by name, each in reading order, and the books in no series after them.
     *
     * The default on a series page and on an author's or a narrator's page, because that is
     * the order those books are read in. Offered in a book library's grid too. A podcast
     * belongs to no series, so a podcast list would show title order under this chip.
     */
    SERIES("series", "Series order"),

    /**
     * The order the list arrived in, untouched.
     *
     * Only for a list that somebody arranged by hand, which today is one collection. There
     * the order is the point of the list, and every other sort is a view of it that the
     * reader can leave again. The screen gives it its own label ("Collection order").
     */
    ARRANGED("arranged", "As arranged"),
    ;

    companion object {
        fun fromId(id: String?): ItemSort = entries.firstOrNull { it.id == id } ?: TITLE

        /** The stored id, or [fallback] when nothing usable is stored. */
        fun fromId(id: String?, fallback: ItemSort): ItemSort =
            entries.firstOrNull { it.id == id } ?: fallback
    }
}

/**
 * Ordering for a list of podcast episodes.
 *
 * Newest first is the default because a podcast is a feed: the episode most people want
 * is the one that arrived most recently, and a feed sorted by title is a feed nobody can
 * navigate.
 */
enum class EpisodeSort(val id: String, val label: String) {
    NEWEST("newest", "Newest first"),
    OLDEST("oldest", "Oldest first"),
    LONGEST("longest", "Longest"),
    SHORTEST("shortest", "Shortest"),
    TITLE("title", "Title"),

    /** What was listened to most recently, first. The same question as [ItemSort.RECENTLY_PLAYED]. */
    RECENTLY_PLAYED("recently_played", "Recently played"),
    ;

    companion object {
        fun fromId(id: String?): EpisodeSort = entries.firstOrNull { it.id == id } ?: NEWEST
    }
}

/**
 * Ordering for a list of names: the authors, the series, the narrators, the collections.
 *
 * A name list has no listening state to sort by, so it has its own two orders. The name is
 * the default, and the A–Z rail only shows in that order. "Most" puts the names that hold
 * the most books first, which is how somebody finds the author they own most of.
 */
enum class GroupSort(val id: String, val label: String) {
    NAME("name", "Name"),
    MOST("most", "Most books"),
    ;

    companion object {
        fun fromId(id: String?): GroupSort = entries.firstOrNull { it.id == id } ?: NAME
    }
}

/**
 * Which rows survive.
 *
 * Deliberately a small closed set rather than a query language. These are the questions
 * actually asked of a list of things to listen to; anything else is what the search box
 * is for.
 */
enum class ListFilter(val id: String, val label: String) {
    ALL("all", "All"),

    /**
     * Everything still to listen to: not started and in progress together.
     *
     * It sits next to "All" because it is the other broad question. The three after it
     * narrow the list further.
     */
    NOT_FINISHED("not_finished", "Not finished"),
    UNPLAYED("unplayed", "Not started"),
    IN_PROGRESS("in_progress", "In progress"),
    FINISHED("finished", "Finished"),
    DOWNLOADED("downloaded", "Downloaded"),
    ;

    companion object {
        fun fromId(id: String?): ListFilter = entries.firstOrNull { it.id == id } ?: ALL
    }
}

/**
 * Everything a row needs to be sorted or filtered, without the caller knowing whether it
 * is a book, an episode or a download.
 *
 * The alternative is a sort function per screen, each reading its own row type, and the
 * duplication that comes with it. This keeps the *policy* — what "in progress" means,
 * what "recent" means — in one place, and leaves the screens to supply the facts.
 */
data class ListFacts(
    val title: String,
    val secondary: String? = null,
    val addedAtMs: Long = 0L,
    /**
     * When it came out. For an episode, its own date. For a podcast, the date of its newest
     * episode. Zero when lugu does not know yet.
     */
    val publishedAtMs: Long = 0L,
    val durationSec: Double = 0.0,
    /** Bytes on the phone. Zero everywhere it does not apply, which is most places. */
    val sizeBytes: Long = 0L,
    val progressFraction: Float = 0f,
    val isFinished: Boolean = false,
    val isDownloaded: Boolean = false,
    /**
     * When it was last listened to, from the `lastUpdateMs` of its progress. For a podcast,
     * the newest of its episodes. Zero when it has never been played.
     */
    val lastPlayedAtMs: Long = 0L,
    /**
     * The series this row is ordered under for [ItemSort.SERIES], without its number. Null
     * for a row in no series. On a series page, the name of that page's series.
     */
    val series: String? = null,
    /**
     * The row's number in [series], or null when it has none. On a series page this is the
     * number in *that* series, which for a book in two series is not the number of its
     * first one.
     */
    val seriesSequence: Double? = null,
    /**
     * Where the row was in the list as it arrived.
     *
     * [ItemSort.ARRANGED] orders by it alone. [ItemSort.SERIES] uses it to break a tie
     * before the title does: a series page arrives in the server's own order for the
     * volumes that carry no number, which is worth more than the alphabet. Zero everywhere
     * the arrival order means nothing, which leaves the title to break the tie.
     */
    val position: Int = 0,
) {
    val isStarted: Boolean get() = progressFraction > 0f || isFinished
}

object ListControls {
    fun matches(facts: ListFacts, filter: ListFilter): Boolean = when (filter) {
        ListFilter.ALL -> true
        ListFilter.NOT_FINISHED -> !facts.isFinished
        ListFilter.UNPLAYED -> !facts.isStarted
        ListFilter.IN_PROGRESS -> facts.progressFraction > 0f && !facts.isFinished
        ListFilter.FINISHED -> facts.isFinished
        ListFilter.DOWNLOADED -> facts.isDownloaded
    }

    /**
     * Case-insensitive substring match over the title and whatever the screen considers
     * secondary — the author for a book, the subtitle for an episode.
     *
     * Substring rather than the full-text index on purpose: this is filtering a list
     * already in memory, where "part of a word" is what someone typing into a box next
     * to the list expects, and where a round trip through SQLite would buy nothing.
     */
    fun matches(facts: ListFacts, query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return true
        return facts.title.lowercase().contains(needle) ||
            facts.secondary?.lowercase()?.contains(needle) == true
    }

    /**
     * Compares titles the way a person reads them, so "Book 2" comes before "Book 10".
     *
     * Lexicographic ordering puts "10" before "2" because it compares one character at a
     * time, which is exactly how a series ends up listed in the wrong order. Runs of digits
     * are therefore compared as numbers and everything else as text. The same reasoning
     * already drove `seriesSequence` being parsed into its own column; this is that rule
     * applied to plain titles, where there is no column to parse into.
     *
     * Digit runs are compared by length only after leading zeros are ignored, so "07" and
     * "7" are equal and "0007" does not sort before "1".
     */
    fun naturalCompare(left: String, right: String): Int {
        var i = 0
        var j = 0
        while (i < left.length && j < right.length) {
            val a = left[i]
            val b = right[j]
            if (a.isDigit() && b.isDigit()) {
                var endI = i
                while (endI < left.length && left[endI].isDigit()) endI++
                var endJ = j
                while (endJ < right.length && right[endJ].isDigit()) endJ++

                val numA = left.substring(i, endI).trimStart('0')
                val numB = right.substring(j, endJ).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                val digits = numA.compareTo(numB)
                if (digits != 0) return digits

                i = endI
                j = endJ
            } else {
                val letters = a.lowercaseChar().compareTo(b.lowercaseChar())
                if (letters != 0) return letters
                i++
                j++
            }
        }
        return (left.length - i) - (right.length - j)
    }

    fun <T> sortItems(rows: List<T>, sort: ItemSort, facts: (T) -> ListFacts): List<T> = when (sort) {
        ItemSort.TITLE -> rows.sortedWith { a, b -> naturalCompare(facts(a).title, facts(b).title) }
        ItemSort.AUTHOR -> rows.sortedWith(
            // Unattributed last: a missing author is not a name that sorts before every
            // other one, and putting the blanks at the top buries everything else.
            compareBy<T> { facts(it).secondary?.lowercase() ?: "￿" }
                .thenComparator { a, b -> naturalCompare(facts(a).title, facts(b).title) },
        )
        ItemSort.ADDED -> rows.sortedByDescending { facts(it).addedAtMs }
        ItemSort.DURATION -> rows.sortedByDescending { facts(it).durationSec }
        // Furthest along first: the point of this ordering is finishing things.
        ItemSort.PROGRESS -> rows.sortedByDescending { facts(it).progressFraction }
        // Largest first: this ordering exists to answer "what is taking up the space".
        ItemSort.SIZE -> rows.sortedByDescending { facts(it).sizeBytes }
        // Newest first, and a podcast with no known date last: zero is "not fetched yet",
        // not "aired in 1970". The title breaks ties so that the unknown tail is readable.
        ItemSort.LATEST_EPISODE -> rows.sortedWith(
            compareByDescending<T> { facts(it).publishedAtMs }
                .thenComparator { a, b -> naturalCompare(facts(a).title, facts(b).title) },
        )
        // Same shape as the latest-episode sort: zero is "never played", so those rows form
        // the tail, in title order so that the tail is readable.
        ItemSort.RECENTLY_PLAYED -> rows.sortedWith(
            compareByDescending<T> { facts(it).lastPlayedAtMs }
                .thenComparator { a, b -> naturalCompare(facts(a).title, facts(b).title) },
        )
        ItemSort.SERIES -> rows.sortedWith { a, b -> compareSeriesOrder(facts(a), facts(b)) }
        ItemSort.ARRANGED -> rows.sortedBy { facts(it).position }
    }

    /**
     * Reading order: series by name, then the number in the series, then arrival, then title.
     *
     * A row in no series goes after every series, and a volume with no number goes after
     * the numbered ones of its series. Neither is a position before the first, and putting
     * them first would hand somebody an unnumbered side story ahead of book one. Numbers
     * are compared as numbers, so 2.5 sits between 2 and 3 and 10 comes after 2.
     */
    fun compareSeriesOrder(left: ListFacts, right: ListFacts): Int {
        val leftSeries = left.series?.takeIf { it.isNotBlank() }
        val rightSeries = right.series?.takeIf { it.isNotBlank() }
        if (leftSeries == null && rightSeries != null) return 1
        if (leftSeries != null && rightSeries == null) return -1
        if (leftSeries != null && rightSeries != null) {
            val byName = naturalCompare(leftSeries, rightSeries)
            if (byName != 0) return byName
        }
        val leftNumber = left.seriesSequence
        val rightNumber = right.seriesSequence
        if (leftNumber == null && rightNumber != null) return 1
        if (leftNumber != null && rightNumber == null) return -1
        if (leftNumber != null && rightNumber != null) {
            val byNumber = leftNumber.compareTo(rightNumber)
            if (byNumber != 0) return byNumber
        }
        val byArrival = left.position.compareTo(right.position)
        if (byArrival != 0) return byArrival
        return naturalCompare(left.title, right.title)
    }

    /**
     * A name list in [sort] order. The name breaks a tie on the count, so that the names
     * with one book each stay readable.
     */
    fun <T> sortGroups(rows: List<T>, sort: GroupSort, name: (T) -> String, count: (T) -> Int): List<T> {
        val byName = Comparator<T> { a, b -> naturalCompare(name(a), name(b)) }
        return when (sort) {
            GroupSort.NAME -> rows.sortedWith(byName)
            GroupSort.MOST -> rows.sortedWith(compareByDescending(count).then(byName))
        }
    }

    fun <T> sortEpisodes(rows: List<T>, sort: EpisodeSort, facts: (T) -> ListFacts): List<T> = when (sort) {
        EpisodeSort.NEWEST -> rows.sortedByDescending { facts(it).publishedAtMs }
        EpisodeSort.OLDEST -> rows.sortedBy { facts(it).publishedAtMs }
        EpisodeSort.LONGEST -> rows.sortedByDescending { facts(it).durationSec }
        EpisodeSort.SHORTEST -> rows.sortedBy { facts(it).durationSec }
        EpisodeSort.TITLE -> rows.sortedWith { a, b -> naturalCompare(facts(a).title, facts(b).title) }
        // Never-played episodes form the tail, newest first, because that is how a feed is
        // read. A title order there would scatter one show's new episodes through the tail.
        EpisodeSort.RECENTLY_PLAYED -> rows.sortedWith(
            compareByDescending<T> { facts(it).lastPlayedAtMs }
                .thenByDescending { facts(it).publishedAtMs },
        )
    }
}
