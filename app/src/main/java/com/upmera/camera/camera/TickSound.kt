package com.upmera.camera.camera

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Short sounds generated in code, used instead of the loud system shutter sound.
 * Normal shots get a quiet tick; burst shots get a louder shutter on the media
 * volume, so it can be heard from a distance (or in the connected earphones).
 */
class TickSound {

    enum class Kind { SHUTTER, RECORD_START, RECORD_STOP, COUNTDOWN, SHUTTER_LOUD, BURST_DONE }

    private val tracks: Map<Kind, AudioTrack> = mapOf(
        Kind.SHUTTER to build(tick(2_600.0) + silence(0.05) + tick(2_000.0)),
        Kind.RECORD_START to build(tick(1_800.0) + silence(0.07) + tick(2_400.0)),
        Kind.RECORD_STOP to build(tick(2_400.0) + silence(0.07) + tick(1_600.0)),
        Kind.COUNTDOWN to build(tick(1_500.0, amplitude = 0.12)),
        Kind.SHUTTER_LOUD to build(
            tick(2_600.0, amplitude = LOUD, length = 0.025) + silence(0.04) + tick(1_900.0, amplitude = LOUD, length = 0.03),
            usage = AudioAttributes.USAGE_MEDIA,
        ),
        Kind.BURST_DONE to build(
            beep(1_320.0) + silence(0.06) + beep(1_760.0),
            usage = AudioAttributes.USAGE_MEDIA,
        ),
    ).mapNotNull { (k, t) -> t?.let { k to it } }.toMap()

    fun play(kind: Kind) {
        val track = tracks[kind] ?: return
        runCatching {
            track.stop()
            track.reloadStaticData()
            track.play()
        }
    }

    fun release() = tracks.values.forEach { it.release() }

    /** Short sine burst with a fast decay (~12 ms by default, quiet). */
    private fun tick(freq: Double, amplitude: Double = AMPLITUDE, length: Double = 0.012): ShortArray {
        val n = (RATE * length).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val envelope = exp(-t * 400.0)
            (sin(2 * PI * freq * t) * envelope * amplitude * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** ~120 ms tone with soft edges, for the "burst finished" signal. */
    private fun beep(freq: Double): ShortArray {
        val n = (RATE * 0.12).toInt()
        val fade = (RATE * 0.01).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val edge = minOf(1.0, i.toDouble() / fade, (n - i).toDouble() / fade)
            (sin(2 * PI * freq * t) * edge * LOUD * 0.8 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun silence(seconds: Double) = ShortArray((RATE * seconds).toInt())

    private fun build(
        samples: ShortArray,
        usage: Int = AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
    ): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .also { it.write(samples, 0, samples.size) }
    }.getOrNull()

    private companion object {
        const val RATE = 44_100
        const val AMPLITUDE = 0.22
        const val LOUD = 0.75
    }
}
