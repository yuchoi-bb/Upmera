package com.upmera.camera.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.GalleryText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Pure reading of an up or down swipe. */
object SwipeMath {
    private const val FAR = 0.16f
    private const val SHORT = 0.03f

    /**
     * -1 for up, 1 for down, 0 for not far or fast enough. [dy] and [height] in pixels,
     * [speed] and [fast] in pixels per second. A quick flick needs little distance.
     */
    fun direction(dy: Float, height: Int, speed: Float, fast: Float): Int {
        val side = if (dy < 0) -1 else 1
        val far = abs(dy) >= height * FAR && speed * side > -fast // not when pulled back again
        val flick = abs(dy) >= height * SHORT && speed * side >= fast
        return if (far || flick) side else 0
    }
}

private val TrashColor = Color(0xFFFF5252)
private val KeepColor = Color(0xFF00C853)

private class Undo(val photo: GalleryItem, val text: String, val restore: () -> Unit)

/**
 * Photos of a cleanup list full screen, to decide one after the other: swipe one way to
 * trash, the other way to keep ([upTrashes] says which), and the next photo comes up
 * without asking. Sideways only looks at the others.
 *
 * [gone]: photos already thrown away here; they don't come up again when going back.
 * [title]: what to say about a photo. [strip]: the photos shown small below it.
 * [trashed]: the current choice, null for none yet. [decide] applies a choice and returns
 * how to take it back.
 */
