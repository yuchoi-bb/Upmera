package com.upmera.camera

import android.os.SystemClock
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.upmera.camera.camera.BurstSettings
import com.upmera.camera.camera.CaptureMode
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.remote.ButtonMappingStore
import com.upmera.camera.remote.CameraAction
import com.upmera.camera.remote.DebugEntry
import com.upmera.camera.remote.PHONE_PROFILE
import com.upmera.camera.remote.RemoteInputManager
import com.upmera.camera.remote.Trigger
import com.upmera.camera.remote.VOLUME_KEYCODES
import com.upmera.camera.update.AppUpdater
import com.upmera.camera.face.FaceRecord
import com.upmera.camera.face.FaceVerdict
import kotlinx.coroutines.launch

enum class Screen { CAMERA, REMOTE_SETTINGS, FACE_SETTINGS }

/** A received button signal and what it did, shown briefly on screen. */
data class RemoteEvent(
    val trigger: Trigger,
    val action: CameraAction,
    val device: String?,
    val at: Long = SystemClock.uptimeMillis(),
)

/** Ties the remote buttons, their mappings and the camera together. */
class AppState(activity: ComponentActivity) : RemoteInputManager.Listener {

    private val prefs = activity.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    val store = ButtonMappingStore(activity)
    val camera = UpmeraCamera(activity, activity.lifecycleScope)
    val updater = AppUpdater.get(activity)

    var screen by mutableStateOf(Screen.CAMERA)

    /** Face record: photos of the user's own face go to their own folder (and Google Photos). */
    val face = FaceRecord(activity)

    init {
        camera.updateWide(prefs.getBoolean(KEY_WIDE, false))
        camera.extraMediaDirs = { listOf(face.relativePath) }
        camera.onPhotoSaved = { uri ->
            activity.lifecycleScope.launch {
                val verdict = face.onPhotoSaved(uri) ?: return@launch
                describeFace(verdict)?.let { camera.message = it }
            }
        }
    }

    /** Message after the face check; only matches are shown unless debug mode is on. */
    private fun describeFace(v: FaceVerdict): String? {
        fun pct(x: Float) = "${(x * 100).toInt()}%"
        return when (v) {
            is FaceVerdict.Me -> buildString {
                append("😀 내 얼굴 인식 → '${face.folderName}' 폴더에 저장")
                if (face.account != null) append(" · Google 포토에 올릴게요")
                if (debugMode) append(" (일치 ${pct(v.score)}, 크기 ${pct(v.ratio)})")
            }
            is FaceVerdict.NotMe -> if (debugMode) "얼굴 기록: 내 얼굴 아님 (일치 ${pct(v.score)}, 기준 ${pct(face.level.threshold)})" else null
            is FaceVerdict.NotSolo -> if (debugMode) "얼굴 기록: 독사진이 아니에요 (다른 얼굴 ${v.others}명)" else null
            is FaceVerdict.TooSmall -> if (debugMode) "얼굴 기록: 얼굴이 작아요 (${pct(v.ratio)}, 기준 ${pct(face.minSize.ratio)})" else null
            FaceVerdict.NoFace -> if (debugMode) "얼굴 기록: 얼굴을 찾지 못했어요" else null
        }
    }

    /** Bluetooth name of the connected earphone, or null. */
    var currentDevice by mutableStateOf<String?>(null); private set
    var lastEvent by mutableStateOf<RemoteEvent?>(null); private set

    /** Learning mode: the next signal is captured instead of acted on. */
    var learning by mutableStateOf(false)
    var learned by mutableStateOf<Trigger?>(null)

    val profileKey: String get() = currentDevice ?: PHONE_PROFILE

    /** Debug mode: shows every raw button input on screen. Saved across launches. */
    var debugMode by mutableStateOf(prefs.getBoolean(KEY_DEBUG, false)); private set

    /** Most recent raw inputs, oldest first. Collected only in debug mode. */
    val debugLog = mutableStateListOf<DebugEntry>()

    /** Wait after a remote button press before shooting. 0 = use the screen timer. */
    var remoteDelayMs by mutableStateOf(prefs.getLong(KEY_REMOTE_DELAY, 0L)); private set

    fun updateRemoteDelay(ms: Long) {
        remoteDelayMs = ms.coerceIn(0L, MAX_REMOTE_DELAY_MS)
        prefs.edit().putLong(KEY_REMOTE_DELAY, remoteDelayMs).apply()
    }

    /**
     * Burst on/off is the checkbox on the camera screen; count and interval are set in
     * the earphone settings. Applies to the shutter button and remote photo buttons.
     */
    var burstEnabled by mutableStateOf(
        // 0.4.0 had no switch: a saved count above 1 meant burst was on.
        prefs.getBoolean(KEY_BURST_ENABLED, prefs.getInt(KEY_BURST_COUNT, 1) > 1),
    ); private set
    var burstCount by mutableStateOf(
        prefs.getInt(KEY_BURST_COUNT, DEFAULT_BURST_COUNT).takeIf { it >= 2 } ?: DEFAULT_BURST_COUNT,
    ); private set
    var burstIntervalMs by mutableStateOf(prefs.getLong(KEY_BURST_INTERVAL, 1_000L)); private set

    /** Burst to use for the next photo, or null when the checkbox is off. */
    val burstSettings: BurstSettings?
        get() = if (burstEnabled) BurstSettings(burstCount, burstIntervalMs) else null

