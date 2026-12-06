package com.upmera.camera.remote

import android.view.KeyEvent

/** What the camera does when a matched button signal arrives. */
enum class CameraAction(val label: String) {
    PHOTO("사진 촬영"),
    VIDEO("동영상 시작/정지"),
    SWITCH_CAMERA("전·후면 전환"),
    NONE("동작 안 함"),
}

/**
 * A button signal from the phone or a Bluetooth earphone.
 *
 * - `key:<keycode>`: a media/volume key event (earphone taps arrive as media keys).
 * - `btvol:up` / `btvol:down`: the earphone changed the volume directly
 *   (Bluetooth "absolute volume"), which reaches the app only as a volume change.
 */
data class Trigger(val id: String) {

    val label: String
        get() = when (id) {
            BT_VOLUME_UP.id -> "볼륨 올림 (이어폰)"
            BT_VOLUME_DOWN.id -> "볼륨 내림 (이어폰)"
            else -> id.removePrefix(KEY_PREFIX).toIntOrNull()?.let(::keyLabel) ?: id
        }

    companion object {
        private const val KEY_PREFIX = "key:"

        fun key(keyCode: Int) = Trigger("$KEY_PREFIX$keyCode")

        val BT_VOLUME_UP = Trigger("btvol:up")
        val BT_VOLUME_DOWN = Trigger("btvol:down")

        private fun keyLabel(code: Int): String = when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "재생/일시정지"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "재생"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "일시정지"
            KeyEvent.KEYCODE_HEADSETHOOK -> "이어폰 버튼 (통화/재생)"
            KeyEvent.KEYCODE_MEDIA_NEXT -> "다음 곡"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "이전 곡"
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "빨리 감기"
            KeyEvent.KEYCODE_MEDIA_REWIND -> "되감기"
            KeyEvent.KEYCODE_MEDIA_STOP -> "정지"
            KeyEvent.KEYCODE_VOLUME_UP -> "볼륨 + 버튼"
            KeyEvent.KEYCODE_VOLUME_DOWN -> "볼륨 - 버튼"
            KeyEvent.KEYCODE_CAMERA -> "카메라 버튼"
            else -> KeyEvent.keyCodeToString(code)
        }
    }
}

/** Key codes this app listens to; everything else (back, etc.) passes through. */
val REMOTE_KEYCODES: Set<Int> = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    KeyEvent.KEYCODE_MEDIA_PLAY,
    KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_HEADSETHOOK,
    KeyEvent.KEYCODE_MEDIA_NEXT,
    KeyEvent.KEYCODE_MEDIA_PREVIOUS,
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    KeyEvent.KEYCODE_MEDIA_REWIND,
    KeyEvent.KEYCODE_MEDIA_STOP,
    KeyEvent.KEYCODE_VOLUME_UP,
    KeyEvent.KEYCODE_VOLUME_DOWN,
    KeyEvent.KEYCODE_CAMERA,
)

val VOLUME_KEYCODES: Set<Int> = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)

/**
 * Used until the user customises a device. Double tap (next) shoots a photo,
 * triple tap (previous) toggles video — the same on Galaxy Buds and Shokz.
 * Single tap is left unmapped because it is the easiest to press by accident.
 */
val DEFAULT_MAPPING: Map<Trigger, CameraAction> = mapOf(
    Trigger.key(KeyEvent.KEYCODE_MEDIA_NEXT) to CameraAction.PHOTO,
    Trigger.key(KeyEvent.KEYCODE_MEDIA_PREVIOUS) to CameraAction.VIDEO,
    Trigger.key(KeyEvent.KEYCODE_VOLUME_UP) to CameraAction.PHOTO,
    Trigger.key(KeyEvent.KEYCODE_VOLUME_DOWN) to CameraAction.PHOTO,
    Trigger.key(KeyEvent.KEYCODE_CAMERA) to CameraAction.PHOTO,
)

/** Profile used when no Bluetooth audio device is connected. */
const val PHONE_PROFILE = "__phone__"

fun profileDisplayName(profile: String): String =
    if (profile == PHONE_PROFILE) "휴대폰 (이어폰 미연결)" else profile

/** One line of the debug log: a raw input and what the app did with it. */
data class DebugEntry(
    val route: Route,
    val raw: String,
    val result: String,
    val timeMillis: Long = System.currentTimeMillis(),
) {
    enum class Route(val label: String) {
        KEY("키"),
        SESSION("세션"),
        TRANSPORT("제어"),
        VOLUME("볼륨"),
        DEVICE("기기"),
    }
}
