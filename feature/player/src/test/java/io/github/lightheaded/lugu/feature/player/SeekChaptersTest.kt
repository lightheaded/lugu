package io.github.lightheaded.lugu.feature.player

import com.google.common.truth.Truth.assertThat
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.playback.PlayerUiState
import org.junit.Test

/** The ticks on the seek bar, and the chapter the readout names while the thumb moves. */
class SeekChaptersTest {

    private fun chapters(count: Int, lengthSec: Double = 100.0) = List(count) {
        Chapter(id = it, startSec = it * lengthSec, endSec = (it + 1) * lengthSec, title = "Part ${it + 1}")
    }

    @Test
    fun `each chapter start after the first gets a tick at its place`() {
        assertThat(chapterTicks(chapters(4), durationSec = 400.0, width = 800f, minGap = 10f))
            .containsExactly(200f, 400f, 600f).inOrder()
    }

    @Test
    fun `an item with one chapter, no chapters or no length has no ticks`() {
        assertThat(chapterTicks(chapters(1), 100.0, 800f, 10f)).isEmpty()
        assertThat(chapterTicks(emptyList(), 100.0, 800f, 10f)).isEmpty()
        assertThat(chapterTicks(chapters(4), 0.0, 800f, 10f)).isEmpty()
        assertThat(chapterTicks(chapters(4), 400.0, 0f, 10f)).isEmpty()
    }

    @Test
    fun `short chapters that crowd together share a tick`() {
        val starts = listOf(0.0, 200.0, 202.0, 400.0, 600.0)
        val crowded = starts.mapIndexed { i, start -> Chapter(i, start, starts.getOrElse(i + 1) { 800.0 }, "Part") }

        assertThat(chapterTicks(crowded, durationSec = 800.0, width = 800f, minGap = 10f))
            .containsExactly(200f, 400f, 600f).inOrder()
    }

    @Test
    fun `very many chapters draw no ticks rather than a wrong few`() {
        assertThat(chapterTicks(chapters(300), durationSec = 30_000.0, width = 800f, minGap = 10f)).isEmpty()
    }

    private val playing = chapters(4)
    private val state = PlayerUiState(
        positionSec = 130.0,
        durationSec = 400.0,
        chapter = playing[1],
        chapterIndex = 1,
        chapterCount = 4,
        chapterPositionSec = 30.0,
        chapterDurationSec = 100.0,
    )

    @Test
    fun `the readout names the chapter that plays`() {
        assertThat(chapterReading(state, playing, scrubbing = null))
            .isEqualTo(ChapterReading("Part 2", 1, 30.0, 100.0))
    }

    @Test
    fun `while the thumb moves it names the chapter the scrub lands in`() {
        assertThat(chapterReading(state, playing, scrubbing = 345f))
            .isEqualTo(ChapterReading("Part 4", 3, 45.0, 100.0))
    }

    @Test
    fun `a scrub never adds the readout and never takes it away`() {
        assertThat(chapterReading(state.copy(chapter = null), playing, scrubbing = 345f)).isNull()
        // Before the first chapter of a book whose first chapter starts late.
        assertThat(chapterReading(state, playing.drop(1), scrubbing = 5f)).isNotNull()
    }
}
