package io.github.lightheaded.lugu.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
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
import io.github.lightheaded.lugu.playback.ScanSpeed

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
 */
@Composable
internal fun HoldToScanButton(
    onClick: () -> Unit,
    onScan: () -> Unit,
    onScanSpeed: (ScanSpeed) -> Unit,
    onScanEnd: () -> Unit,
    size: Dp = 60.dp,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnScan by rememberUpdatedState(onScan)
    val currentOnScanSpeed by rememberUpdatedState(onScanSpeed)
    val currentOnScanEnd by rememberUpdatedState(onScanEnd)
    var picking by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(ScanSpeed.START) }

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
                ScanSpeedPicker(speed)
            }
        }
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
