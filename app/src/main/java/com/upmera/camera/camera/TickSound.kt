package com.upmera.camera.camera

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Small, quiet "tick" sounds generated in code, used instead of the loud
 * system shutter sound.
 */
class TickSound {

    enum class Kind { SHUTTER, RECORD_START, RECORD_STOP, COUNTDOWN }

    private val tracks: Map<Kind, AudioTrack> = mapOf(
        Kind.SHUTTER to build(tick(2_600.0) + silence(0.05) + tick(2_000.0)),
        Kind.RECORD_START to build(tick(1_800.0) + silence(0.07) + tick(2_400.0)),
        Kind.RECORD_STOP to build(tick(2_400.0) + silence(0.07) + tick(1_600.0)),
        Kind.COUNTDOWN to build(tick(1_500.0, amplitude = 0.12)),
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

    /** ~12 ms sine burst with a fast decay, at low volume. */
    private fun tick(freq: Double, amplitude: Double = AMPLITUDE): ShortArray {
        val n = (RATE * 0.012).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val envelope = exp(-t * 400.0)
            (sin(2 * PI * freq * t) * envelope * amplitude * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun silence(seconds: Double) = ShortArray((RATE * seconds).toInt())

    private fun build(samples: ShortArray): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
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
    }
}