    fun updateBurstEnabled(enabled: Boolean) {
        burstEnabled = enabled
        prefs.edit().putBoolean(KEY_BURST_ENABLED, enabled).apply()
    }

    /** Landscape photos while the phone is held upright; checkbox on the camera screen. */
    fun updateWide(on: Boolean) {
        camera.updateWide(on)
        prefs.edit().putBoolean(KEY_WIDE, on).apply()
    }

    /** Takes a photo when everybody smiles. Starts switched off, so the app never takes photos by surprise. */
    var smileShutter by mutableStateOf(false)

    /** Opens the document scanner; set by the camera screen while it is shown. */
    var launchDocumentScan: (() -> Unit)? = null

    /** Shutter button on the screen. */
    fun shutter() = when (camera.mode) {
        CaptureMode.DOCUMENT -> launchDocumentScan?.invoke() ?: Unit
        CaptureMode.BARCODE -> camera.resumeBarcodeScan()
        else -> camera.shutter(burstSettings)
    }

    fun updateBurstCount(count: Int) {
        burstCount = count.coerceIn(2, MAX_BURST_COUNT)
        prefs.edit().putInt(KEY_BURST_COUNT, burstCount).apply()
    }

    fun updateBurstInterval(ms: Long) {
        burstIntervalMs = ms.coerceIn(200L, 10_000L)
        prefs.edit().putLong(KEY_BURST_INTERVAL, burstIntervalMs).apply()
    }

    /** What a remote press of [action] does with the current settings, e.g. "연속 10장 촬영 (3초 후)". */
    fun remoteActionLabel(action: CameraAction): String {
        val base = if (action == CameraAction.PHOTO && burstEnabled) "연속 ${burstCount}장 촬영" else action.label
        val delayed = remoteDelayMs > 0 && (action == CameraAction.PHOTO || action == CameraAction.VIDEO)
        return if (delayed) "$base (${formatDelay(remoteDelayMs)} 후)" else base
    }

    fun updateDebugMode(enabled: Boolean) {
        debugMode = enabled
        prefs.edit().putBoolean(KEY_DEBUG, enabled).apply()
        if (!enabled) debugLog.clear()
    }

    override fun onDebug(entry: DebugEntry) {
        if (!debugMode) return
        debugLog.add(entry)
        while (debugLog.size > DEBUG_LOG_SIZE) debugLog.removeAt(0)
    }

    fun startLearning() {
        learned = null
        learning = true
    }

    fun cancelLearning() {
        learning = false
        learned = null
    }

    fun saveLearned(action: CameraAction) {
        learned?.let { store.set(profileKey, it, action) }
        learned = null
    }

    override fun shouldConsume(trigger: Trigger): Boolean {
        if (learning) return true
        val isVolume = trigger == Trigger.BT_VOLUME_UP || trigger == Trigger.BT_VOLUME_DOWN ||
            VOLUME_KEYCODES.any { trigger == Trigger.key(it) }
        // Media keys are always taken while the app is open so they don't start the
        // music app. Volume only when it is mapped, so it can still adjust the volume.
        if (!isVolume) return true
        if (screen != Screen.CAMERA) return false
        return (store.mappingFor(profileKey)[trigger] ?: CameraAction.NONE) != CameraAction.NONE
    }

    override fun onTrigger(trigger: Trigger): String {
        if (learning) {
            learning = false
            learned = trigger
            return "학습됨: ${trigger.label}"
        }
        val action = store.mappingFor(profileKey)[trigger] ?: CameraAction.NONE
        lastEvent = RemoteEvent(trigger, action, currentDevice)
        return when {
            action == CameraAction.NONE -> "${trigger.label}: 매칭 없음"
            screen != Screen.CAMERA -> "${trigger.label}: ${action.label} (카메라 화면이 아니라 실행 안 함)"
            // In scan modes a photo/video button does that mode's job instead.
            camera.mode == CaptureMode.DOCUMENT && action != CameraAction.SWITCH_CAMERA -> {
                launchDocumentScan?.invoke()
                "${trigger.label}: 문서 스캔"
            }
            camera.mode == CaptureMode.BARCODE && action != CameraAction.SWITCH_CAMERA -> {
                camera.resumeBarcodeScan()
                "${trigger.label}: 바코드 다시 읽기"
            }
            else -> {
                val label = remoteActionLabel(action)
                camera.perform(action, remoteDelayMs, burstSettings)
                "${trigger.label}: $label"
            }
        }
    }

    override fun onAudioDeviceChanged(bluetoothName: String?) {
        currentDevice = bluetoothName
    }

    private companion object {
        const val KEY_DEBUG = "debug_mode"
        const val DEBUG_LOG_SIZE = 12
        const val KEY_REMOTE_DELAY = "remote_delay_ms"
        const val MAX_REMOTE_DELAY_MS = 60_000L
        const val KEY_WIDE = "wide_photo"
        const val KEY_BURST_ENABLED = "burst_enabled"
        const val KEY_BURST_COUNT = "burst_count"
        const val DEFAULT_BURST_COUNT = 10
        const val KEY_BURST_INTERVAL = "burst_interval_ms"
        const val MAX_BURST_COUNT = 50
    }
}

/** 3000 → "3초", 2500 → "2.5초". */
fun formatDelay(ms: Long): String =
    if (ms % 1_000 == 0L) "${ms / 1_000}초" else "${ms / 1_000}.${(ms % 1_000) / 100}초"
