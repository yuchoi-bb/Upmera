package com.upmera.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Deblur
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Transform
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.Adjust
import com.upmera.camera.edit.ColorMath
import com.upmera.camera.edit.CropMath
import com.upmera.camera.edit.CropRect
import com.upmera.camera.edit.PhotoEnhancer
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoFilter
import com.upmera.camera.edit.PhotoOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Tool { ERASE, SHARPEN, CROP, ADJUST, FILTER, BLUR, MARKUP, STRAIGHTEN }

/** How many earlier versions are kept for undo (each up to ~50 MB). */
private const val MAX_UNDO = 3

/** A state of the photo. [shape] counts crops and turns: with the same count, two versions line up. */
private class Version(val photo: Bitmap, val shape: Int)

/** Photo editor: every tool turns the current picture into a new one, which can be undone. */
@Composable
fun EditorScreen(uri: Uri, onClose: () -> Unit, onSaved: (Uri) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var shape by remember { mutableIntStateOf(0) }
    val undo = remember { mutableStateListOf<Version>() }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    /** The original while the photo is held down. */
    var holding by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    /** Compare with the version before the last edit instead of the original. */
    var withLast by remember { mutableStateOf(false) }
    var askLeave by remember { mutableStateOf(false) }
    val changed = photo != null && photo !== original

    LaunchedEffect(uri) {
        photo = withContext(Dispatchers.IO) { runCatching { PhotoFiles.load(context, uri) }.getOrNull() }
        original = photo
        if (photo == null) message = "사진을 열지 못했어요"
    }

    fun commit(result: Bitmap, reshaped: Boolean = false) {
        photo?.let { undo += Version(it, shape) }
        if (reshaped) shape++
        if (undo.size > MAX_UNDO) undo.removeAt(0)
        photo = result
        tool = null
        message = null
    }

    fun run(label: String, block: suspend () -> Unit) {
        busy = label
        message = null
        failed = false
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Editor", label, e)
                message = "처리하지 못했어요 (${e.javaClass.simpleName}: ${e.message?.take(80)})"
                failed = true
            } catch (e: OutOfMemoryError) {
                message = "메모리가 부족해요. 다른 앱을 닫고 다시 해 주세요"
                failed = true
            } finally {
                busy = null
            }
        }
    }

    fun enhance() {
        val source = photo ?: return
        run("화질을 개선하는 중… 0%") {
            val started = android.os.SystemClock.elapsedRealtime()
            commit(
                withContext(Dispatchers.Default) {
                    PhotoEnhancer(context).enhance(source) { p ->
                        ensureActive() // the cancel button stops here
                        busy = "화질을 개선하는 중… ${(p * 100).toInt()}%"
                    }
                },
            )
            comparing = true
            withLast = undo.size > 1
            val seconds = (android.os.SystemClock.elapsedRealtime() - started) / 1000
            message = "화질을 개선했어요 (${seconds}초). 선을 좌우로 밀어 비교하고, 두 손가락으로 확대해 보세요"
        }
    }

    HoldUpdates()
    BackHandler { if (busy != null) job?.cancel() else if (changed) askLeave = true else onClose() }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton { if (busy == null) { if (changed) askLeave = true else onClose() } }
                Text("편집", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { undo.removeLastOrNull()?.let { photo = it.photo; shape = it.shape; message = null; if (undo.isEmpty()) comparing = false } },
                    enabled = undo.isNotEmpty() && busy == null,
                ) { Text("되돌리기") }
                Button(
                    onClick = {
                        val result = photo ?: return@Button
                        run("저장하는 중…") { onSaved(withContext(Dispatchers.IO) { PhotoFiles.saveCopy(context, uri, result) }) }
                    },
                    enabled = changed && busy == null,
                    modifier = Modifier.padding(end = 12.dp),
                ) { Text("저장") }
            }

            Box(
                Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        val timer = scope.launch { delay(200); holding = true }
                        tryAwaitRelease()
                        timer.cancel()
                        holding = false
                    })
                },
                contentAlignment = Alignment.Center,
            ) {
                val now = photo
                val first = original
                if (comparing && changed && now != null && first != null) {
                    val before = undo.lastOrNull().takeIf { withLast } ?: Version(first, 0)
                    CompareView(before.photo, now, sameShape = before.shape == shape)
                } else {
                    (if (holding) first else now)?.let {
                        Image(it.asImageBitmap(), contentDescription = "사진", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                    if (holding) Tag("원본", Modifier.align(Alignment.TopCenter))
                }
                busy?.let { Busy(it) { job?.cancel() } }
            }

            if (changed) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(comparing, onClick = { comparing = !comparing; message = null }, label = { Text("전후 비교") }, enabled = busy == null)
                    if (comparing && undo.size > 1) {
                        FilterChip(!withLast, onClick = { withLast = false }, label = { Text("원본과") })
                        FilterChip(withLast, onClick = { withLast = true }, label = { Text("직전과") })
                    }
                }
            }
            Text(
                message ?: if (comparing && (undo.lastOrNull()?.shape.takeIf { withLast } ?: 0) != shape) "사진 모양이 바뀌어서 이전과 이후를 따로 보여줘요"
                else if (comparing) "선을 좌우로 밀어 비교하고, 두 손가락으로 확대해 보세요"
                else if (changed) "'전후 비교'를 누르거나 사진을 누르고 있으면 비교할 수 있어요" else "도구를 고르세요. 원본 사진은 바뀌지 않아요",
                color = if (failed && message != null) Color(0xFFFF8A65) else Faint, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            val ready = photo != null && busy == null
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp)) {
                ActionButton(Icons.Filled.HighQuality, "화질 개선", enabled = ready) { enhance() }
                ActionButton(Icons.Filled.Deblur, "선명하게", enabled = ready) { tool = Tool.SHARPEN }
                ActionButton(Icons.Filled.AutoFixHigh, "지우기", enabled = ready) { tool = Tool.ERASE }
                ActionButton(Icons.Filled.AutoAwesome, "자동 보정", enabled = ready) {
                    val source = photo ?: return@ActionButton
                    run("보정하는 중…") {
                        commit(withContext(Dispatchers.Default) { PhotoOps.toned(source, 0.7f) })
                        comparing = true
                        withLast = undo.size > 1
                        message = "자동 보정했어요. 선을 좌우로 밀어 비교해 보세요"
                    }
                }
                ActionButton(Icons.Filled.Crop, "자르기·회전", enabled = ready) { tool = Tool.CROP }
                ActionButton(Icons.Filled.Transform, "기울기 펴기", enabled = ready) { tool = Tool.STRAIGHTEN }
                ActionButton(Icons.Filled.Tune, "밝기·색", enabled = ready) { tool = Tool.ADJUST }
                ActionButton(Icons.Filled.FilterVintage, "필터", enabled = ready) { tool = Tool.FILTER }
                ActionButton(Icons.Filled.BlurOn, "배경 흐리게", enabled = ready) { tool = Tool.BLUR }
                ActionButton(Icons.Filled.Draw, "글씨·모자이크", enabled = ready) { tool = Tool.MARKUP }
            }
        }
    }

    val current = photo
    if (current != null) when (tool) {
        Tool.ERASE -> EraserScreen(current, onClose = { tool = null }, onDone = ::commit)
        Tool.SHARPEN -> SharpenTool(current, onClose = { tool = null }, onDone = ::commit)
        Tool.CROP -> CropTool(current, onClose = { tool = null }, onDone = { commit(it, reshaped = true) })
        Tool.ADJUST -> AdjustTool(current, onClose = { tool = null }, onDone = ::commit)
        Tool.FILTER -> FilterTool(current, onClose = { tool = null }, onDone = ::commit)
        Tool.STRAIGHTEN -> StraightenTool(current, onClose = { tool = null }, onDone = { commit(it, reshaped = true) })
        Tool.BLUR -> BlurTool(current, onClose = { tool = null }, onDone = ::commit)
        Tool.MARKUP -> MarkupTool(current, onClose = { tool = null }, onDone = ::commit)
        null -> Unit
    }

    if (askLeave) {
        AlertDialog(
            onDismissRequest = { askLeave = false },
            title = { Text("저장하지 않고 나갈까요?") },
            text = { Text("편집한 내용이 사라져요. 원본 사진은 그대로 있어요.") },
            confirmButton = { TextButton(onClick = onClose) { Text("나가기") } },
            dismissButton = { TextButton(onClick = { askLeave = false }) { Text("계속 편집") } },
        )
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) = Text(
    text, color = Color.White, fontSize = 13.sp,
    modifier = modifier.padding(8.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 4.dp),
)

