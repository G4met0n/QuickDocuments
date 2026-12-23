package com.meatproxy.quickdocuments.ui.reader.viewers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

const val READER_MIN_ZOOM = 0.25f
const val READER_MAX_ZOOM = 4.0f

/**
 * Supports two-finger pinch zoom (0.25x..4.0x) at all times, and simultaneous free 2D
 * single-finger panning + inertial 2D fling whenever [allowFree2DPan] is true (e.g. zoom > 100%).
 * Leaves single-tap, double-tap, and normal <=100% scrolling completely untouched.
 */
fun Modifier.readerFreePanAndZoom(
    allowFree2DPan: Boolean,
    onZoomDelta: (Float) -> Unit,
    onPanDelta: (Offset) -> Unit,
    onFling: (Velocity) -> Unit = {}
): Modifier = composed {
    val latestAllowPan by rememberUpdatedState(allowFree2DPan)
    val latestOnZoom by rememberUpdatedState(onZoomDelta)
    val latestOnPan by rememberUpdatedState(onPanDelta)
    val latestOnFling by rememberUpdatedState(onFling)

    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var totalDrag = Offset.Zero
            var isPanning = false
            var wasMultiTouch = false
            val velocityTracker = VelocityTracker()
            val touchSlop = viewConfiguration.touchSlop

            do {
                val event = awaitPointerEvent()
                val pressedChanges = event.changes.filter { it.pressed }
                val pressedCount = pressedChanges.size

                if (pressedCount >= 2) {
                    wasMultiTouch = true
                    isPanning = false
                    val zoomChange = event.calculateZoom()
                    val panChange = event.calculatePan()
                    if (abs(zoomChange - 1f) > 0.002f) {
                        latestOnZoom(zoomChange)
                    }
                    if (panChange != Offset.Zero) {
                        latestOnPan(panChange)
                    }
                    if (abs(zoomChange - 1f) > 0.002f || panChange != Offset.Zero) {
                        pressedChanges.forEach { it.consume() }
                    }
                } else if (pressedCount == 1 && !wasMultiTouch && latestAllowPan) {
                    val change = pressedChanges.first()
                    val panChange = event.calculatePan()
                    totalDrag += panChange
                    if (!isPanning && totalDrag.getDistance() > touchSlop) {
                        isPanning = true
                    }
                    if (isPanning) {
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        if (panChange != Offset.Zero) {
                            latestOnPan(panChange)
                        }
                        change.consume()
                    }
                }
            } while (event.changes.any { it.pressed })

            if (isPanning && !wasMultiTouch) {
                val velocity = velocityTracker.calculateVelocity()
                if (abs(velocity.x) > 50f || abs(velocity.y) > 50f) {
                    latestOnFling(velocity)
                }
            }
        }
    }
}

/**
 * Launches smooth simultaneous 2D inertial fling decay on both horizontal and vertical scrollables.
 */
fun launchFree2DFling(
    scope: CoroutineScope,
    decaySpec: DecayAnimationSpec<Float>,
    horizontalScroll: ScrollState,
    verticalScroll: ScrollableState,
    velocity: Velocity
): Job = scope.launch {
    if (abs(velocity.x) > 50f) {
        launch {
            var last = 0f
            AnimationState(initialValue = 0f, initialVelocity = -velocity.x).animateDecay(decaySpec) {
                val delta = value - last
                last = value
                horizontalScroll.dispatchRawDelta(delta)
            }
        }
    }
    if (abs(velocity.y) > 50f) {
        launch {
            var last = 0f
            AnimationState(initialValue = 0f, initialVelocity = -velocity.y).animateDecay(decaySpec) {
                val delta = value - last
                last = value
                verticalScroll.dispatchRawDelta(delta)
            }
        }
    }
}

fun Modifier.readerTapAndDoubleTap(
    onSingleTap: () -> Unit,
    onDoubleTap: () -> Unit
): Modifier = composed {
    val latestSingle by rememberUpdatedState(onSingleTap)
    val latestDouble by rememberUpdatedState(onDoubleTap)
    pointerInput(Unit) {
        detectTapGestures(
            onTap = { latestSingle() },
            onDoubleTap = { latestDouble() }
        )
    }
}

@Composable
fun ZoomOverlayPill(
    zoom: Float,
    visible: Boolean,
    onZoomOut: () -> Unit,
    onReset: () -> Unit,
    onZoomIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 4.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onZoomOut, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Remove, contentDescription = "Zoom out", modifier = Modifier.size(18.dp))
                }
                Text(
                    text = "${(zoom * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable(onClick = onReset)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
                IconButton(onClick = onZoomIn, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Add, contentDescription = "Zoom in", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
