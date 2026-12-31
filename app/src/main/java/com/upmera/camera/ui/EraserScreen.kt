package com.upmera.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.GeminiClient
import com.upmera.camera.edit.GeminiException
import com.upmera.camera.edit.GeminiSettings
import com.upmera.camera.edit.ObjectEraser
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.Stroke
import com.upmera.camera.edit.toPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.min
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke

private val Marker = Color(0xFFFFEB3B).copy(alpha = 0.55f)

/** Paint over something like with a highlighter, then have Gemini erase it. */
@Composable
fun EraserScreen(uri: Uri, onClose: () -> Unit, onSaved: (Uri) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { GeminiSettings(context) }
    val client = remember { GeminiClient(settings) }

    var photo by remember { mutableStateOf<Bitmap?>(null) }
    /** The picture before the last erase, for undo and comparing. */
    var previous by remember { mutableStateOf<Bitmap?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<Bitmap?>(null) }
    val edited = photo != null && photo !== original
    val strokes = remember { mutableStateListOf<Stroke>() }
    var brush by remember { mutableFloatStateOf(28f) } // dp on screen
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var askKey by remember { mutableStateOf(false) }
    var askLeave by remember { mutableStateOf(false) }

    LaunchedEffect(uri) {
        photo = withContext(Dispatchers.IO) { runCatching { PhotoFiles.load(context, uri) }.getOrNull() }
        original = photo
        if (photo == null) error = "사진을 열지 못했어요"
    }

    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeminiException) {
                error = e.message
            } catch (e: IOException) {
                error = "인터넷이나 저장 공간을 확인해 주세요 (${e.javaClass.simpleName})"
            } catch (e: Exception) {
                error = "처리하지 못했어요 (${e.javaClass.simpleName})"
            } catch (e: OutOfMemoryError) {
                error = "메모리가 부족해요"
            } finally {
                busy = null
            }
        }
    }

    fun erase() {
        val source = photo ?: return
        if (settings.apiKey == null) { askKey = true; return }
        val painted = strokes.toList()
        run("Gemini가 지우는 중… (10~30초)") {
            val result = withContext(Dispatchers.IO) { ObjectEraser(client).erase(source, painted) }
            previous = source
            photo = result
            strokes.clear()
        }
    }

    fun leave() { if (askKey) askKey = false else if (busy != null || edited) askLeave = true else onClose() }
    BackHandler(onBack = ::leave)

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(::leave)
                Text("지우기", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { askKey = true }, enabled = busy == null) { Text("API 키") }
                Button(
                    onClick = {
                        val result = photo ?: return@Button
                        run("저장하는 중…") {
                            val saved = withContext(Dispatchers.IO) { PhotoFiles.saveCopy(context, uri, result) }
                            onSaved(saved)
                        }
                    },
                    enabled = edited && busy == null,
                    modifier = Modifier.padding(end = 12.dp),
                ) { Text("저장") }
            }

            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                photo?.let { current ->
                    PaintArea(
                        photo = if (comparing) previous ?: current else current,
                        strokes = if (comparing) emptyList() else strokes,
                        brushDp = brush,
                        enabled = busy == null,
                        onStroke = { strokes += it; error = null },
                    )
                }
                busy?.let {
                    Column(
                        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(it, color = Color.White)
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    error ?: when {
                        strokes.isNotEmpty() -> "다 칠했으면 '지우고 배경 채우기'를 누르세요"
                        edited -> "더 지울 부분을 칠하거나 저장하세요"
                        else -> "지울 부분을 형광펜처럼 칠하세요 · 두 손가락으로 확대"
                    },
                    color = if (error != null) Color(0xFFFF8A65) else Color.White.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("펜 굵기", color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp)
                    Spacer(Modifier.width(8.dp))
                    Slider(value = brush, onValueChange = { brush = it }, valueRange = 8f..70f, enabled = busy == null)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                            else previous?.let { photo = it; previous = null; comparing = false }
                        },
                        enabled = busy == null && (strokes.isNotEmpty() || previous != null),
                        modifier = Modifier.weight(1f),
                    ) { Text("되돌리기") }
                    if (previous != null) {
                        OutlinedButton(
                            onClick = { comparing = !comparing },
                            enabled = busy == null,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (comparing) "지운 뒤 보기" else "전 사진 보기") }
                    }
                }
                Button(
                    onClick = { comparing = false; erase() },
                    enabled = busy == null && strokes.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("지우고 배경 채우기") }
            }
        }
    }

    if (askKey) {
        ApiKeyDialog(settings, client, onDismiss = { askKey = false }, onReady = {
            askKey = false
            if (strokes.isNotEmpty()) erase()
        })
    }
    if (askLeave) {
        AlertDialog(
            onDismissRequest = { askLeave = false },
            title = { Text("저장하지 않고 나갈까요?") },
            text = { Text("지운 결과가 사라져요. 원본 사진은 그대로 있어요.") },
            confirmButton = { TextButton(onClick = onClose) { Text("나가기") } },
            dismissButton = { TextButton(onClick = { askLeave = false }) { Text("계속 편집") } },
        )
    }
}

