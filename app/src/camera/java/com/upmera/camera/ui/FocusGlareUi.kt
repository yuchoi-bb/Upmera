package com.upmera.camera.ui

import android.graphics.Bitmap
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.camera.GlareDetector
import com.upmera.camera.camera.GlareResult
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.camera.UpmeraCamera.FocusState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** Focus ring at the last tap: white while focusing, yellow when sharp, red if it failed. */
@Composable
fun FocusRing(camera: UpmeraCamera, visible: Boolean) {
    val point = camera.focusPoint ?: return
    if (!visible) return
    val color = when (camera.focusState) {
        FocusState.FOCUSING -> Color.White
        FocusState.FOCUSED -> Accent
        FocusState.FAILED -> Color(0xFFFF6B6B)
    }
    Canvas(Modifier.fillMaxSize()) {
        val radius = 34.dp.toPx()
        drawCircle(color, radius, Offset(point.first, point.second), style = Stroke(2.dp.toPx()))
        drawCircle(color, 3.dp.toPx(), Offset(point.first, point.second))
    }
}

/** Brightness (exposure compensation) slider, shown after a tap or when reducing glare. */
@Composable
fun ExposureSlider(camera: UpmeraCamera, onInteract: () -> Unit, modifier: Modifier = Modifier) {
    val range = camera.exposureRange ?: return
    val step = camera.exposureStep
    Row(
        modifier
            .fillMaxWidth(0.8f)
            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.WbSunny, contentDescription = "밝기", tint = Color.White)
        Slider(
            value = camera.exposureIndex.toFloat(),
            onValueChange = {
                camera.setExposure(it.roundToInt())
                onInteract()
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0),
            colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(
            String.format(Locale.US, "%+.1f", camera.exposureIndex * step),
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.width(36.dp),
        )
    }
}

/**
 * Samples the preview twice a second and returns where reflected light washes
 * out the picture. Needs two hits in a row to appear and two misses to clear.
 */
@Composable
fun rememberGlare(previewView: PreviewView?, active: Boolean): GlareResult? {
    var shown by remember { mutableStateOf<GlareResult?>(null) }
    var streak by remember { mutableIntStateOf(0) }
    LaunchedEffect(previewView, active) {
        shown = null
        streak = 0
        if (previewView == null || !active) return@LaunchedEffect
        while (true) {
            delay(500)
            val frame = previewView.bitmap ?: continue
            val result = withContext(Dispatchers.Default) {
                val small = Bitmap.createScaledBitmap(frame, 90, 120, true)
                val pixels = IntArray(small.width * small.height)
                small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
                if (small !== frame) small.recycle()
                frame.recycle()
                GlareDetector.analyze(pixels, 90, 120)
            }
            if (result.found) {
                streak = if (streak >= 0) streak + 1 else 1
                if (streak >= 2) shown = result
            } else {
                streak = if (streak <= 0) streak - 1 else -1
                if (streak <= -2) shown = null
            }
        }
    }
    return shown
}

/** Outlines the washed-out areas on the preview. */
@Composable
fun GlareOverlay(glare: GlareResult?) {
    AnimatedVisibility(glare != null, enter = fadeIn(), exit = fadeOut()) {
        val g = glare ?: return@AnimatedVisibility
        Canvas(Modifier.fillMaxSize()) {
            val cw = size.width / g.cols
            val ch = size.height / g.rows
            g.cells.forEach { (c, r) ->
                drawRect(
                    Color(0x55FF5252),
                    topLeft = Offset(c * cw, r * ch),
                    size = Size(cw, ch),
                )
            }
        }
    }
}

/** "반사광 감지" hint with a one-tap fix. */
@Composable
fun GlareHint(visible: Boolean, onReduce: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Column(
            Modifier
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text("반사광이 있어요", color = Color(0xFFFF8A80), fontSize = 13.sp)
                    Text(
                        "폰을 살짝 기울이거나 조명을 피해서 찍어보세요",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onReduce) { Text("반사 줄이기") }
            }
        }
    }
}
