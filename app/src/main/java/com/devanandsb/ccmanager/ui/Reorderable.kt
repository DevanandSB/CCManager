package com.devanandsb.ccmanager.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun rememberDragDropState(
    lazyListState: LazyListState,
    onMove: (fromKey: Any, toKey: Any) -> Boolean,
    onSelect: () -> Unit = {},
    onSwap: () -> Unit = {},
    onDragEnd: () -> Unit = {},
): DragDropState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val edgeZonePx = with(density) { 64.dp.toPx() }
    val maxScrollSpeedPxPerSec = with(density) { 920.dp.toPx() }

    val state = remember(lazyListState) {
        DragDropState(
            state = lazyListState,
            onMove = onMove,
            onSelect = onSelect,
            onSwap = onSwap,
            onDragEnd = onDragEnd,
            scope = scope,
            edgeZonePx = edgeZonePx,
            maxScrollSpeedPxPerSec = maxScrollSpeedPxPerSec,
        )
    }

    // Continuous frame-synced edge auto-scroll while a selected card is held near top/bottom.
    LaunchedEffect(state) {
        while (true) {
            if (state.isDragging) {
                var lastFrameNanos = 0L
                while (state.isDragging) {
                    val scrollDelta = withFrameNanos { frameNanos ->
                        val dtSec = if (lastFrameNanos == 0L) {
                            0f
                        } else {
                            ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        }
                        lastFrameNanos = frameNanos
                        state.computeAutoScrollDelta(dtSec)
                    }
                    if (scrollDelta != 0f && state.isDragging) {
                        val consumed = state.state.scrollBy(scrollDelta)
                        if (consumed != 0f) {
                            state.checkSwap()
                        }
                    }
                }
            } else {
                snapshotFlow { state.isDragging }.first { it }
            }
        }
    }

    return state
}

