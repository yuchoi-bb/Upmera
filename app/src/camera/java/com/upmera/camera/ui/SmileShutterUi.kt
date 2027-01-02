package com.upmera.camera.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.common.MlKitException
import com.upmera.camera.face.SmileStatus
import com.upmera.camera.face.SmileTrigger
import com.upmera.camera.face.SmileWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the smile shutter sees; [problem] replaces everything else. */
data class SmileState(val status: SmileStatus?, val problem: String? = null)

/**
 * Watches the preview while [active] and calls [onSmile] when everybody smiles. Only while
 * the app is in front. [paused]: a countdown or burst is running.
 */
@Composable
fun rememberSmileShutter(
    previewView: PreviewView?,
    active: Boolean,
    paused: () -> Boolean,
    imageRotation: () -> Int,
    onSmile: () -> Unit,
): SmileState? {
    var shown by remember { mutableStateOf<SmileState?>(null) }
    val resting by rememberUpdatedState(paused)
    val rotation by rememberUpdatedState(imageRotation)
    val smile by rememberUpdatedState(onSmile)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(previewView, active, owner) {
        shown = null
        if (previewView == null || !active) return@LaunchedEffect
        shown = SmileState(null)
        val trigger = SmileTrigger()
        val watcher = SmileWatcher()
        try {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(120)
                    if (resting()) continue
                    val frame = previewView.bitmap ?: continue
                    val degrees = rotation()
                    val faces = withContext(Dispatchers.Default + NonCancellable) {
                        runCatching {
                            val small = Bitmap.createScaledBitmap(frame, 640, 640 * frame.height / frame.width, true)
                            if (small !== frame) frame.recycle()
                            watcher.look(small, degrees).also { small.recycle() }
                        }
                    }
                    val error = faces.exceptionOrNull()
                    if (error is CancellationException) throw error
                    if (error != null) {
                        val missing = (error.cause as? MlKitException)?.errorCode == MlKitException.UNAVAILABLE
                        shown = SmileState(
                            null,
                            if (missing) "얼굴 인식 모듈을 받는 중이에요. 인터넷을 켜고 1~2분 기다려 주세요" else "지금은 웃는 얼굴을 알아볼 수 없어요",
                        )
                        delay(3_000)
                        continue
                    }
                    if (resting()) continue // pressed while this picture was looked at
                    val status = trigger.see(faces.getOrThrow(), SystemClock.uptimeMillis())
                    shown = SmileState(status)
                    if (status.fire) smile()
                }
            }
        } finally {
            watcher.close()
        }
    }
    return shown
}

internal fun smileHint(state: SmileState): String {
    val s = state.status
    return state.problem ?: when {
        s == null || s.people == 0 -> "미소 셔터 · 얼굴을 비춰 주세요"
        s.waiting -> "찍었어요! 표정을 풀었다가 다시 웃으면 또 찍어요"
        s.people == 1 -> "웃으면 자동으로 찍어요"
        else -> "모두 웃으면 찍어요 · ${s.people}명 중 ${s.ready}명 웃는 중"
    }
}

@Composable
fun SmileHint(state: SmileState?, modifier: Modifier) {
    if (state == null) return
    val taken = state.status?.waiting == true
    Text(
        smileHint(state),
        color = if (taken) Color.Black else Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(if (taken) Accent else Color.Black.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}