@Composable
internal fun Busy(text: String, onCancel: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).pointerInput(Unit) { detectTapGestures {} },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(text, color = Color.White)
        if (onCancel != null) TextButton(onClick = onCancel) { Text("취소") }
    }
}

/** Common frame of a tool: picture on top, controls below, cancel and apply in the title bar. */
@Composable
internal fun ToolFrame(
    title: String,
    canApply: Boolean,
    edit: () -> Bitmap,
    onClose: () -> Unit,
    onDone: (Bitmap) -> Unit,
    picture: @Composable () -> Unit,
    /** Before and after of the current settings, to look at before applying them. */
    compare: @Composable () -> Unit,
    controls: @Composable () -> Unit,
) {
    var comparing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    BackHandler { if (!busy) onClose() }
    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onClose, enabled = !busy) { Text("취소") }
                Spacer(Modifier.weight(1f))
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(
                    enabled = canApply && !busy,
                    onClick = {
                        busy = true
                        failed = false
                        scope.launch {
                            val result = withContext(Dispatchers.Default) { runCatching(edit).getOrNull() }
                            busy = false
                            if (result != null) onDone(result) else failed = true
                        }
                    },
                ) { Text("적용") }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (comparing && canApply) compare() else picture()
                if (busy) Busy("적용하는 중…")
            }
            if (failed) Text("적용하지 못했어요", color = Color(0xFFFF8A65), modifier = Modifier.padding(horizontal = 16.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                FilterChip(comparing && canApply, onClick = { comparing = !comparing }, label = { Text("전후 비교") }, enabled = canApply && !busy)
                controls()
            }
        }
    }
}

