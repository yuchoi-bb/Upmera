package com.upmera.camera.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Pure parts of selecting many photos in one stroke. */
object DragSelectMath {
    /** A photo on screen: its place in the list and its square. */
    data class Cell(val index: Int, val x: Int, val y: Int, val width: Int, val height: Int)

    /** The photo under the finger, or the last one before it when between photos. */
    fun at(cells: List<Cell>, x: Float, y: Float): Int? {
        cells.firstOrNull { x >= it.x && x < it.x + it.width && y >= it.y && y < it.y + it.height }?.let { return it.index }
        return cells.filter { it.y + it.height <= y || (it.y <= y && it.x <= x) }.maxByOrNull { it.index }?.index
            ?: cells.minByOrNull { it.index }?.index
    }

    /**
     * The selection while the finger is at [now] after starting at [start]. Everything in
     * between follows the first photo: it is added if that was not selected [before], and
     * removed if it was. Going back undoes it.
     */
    fun <T> range(before: Set<T>, all: List<T>, start: Int, now: Int): Set<T> {
        val stroke = all.subList(minOf(start, now), maxOf(start, now) + 1).toSet()
        return if (all[start] in before) before - stroke else before + stroke
    }

    /** Pixels to scroll per step: faster the closer the finger is to the edge. */
    fun scroll(y: Float, height: Int, edge: Float): Float = when {
        y < edge -> -(edge - y.coerceAtLeast(0f)) / 5
        y > height - edge -> (y.coerceAtMost(height.toFloat()) - (height - edge)) / 5
        else -> 0f
    }
}

/**
 * Hold a photo, then slide over others to select them all, as in the phone's own gallery.
 * Near the top or bottom edge the list scrolls along. [keys]: the grid's item keys of the
 * photos in order; other items (day titles) are skipped.
 */
@Composable
internal fun <T> dragSelect(state: LazyGridState, keys: List<String>, all: List<T>, selected: Set<T>, onChange: (Set<T>) -> Unit): Modifier {
    val index = remember(keys) { keys.withIndex().associate { (i, k) -> k to i } }
    val places by rememberUpdatedState(index)
    val items by rememberUpdatedState(all)
    val current by rememberUpdatedState(selected)
    val change by rememberUpdatedState(onChange)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    fun photoAt(p: Offset): Int? = DragSelectMath.at(
        state.layoutInfo.visibleItemsInfo.mapNotNull { info ->
            places[info.key]?.let { DragSelectMath.Cell(it, info.offset.x, info.offset.y, info.size.width, info.size.height) }
        },
        p.x, p.y,
    )

    return Modifier.pointerInput(state) {
        val edge = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // null when the time ran out with the finger still in place: that is a hold.
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val c = event.changes.firstOrNull { it.id == down.id }
                    if (event.changes.size > 1 || c == null || !c.pressed ||
                        (c.position - down.position).getDistance() > viewConfiguration.touchSlop
                    ) break
                }
                true
            }
            if (ended != null) return@awaitEachGesture
            val start = photoAt(down.position)?.takeIf { it in items.indices } ?: return@awaitEachGesture

            val before = current
            var finger = down.position
            var last = -1
            fun update() {
                val now = photoAt(finger)?.takeIf { it in items.indices && start in items.indices } ?: return
                if (now == last) return
                if (last >= 0) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                last = now
                change(DragSelectMath.range(before, items, start, now))
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            update()
            val scrolling: Job = scope.launch {
                while (true) {
                    val step = DragSelectMath.scroll(finger.y, size.height, edge)
                    if (step != 0f && finger != down.position) { state.scrollBy(step); update() }
                    delay(16)
                }
            }
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // Taken here first, so neither scrolling nor a tap on the photo follows.
                    event.changes.forEach { it.consume() }
                    val c = event.changes.firstOrNull { it.id == down.id }
                    if (c == null || !c.pressed) break
                    finger = c.position
                    update()
                }
            } finally {
                scrolling.cancel()
            }
        }
    }
}
