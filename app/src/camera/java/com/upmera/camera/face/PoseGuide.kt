package com.upmera.camera.face

import kotlin.math.abs

/**
 * Head angles relative to the camera, in degrees (ML Kit's convention).
 * [pitch] > 0: chin up. [yaw]: turned sideways. [roll]: tilted toward a shoulder.
 */
data class HeadPose(val pitch: Float, val yaw: Float, val roll: Float)

/** What the angle check saw in a picture. */
sealed interface PoseReading {
    data object NoFace : PoseReading
    /** Several people: the angle guide stays out of the way. */
    data object Group : PoseReading
    data class Solo(val pose: HeadPose) : PoseReading
}

enum class PoseAdvice(val text: String) {
    GOOD("좋아요! 지금 찍으세요"),
    CHIN_DOWN("턱을 조금 내리거나 폰을 올리세요"),
    CHIN_UP("턱을 조금 들거나 폰을 내리세요"),
    FACE_FORWARD("얼굴을 카메라 쪽으로 돌리세요"),
    STRAIGHTEN("고개를 똑바로 세우세요"),
}

/** Judges whether the head angle is good for a photo. */
object PoseGuide {
    const val DEFAULT_PITCH = 0f
    const val MAX_TARGET_PITCH = 20f

    /** Another face at least this wide, relative to the biggest one, makes it a group photo. */
    private const val GROUP_FACE_SIZE = 0.3f

    /** [widths] = widths of all faces in the picture. */
    fun isGroup(widths: List<Int>): Boolean {
        val biggest = widths.maxOrNull() ?: return false
        return widths.count { it >= biggest * GROUP_FACE_SIZE } > 1
    }

    private const val PITCH_RANGE = 8f
    private const val YAW_RANGE = 20f
    private const val ROLL_RANGE = 12f

    /** Extra room once the pose is good, so the color doesn't flicker at the limit. */
    private const val HOLD = 3f

    fun judge(pose: HeadPose, targetPitch: Float, wasGood: Boolean): PoseAdvice {
        val hold = if (wasGood) HOLD else 0f
        val pitch = pose.pitch - targetPitch
        return when {
            pitch > PITCH_RANGE + hold -> PoseAdvice.CHIN_DOWN
            pitch < -(PITCH_RANGE + hold) -> PoseAdvice.CHIN_UP
            abs(pose.yaw) > YAW_RANGE + hold -> PoseAdvice.FACE_FORWARD
            abs(pose.roll) > ROLL_RANGE + hold -> PoseAdvice.STRAIGHTEN
            else -> PoseAdvice.GOOD
        }
    }
}
