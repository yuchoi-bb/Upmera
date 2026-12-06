package com.upmera.camera

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.upmera.camera.camera.UpmeraCamera
import com.upmera.camera.remote.ButtonMappingStore
import com.upmera.camera.remote.CameraAction
import com.upmera.camera.remote.PHONE_PROFILE
import com.upmera.camera.remote.RemoteInputManager
import com.upmera.camera.remote.Trigger
import com.upmera.camera.remote.VOLUME_KEYCODES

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

    val store = ButtonMappingStore(activity)
    val camera = UpmeraCamera(activity, activity.lifecycleScope)

    var screen by mutableStateOf(Screen.CAMERA)

    /** Bluetooth name of the connected earphone, or null. */
    var currentDevice by mutableStateOf<String?>(null); private set
    var lastEvent by mutableStateOf<RemoteEvent?>(null); private set

    /** Learning mode: the next signal is captured instead of acted on. */
    var learning by mutableStateOf(false)
    var learned by mutableStateOf<Trigger?>(null)

    val profileKey: String get() = currentDevice ?: PHONE_PROFILE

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

    override fun onTrigger(trigger: Trigger) {
        if (learning) {
            learning = false
            learned = trigger
            return
        }
        val action = store.mappingFor(profileKey)[trigger] ?: CameraAction.NONE
        lastEvent = RemoteEvent(trigger, action, currentDevice)
        if (screen == Screen.CAMERA) camera.perform(action)
    }

    override fun onAudioDeviceChanged(bluetoothName: String?) {
        currentDevice = bluetoothName
    }
}
