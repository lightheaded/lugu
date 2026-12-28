package io.github.lightheaded.lugu.feature.player

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.lightheaded.lugu.core.model.formatClock
import io.github.lightheaded.lugu.core.model.formatLength
import io.github.lightheaded.lugu.core.model.formatSpeedNumber
import io.github.lightheaded.lugu.core.sync.TimeLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Whether the speed makes no difference to the time left. */
private fun isNormalSpeed(speed: Float) = abs(speed - 1f) < 0.01f

/**
 * What the label shows for the [chosen] answer. At 1x the time left at the speed is the time
 * left, so it is shown as that, and the choice comes back with the next other speed.
 */
internal fun shownTimeLabel(chosen: TimeLabel, speed: Float): TimeLabel =
    if (chosen == TimeLabel.REMAINING_AT_SPEED && isNormalSpeed(speed)) TimeLabel.REMAINING else chosen

/** What a tap on the [shown] label goes to. At 1x the time at the speed is skipped. */
internal fun nextTimeLabel(shown: TimeLabel, speed: Float): TimeLabel = when (shown) {
    TimeLabel.REMAINING -> if (isNormalSpeed(speed)) TimeLabel.END_TIME else TimeLabel.REMAINING_AT_SPEED
    TimeLabel.REMAINING_AT_SPEED -> TimeLabel.END_TIME
    TimeLabel.END_TIME -> TimeLabel.REMAINING
}

/**
 * The end time to show, given the one on screen.
 *
 * The position arrives every half second and is never exact, so the end moves by a fraction
 * of a second each time. Next to a full minute the label would then flip between two times.
 * It moves only when the end has really moved.
 */
internal fun steadyEndMs(shownMs: Long?, nextMs: Long): Long =
    shownMs?.takeIf { abs(nextMs - it) < END_TOLERANCE_MS } ?: nextMs

/** "22:41", or "Tue 22:41" when the end is not today. [clock] writes the phone's time format. */
internal fun endTimeText(endMs: Long, nowMs: Long, zone: ZoneId, clock: (Long) -> String): String {
    val end = Instant.ofEpochMilli(endMs).atZone(zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val day = if (end.toLocalDate() == today) "" else end.format(DateTimeFormatter.ofPattern("EEE ")).toString()
    return day + clock(endMs)
}

/**
 * The time beside the end of the seek bar. A tap changes the question it answers: how much is
 * left, how long that takes at this speed, or when it ends. See [TimeLabel].
 *
 * It is one line in one style in all three, at the end of its row, so a change moves nothing.
 * While [enabled] is false another item is starting, and the label only says how long it is.
 */
@Composable
internal fun TimeLeftLabel(
    remainingSec: Double,
    speed: Float,
    chosen: TimeLabel,
    onChoose: (TimeLabel) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val left = remainingSec.coerceAtLeast(0.0)
    val shown = if (enabled) shownTimeLabel(chosen, speed) else TimeLabel.REMAINING
    val text: String
    val spoken: String
    when (shown) {
        TimeLabel.REMAINING -> {
            text = "-${formatClock(left)}"
            spoken = "${formatLength(left)} left"
        }
        TimeLabel.REMAINING_AT_SPEED -> {
            val atSpeed = wallClockSecondsAt(left, speed)
            text = "-${formatClock(atSpeed)} at ${formatSpeedNumber(speed)}x"
            spoken = "${formatLength(atSpeed)} left at ${formatSpeedNumber(speed)} times speed"
        }
        TimeLabel.END_TIME -> {
            val end = endTime((wallClockSecondsAt(left, speed) * 1000).toLong())
            text = "Ends $end"
            spoken = "Ends at $end"
        }
    }
    val next = nextTimeLabel(shown, speed)
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        modifier = modifier
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = when (next) {
                    TimeLabel.REMAINING -> "Show the time left"
                    TimeLabel.REMAINING_AT_SPEED -> "Show the time left at this speed"
                    TimeLabel.END_TIME -> "Show when it ends"
                },
                onClick = { onChoose(next) },
            )
            .semantics { contentDescription = spoken },
    )
}

/** The time of day [leftMs] from now, in the phone's own 12 or 24 hour format. */
@Composable
private fun endTime(leftMs: Long): String {
    val context = LocalContext.current
    // A paused player sends no positions, and its end still moves with the clock.
    val tick by produceState(0) {
        while (true) {
            delay(END_TICK_MS)
            value++
        }
    }
    val shown = remember { arrayOfNulls<Long>(1) }
    val now = remember(tick, leftMs) { System.currentTimeMillis() }
    val end = steadyEndMs(shown[0], now + leftMs)
    shown[0] = end
    return endTimeText(end, now, ZoneId.systemDefault()) { DateFormat.getTimeFormat(context).format(Date(it)) }
}

private const val END_TOLERANCE_MS = 5_000L
private const val END_TICK_MS = 5_000L
