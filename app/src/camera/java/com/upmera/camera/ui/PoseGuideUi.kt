package com.upmera.camera.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.face.FaceRecord
import com.upmera.camera.face.HeadPose
import com.upmera.camera.face.PoseAdvice
import com.upmera.camera.face.PoseGuide
import com.upmera.camera.face.PoseReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val GROUP_HOLD_MS = 2_000L

data class PoseState(val pose: HeadPose, val advice: PoseAdvice)

/**
 * Checks the head angle in the preview a few times a second; null while no face or a group is seen.
 * [imageRotation] = clockwise degrees that turn the preview upright (phone held sideways).
 */
@Composable
fun rememberPose(previewView: PreviewView?, face: FaceRecord, active: Boolean, imageRotation: () -> Int): PoseState? {
    var shown by remember { mutableStateOf<PoseState?>(null) }
    val rotation by rememberUpdatedState(imageRotation)
    LaunchedEffect(previewView, active) {
        shown = null
        if (previewView == null || !active) return@LaunchedEffect
        var misses = 0
        var groupUntil = 0L
        while (true) {
            delay(200)
            val frame = previewView.bitmap ?: continue
            val degrees = rotation()
            val reading = withContext(Dispatchers.Default) {
                try {
                    val small = Bitmap.createScaledBitmap(frame, 480, 480 * frame.height / frame.width, true)
                    if (small !== frame) frame.recycle()
                    face.previewPose(small, degrees).also { small.recycle() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PoseReading.NoFace // e.g. the face module is still downloading
                }
            }
            val now = SystemClock.uptimeMillis()
            if (reading == PoseReading.Group) {
                // Stay quiet a while, in case one of the faces is missed for a moment.
                groupUntil = now + GROUP_HOLD_MS
                shown = null
            } else if (now < groupUntil) {
                continue
            } else if (reading is PoseReading.Solo) {
                misses = 0
                val pose = reading.pose
                val advice = PoseGuide.judge(pose, face.targetPitch, wasGood = shown?.advice == PoseAdvice.GOOD)
                shown = PoseState(pose, advice)
            } else if (++misses >= 2) {
                shown = null
            }
        }
    }
    return shown
}

/** Green frame when the head angle is good, red with a hint when it is not. */
@Composable
fun PoseOverlay(state: PoseState?, showAngles: Boolean) {
    if (state == null) return
    val good = state.advice == PoseAdvice.GOOD
    val color = if (good) Color(0xFF00C853) else Color(0xFFFF1744)
    Box(Modifier.fillMaxSize().border(6.dp, color)) {
        val angles = if (!showAngles) "" else with(state.pose) {
            "\n상하 ${pitch.roundToInt()}° 좌우 ${yaw.roundToInt()}° 기울기 ${roll.roundToInt()}°"
        }
        Text(
            state.advice.text + angles,
            color = if (good) Color.Black else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 52.dp)
                .background(color, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}
