package io.github.lightheaded.lugu.feature.library

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The arithmetic of a queue drag: where the row lands, and how fast the list scrolls. */
class QueueReorderTest {

    private fun slots(vararg sizes: Int): List<RowSlot> {
        var top = 0
        return sizes.mapIndexed { index, size -> RowSlot(index, top, size).also { top += size } }
    }

    @Test
    fun `a row stays until its edge crosses the middle of the next one`() {
        val rows = slots(100, 100, 100)
        assertThat(dragTargetIndex(rows[0], 50f, rows)).isEqualTo(0)
        assertThat(dragTargetIndex(rows[0], 51f, rows)).isEqualTo(1)
        assertThat(dragTargetIndex(rows[2], 150f, rows)).isEqualTo(2)
        assertThat(dragTargetIndex(rows[2], 149f, rows)).isEqualTo(1)
    }

    @Test
    fun `a fast finger passes several rows at once and stops at the ends`() {
        val rows = slots(100, 100, 100, 100)
        assertThat(dragTargetIndex(rows[0], 260f, rows)).isEqualTo(3)
        assertThat(dragTargetIndex(rows[0], 9_000f, rows)).isEqualTo(3)
        assertThat(dragTargetIndex(rows[3], -9_000f, rows)).isEqualTo(0)
    }

    @Test
    fun `rows of different heights do not swap back while the finger holds still`() {
        val sizes = listOf("small" to 60, "tall" to 200)
        for (top in 0..200) {
            val before = slotsOf(listOf("small", "tall"), 0, 0, sizes)
            if (dragTargetIndex(before[0], top.toFloat(), before) != 1) continue
            val after = slotsOf(listOf("tall", "small"), 0, 0, sizes)
            assertThat(dragTargetIndex(after[1], top.toFloat(), after)).isEqualTo(1)
        }
    }

    @Test
    fun `the places follow the order and not the last drawing`() {
        val drawn = listOf("b" to 60, "c" to 100, "d" to 80)
        assertThat(slotsOf(listOf("a", "c", "d", "b", "e"), firstIndex = 1, firstTop = -20, sizes = drawn))
            .containsExactly(RowSlot(1, -20, 100), RowSlot(2, 80, 80), RowSlot(3, 160, 60)).inOrder()
    }

    private fun speed(top: Float) = edgeScrollSpeed(top, top + 60f, 0f, 1_000f, zone = 100f, maxSpeed = 800f)

    @Test
    fun `the list scrolls only near an edge, and faster nearer to it`() {
        assertThat(speed(500f)).isEqualTo(0f)
        assertThat(speed(100f)).isEqualTo(0f)
        assertThat(speed(50f)).isWithin(0.1f).of(-400f)
        assertThat(speed(0f)).isWithin(0.1f).of(-800f)
        assertThat(speed(890f)).isWithin(0.1f).of(400f)
        assertThat(speed(940f)).isWithin(0.1f).of(800f)
        assertThat(speed(2_000f)).isWithin(0.1f).of(800f)
    }

    @Test
    fun `an entry that leaves or arrives keeps the working order of the rest`() {
        val working = listOf("b", "c", "a", "d")
        assertThat(reconcileOrder(working, listOf("b", "c", "d"))).containsExactly("b", "c", "d").inOrder()
        assertThat(reconcileOrder(working, listOf("a", "b", "c", "d", "e")))
            .containsExactly("b", "c", "a", "d", "e").inOrder()
        assertThat(reconcileOrder(working, listOf("n", "a", "b", "c", "d")))
            .containsExactly("n", "b", "c", "a", "d").inOrder()
    }
}
