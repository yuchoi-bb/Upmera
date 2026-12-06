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
        fun onTrigger(trigger: Trigger)
        fun onAudioDeviceChanged(bluetoothName: String?)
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
    fun handleKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code !in REMOTE_KEYCODES) return false
        if (code in VOLUME_KEYCODES) lastPhoneVolumeKeyAt = SystemClock.uptimeMillis()

        val trigger = Trigger.key(code)
        if (!listener.shouldConsume(trigger)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) dispatch(trigger)
        return true
    }

    private fun dispatch(trigger: Trigger) {
        val now = SystemClock.uptimeMillis()
        // The same press can arrive via both the window and the media session.
        val window = if (trigger == Trigger.BT_VOLUME_UP || trigger == Trigger.BT_VOLUME_DOWN) 700 else 250
        if (trigger == lastTrigger && now - lastTriggerAt < window) return
        lastTrigger = trigger
        lastTriggerAt = now
        Log.d(TAG, "trigger ${trigger.id} (${trigger.label})")
        listener.onTrigger(trigger)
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
            } ?: return super.onMediaButtonEvent(mediaButtonIntent)
            handleKeyEvent(event)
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
            if (listener.shouldConsume(trigger)) dispatch(trigger)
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
            if (intent.getIntExtra(EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
            val value = intent.getIntExtra(EXTRA_VALUE, -1)
            val previous = intent.getIntExtra(EXTRA_PREV_VALUE, -1)
            if (value < 0 || previous < 0 || value == previous) return

            val now = SystemClock.uptimeMillis()
            if (now < restoringVolumeUntil) return // our own restore
            if (now - lastPhoneVolumeKeyAt < 800) return // phone key the user let through
            if (now - deviceChangedAt < 2_000) return // volume reset on (re)connect
            if (bluetoothName == null) return

            val trigger = if (value > previous) Trigger.BT_VOLUME_UP else Trigger.BT_VOLUME_DOWN
            if (!listener.shouldConsume(trigger)) return
            dispatch(trigger)
            restoringVolumeUntil = now + 600
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, previous, 0)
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

        val BLUETOOTH_OUTPUT_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
    }
}