@Composable
internal fun SwipeReview(
    items: List<GalleryItem>,
    gone: Set<Uri>,
    start: Uri,
    upTrashes: Boolean,
    keepLabel: String,
    title: (GalleryItem) -> String,
    strip: (GalleryItem) -> List<GalleryItem>,
    trashed: (GalleryItem) -> Boolean?,
    decide: (GalleryItem, Boolean) -> (() -> Unit),
    onClose: () -> Unit,
) {
    // Deciding may shorten the caller's list; the order here must stay put.
    val all = remember { items }
    val hidden by rememberUpdatedState(gone)
    val list by remember { derivedStateOf { all.filter { it.uri !in hidden } } }
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(list.indexOfFirst { it.uri == start }.coerceAtLeast(0)) { list.size }
    var zoomed by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<Undo?>(null) }
    /** How far the photo is dragged; [moving] is the page it belongs to. */
    val drag = remember { Animatable(0f) }
    var moving by remember { mutableStateOf(-1) }
    var leaving by remember { mutableStateOf(false) }
    val apply by rememberUpdatedState(decide)
    val close by rememberUpdatedState(onClose)

    BackHandler(onBack = onClose)
    LaunchedEffect(pager.settledPage) { zoomed = false }
    LaunchedEffect(undo) { if (undo != null) { delay(4_000); undo = null } }
    // After throwing the last photo away the pager is one page behind for a moment.
    val item = list.getOrNull(pager.currentPage.coerceAtMost(list.lastIndex)) ?: return

    /** Lets the photo fly off ([side]: -1 up, 1 down), notes the choice and goes on. */
    suspend fun choose(page: Int, trash: Boolean, side: Int, height: Float) {
        if (leaving) return
        leaving = true
        try {
            moving = page
            drag.animateTo(side * height, tween(160))
            val photo = list[page]
            val last = page == list.lastIndex
            val restore = apply(photo, trash)
            undo = Undo(photo, if (trash) "버렸어요" else "남겼어요", restore)
            // A photo thrown away leaves the list, so the next one takes its place.
            if (last) close() else if (!trash) pager.scrollToPage(page + 1)
        } finally {
            drag.snapTo(0f)
            moving = -1
            leaving = false
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClose)
                Column(Modifier.weight(1f)) {
                    Text(title(item), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(GalleryText.time(item.takenAt), color = Faint, fontSize = 12.sp)
                }
                Column(Modifier.padding(end = 16.dp), horizontalAlignment = Alignment.End) {
                    Text("⬆ " + if (upTrashes) "버리기" else keepLabel, color = Faint, fontSize = 12.sp)
                    Text("⬇ " + if (upTrashes) keepLabel else "버리기", color = Faint, fontSize = 12.sp)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                HorizontalPager(
                    pager, Modifier.fillMaxSize(),
                    key = { list.getOrNull(it)?.uri?.toString() ?: it },
                    beyondViewportPageCount = 1, pageSpacing = 12.dp, userScrollEnabled = !zoomed && !leaving,
                ) { page ->
                    val shown = list.getOrNull(page) ?: return@HorizontalPager
                    Box(
                        Modifier.fillMaxSize()
                            // Zoomed in, a finger moves the photo instead.
                            .then(
                                if (zoomed) Modifier else Modifier.pointerInput(page) {
                                    val speed = VelocityTracker()
                                    val fast = 700.dp.toPx()
                                    detectVerticalDragGestures(
                                        onDragStart = { if (!leaving) { speed.resetTracking(); moving = page } },
                                        onVerticalDrag = { change, dy ->
                                            if (!leaving && moving == page) {
                                                change.consume()
                                                speed.addPointerInputChange(change)
                                                scope.launch { drag.snapTo(drag.value + dy) }
                                            }
                                        },
                                        onDragCancel = { if (!leaving) scope.launch { drag.animateTo(0f); moving = -1 } },
                                        onDragEnd = {
                                            if (!leaving && moving == page) scope.launch {
                                                val side = SwipeMath.direction(drag.value, size.height, speed.calculateVelocity().y, fast)
                                                if (side == 0) { drag.animateTo(0f, tween(160)); moving = -1 }
                                                else choose(page, trash = (side < 0) == upTrashes, side, size.height.toFloat())
                                            }
                                        },
                                    )
                                },
                            )
                            // After the gesture, so finger positions don't move along with the photo.
                            .graphicsLayer { if (page == moving) translationY = drag.value },
                    ) {
                        ViewerPage(shown, active = page == pager.currentPage, onZoomed = { if (page == pager.currentPage) zoomed = it }, onTap = {}, onPlay = {})
                    }
                }
                if (moving >= 0) {
                    EdgeHint(up = true, trash = upTrashes, keepLabel, amount = { -drag.value }, Modifier.align(Alignment.TopCenter))
                    EdgeHint(up = false, trash = !upTrashes, keepLabel, amount = { drag.value }, Modifier.align(Alignment.BottomCenter))
                }
            }
            val small = strip(item).filter { it.uri !in gone }
            if (small.size > 1) Filmstrip(small, small.indexOf(item).coerceAtLeast(0)) { i ->
                val page = list.indexOf(small[i])
                if (page >= 0) scope.launch { pager.scrollToPage(page) }
            }
            // Always takes its space, so nothing jumps when it comes and goes.
            Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
                undo?.let { u ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(u.text, color = Faint, fontSize = 14.sp)
                        TextButton(onClick = {
                            u.restore()
                            undo = null
                            scope.launch {
                                withFrameNanos {} // the photo is back in the list by then
                                val page = list.indexOf(u.photo)
                                if (page >= 0) pager.scrollToPage(page)
                            }
                        }) { Text("취소") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val now = trashed(item)
                val page = pager.currentPage
                Choice(keepLabel, now == false, Modifier.weight(1f)) { scope.launch { choose(page, false, if (upTrashes) 1 else -1, 2_000f) } }
                Choice("버리기", now == true, Modifier.weight(1f)) { scope.launch { choose(page, true, if (upTrashes) -1 else 1, 2_000f) } }
            }
        }
    }
}

/** Colored glow with a word at the edge the photo is moving to; stronger the farther it is. */
@Composable
private fun EdgeHint(up: Boolean, trash: Boolean, keepLabel: String, amount: () -> Float, modifier: Modifier) {
    val color = if (trash) TrashColor else KeepColor
    val colors = listOf(color.copy(alpha = 0.75f), Color.Transparent)
    Box(
        modifier.fillMaxWidth().height(140.dp)
            .graphicsLayer { alpha = (amount() / 220.dp.toPx()).coerceIn(0f, 1f) }
            .background(Brush.verticalGradient(if (up) colors else colors.reversed())),
        contentAlignment = if (up) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        Text(if (trash) "버리기" else keepLabel, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(20.dp))
    }
}

/** One of two answers; the current one is filled. */
@Composable
private fun Choice(label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (chosen) Button(onClick, modifier) { Text("✓ $label") } else OutlinedButton(onClick, modifier) { Text(label) }
}
