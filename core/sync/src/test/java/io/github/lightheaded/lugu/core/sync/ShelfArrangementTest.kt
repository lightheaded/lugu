package io.github.lightheaded.lugu.core.sync

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * How a stored shelf order survives the app changing underneath it.
 *
 * The failure worth guarding against is not a wrong order today but a wrong order after
 * an upgrade: someone arranged six shelves a year ago, a seventh was added since, and the
 * stored list has never heard of it. Dropping it, or letting it take another shelf's
 * place, would both look like a bug in the shelves rather than in the preference.
 */
class ShelfArrangementTest {

    private val declared = ShelfKind.entries

    @Test
    fun `no stored order means the order they are declared in`() {
        val settings = LibrarySettings()

        assertThat(settings.arrangeShelves(declared) { it.name }).isEqualTo(declared)
    }

    @Test
    fun `a stored order is honoured`() {
        val settings = LibrarySettings(
            shelfOrder = listOf(ShelfKind.DOWNLOADED.name, ShelfKind.CONTINUE.name),
        )

        val arranged = settings.arrangeShelves(
            listOf(ShelfKind.CONTINUE, ShelfKind.DOWNLOADED),
        ) { it.name }

        assertThat(arranged).containsExactly(ShelfKind.DOWNLOADED, ShelfKind.CONTINUE).inOrder()
    }

    @Test
    fun `a shelf the stored order has never heard of still appears`() {
        // The stored list predates SHORT_LISTENS, which is what an upgrade looks like.
        val settings = LibrarySettings(
            shelfOrder = listOf(ShelfKind.DOWNLOADED.name, ShelfKind.CONTINUE.name),
        )

        val arranged = settings.arrangeShelves(declared) { it.name }

        assertThat(arranged).contains(ShelfKind.SHORT_LISTENS)
        assertThat(arranged).hasSize(declared.size)
        // The two that were arranged keep their arrangement.
        assertThat(arranged.indexOf(ShelfKind.DOWNLOADED))
            .isLessThan(arranged.indexOf(ShelfKind.CONTINUE))
    }

    @Test
    fun `a new shelf goes in after the shelf it is declared after`() {
        // Somebody moved Downloaded to the top before "Recently added" existed.
        val stored = listOf(ShelfKind.DOWNLOADED) +
            (declared - ShelfKind.DOWNLOADED - ShelfKind.RECENTLY_ADDED)
        val settings = LibrarySettings(shelfOrder = stored.map { it.name })

        val arranged = settings.arrangeShelves(declared) { it.name }

        assertThat(arranged.take(4)).containsExactly(
            ShelfKind.DOWNLOADED,
            ShelfKind.CONTINUE,
            ShelfKind.RECENTLY_ADDED,
            ShelfKind.NEXT_IN_SERIES,
        ).inOrder()
    }

    @Test
    fun `an unplaced shelf with no predecessor goes first`() {
        val settings = LibrarySettings(shelfOrder = listOf("C", "B"))

        assertThat(settings.arrangeShelves(listOf("A", "B", "C")) { it })
            .containsExactly("A", "C", "B").inOrder()
    }

    @Test
    fun `unplaced neighbours keep their declared order`() {
        assertThat(withUnplacedShelves(listOf("D", "A"), listOf("A", "B", "C", "D")))
            .containsExactly("D", "A", "B", "C").inOrder()
    }

    @Test
    fun `a new shelf keeps its place when its predecessor is hidden`() {
        val settings = LibrarySettings(
            shelfOrder = listOf("C", "A", "D"),
            hiddenShelves = setOf("A"),
        )

        assertThat(settings.arrangeShelves(listOf("A", "B", "C", "D")) { it })
            .containsExactly("C", "B", "D").inOrder()
    }

    /**
     * Home arranges only the shelves with something on them, and Settings arranges all of
     * them. The stored order is completed when it is read, so an empty predecessor on Home
     * does not send the new shelf to another place than the one Settings shows.
     */
    @Test
    fun `a completed order gives the same place with a shelf missing`() {
        val completed = withUnplacedShelves(listOf("C", "A", "D"), listOf("A", "B", "C", "D"))
        val settings = LibrarySettings(shelfOrder = completed)

        assertThat(settings.arrangeShelves(listOf("B", "C", "D")) { it })
            .containsExactly("C", "B", "D").inOrder()
    }

    @Test
    fun `a hidden shelf is not shown, whatever the order says`() {
        val settings = LibrarySettings(
            shelfOrder = declared.map { it.name },
            hiddenShelves = setOf(ShelfKind.SHORT_LISTENS.name),
        )

        val arranged = settings.arrangeShelves(declared) { it.name }

        assertThat(arranged).doesNotContain(ShelfKind.SHORT_LISTENS)
        assertThat(arranged).hasSize(declared.size - 1)
    }

    @Test
    fun `a stored name that no longer exists is ignored rather than fatal`() {
        val settings = LibrarySettings(
            shelfOrder = listOf("A_SHELF_THAT_WAS_REMOVED", ShelfKind.CONTINUE.name),
            hiddenShelves = setOf("ALSO_GONE"),
        )

        val arranged = settings.arrangeShelves(declared) { it.name }

        assertThat(arranged).hasSize(declared.size)
        assertThat(arranged).containsExactlyElementsIn(declared)
    }
}
