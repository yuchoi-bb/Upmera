package com.upmera.camera

import android.os.SystemClock
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.remote.ButtonMappingStore
import com.upmera.camera.remote.CameraAction
import com.upmera.camera.remote.DebugEntry
import com.upmera.camera.remote.PHONE_PROFILE
import com.upmera.camera.remote.RemoteInputManager
import com.upmera.camera.remote.Trigger
import com.upmera.camera.remote.VOLUME_KEYCODES
import com.upmera.camera.update.AppUpdater

enum class Screen { CAMERA, REMOTE_SETTINGS }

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
    val updater = AppUpdater(activity.applicationContext, activity.lifecycleScope)
        .also { AppUpdater.instance = it }

    var screen by mutableStateOf(Screen.CAMERA)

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
            screen != Screen.CAMERA -> "${trigger.label}: ${action.label} (설정 화면이라 실행 안 함)"
            else -> {
                val delayed = remoteDelayMs > 0 && !camera.isRecording &&
                    (action == CameraAction.PHOTO || action == CameraAction.VIDEO)
                camera.perform(action, remoteDelayMs)
                "${trigger.label}: ${action.label}" + if (delayed) " (${formatDelay(remoteDelayMs)} 후)" else ""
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
    }
}

/** 3000 → "3초", 2500 → "2.5초". */
fun formatDelay(ms: Long): String =
    if (ms % 1_000 == 0L) "${ms / 1_000}초" else "${ms / 1_000}.${(ms % 1_000) / 100}초"
