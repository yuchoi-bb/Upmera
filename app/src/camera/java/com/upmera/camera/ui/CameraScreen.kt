package com.upmera.camera.ui

import androidx.camera.view.PreviewView
import kotlin.math.abs
import androidx.camera.core.CameraSelector
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.GestureDetector
import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Timer10
import androidx.compose.material.icons.filled.Timer3
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.upmera.camera.Apps
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.upmera.camera.AppState
import com.upmera.camera.Screen
import com.upmera.camera.formatDelay
import com.upmera.camera.camera.CaptureMode
import com.upmera.camera.camera.FlashSetting
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.remote.CameraAction
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CameraScreen(state: AppState) {
    val camera = state.camera

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        TopBar(state)
        UpdateBanner(state.updater)

        var previewView by remember { mutableStateOf<PreviewView?>(null) }
        val glare = rememberGlare(
            previewView,
            active = state.screen == Screen.CAMERA && !camera.isRecording &&
                (camera.mode == CaptureMode.PHOTO || camera.mode == CaptureMode.DOCUMENT),
        )
        // Head angle guide, for selfies only.
        val pose = rememberPose(
            previewView,
            state.face,
            active = state.face.guideEnabled && state.screen == Screen.CAMERA && !camera.isRecording &&
                camera.mode == CaptureMode.PHOTO && camera.lensFacing == CameraSelector.LENS_FACING_FRONT,
            imageRotation = camera::previewUprightRotation,
        )
        val smile = rememberSmileShutter(
            previewView,
            active = state.smileShutter && state.screen == Screen.CAMERA && !camera.isRecording && camera.mode == CaptureMode.PHOTO,
            paused = { camera.countdown != null || camera.burstProgress != null },
            imageRotation = camera::previewUprightRotation,
            onSmile = { camera.smileShot(state.burstSettings) },
        )
        // Focus ring and brightness slider stay for 4 s after the last touch.
        var controlsTick by remember { mutableIntStateOf(0) }
        var controlsVisible by remember { mutableStateOf(false) }
        LaunchedEffect(camera.focusTick, controlsTick) {
            if (camera.focusTick == 0 && controlsTick == 0) return@LaunchedEffect
            controlsVisible = true
            delay(4_000)
            controlsVisible = false
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f / camera.previewAspect.ratio),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            controller = camera.controller
                            addSwipeToSwitchCamera(camera)
                        }.also { previewView = it }
                    },
                )
                ShutterFlash(camera.shutterTick)
                GlareOverlay(glare)
                WideZoomEffect(camera)
                WideMask(camera)
                // The brightness slider uses the same spot while it is shown.
                if (!controlsVisible) PoseOverlay(pose, showAngles = state.debugMode)
                if (camera.countdown == null && !controlsVisible) SmileHint(smile, Modifier.align(Alignment.TopCenter).padding(top = 96.dp))
                FocusRing(camera, controlsVisible)
                if (controlsVisible) {
                    ExposureSlider(
                        camera,
                        onInteract = { controlsTick++ },
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp),
                    )
                }
                GlareHint(
                    visible = glare != null && camera.countdown == null && camera.burstProgress == null,
                    onReduce = {
                        camera.reduceGlare()
                        controlsTick++
                    },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 60.dp, start = 12.dp, end = 12.dp),
                )
                camera.countdown?.let {
                    Text(
                        "$it",
                        modifier = Modifier.align(Alignment.Center),
                        color = Color.White,
                        fontSize = 120.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                ZoomChips(camera, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))

                when (camera.mode) {
                    CaptureMode.DOCUMENT -> ScanHint(
                        "셔터를 누르면 문서 스캔이 시작돼요 · 테두리 자동 인식 · PDF 저장",
                        Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
                    )
                    CaptureMode.BARCODE -> {
                        val result = camera.barcodeResult
                        if (result == null) {
                            ScanHint("QR 코드나 바코드를 비춰주세요", Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
                        } else {
                            BarcodeResultCard(result, onRescan = camera::resumeBarcodeScan, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                    else -> Unit
                }
                // Always composed: registers the scanner launcher (also used by remote buttons).
                DocumentScanHost(state, Modifier.align(Alignment.BottomCenter))
            }

            Column(
                Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (camera.isRecording) RecordingTimer(camera.recordingSeconds)
                camera.burstProgress?.let { (shot, total) -> BurstIndicator(shot, total) }
                RemoteEventChip(state)
            }
            MessageBanner(camera, Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
            if (state.debugMode) {
                DebugLog(state, Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 60.dp))
            }
        }

        PhotoOptions(state)
        ModeSelector(camera)
        val context = LocalContext.current
        var offerGallery by remember { mutableStateOf(false) }
        BottomControls(
            camera, onShutter = state::shutter,
            onGallery = { if (!Apps.openGallery(context, state.face.relativePath)) offerGallery = true },
        )
        if (offerGallery) {
            AlertDialog(
                onDismissRequest = { offerGallery = false },
                title = { Text("업 갤러리 앱이 필요해요") },
                text = { Text("사진 보기와 편집은 이제 따로 나온 업 갤러리 앱에서 해요. 받은 파일을 열어 설치해 주세요.") },
                confirmButton = {
                    TextButton(onClick = { offerGallery = false; Apps.downloadGallery(context) }) { Text("업 갤러리 받기") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        offerGallery = false
                        if (!Apps.openSystemGallery(context)) camera.message = "갤러리를 열지 못했어요"
                    }) { Text("기본 갤러리 열기") }
                },
            )
        }
    }
}