@Composable
private fun SharpenTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    var amount by remember { mutableFloatStateOf(0.8f) }
    val small = remember(photo) { PhotoOps.small(photo, 1440) }
    var preview by remember { mutableStateOf(small) }
    LaunchedEffect(small, amount) {
        delay(80) // wait until the slider rests
        preview = withContext(Dispatchers.Default) { PhotoOps.sharpened(small, amount) }
    }
    ToolFrame(
        "선명하게", amount > 0f, edit = { PhotoOps.sharpened(photo, amount) }, onClose, onDone,
        picture = { Image(preview.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) },
        compare = { CompareView(small, preview) },
        controls = { LabeledSlider("세기", amount, 0f..2f, { "${(it * 50).roundToInt()}" }) { amount = it } },
    )
}

@Composable
private fun AdjustTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    var a by remember { mutableStateOf(Adjust()) }
    val matrix = ColorMath.of(a)
    val percent = { v: Float -> "${(v * 100).roundToInt()}" }
    ToolFrame(
        "밝기·색", a != Adjust(), edit = { PhotoOps.colored(photo, matrix) }, onClose, onDone,
        picture = { Tinted(photo, matrix, Modifier.fillMaxSize()) },
        compare = { CompareView(photo, photo, afterFilter = tint(matrix)) },
        controls = {
            LabeledSlider("밝기", a.brightness, -1f..1f, percent) { a = a.copy(brightness = it) }
            LabeledSlider("대비", a.contrast, -1f..1f, percent) { a = a.copy(contrast = it) }
            LabeledSlider("채도", a.saturation, -1f..1f, percent) { a = a.copy(saturation = it) }
            LabeledSlider("색온도", a.warmth, -1f..1f, percent) { a = a.copy(warmth = it) }
        },
    )
}

