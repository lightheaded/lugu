package io.github.lightheaded.lugu.feature.player

import android.annotation.SuppressLint
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.github.lightheaded.lugu.core.model.formatLength
import io.github.lightheaded.lugu.playback.ScanJump
import io.github.lightheaded.lugu.playback.ScanSpeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** The distance the finger moves up for the next speed, and the height of one row. */
private val PICKER_STEP = 56.dp

/**
 * A seek button that skips on a tap and scans while it is held.
 *
 * The hold starts after the system's long-press time, with a haptic tick so the listener
 * knows the scan began before they hear it. A picker then opens out of the button, with the
 * three [ScanSpeed]s stacked upwards. The finger stays down: slide it up to the speed you want,
 * and a tick confirms each change. The step changes at once, while the scan runs. Letting go
 * ends the scan, wherever the finger is. A tap does not fire after a scan, so letting go never
 * skips on top of it.
 *
 * Before the hold starts, a slide off the button cancels the press, as on any button. After it
 * starts, the finger can go anywhere: the gesture belongs to the scan until the finger lifts.
 *
 * Each jump after the first gives a light tick, so a listener who does not look at the screen
 * can count the jumps. The first jump comes with the tick that starts the hold. Over the
 * picker, the pill that names each jump has a thin bar that fills until the next jump. The bar
 * and the jumps run on one clock (see [ScanJump.atMs]), so the bar is full when the jump lands.
 */
@Composable
internal fun HoldToScanButton(
    onClick: () -> Unit,
    onScan: () -> Unit,
    onScanSpeed: (ScanSpeed) -> Unit,
    onScanEnd: () -> Unit,
    scanJumps: Flow<ScanJump> = emptyFlow(),
    size: Dp = 60.dp,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnScan by rememberUpdatedState(onScan)
    val currentOnScanSpeed by rememberUpdatedState(onScanSpeed)
    val currentOnScanEnd by rememberUpdatedState(onScanEnd)
    var picking by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(ScanSpeed.START) }
    // The jump on show, and a count that changes on every jump, so two equal jumps in a row
    // still animate.
    var jump by remember { mutableStateOf<ScanJump?>(null) }
    var jumpCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(picking, scanJumps) {
        if (!picking) {
            jump = null
            return@LaunchedEffect
        }
        scanJumps.collect {
            jump = it
            jumpCount++
            // The first jump lands with the long-press tick, and two at once feel like one buzz.
            if (jumpCount > 1) view.performHapticFeedback(scanTickFeedback(Build.VERSION.SDK_INT))
        }
    }

    Box {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .indication(interactionSource, ripple())
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick {
                        currentOnClick()
                        true
                    }
                }
                .pointerInput(longPressMs) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val press = PressInteraction.Press(down.position)
                        interactionSource.tryEmit(press)
                        var end: PressInteraction = PressInteraction.Cancel(press)
                        var scanning = false
                        try {
                            // Before the hold: a lift is a tap, a slide off the button is nothing.
                            var lifted: PointerInputChange? = null
                            val held = withTimeoutOrNull(longPressMs) {
                                lifted = waitForUpOrCancellation()
                                false
                            } ?: true
                            if (!held) {
                                lifted?.let {
                                    it.consume()
                                    end = PressInteraction.Release(press)
                                    currentOnClick()
                                }
                                return@awaitEachGesture
                            }

                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            speed = ScanSpeed.START
                            picking = true
                            scanning = true
                            currentOnScan()

                            val stepPx = PICKER_STEP.toPx()
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    ?: break
                                change.consume()
                                if (!change.pressed) {
                                    end = PressInteraction.Release(press)
                                    break
                                }
                                val picked = speedForRise(down.position.y - change.position.y, stepPx)
                                if (picked != speed) {
                                    speed = picked
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnScanSpeed(picked)
                                }
                            }
                        } finally {
                            // Also when the screen goes away under a held finger.
                            if (scanning) {
                                picking = false
                                currentOnScanEnd()
                            }
                            interactionSource.tryEmit(end)
                        }
                    }
                },
        ) {
            Box(contentAlignment = Alignment.Center) { content() }
        }

        if (picking) {
            val rowPx = with(LocalDensity.current) { PICKER_STEP.roundToPx() }
            Popup(
                popupPositionProvider = remember(rowPx) { BottomRowOnAnchor(rowPx) },
                properties = PopupProperties(focusable = false),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ScanJumpLabel(jump, jumpCount)
                    Spacer(Modifier.height(8.dp))
                    ScanSpeedPicker(speed)
                }
            }
        }
    }
}

/**
 * What a jump did, in words: "Rewound 1 min", and under it how far the search is from where
 * it started. Each jump pops in over the last, so a listener who looks at the screen sees every
 * jump land, not only a number that changes.
 *
 * The pill keeps its place before the first jump, so the picker under it does not move.
 */