@Composable
private fun TopBar(state: AppState) {
    val camera = state.camera
    Row(
        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = camera::cycleFlash) {
            Icon(
                when (camera.flash) {
                    FlashSetting.OFF -> Icons.Filled.FlashOff
                    FlashSetting.AUTO -> Icons.Filled.FlashAuto
                    FlashSetting.ON -> Icons.Filled.FlashOn
                },
                contentDescription = "플래시",
                tint = if (camera.flash == FlashSetting.OFF) Color.White else Accent,
            )
        }
        IconButton(onClick = camera::cycleTimer) {
            Icon(
                when (camera.timerSeconds) {
                    3 -> Icons.Filled.Timer3
                    10 -> Icons.Filled.Timer10
                    else -> Icons.Filled.Timer
                },
                contentDescription = "타이머",
                tint = if (camera.timerSeconds == 0) Color.White else Accent,
            )
        }
        TextButtonChip(
            text = (if (camera.mode == CaptureMode.PHOTO) camera.aspect else camera.previewAspect).label,
            enabled = camera.mode == CaptureMode.PHOTO && !camera.isRecording,
            onClick = camera::toggleAspect,
        )
        // Debug mode on/off (shows raw button inputs at the bottom-right).
        IconButton(onClick = {
            val enable = !state.debugMode
            state.updateDebugMode(enable)
            state.camera.message = if (enable) "디버그 모드 켜짐" else "디버그 모드 꺼짐"
        }) {
            Icon(
                Icons.Filled.BugReport,
                contentDescription = if (state.debugMode) "디버그 모드 끄기" else "디버그 모드 켜기",
                tint = if (state.debugMode) Accent else Color.White.copy(alpha = 0.6f),
            )
        }
        // Face record settings; yellow while face record is on.
        IconButton(onClick = { state.screen = Screen.FACE_SETTINGS }) {
            Icon(
                Icons.Filled.Face,
                contentDescription = "얼굴 기록 설정",
                tint = if (state.face.enabled && state.face.store.faces.isNotEmpty()) Accent else Color.White,
            )
        }
        IconButton(onClick = { state.screen = Screen.REMOTE_SETTINGS }) {
            Box {
                Icon(
                    Icons.Filled.Headphones,
                    contentDescription = "이어폰 버튼 설정",
                    tint = if (state.currentDevice != null) Accent else Color.White,
                )
                if (state.remoteDelayMs > 0) {
                    // Remote delay badge, e.g. "3초".
                    Text(
                        formatDelay(state.remoteDelayMs),
                        color = Color.Black,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 10.dp, y = 6.dp)
                            .background(Accent, RoundedCornerShape(4.dp))
                            .padding(horizontal = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TextButtonChip(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(1.5.dp, Color.White.copy(alpha = if (enabled) 1f else 0.4f), RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = Color.White.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 13.sp)
    }
}

@Composable
private fun ShutterFlash(tick: Int) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        alpha.snapTo(0.8f)
        alpha.animateTo(0f, tween(250))
    }
    Box(Modifier.fillMaxSize().alpha(alpha.value).background(Color.Black))
}

@Composable
private fun ZoomChips(camera: UpmeraCamera, modifier: Modifier) {
    val zoom by camera.controller.zoomState.observeAsState()
    val z = zoom ?: return
    val presets = buildList {
        if (z.minZoomRatio < 0.95f) add(z.minZoomRatio)
        add(1f)
        if (z.maxZoomRatio >= 2f) add(2f)
        if (z.maxZoomRatio >= 5f) add(5f)
    }
    if (presets.size < 2) return
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        presets.forEachIndexed { i, preset ->
            val next = presets.getOrNull(i + 1) ?: Float.MAX_VALUE
            val selected = z.zoomRatio >= preset - 0.01f && z.zoomRatio < next - 0.01f
            val label = if (selected) formatZoom(z.zoomRatio) + "x" else formatZoom(preset)
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (selected) Color.Black.copy(alpha = 0.6f) else Color.Transparent)
                    .clickable { camera.setZoom(preset) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (selected) Accent else Color.White, fontSize = 12.sp)
            }
        }
    }
}