@Composable
private fun FilterTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    var filter by remember { mutableStateOf(PhotoFilter.NONE) }
    val small = remember(photo) { PhotoOps.small(photo, 200) }
    ToolFrame(
        "필터", filter != PhotoFilter.NONE, edit = { PhotoOps.colored(photo, filter.matrix) }, onClose, onDone,
        picture = { Tinted(photo, filter.matrix, Modifier.fillMaxSize()) },
        compare = { CompareView(photo, photo, afterFilter = tint(filter.matrix)) },
        controls = {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhotoFilter.entries.forEach { f ->
                    Column(Modifier.clickable { filter = f }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Tinted(small, f.matrix, Modifier.size(68.dp).clip(RoundedCornerShape(10.dp)), ContentScale.Crop)
                        Text(f.label, color = if (f == filter) Accent else Color.White, fontSize = 12.sp)
                    }
                }
            }
        },
    )
}

@Composable
private fun Tinted(photo: Bitmap, matrix: FloatArray, modifier: Modifier, scale: ContentScale = ContentScale.Fit) {
    val image = remember(photo) { photo.asImageBitmap() }
    Image(image, null, contentScale = scale, colorFilter = tint(matrix), modifier = modifier)
}

private fun tint(matrix: FloatArray) = ColorFilter.colorMatrix(ColorMatrix(matrix.copyOf()))

@Composable
internal fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, text: (Float) -> String, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Faint, fontSize = 13.sp, modifier = Modifier.width(48.dp))
        Slider(value, onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text(text(value), color = Color.White, fontSize = 13.sp, modifier = Modifier.width(40.dp).padding(start = 8.dp))
    }
}

private val CropShapes = listOf<Pair<String, Float?>>(
    "자유" to null, "1:1" to 1f, "4:3" to 4f / 3f, "3:4" to 3f / 4f, "16:9" to 16f / 9f, "9:16" to 9f / 16f,
)

@Composable
private fun CropTool(photo: Bitmap, onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val scope = rememberCoroutineScope()
    var work by remember { mutableStateOf(photo) }
    var degrees by remember { mutableFloatStateOf(0f) }
    var shape by remember { mutableStateOf(CropShapes[0]) }
    var turning by remember { mutableStateOf(false) }
    val w = work.width.toFloat()
    val h = work.height.toFloat()
    var crop by remember { mutableStateOf(CropMath.centered(w, h, null)) }

    fun turn(edit: (Bitmap) -> Bitmap) {
        turning = true
        val source = work
        scope.launch {
            withContext(Dispatchers.Default) { runCatching { edit(source) }.getOrNull() }?.let {
                work = it
                crop = CropMath.centered(it.width.toFloat(), it.height.toFloat(), shape.second)
            }
            turning = false
        }
    }

    val full = crop == CropMath.centered(w, h, null)
    ToolFrame(
        "자르기·회전", !turning && (work !== photo || degrees != 0f || !full),
        edit = { if (degrees == 0f && full) work else PhotoOps.cropped(work, crop, degrees) }, onClose, onDone,
        picture = { CropArea(work, degrees, crop, shape.second) { crop = it } },
        compare = {
            val result by produceState<Bitmap?>(null, work, crop, degrees) {
                value = withContext(Dispatchers.Default) { runCatching { PhotoOps.cropped(work, crop, degrees) }.getOrNull() }
            }
            result?.let { CompareView(photo, it, sameShape = false) }
        },
        controls = {
            LabeledSlider("기울기", degrees, -15f..15f, { "${it.roundToInt()}°" }) { degrees = if (abs(it) < 0.4f) 0f else it }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { turn(PhotoOps::turned) }, enabled = !turning) { Text("90° 회전") }
                OutlinedButton(onClick = { turn(PhotoOps::flipped) }, enabled = !turning) { Text("좌우 반전") }
                CropShapes.forEach { s ->
                    FilterChip(selected = s == shape, onClick = { shape = s; crop = CropMath.centered(w, h, s.second) }, label = { Text(s.first) })
                }
            }
        },
    )
}