class DragDropState(
    val state: LazyListState,
    private val onMove: (fromKey: Any, toKey: Any) -> Boolean,
    private val onSelect: () -> Unit,
    private val onSwap: () -> Unit,
    private val onDragEnd: () -> Unit,
    private val scope: CoroutineScope,
    private val edgeZonePx: Float,
    private val maxScrollSpeedPxPerSec: Float,
) {
    /** Key of the card currently counting up during the 0.25-second hold. */
    var holdingItemKey by mutableStateOf<Any?>(null)
        private set

    /** 0f..1f progress during the 0.25-second hold (read in draw/graphics phase). */
    val holdProgress = Animatable(0f)

    /** Key of the currently selected card (remains set through the drop settle animation). */
    var draggingItemKey by mutableStateOf<Any?>(null)
        private set

    /** True while actively selected & tracking the user's finger. */
    var isDragging by mutableStateOf(false)
        private set

    private var initialItemOffset by mutableFloatStateOf(0f)
    private var desiredTopPx by mutableFloatStateOf(0f)
    private var isDropping by mutableStateOf(false)
    private val dropOffsetAnim = Animatable(0f)

    private var holdProgressJob: Job? = null
    private var dropAnimJob: Job? = null
    private var pendingExpectedIndex: Int? = null

    fun findHitKey(pointerPosition: Offset): Any? {
        val contentY = pointerPosition.y + state.layoutInfo.viewportStartOffset
        val hit = state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
            item.key.toString().startsWith("card_") &&
                contentY >= item.offset &&
                contentY <= (item.offset + item.size)
        }
        return hit?.key
    }

    internal fun startHolding(key: Any, holdDurationMillis: Long) {
        // If a previous drop settle animation is still running, finish it cleanly right away.
        if (isDropping) {
            dropAnimJob?.cancel()
            isDropping = false
            draggingItemKey = null
            pendingExpectedIndex = null
            onDragEnd()
        }
        holdProgressJob?.cancel()
        holdProgressJob = scope.launch {
            holdProgress.snapTo(0f)
            // Small grace delay so normal taps and quick scrolls never flash hold state.
            val delayMs = 80L.coerceAtMost(holdDurationMillis / 3)
            delay(delayMs)
            holdingItemKey = key
            val animMs = (holdDurationMillis - delayMs).coerceAtLeast(1L).toInt()
            holdProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = animMs, easing = LinearEasing),
            )
        }
    }

    internal fun cancelHolding() {
        holdProgressJob?.cancel()
        holdingItemKey = null
        scope.launch {
            holdProgress.snapTo(0f)
        }
    }

    internal fun confirmHoldSelection(key: Any): Boolean {
        val hit = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        holdProgressJob?.cancel()
        holdingItemKey = null
        scope.launch {
            holdProgress.snapTo(0f)
        }
        if (hit == null) return false

        initialItemOffset = hit.offset.toFloat()
        desiredTopPx = initialItemOffset
        pendingExpectedIndex = null
        isDropping = false
        draggingItemKey = key
        isDragging = true
        onSelect()
        return true
    }

    fun onDrag(dy: Float) {
        val key = draggingItemKey ?: return
        if (!isDragging) return
        val currentInfo = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return

        val minTop = state.layoutInfo.viewportStartOffset.toFloat()
        val maxTop = (state.layoutInfo.viewportEndOffset - currentInfo.size).toFloat().coerceAtLeast(minTop)
        desiredTopPx = (desiredTopPx + dy).coerceIn(minTop, maxTop)

        checkSwap()
    }

    fun onDragEnd() {
        val key = draggingItemKey ?: return
        if (!isDragging) return
        isDragging = false

        val itemInfo = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        val currentTranslation = if (itemInfo != null) {
            desiredTopPx - itemInfo.offset.toFloat()
        } else {
            0f
        }

        isDropping = true
        dropAnimJob?.cancel()
        dropAnimJob = scope.launch {
            dropOffsetAnim.snapTo(currentTranslation)
            if (abs(currentTranslation) > 0.5f) {
                dropOffsetAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                )
            }
            draggingItemKey = null
            isDropping = false
            pendingExpectedIndex = null
            onDragEnd()
        }
    }

    fun translationYFor(key: Any): Float {
        if (draggingItemKey != key) return 0f
        if (isDropping) return dropOffsetAnim.value
        val itemInfo = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f
        return desiredTopPx - itemInfo.offset.toFloat()
    }

    internal fun checkSwap() {
        val key = draggingItemKey ?: return
        if (!isDragging) return
        val visible = state.layoutInfo.visibleItemsInfo
        val currentInfo = visible.firstOrNull { it.key == key } ?: return

        val expected = pendingExpectedIndex
        if (expected != null) {
            if (currentInfo.index != expected) return
            pendingExpectedIndex = null
        }

        val currentIndex = currentInfo.index
        val currentVisualCenter = desiredTopPx + (currentInfo.size / 2f)
        val slotCenter = currentInfo.offset + (currentInfo.size / 2f)

        val targetItem = if (currentVisualCenter > slotCenter) {
            visible.lastOrNull { item ->
                item.index > currentIndex &&
                    item.key.toString().startsWith("card_") &&
                    currentVisualCenter > item.offset + (item.size * 0.48f)
            }
        } else {
            visible.firstOrNull { item ->
                item.index < currentIndex &&
                    item.key.toString().startsWith("card_") &&
                    currentVisualCenter < item.offset + (item.size * 0.52f)
            }
        }

        if (targetItem != null && targetItem.index != currentIndex) {
            // Preserve LazyColumn's scroll anchor so swapping the first visible item never jumps the viewport.
            val anchorIndex = state.firstVisibleItemIndex
            val anchorOffset = state.firstVisibleItemScrollOffset
            val moved = onMove(key, targetItem.key)
            if (moved) {
                state.requestScrollToItem(anchorIndex, anchorOffset)
                pendingExpectedIndex = targetItem.index
                onSwap()
            }
        }
    }

    internal fun computeAutoScrollDelta(dtSec: Float): Float {
        if (dtSec <= 0f || !isDragging) return 0f
        val key = draggingItemKey ?: return 0f
        val layoutInfo = state.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f

        val topEdge = layoutInfo.viewportStartOffset.toFloat()
        val bottomEdge = layoutInfo.viewportEndOffset.toFloat()
        val itemTop = desiredTopPx
        val itemBottom = desiredTopPx + itemInfo.size

        val speedFactor = when {
            itemTop < topEdge + edgeZonePx && state.canScrollBackward -> {
                val ratio = ((topEdge + edgeZonePx - itemTop) / edgeZonePx).coerceIn(0f, 1f)
                -(ratio * ratio)
            }
            itemBottom > bottomEdge - edgeZonePx && state.canScrollForward -> {
                val ratio = ((itemBottom - (bottomEdge - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                (ratio * ratio)
            }
            else -> 0f
        }
        return speedFactor * maxScrollSpeedPxPerSec * dtSec
    }
}

fun Modifier.dragContainer(
    dragDropState: DragDropState,
    enabled: Boolean = true,
    holdDurationMillis: Long = 250L,
): Modifier {
    if (!enabled) return this
    return pointerInput(dragDropState, enabled, holdDurationMillis) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pointerId = down.id
            val startPos = down.position

            val hitKey = dragDropState.findHitKey(startPos) ?: return@awaitEachGesture
            dragDropState.startHolding(hitKey, holdDurationMillis)

            val deadline = SystemClock.uptimeMillis() + holdDurationMillis
            var selected = false

            // Wait for hold duration without consuming events so normal scrolling wins immediately on swipe.
            while (true) {
                val remaining = deadline - SystemClock.uptimeMillis()
                if (remaining <= 0L) {
                    selected = dragDropState.confirmHoldSelection(hitKey)
                    break
                }

                val event = withTimeoutOrNull(remaining) {
                    awaitPointerEvent(PointerEventPass.Main)
                }

                if (event == null) {
                    selected = dragDropState.confirmHoldSelection(hitKey)
                    break
                }

                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null || !change.pressed || change.changedToUpIgnoreConsumed() || change.isConsumed) {
                    dragDropState.cancelHolding()
                    return@awaitEachGesture
                }

                if ((change.position - startPos).getDistance() > touchSlop) {
                    dragDropState.cancelHolding()
                    return@awaitEachGesture
                }
            }

            if (!selected) {
                dragDropState.cancelHolding()
                return@awaitEachGesture
            }

            // Once selected after hold, intercept on Initial pass before LazyColumn's scrollable consumes it.
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId }
                        ?: event.changes.firstOrNull()
                        ?: break

                    if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                        change.consume()
                        break
                    }

                    val dy = change.position.y - change.previousPosition.y
                    change.consume()
                    if (dy != 0f) {
                        dragDropState.onDrag(dy)
                    }
                }
            } finally {
                dragDropState.onDragEnd()
            }
        }
    }
}