/** One finger paints, two fingers zoom and move. */
@Composable
private fun PaintArea(photo: Bitmap, strokes: List<Stroke>, brushDp: Float, enabled: Boolean, onStroke: (Stroke) -> Unit) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var drawing by remember { mutableStateOf<Stroke?>(null) }
    val image = remember(photo) { photo.asImageBitmap() }

    fun scaleFor(w: Float, h: Float) = min(w / photo.width, h / photo.height) * zoom
    /** Screen position of the photo's top left corner. */
    fun originFor(w: Float, h: Float): Offset {
        val s = scaleFor(w, h)
        return Offset((w - photo.width * s) / 2, (h - photo.height * s) / 2) + pan
    }

    Canvas(
        Modifier.fillMaxSize().pointerInput(photo.width, photo.height, brushDp, enabled) {
            if (!enabled) return@pointerInput
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            awaitEachGesture {
                val down = awaitFirstDown()
                fun toPhoto(p: Offset) = (p - originFor(w, h)) / scaleFor(w, h)
                val width = brushDp.dp.toPx() / scaleFor(w, h)
                val points = ArrayList<Float>()
                fun add(p: Offset) {
                    val q = toPhoto(p)
                    points += q.x.coerceIn(0f, photo.width.toFloat())
                    points += q.y.coerceIn(0f, photo.height.toFloat())
                    drawing = Stroke(points.toList(), width)
                }
                add(down.position)
                var zooming = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.count { it.pressed }
                    if (pressed >= 2) {
                        zooming = true
                        drawing = null
                        val center = event.calculateCentroid(useCurrent = false)
                        val next = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                        if (center != Offset.Unspecified) {
                            // Keep the spot between the fingers in place.
                            val fromMiddle = center - Offset(w / 2, h / 2)
                            pan = fromMiddle - (fromMiddle - pan) * (next / zoom) + event.calculatePan()
                        }
                        zoom = next
                        val s = scaleFor(w, h)
                        val limitX = maxOf(0f, (photo.width * s - w) / 2)
                        val limitY = maxOf(0f, (photo.height * s - h) / 2)
                        pan = Offset(pan.x.coerceIn(-limitX, limitX), pan.y.coerceIn(-limitY, limitY))
                    } else if (!zooming) {
                        event.changes.firstOrNull { it.id == down.id && it.positionChanged() }?.let { add(it.position) }
                    }
                    event.changes.forEach { it.consume() }
                    if (pressed == 0) break
                }
                drawing = null
                if (!zooming) onStroke(Stroke(points.toList(), width))
            }
        },
    ) {
        val s = scaleFor(size.width, size.height)
        val o = originFor(size.width, size.height)
        withTransform({ translate(o.x, o.y); scale(s, s, Offset.Zero) }) {
            drawImage(
                image, IntOffset.Zero, IntSize(photo.width, photo.height),
                filterQuality = FilterQuality.Medium,
            )
            // One layer, so overlapping strokes don't get darker.
            drawIntoCanvas { canvas ->
                canvas.saveLayer(
                    androidx.compose.ui.geometry.Rect(Offset.Zero, Size(photo.width.toFloat(), photo.height.toFloat())),
                    Paint().apply { alpha = Marker.alpha },
                )
                (strokes + listOfNotNull(drawing)).forEach {
                    drawPath(
                        it.toPath().asComposePath(), Marker.copy(alpha = 1f),
                        style = DrawStroke(it.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                canvas.restore()
            }
        }
    }
}

@Composable
private fun ApiKeyDialog(settings: GeminiSettings, client: GeminiClient, onDismiss: () -> Unit, onReady: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val saved = settings.apiKey

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Gemini API 키") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "사진 편집은 내 Google 계정의 Gemini API로 해요. Google AI Studio에서 키를 만들어 붙여넣으세요. " +
                        "이미지 편집은 한 번 할 때마다 요금이 나올 수 있어요.",
                    fontSize = 14.sp,
                )
                Text("칠한 부분과 그 주변 사진이 Google로 전송돼요. 키는 이 폰의 앱 안에만 저장돼요.", fontSize = 14.sp)
                if (saved != null) Text("저장된 키: …${saved.takeLast(4)}\n모델: ${settings.model ?: "자동"}", fontSize = 13.sp)
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }
                }) { Text("키 만들러 가기") }
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim(); error = null },
                    label = { Text(if (saved == null) "API 키" else "새 API 키") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = Color(0xFFFF8A65), fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = key.isNotEmpty() && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val failure = withContext(Dispatchers.IO) { runCatching { client.connect(key) }.exceptionOrNull() }
                        busy = false
                        when (failure) {
                            null -> onReady()
                            is GeminiException -> error = failure.message
                            else -> error = "인터넷 연결을 확인해 주세요"
                        }
                    }
                },
            ) { Text(if (busy) "확인 중…" else "확인하고 저장") }
        },
        dismissButton = {
            Row {
                if (saved != null) {
                    TextButton(enabled = !busy, onClick = {
                        settings.apiKey = null
                        settings.model = null
                        onDismiss()
                    }) { Text("키 지우기") }
                }
                TextButton(enabled = !busy, onClick = onDismiss) { Text("닫기") }
            }
        },
    )
}