private fun formatZoom(v: Float): String =
    if (v < 1f) String.format(Locale.US, "%.1f", v).removePrefix("0")
    else if (v % 1f < 0.05f) v.toInt().toString()
    else String.format(Locale.US, "%.1f", v)

@Composable
private fun RecordingTimer(seconds: Long) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFFE53935))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** Shows which earphone signal arrived and what it did, for a few seconds. */
@Composable
private fun RemoteEventChip(state: AppState) {
    val event = state.lastEvent
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(event) {
        if (event == null) return@LaunchedEffect
        visible = true
        delay(2_500)
        visible = false
    }
    AnimatedVisibility(visible = visible && event != null, enter = fadeIn(), exit = fadeOut()) {
        event ?: return@AnimatedVisibility
        val result = if (event.action == CameraAction.NONE) {
            "매칭 없음 · 🎧 설정에서 연결"
        } else {
            state.remoteActionLabel(event.action)
        }
        Surface(
            modifier = Modifier.padding(top = 8.dp),
            shape = RoundedCornerShape(50),
            color = Color.Black.copy(alpha = 0.6f),
        ) {
            Text(
                "🎧 ${event.trigger.label} → $result",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun MessageBanner(camera: UpmeraCamera, modifier: Modifier) {
    val message = camera.message
    LaunchedEffect(message) {
        if (message != null) {
            delay(2_500)
            camera.message = null
        }
    }
    if (message != null) {
        Surface(modifier, shape = RoundedCornerShape(8.dp), color = Color(0xEE222222)) {
            Text(message, color = Color.White, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun ModeSelector(camera: UpmeraCamera) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        CaptureMode.entries.forEach { mode ->
            val selected = camera.mode == mode
            Text(
                mode.label,
                color = if (selected) Accent else Color.White.copy(alpha = if (camera.isRecording) 0.3f else 0.8f),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = !camera.isRecording) { camera.changeMode(mode) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun BottomControls(camera: UpmeraCamera, onShutter: () -> Unit, onGallery: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, bottom = 24.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Last photo / video, opens 업 갤러리.
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color(0xFF2A2A2A))
                .border(BorderStroke(2.dp, Color.White), CircleShape)
                .clickable(enabled = !camera.isRecording, onClickLabel = "업 갤러리 열기", onClick = onGallery),
        ) {
            camera.thumbnail?.let {
                Image(
                    it.asImageBitmap(),
                    contentDescription = "최근 촬영",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        ShutterButton(camera, onShutter)

        IconButton(
            onClick = camera::switchCamera,
            enabled = !camera.isRecording,
            modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0xFF2A2A2A)),
        ) {
            Icon(Icons.Filled.Cameraswitch, contentDescription = "전·후면 전환", tint = Color.White)
        }
    }
}

@Composable
private fun ShutterButton(camera: UpmeraCamera, onClick: () -> Unit) {
    val video = camera.mode == CaptureMode.VIDEO || camera.isRecording
    Box(
        Modifier
            .size(80.dp)
            .border(4.dp, Color.White, CircleShape)
            .padding(8.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        when {
            camera.isRecording -> Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFFE53935)),
            )
            video -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0xFFE53935)))
            camera.mode == CaptureMode.DOCUMENT -> Box(
                Modifier.fillMaxSize().clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) { ScanShutterIcon(barcode = false) }
            camera.mode == CaptureMode.BARCODE -> Box(
                Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) { ScanShutterIcon(barcode = true) }
            else -> Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White))
        }
    }
}

@Composable
private fun BurstIndicator(shot: Int, total: Int) {
    Surface(shape = RoundedCornerShape(6.dp), color = Accent) {
        Text(
            "연속 촬영 $shot / $total",
            color = Color.Black,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

/**
 * "가로 사진", "미소 셔터" and "연속 촬영" checkboxes above the mode selector (photo mode only).
 * Burst count and interval are set in the earphone settings.
 */
@Composable
private fun PhotoOptions(state: AppState) {
    val camera = state.camera
    if (camera.mode != CaptureMode.PHOTO) return
    val enabled = !camera.isRecording && camera.burstProgress == null
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 8.dp, end = 8.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        OptionChip("가로 사진", camera.wide, enabled, state::updateWide)
        OptionChip("미소 셔터", state.smileShutter, enabled) { state.smileShutter = it }
        OptionChip(
            if (state.burstEnabled) {
                "연속 ${state.burstCount}장 · ${formatDelay(state.burstIntervalMs)} 간격"
            } else {
                "연속 촬영"
            },
            state.burstEnabled, enabled, state::updateBurstEnabled,
        )
    }
}

@Composable
private fun OptionChip(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (checked) Accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f))
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .padding(start = 4.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = Accent,
                checkmarkColor = Color.Black,
                uncheckedColor = Color.White.copy(alpha = 0.7f),
            ),
            modifier = Modifier.size(36.dp),
        )
        Text(
            label,
            color = if (checked) Accent else Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            maxLines = 1,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/**
 * Tap to focus there; swipe up or down to switch front/back camera (like the
 * Samsung camera). Pinch zoom is left to PreviewView.
 */
@SuppressLint("ClickableViewAccessibility")
private fun PreviewView.addSwipeToSwitchCamera(camera: UpmeraCamera) {
    val density = resources.displayMetrics.density
    val minDistance = 80 * density
    val minVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2f
    val view = this
    val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            camera.focusAt(view.meteringPointFactory, e.x, e.y)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val start = e1 ?: return false
            val dy = e2.y - start.y
            val dx = e2.x - start.x
            val vertical = abs(dy) > minDistance && abs(dy) > abs(dx) * 1.5f && abs(velocityY) > minVelocity
            if (!vertical || camera.isRecording) return false
            camera.switchCamera()
            camera.message = if (camera.lensFacing == CameraSelector.LENS_FACING_FRONT) "전면 카메라" else "후면 카메라"
            return true
        }
    })
    var multiTouch = false
    setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN) multiTouch = false
        if (event.pointerCount > 1) multiTouch = true // pinch zoom, not a swipe
        if (!multiTouch) detector.onTouchEvent(event)
        false // let PreviewView handle focus and zoom as usual
    }
}