/** The photo with a crop frame: drag a corner to resize, the inside to move. */
@Composable
private fun CropArea(photo: Bitmap, degrees: Float, crop: CropRect, ratio: Float?, onCrop: (CropRect) -> Unit) {
    val image = remember(photo) { photo.asImageBitmap() }
    val w = photo.width.toFloat()
    val h = photo.height.toFloat()
    val latest by androidx.compose.runtime.rememberUpdatedState(crop)
    Canvas(
        Modifier.fillMaxSize().padding(20.dp).pointerInput(photo, ratio) {
            val s = min(size.width / w, size.height / h)
            val origin = Offset((size.width - w * s) / 2, (size.height - h * s) / 2)
            val reach = 36.dp.toPx() / s
            awaitEachGesture {
                val down = awaitFirstDown()
                val start = (down.position - origin) / s
                val r = latest
                val left = abs(start.x - r.left) < abs(start.x - r.right)
                val top = abs(start.y - r.top) < abs(start.y - r.bottom)
                val corner = Offset(if (left) r.left else r.right, if (top) r.top else r.bottom)
                val resizing = (start - corner).getDistance() < reach
                if (!resizing && (start.x !in r.left..r.right || start.y !in r.top..r.bottom)) return@awaitEachGesture
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val d = (change.position - down.position) / s
                    onCrop(
                        if (resizing) CropMath.dragCorner(r, left, top, corner.x + d.x, corner.y + d.y, w, h, ratio, min(w, h) * 0.08f)
                        else CropMath.move(r, d.x, d.y, w, h),
                    )
                    change.consume()
                }
            }
        },
    ) {
        val s = min(size.width / w, size.height / h)
        val origin = Offset((size.width - w * s) / 2, (size.height - h * s) / 2)
        clipRect(origin.x, origin.y, origin.x + w * s, origin.y + h * s) {
            val cover = CropMath.coverScale(w, h, degrees)
            val middle = Offset(origin.x + w * s / 2, origin.y + h * s / 2)
            withTransform({ rotate(degrees, middle); scale(cover, cover, middle) }) {
                drawImage(
                    image, dstOffset = IntOffset(origin.x.roundToInt(), origin.y.roundToInt()),
                    dstSize = IntSize((w * s).roundToInt(), (h * s).roundToInt()), filterQuality = FilterQuality.Medium,
                )
            }
        }
        val a = origin + Offset(crop.left, crop.top) * s
        val b = origin + Offset(crop.right, crop.bottom) * s
        val dark = Color.Black.copy(alpha = 0.6f)
        val end = origin + Offset(w * s, h * s)
        drawRect(dark, origin, Size(end.x - origin.x, a.y - origin.y))
        drawRect(dark, Offset(origin.x, b.y), Size(end.x - origin.x, end.y - b.y))
        drawRect(dark, Offset(origin.x, a.y), Size(a.x - origin.x, b.y - a.y))
        drawRect(dark, Offset(b.x, a.y), Size(end.x - b.x, b.y - a.y))
        for (i in 1..2) {
            val x = a.x + (b.x - a.x) * i / 3
            val y = a.y + (b.y - a.y) * i / 3
            drawLine(Color.White.copy(alpha = 0.4f), Offset(x, a.y), Offset(x, b.y))
            drawLine(Color.White.copy(alpha = 0.4f), Offset(a.x, y), Offset(b.x, y))
        }
        drawRect(Color.White, a, Size(b.x - a.x, b.y - a.y), style = Stroke(2.dp.toPx()))
        listOf(a, Offset(b.x, a.y), Offset(a.x, b.y), b).forEach { drawCircle(Accent, 7.dp.toPx(), it) }
    }
}