@Composable
private fun ScanJumpLabel(jump: ScanJump?, jumpCount: Int) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = Modifier.alpha(if (jump == null) 0f else 1f),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            // The count keys each jump, so two equal jumps in a row still animate. Each frame
            // draws its own jump, so the one fading out keeps its own text.
            AnimatedContent(
                targetState = jumpCount to jump,
                transitionSpec = {
                    val rise = if (targetState.second?.forward == true) 1 else -1
                    (
                        slideInHorizontally { width -> rise * width / 3 } +
                            scaleIn(initialScale = 0.8f) +
                            fadeIn()
                        ) togetherWith fadeOut() using SizeTransform(clip = false)
                },
                label = "scan jump",
            ) { (_, shown) ->
                Text(
                    shown?.let(::scanJumpText) ?: " ",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Text(
                jump?.let(::scanTotalText) ?: " ",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.alpha(0.75f),
            )
            Spacer(Modifier.height(6.dp))
            ScanCountdownBar(jump, jumpCount)
        }
    }
}

/**
 * A thin bar that fills from one jump to the next. At the slow pace of a long step, it tells
 * the listener that the scan still runs and when the next jump comes.
 *
 * The bar starts again on each jump, and reads the jump's own time on the scan loop's clock, so
 * it cannot drift from the jumps. It keeps its height with no jump to wait for, at an edge or
 * before the first jump, so the pill does not change size. A screen reader skips it: the jump
 * text already says what happened.
 */
@Composable
private fun ScanCountdownBar(jump: ScanJump?, jumpCount: Int) {
    var progress by remember { mutableFloatStateOf(0f) }
    val interval = jump?.nextInMs
    LaunchedEffect(jumpCount, interval) {
        progress = 0f
        if (jump == null || interval == null) return@LaunchedEffect
        while (progress < 1f) {
            withFrameMillis { }
            progress = scanCountdown(SystemClock.elapsedRealtime(), jump.atMs, interval)
        }
    }
    val fill = MaterialTheme.colorScheme.inverseOnSurface
    Canvas(
        Modifier
            .width(SCAN_BAR_WIDTH)
            .height(3.dp)
            .alpha(if (interval == null) 0f else 1f)
            .clearAndSetSemantics {},
    ) {
        val radius = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(color = fill.copy(alpha = 0.25f), cornerRadius = radius)
        drawRoundRect(color = fill, size = Size(size.width * progress, size.height), cornerRadius = radius)
    }
}

private val SCAN_BAR_WIDTH = 72.dp

/**
 * How full the countdown bar is at [nowMs], for a jump made at [atMs] whose next jump is due
 * [intervalMs] later. 0 at the jump, 1 when the next one is due, and never outside that.
 */
internal fun scanCountdown(nowMs: Long, atMs: Long, intervalMs: Long): Float {
    if (intervalMs <= 0L) return 1f
    return ((nowMs - atMs).toFloat() / intervalMs).coerceIn(0f, 1f)
}

/**
 * The light tick for one jump. `SEGMENT_TICK` is the one Android 14 made for this, a step
 * through a range. Older phones get `CLOCK_TICK`, the light tick that every version has.
 */
@SuppressLint("InlinedApi")
internal fun scanTickFeedback(sdkInt: Int): Int =
    if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        HapticFeedbackConstants.SEGMENT_TICK
    } else {
        HapticFeedbackConstants.CLOCK_TICK
    }

/** "Rewound 1 min", "Skipped 10 s", or the edge the scan stopped at. */
internal fun scanJumpText(jump: ScanJump): String = when {
    jump.atEdge && jump.forward -> "Near the end"
    jump.atEdge -> "At the start"
    jump.forward -> "Skipped ${formatStep(jump.stepSec)}"
    else -> "Rewound ${formatStep(jump.stepSec)}"
}

/** How far the search is from where it started: "12 min back", "30 s ahead". */
internal fun scanTotalText(jump: ScanJump): String {
    val total = jump.totalSec
    if (kotlin.math.abs(total) < 1.0) return "Where you started"
    return "${formatLength(kotlin.math.abs(total))} ${if (total < 0) "back" else "ahead"}"
}

/** A step in whole units: "10 s", "1 min", "1 min 30 s". */
private fun formatStep(seconds: Double): String {
    val whole = kotlin.math.round(seconds).toLong()
    val minutes = whole / 60
    val secs = whole % 60
    return when {
        minutes == 0L -> "$secs s"
        secs == 0L -> "$minutes min"
        else -> "$minutes min $secs s"
    }
}

/** The speed for a finger that has moved [risePx] up from where it pressed. */
internal fun speedForRise(risePx: Float, stepPx: Float): ScanSpeed {
    val index = kotlin.math.floor(risePx / stepPx + 0.5f).toInt()
        .coerceIn(0, ScanSpeed.entries.lastIndex)
    return ScanSpeed.entries[index]
}

/**
 * The speeds as a column, fastest at the top. The row of the slowest sits on the button, so
 * the row under the finger is the speed in use.
 */
@Composable
private fun ScanSpeedPicker(selected: ScanSpeed) {
    Surface(
        shape = RoundedCornerShape(PICKER_STEP / 2),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.width(84.dp)) {
            ScanSpeed.entries.reversed().forEach { option ->
                val isSelected = option == selected
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(PICKER_STEP)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(PICKER_STEP / 2))
                        .then(
                            if (isSelected) {
                                Modifier.background(MaterialTheme.colorScheme.primary)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Text(
                        option.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

/**
 * Places the picker over the button: centred on it, with the centre of its bottom row on the
 * centre of the button, and kept inside the window.
 */
private class BottomRowOnAnchor(private val rowPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.center.x - popupContentSize.width / 2
        val y = anchorBounds.center.y - popupContentSize.height + rowPx / 2
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}
