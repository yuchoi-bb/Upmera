package com.upmera.camera.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.camera.WideCrop
import kotlinx.coroutines.delay

/**
 * Keeps the zoom at the "as if held sideways" view while wide photos are on. The camera
 * goes back to 1x whenever it restarts, so this runs again after each such change.
 */
@Composable
fun WideZoomEffect(camera: UpmeraCamera) {
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    var wasWide by remember { mutableStateOf(false) }
    LaunchedEffect(camera.wideActive, camera.lensFacing, resumes) {
        if (!camera.wideActive && !wasWide) return@LaunchedEffect
        delay(500) // let the camera restart first
        camera.applyWideZoom()
        wasWide = camera.wideActive
    }
}

/** Darkens the parts of the preview that a wide photo leaves out. */
@Composable
fun WideMask(camera: UpmeraCamera) {
    if (!camera.wideActive) return
    var sideways by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            sideways = camera.previewUprightRotation() % 180 != 0
            delay(300)
        }
    }
    val ratio = camera.aspect.ratio
    Canvas(Modifier.fillMaxSize()) {
        val r = WideCrop.rawRect(size.width.toInt(), size.height.toInt(), sideways, ratio)
        val (left, top, right, bottom) = r.map { it.toFloat() }
        val dark = Color.Black.copy(alpha = 0.8f)
        if (top > 1f) {
            drawRect(dark, size = Size(size.width, top))
            drawRect(dark, topLeft = Offset(0f, bottom), size = Size(size.width, size.height - bottom))
        }
        if (left > 1f) {
            drawRect(dark, size = Size(left, size.height))
            drawRect(dark, topLeft = Offset(right, 0f), size = Size(size.width - right, size.height))
        }
        drawRect(
            Color.White.copy(alpha = 0.8f),
            topLeft = Offset(left, top),
            size = Size(right - left, bottom - top),
            style = Stroke(1.dp.toPx()),
        )
    }
}
