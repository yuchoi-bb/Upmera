package com.upmera.camera.ui

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.BackgroundBlur
import com.upmera.camera.edit.Mark
import com.upmera.camera.edit.Markup
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.RecognitionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

internal fun problem(e: Throwable): String = (e as? RecognitionException)?.message ?: "처리하지 못했어요 (${e.javaClass.simpleName})"

@Composable
internal fun BlurTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    var blur by remember { mutableStateOf<BackgroundBlur?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var strength by remember { mutableFloatStateOf(12f) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(photo) {
        withContext(Dispatchers.Default) { runCatching { BackgroundBlur(photo) } }.onSuccess { blur = it }.onFailure { error = problem(it) }
    }
    LaunchedEffect(blur, strength) {
        delay(60)
        blur?.let { b -> preview = withContext(Dispatchers.Default) { b.preview(strength.roundToInt()) } }
    }
    ToolFrame(
        "배경 흐리게", blur != null, edit = { blur!!.full(strength.roundToInt()) }, onClose, onDone,
        picture = {
            Image((preview ?: photo).asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            if (blur == null && error == null) Busy("사람과 배경을 나누는 중…")
        },
        compare = { CompareView(photo, preview ?: photo) },
        controls = {
            error?.let { Text(it, color = Color(0xFFFF8A65), fontSize = 13.sp) }
            LabeledSlider("세기", strength, 2f..40f, { "${it.roundToInt()}" }) { strength = it }
        },
    )
}

private enum class MarkKind(val label: String) { PEN("그리기"), TEXT("글씨"), MOSAIC("모자이크") }

private val MarkColors = listOf(
    Color(0xFFFF1744), Color(0xFFFFEB3B), Color(0xFF00E676), Color(0xFF2979FF), Color(0xFFFF4081), Color.White, Color.Black,
)

@Composable
internal fun MarkupTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val scope = rememberCoroutineScope()
    val markup = remember(photo) { Markup(photo) }
    val marks = remember { mutableStateListOf<Mark>() }
    var kind by remember { mutableStateOf(MarkKind.PEN) }
    var color by remember { mutableStateOf(MarkColors[0]) }
    var size by remember { mutableFloatStateOf(14f) }
    var writing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val long = max(photo.width, photo.height)

    /** The text being placed: the newest mark, while the text tool is on. */
    fun placing() = if (kind == MarkKind.TEXT) marks.lastOrNull() as? Mark.Words else null

    ToolFrame(
        "글씨·그리기·모자이크", marks.isNotEmpty() && !busy, edit = { markup.render(marks.toList()) }, onClose, onDone,
        picture = {
            PaintArea(
                photo, emptyList(), size, enabled = !busy,
                marker = when (kind) {
                    MarkKind.PEN -> color
                    MarkKind.MOSAIC -> Color.Gray.copy(alpha = 0.7f)
                    MarkKind.TEXT -> Color.Transparent
                },
                overlay = { markup.draw(it, marks) },
                onStroke = { s ->
                    message = null
                    when (kind) {
                        MarkKind.PEN -> marks += Mark.Pen(s, color.toArgb())
                        MarkKind.MOSAIC -> marks += Mark.Mosaic(s)
                        MarkKind.TEXT -> placing()?.let {
                            marks[marks.lastIndex] = it.copy(x = s.points[s.points.size - 2], y = s.points.last())
                        } ?: run { writing = true }
                    }
                },
            )
            if (busy) Busy("얼굴 찾는 중…")
        },
        compare = {
            val now = marks.toList()
            val result by produceState<Bitmap?>(null, now) { value = withContext(Dispatchers.Default) { markup.render(now) } }
            result?.let { CompareView(photo, it) }
        },
        controls = {
            Text(
                message ?: when (kind) {
                    MarkKind.PEN -> "한 손가락으로 그리고, 두 손가락으로 확대해요"
                    MarkKind.TEXT -> if (placing() == null) "'글씨 넣기'를 누르세요" else "글씨를 놓을 자리를 누르세요"
                    MarkKind.MOSAIC -> "가릴 곳을 문지르거나 '얼굴 모두 가리기'를 누르세요"
                },
                color = Faint, fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MarkKind.entries.forEach { k -> FilterChip(selected = k == kind, onClick = { kind = k; message = null }, label = { Text(k.label) }) }
                OutlinedButton(onClick = { marks.removeAt(marks.lastIndex) }, enabled = marks.isNotEmpty() && !busy) { Text("되돌리기") }
            }
            if (kind == MarkKind.MOSAIC) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            withContext(Dispatchers.Default) {
                                runCatching {
                                    val small = PhotoOps.small(photo, 1600)
                                    val s = photo.width / small.width.toFloat()
                                    MlKit.faces(small).map { f ->
                                        val grow = f.box.width() * 0.12f
                                        RectF((f.box.left - grow) * s, (f.box.top - grow * 2) * s, (f.box.right + grow) * s, (f.box.bottom + grow) * s)
                                    }
                                }
                            }.onSuccess { faces ->
                                marks += faces.map { Mark.MosaicArea(it) }
                                message = if (faces.isEmpty()) "얼굴을 찾지 못했어요" else "얼굴 ${faces.size}개를 가렸어요. 빠진 얼굴은 직접 문질러 주세요"
                            }.onFailure { message = problem(it) }
                            busy = false
                        }
                    },
                ) { Text("얼굴 모두 가리기") }
            } else {
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (kind == MarkKind.TEXT) OutlinedButton(onClick = { writing = true }) { Text("글씨 넣기") }
                    MarkColors.forEach { c ->
                        Box(
                            Modifier.size(28.dp).background(c, CircleShape)
                                .border(if (c == color) 3.dp else 1.dp, if (c == color) Accent else Color.Gray, CircleShape)
                                .clickable {
                                    color = c
                                    placing()?.let { marks[marks.lastIndex] = it.copy(color = c.toArgb()) }
                                },
                        )
                    }
                }
            }
            LabeledSlider(if (kind == MarkKind.TEXT) "글씨 크기" else "굵기", size, 4f..60f, { "${it.roundToInt()}" }) {
                size = it
                placing()?.let { w -> marks[marks.lastIndex] = w.copy(size = textSize(it, long)) }
            }
        },
    )

    if (writing) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { writing = false },
            title = { Text("글씨 넣기") },
            text = { OutlinedTextField(text, { text = it }, maxLines = 4, placeholder = { Text("내용") }) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    marks += Mark.Words(text.trim(), photo.width / 2f, photo.height / 2f, textSize(size, long), color.toArgb())
                    writing = false
                }) { Text("넣기") }
            },
            dismissButton = { TextButton(onClick = { writing = false }) { Text("취소") } },
        )
    }
}

private fun textSize(slider: Float, long: Int) = long * (0.015f + slider * 0.0025f)
