package com.upmera.camera.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.Straighten
import com.upmera.camera.edit.StraightenMath
import com.upmera.camera.edit.Tilt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/** Makes walls, doors and boards that were taken at an angle rectangular again. */
@Composable
internal fun StraightenTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val small = remember(photo) { PhotoOps.small(photo, 1440) }
    var tilt by remember { mutableStateOf(Tilt()) }
    var message by remember { mutableStateOf<String?>(null) }
    /** Each request looks for the lines once more; the first comes with opening the tool. */
    var requests by remember { mutableIntStateOf(1) }
    LaunchedEffect(requests) {
        message = "곧은 줄을 찾는 중…"
        val found = withContext(Dispatchers.Default) { runCatching { Straighten.find(photo) }.getOrNull() }
        message = when {
            found == null -> "곧은 줄을 충분히 찾지 못했어요. 아래 막대로 맞춰 주세요"
            found == Tilt() || (abs(found.pitch) < 0.4f && abs(found.yaw) < 0.4f && abs(found.roll) < 0.2f) -> "이미 반듯한 사진이에요"
            else -> "벽이나 문의 줄에 맞춰 폈어요. 막대로 더 맞출 수 있어요"
        }
        if (found != null) tilt = found
    }
    val degrees = { v: Float -> String.format(Locale.US, "%.1f°", v) }
    ToolFrame(
        "기울기 펴기", tilt != Tilt(), edit = { Straighten.apply(photo, tilt) }, onClose, onDone,
        picture = { Straightened(small, tilt) },
        compare = {
            val result by produceState<Bitmap?>(null, small, tilt) { value = withContext(Dispatchers.Default) { Straighten.apply(small, tilt) } }
            result?.let { CompareView(photo, it, sameShape = false) }
        },
        controls = {
            message?.let { Text(it, color = Faint, fontSize = 13.sp) }
            val most = StraightenMath.MAX_TILT
            LabeledSlider("위아래", tilt.pitch, -most..most, degrees) { tilt = tilt.copy(pitch = it); message = null }
            LabeledSlider("좌우", tilt.yaw, -most..most, degrees) { tilt = tilt.copy(yaw = it); message = null }
            LabeledSlider("수평", tilt.roll, -StraightenMath.MAX_ROLL..StraightenMath.MAX_ROLL, degrees) { tilt = tilt.copy(roll = it); message = null }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { requests++ }) { Text("자동으로 펴기") }
                OutlinedButton(onClick = { tilt = Tilt(); message = null }, enabled = tilt != Tilt()) { Text("처음으로") }
            }
        },
    )
}

/** The result with a fine grid to judge by eye whether lines are straight. */
@Composable
private fun Straightened(photo: Bitmap, tilt: Tilt) {
    val matrix = remember(photo, tilt) { Straighten.matrix(tilt, photo.width, photo.height) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val s = min(size.width / photo.width, size.height / photo.height)
        val w = photo.width * s
        val h = photo.height * s
        val x = (size.width - w) / 2
        val y = (size.height - h) / 2
        clipRect(x, y, x + w, y + h) {
            drawIntoCanvas {
                val c = it.nativeCanvas
                val before = c.save()
                c.translate(x, y)
                c.scale(s, s)
                c.drawBitmap(photo, matrix, paint)
                c.restoreToCount(before)
            }
        }
        val line = Color.White.copy(alpha = 0.3f)
        for (i in 1..5) {
            drawLine(line, Offset(x + w * i / 6, y), Offset(x + w * i / 6, y + h))
            drawLine(line, Offset(x, y + h * i / 6), Offset(x + w, y + h * i / 6))
        }
    }
}
