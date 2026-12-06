package com.upmera.camera.remote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.concurrent.thread

/**
 * Collects button signals from Bluetooth earphones (and the phone's own keys)
 * while the camera is in the foreground.
 *
 * Earphone taps reach Android through three routes, and all of them are covered:
 * 1. Key events delivered to the focused window ([handleKeyEvent], called from the Activity).
 * 2. Media-button events delivered to the "media button session". Android sends these
 *    to the app that played audio most recently, so on resume we open an active
 *    [MediaSession] and play a fraction of a second of silence to become that app.
 *    The silence requests no audio focus, so the user's music keeps playing.
 * 3. Earphones using Bluetooth absolute volume (e.g. Galaxy Buds volume gesture)
 *    change the volume directly. We watch volume changes, report them as
 *    [Trigger.BT_VOLUME_UP]/[Trigger.BT_VOLUME_DOWN] and restore the volume when used.
 */
class RemoteInputManager(
    private val activity: ComponentActivity,
    private val listener: Listener,
) : DefaultLifecycleObserver {

    interface Listener {
        /** Whether this signal is used now; unused signals keep their normal effect. */
        fun shouldConsume(trigger: Trigger): Boolean
        /** Acts on a signal; returns a short description of what happened (for debug mode). */
        fun onTrigger(trigger: Trigger): String
        fun onAudioDeviceChanged(bluetoothName: String?)
        /** Every raw input, used or not, for the on-screen debug log. */
        fun onDebug(entry: DebugEntry)
    }

    private val audioManager = activity.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())

    private var session: MediaSession? = null
    private var lastTrigger: Trigger? = null
    private var lastTriggerAt = 0L
    private var lastPhoneVolumeKeyAt = 0L
    private var deviceChangedAt = 0L
    private var restoringVolumeUntil = 0L
    private var receiverRegistered = false
    private var bluetoothName: String? = null

    init {
        activity.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        startSession()
        playSilence()
        audioManager.registerAudioDeviceCallback(deviceCallback, handler)
        refreshDevice(force = true)
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                activity, volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        // Hand media buttons back to the user's music app while we're not visible.
        session?.run {
            isActive = false
            release()
        }
        session = null
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        if (receiverRegistered) {
            activity.unregisterReceiver(volumeReceiver)
            receiverRegistered = false
        }
    }

    /** Route 1: called from Activity.dispatchKeyEvent. Returns true if consumed. */
    fun handleKeyEvent(event: KeyEvent): Boolean = handleKeyEvent(event, DebugEntry.Route.KEY)

    private fun handleKeyEvent(event: KeyEvent, route: DebugEntry.Route): Boolean {
        val code = event.keyCode
        val raw = describeKey(event)
        if (code !in REMOTE_KEYCODES) {
            debug(route, raw, "통과 (카메라용 키 아님)")
            return false
        }
        if (code in VOLUME_KEYCODES && route == DebugEntry.Route.KEY) {
            lastPhoneVolumeKeyAt = SystemClock.uptimeMillis()
        }

        val trigger = Trigger.key(code)
        if (!listener.shouldConsume(trigger)) {
            debug(route, raw, "통과 (매칭 없음 → 원래 기능)")
            return false
        }
        val result = when {
            event.action != KeyEvent.ACTION_DOWN -> "소비 (떼기)"
            event.repeatCount > 0 -> "소비 (길게 누름 반복 ${event.repeatCount})"
            else -> dispatch(trigger)
        }
        debug(route, raw, result)
        return true
    }

    /** Returns what happened, for the debug log. */
    private fun dispatch(trigger: Trigger): String {
        val now = SystemClock.uptimeMillis()
        // The same press can arrive via both the window and the media session.
        val window = if (trigger == Trigger.BT_VOLUME_UP || trigger == Trigger.BT_VOLUME_DOWN) 700 else 250
        if (trigger == lastTrigger && now - lastTriggerAt < window) {
            return "중복 무시 (${now - lastTriggerAt}ms 전에 받음)"
        }
        lastTrigger = trigger
        lastTriggerAt = now
        Log.d(TAG, "trigger ${trigger.id} (${trigger.label})")
        return "→ " + listener.onTrigger(trigger)
    }

    private fun debug(route: DebugEntry.Route, raw: String, result: String) {
        Log.d(TAG, "[${route.label}] $raw | $result")
        listener.onDebug(DebugEntry(route, raw, result))
    }

    private fun describeKey(event: KeyEvent): String {
        val name = KeyEvent.keyCodeToString(event.keyCode).removePrefix("KEYCODE_")
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> "↓"
            KeyEvent.ACTION_UP -> "↑"
            else -> "a${event.action}"
        }
        val device = event.device?.name ?: "id ${event.deviceId}"
        return "$name(${event.keyCode})$action scan=${event.scanCode} dev=$device"
    }

    // ---- Route 2: media session ----

    private fun startSession() {
        if (session != null) return
        session = MediaSession(activity, "UpmeraRemote").apply {
            setCallback(sessionCallback, handler)
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or
                            PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND,
                    )
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                    .build(),
            )
            isActive = true
        }
    }

    private val sessionCallback = object : MediaSession.Callback() {
        override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
            val event = if (Build.VERSION.SDK_INT >= 33) {
                mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                @Suppress("DEPRECATION")
                mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            } ?: run {
                debug(DebugEntry.Route.SESSION, "키 정보 없는 미디어 버튼", "기본 처리로 넘김")
                return super.onMediaButtonEvent(mediaButtonIntent)
            }
            handleKeyEvent(event, DebugEntry.Route.SESSION)
            return true
        }

        // Some Bluetooth stacks call transport controls instead of sending key events.
        override fun onPlay() = fromTransport(KeyEvent.KEYCODE_MEDIA_PLAY)
        override fun onPause() = fromTransport(KeyEvent.KEYCODE_MEDIA_PAUSE)
        override fun onSkipToNext() = fromTransport(KeyEvent.KEYCODE_MEDIA_NEXT)
        override fun onSkipToPrevious() = fromTransport(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        override fun onStop() = fromTransport(KeyEvent.KEYCODE_MEDIA_STOP)
        override fun onFastForward() = fromTransport(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        override fun onRewind() = fromTransport(KeyEvent.KEYCODE_MEDIA_REWIND)

        private fun fromTransport(code: Int) {
            val trigger = Trigger.key(code)
            val raw = "${KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")}($code) 재생 제어 명령"
            val result = if (listener.shouldConsume(trigger)) dispatch(trigger) else "무시 (매칭 없음)"
            debug(DebugEntry.Route.TRANSPORT, raw, result)
        }
    }

    /** Plays ~0.3 s of silence so Android routes media buttons to our session. */
    private fun playSilence() {
        thread(name = "upmera-silence") {
            runCatching {
                val rate = 44_100
                val samples = rate * 3 / 10
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples * 2)
                    .build()
                try {
                    track.write(ShortArray(samples), 0, samples)
                    track.play()
                    Thread.sleep(400)
                    track.stop()
                } finally {
                    track.release()
                }
            }.onFailure { Log.w(TAG, "silent playback failed", it) }
        }
    }

    // ---- Route 3: absolute-volume earphones ----

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val stream = intent.getIntExtra(EXTRA_STREAM_TYPE, -1)
            val value = intent.getIntExtra(EXTRA_VALUE, -1)
            val previous = intent.getIntExtra(EXTRA_PREV_VALUE, -1)
            if (value == previous) return
            val raw = "${streamName(stream)} 볼륨 $previous→$value"
            val route = DebugEntry.Route.VOLUME
            if (stream != AudioManager.STREAM_MUSIC) return debug(route, raw, "무시 (미디어 볼륨 아님)")
            if (value < 0 || previous < 0) return debug(route, raw, "무시 (값 없음)")

            val now = SystemClock.uptimeMillis()
            if (now < restoringVolumeUntil) return debug(route, raw, "무시 (앱이 볼륨을 되돌림)")
            if (now - lastPhoneVolumeKeyAt < 800) return debug(route, raw, "무시 (휴대폰 볼륨키)")
            if (now - deviceChangedAt < 2_000) return debug(route, raw, "무시 (기기 연결 직후)")
            if (bluetoothName == null) return debug(route, raw, "무시 (블루투스 이어폰 없음)")

            val trigger = if (value > previous) Trigger.BT_VOLUME_UP else Trigger.BT_VOLUME_DOWN
            if (!listener.shouldConsume(trigger)) return debug(route, raw, "통과 (매칭 없음 → 볼륨 변경)")
            val result = dispatch(trigger)
            restoringVolumeUntil = now + 600
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previous, 0)
            debug(route, raw, "$result · 볼륨 $previous 로 복원")
        }
    }

    // ---- Which earphone is connected ----

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refreshDevice()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refreshDevice()
    }

    private fun refreshDevice(force: Boolean = false) {
        val name = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type in BLUETOOTH_OUTPUT_TYPES }
            ?.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (name != bluetoothName) deviceChangedAt = SystemClock.uptimeMillis()
        if (name != bluetoothName) {
            debug(DebugEntry.Route.DEVICE, name ?: "블루투스 오디오 없음", if (name != null) "연결됨" else "해제됨")
        }
        if (force || name != bluetoothName) {
            bluetoothName = name
            listener.onAudioDeviceChanged(name)
        }
    }

    private companion object {
        const val TAG = "UpmeraRemote"
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"

        fun streamName(stream: Int) = when (stream) {
            AudioManager.STREAM_MUSIC -> "미디어"
            AudioManager.STREAM_RING -> "벨소리"
            AudioManager.STREAM_NOTIFICATION -> "알림"
            AudioManager.STREAM_SYSTEM -> "시스템"
            AudioManager.STREAM_VOICE_CALL -> "통화"
            AudioManager.STREAM_ALARM -> "알람"
            else -> "스트림$stream"
        }

        val BLUETOOTH_OUTPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }
}
