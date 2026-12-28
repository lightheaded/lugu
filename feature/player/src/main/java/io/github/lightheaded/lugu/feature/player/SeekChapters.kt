package io.github.lightheaded.lugu.feature.player

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.lightheaded.lugu.core.model.Chapter
import io.github.lightheaded.lugu.core.model.Chapters
import io.github.lightheaded.lugu.playback.PlayerUiState

/** What the chapter readout shows: a chapter, its number, and a place in it. */
internal data class ChapterReading(
    val title: String,
    val index: Int,
    val positionSec: Double,
    val durationSec: Double,
)

/**
 * The chapter that plays, or the one a scrub will land in while the thumb moves.
 *
 * Null exactly when the item that plays shows no chapter, whatever the thumb does. So a scrub
 * can never add the readout to the screen or take it away, which would move the seek bar
 * under the finger.
 */
internal fun chapterReading(state: PlayerUiState, chapters: List<Chapter>, scrubbing: Float?): ChapterReading? {
    val playing = state.chapter ?: return null
    val target = scrubbing?.toDouble()
    val landing = target?.let { Chapters.at(chapters, it) }
    return if (target == null || landing == null) {
        ChapterReading(playing.title, state.chapterIndex, state.chapterPositionSec, state.chapterDurationSec)
    } else {
        ChapterReading(
            title = landing.title,
            index = Chapters.indexAt(chapters, target),
            positionSec = (target - landing.startSec).coerceAtLeast(0.0),
            durationSec = (landing.endSec - landing.startSec).coerceAtLeast(0.0),
        )
    }
}

/**
 * Where the chapter ticks go on a track of [width], as offsets from its start.
 *
 * One tick for each chapter start, without the start of the item itself. A tick closer than
 * [minGap] to the one before it is left out, so a few short chapters at the front draw as one
 * mark. If that leaves out more than half of them, there are no ticks at all: the marks that
 * remain would say where chapters are and be wrong about most of them.
 */
internal fun chapterTicks(chapters: List<Chapter>, durationSec: Double, width: Float, minGap: Float): List<Float> {
    if (durationSec <= 0.0 || width <= 0f) return emptyList()
    val starts = chapters.map { it.startSec }.filter { it > 0.0 && it < durationSec }
    val ticks = mutableListOf<Float>()
    for (start in starts) {
        val at = (start / durationSec * width).toFloat()
        if (at - (ticks.lastOrNull() ?: 0f) >= minGap && width - at >= minGap) ticks += at
    }
    return if (ticks.size * 2 < starts.size) emptyList() else ticks
}

/**
 * The slider's own track, with the chapter ticks drawn over it.
 *
 * The ticks are placed once for each size and chapter list. The thumb's position is read only
 * while drawing, so a position that moves costs a draw and no more.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChapterTrack(sliderState: SliderState, chapters: List<Chapter>, durationSec: Double, enabled: Boolean) {
    val colors = SliderDefaults.colors()
    SliderDefaults.Track(
        sliderState = sliderState,
        enabled = enabled,
        colors = colors,
        modifier = Modifier.drawWithCache {
            val ticks = if (enabled) chapterTicks(chapters, durationSec, size.width, TICK_GAP.toPx()) else emptyList()
            val clearOfThumb = THUMB_CLEARANCE.toPx()
            onDrawWithContent {
                drawContent()
                val thumb = sliderState.coercedValueAsFraction * size.width
                ticks.forEach { at ->
                    // The track is open around the thumb, and a mark in that gap would float.
                    if (kotlin.math.abs(at - thumb) < clearOfThumb) return@forEach
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - at else at
                    drawLine(
                        color = if (at < thumb) colors.activeTickColor else colors.inactiveTickColor,
                        start = Offset(x, size.height * 0.25f),
                        end = Offset(x, size.height * 0.75f),
                        strokeWidth = TICK_WIDTH.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        },
    )
}

/** Closer than this, two ticks read as one. */
private val TICK_GAP = 6.dp
private val TICK_WIDTH = 2.dp

/** Half the thumb, the gap beside it, and half a tick. */
private val THUMB_CLEARANCE = 9.dp
