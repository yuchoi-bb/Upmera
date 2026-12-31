package com.upmera.camera.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Before and after in one picture: left of the line is before, right of it after. One
 * finger moves the line, two fingers zoom both together. When the edit changed the
 * shape ([sameShape] false), the two are shown next to each other instead.
 */
@Composable
internal fun CompareView(before: Bitmap, after: Bitmap, sameShape: Boolean = true, afterFilter: ColorFilter? = null) {
    if (sameShape) SplitCompare(before, after, afterFilter) else SideBySide(before, after)
}

@Composable
private fun SplitCompare(before: Bitmap, after: Bitmap, afterFilter: ColorFilter?) {
    var line by remember { mutableFloatStateOf(0.5f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val old = remember(before) { before.asImageBitmap() }
    val new = remember(after) { after.asImageBitmap() }

    Box(Modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = "이전과 이후 비교" }.pointerInput(before, after.width, after.height) {
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var zooming = false
                    val start = line
                    while (true) {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2) {
                            zooming = true
                            val next = (zoom * event.calculateZoom()).coerceIn(1f, 10f)
                            val center = event.calculateCentroid(useCurrent = false)
                            if (center != Offset.Unspecified) {
                                val fromMiddle = center - Offset(w / 2, h / 2)
                                pan = fromMiddle - (fromMiddle - pan) * (next / zoom) + event.calculatePan()
                            }
                            zoom = next
                            val limitX = w * (zoom - 1) / 2
                            val limitY = h * (zoom - 1) / 2
                            pan = Offset(pan.x.coerceIn(-limitX, limitX), pan.y.coerceIn(-limitY, limitY))
                        } else if (!zooming) {
                            event.changes.firstOrNull { it.id == down.id }?.let {
                                line = (start + (it.position.x - down.position.x) / w).coerceIn(0.02f, 0.98f)
                            }
                        }
                        event.changes.forEach { it.consume() }
                        if (fingers == 0) break
                    }
                }
            },
        ) {
            // Both are fitted by the shape of the edited one, whatever their pixel sizes are.
            val s = min(size.width / after.width, size.height / after.height) * zoom
            val area = IntSize((after.width * s).roundToInt(), (after.height * s).roundToInt())
            val origin = IntOffset(((size.width - area.width) / 2 + pan.x).roundToInt(), ((size.height - area.height) / 2 + pan.y).roundToInt())
            val x = size.width * line
            clipRect(left = x) { picture(new, origin, area, afterFilter) }
            clipRect(right = x) { picture(old, origin, area, null) }
            drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            handle(Offset(x, size.height / 2))
        }
        Label("이전", Modifier.align(Alignment.TopStart))
        Label("이후", Modifier.align(Alignment.TopEnd))
    }
}

private fun DrawScope.picture(image: ImageBitmap, origin: IntOffset, area: IntSize, filter: ColorFilter?) =
    drawImage(image, dstOffset = origin, dstSize = area, colorFilter = filter, filterQuality = FilterQuality.Medium)

/** Round grip with an arrow to each side. */
private fun DrawScope.handle(at: Offset) {
    drawCircle(Color.White, 18.dp.toPx(), at)
    val a = 5.dp.toPx()
    for (side in intArrayOf(-1, 1)) {
        val tip = at + Offset(side * 2.2f * a, 0f)
        drawPath(
            Path().apply {
                moveTo(tip.x, tip.y); lineTo(tip.x - side * a * 1.3f, tip.y - a); lineTo(tip.x - side * a * 1.3f, tip.y + a); close()
            },
            Color.Black,
        )
    }
}

@Composable
private fun SideBySide(before: Bitmap, after: Bitmap) {
    val one: @Composable (Bitmap, String, Modifier) -> Unit = { b, label, m ->
        Box(m) {
            Image(b.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Label(label, Modifier.align(Alignment.TopStart))
        }
    }
    // Wide photos are bigger on top of each other, tall ones next to each other.
    if (before.width + after.width > before.height + after.height) {
        Column(Modifier.fillMaxSize().background(Color.Black), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            one(before, "이전", Modifier.weight(1f)); one(after, "이후", Modifier.weight(1f))
        }
    } else {
        Row(Modifier.fillMaxSize().background(Color.Black), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            one(before, "이전", Modifier.weight(1f)); one(after, "이후", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier) = Text(
    text, color = Color.White, fontSize = 13.sp,
    modifier = modifier.padding(8.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp),
)
