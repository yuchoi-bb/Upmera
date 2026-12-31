package com.upmera.camera.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.RecognitionException
import com.upmera.camera.face.FaceMath
import com.upmera.camera.gallery.GalleryItem
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** Pure math of the face change video. */
object FaceVideoMath {
    const val WIDTH = 960
    const val HEIGHT = 1280
    const val FPS = 30

    /** Where eyes and mouth corners go in every frame, so the face never moves. */
    val TARGET: FloatArray = FaceMath.TEMPLATE.let { t ->
        val scale = WIDTH * 0.21f / (t[2] - t[0]) // distance between the eyes
        val middleX = (t[0] + t[2]) / 2
        val middleY = (t[1] + t[3]) / 2
        FloatArray(t.size) {
            if (it % 2 == 0) (t[it] - middleX) * scale + WIDTH / 2f else (t[it] - middleY) * scale + HEIGHT * 0.42f
        }
    }

    /** Frames per photo and, of those, how many fade into the next one. */
    fun frames(photosPerSecond: Float): Pair<Int, Int> {
        val total = (FPS / photosPerSecond).toInt().coerceAtLeast(1)
        return total to (total * 2 / 5).coerceAtMost(FPS / 3)
    }

    /** First photo of each day; [days] in order. */
    fun <T> onePerDay(items: List<T>, day: (T) -> Any): List<T> = items.distinctBy(day)

    /** One pixel in video colors (BT.709, limited range). */
    fun luma(p: Int): Int = ((47 * (p shr 16 and 255) + 157 * (p shr 8 and 255) + 16 * (p and 255) + 128) shr 8) + 16
    fun cb(p: Int): Int = ((-26 * (p shr 16 and 255) - 86 * (p shr 8 and 255) + 112 * (p and 255) + 128) shr 8) + 128
    fun cr(p: Int): Int = ((112 * (p shr 16 and 255) - 102 * (p shr 8 and 255) - 10 * (p and 255) + 128) shr 8) + 128
}

/** Joins face photos into a video with the eyes always in the same place. Blocking. */
class FaceVideo(private val context: Context) {

    class Result(val uri: Uri, val used: Int, val skipped: Int)

    /** [items] in the order to show. [onProgress] gets 0..1 and may throw to cancel. */
    fun make(items: List<GalleryItem>, photosPerSecond: Float, showDate: Boolean, onProgress: (Float) -> Unit): Result {
        val file = File.createTempFile("face", ".mp4", context.cacheDir)
        try {
            var used = 0
            val encoder = Mp4Writer(file, FaceVideoMath.WIDTH, FaceVideoMath.HEIGHT, FaceVideoMath.FPS)
            var failure: RecognitionException? = null
            encoder.use {
                val (total, fade) = FaceVideoMath.frames(photosPerSecond)
                var shown: Bitmap? = null
                val mix = Bitmap.createBitmap(FaceVideoMath.WIDTH, FaceVideoMath.HEIGHT, Bitmap.Config.ARGB_8888)
                items.forEachIndexed { i, item ->
                    onProgress(i.toFloat() / items.size)
                    val next = try {
                        frame(PhotoFiles.load(context, item.uri, maxSide = 2048), if (showDate) item.day.format(DATE) else null)
                    } catch (e: RecognitionException) {
                        failure = e
                        null
                    } catch (e: IOException) {
                        null
                    } ?: return@forEachIndexed
                    shown?.let { before ->
                        for (k in 1..fade) {
                            Canvas(mix).apply {
                                drawBitmap(before, 0f, 0f, null)
                                drawBitmap(next, 0f, 0f, Paint().apply { alpha = 255 * k / (fade + 1) })
                            }
                            encoder.add(mix)
                        }
                    }
                    encoder.add(next, repeat = total - if (shown == null) 0 else fade)
                    shown = next
                    used++
                }
                shown?.let { encoder.add(it, repeat = FaceVideoMath.FPS) } // rest on the last one
                if (used < 2) throw failure ?: RecognitionException("얼굴이 잘 보이는 사진이 2장 이상 필요해요")
                encoder.finish()
            }
            val uri = save(file)
            onProgress(1f)
            return Result(uri, used, items.size - used)
        } finally {
            file.delete()
        }
    }

    /** The photo turned, scaled and moved so that its biggest face is in place; null without a face. */
    private fun frame(photo: Bitmap, label: String?): Bitmap? {
        val points = MlKit.faces(photo).firstOrNull()?.points ?: return null
        return render(photo, points, label)
    }

    internal fun render(photo: Bitmap, points: FloatArray, label: String?): Bitmap {
        val w = FaceVideoMath.WIDTH
        val h = FaceVideoMath.HEIGHT
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            // Where the photo doesn't reach, a dark blurry copy instead of black corners.
            val back = PhotoOps.small(photo, 24)
            val s = max(w / back.width.toFloat(), h / back.height.toFloat())
            drawBitmap(
                back,
                Matrix().apply { setScale(s, s); postTranslate((w - back.width * s) / 2, (h - back.height * s) / 2) },
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            drawColor(Color.argb(110, 0, 0, 0))
            val m = Matrix().apply { setValues(FaceMath.similarity(points, FaceVideoMath.TARGET)) }
            drawBitmap(photo, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            if (label != null) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 44f
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                    setShadowLayer(8f, 0f, 2f, Color.BLACK)
                }
                drawText(label, w / 2f, h - 60f, p)
            }
        }
        return out
    }

    private fun save(file: File): Uri {
        val resolver = context.contentResolver
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val uri = resolver.insert(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "UPMERA_face_$stamp.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Upmera/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        ) ?: throw IOException("cannot create file")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("cannot write")).use { o -> file.inputStream().use { it.copyTo(o) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy. M. d.")
    }
}

/** Writes pictures as an H.264 MP4 file. Sizes must be multiples of 16. */
class Mp4Writer(file: File, private val width: Int, private val height: Int, private val fps: Int) : AutoCloseable {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val info = MediaCodec.BufferInfo()
    private val pixels = IntArray(width * height)
    private var track = -1
    private var frame = 0L

    init {
        try {
            codec.configure(
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, width * height * 6)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                },
                null, null, MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            codec.start()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun add(picture: Bitmap, repeat: Int = 1) {
        picture.getPixels(pixels, 0, width, 0, 0, width, height)
        repeat(repeat) {
            val i = inputBuffer()
            fill(codec.getInputImage(i) ?: throw IOException("encoder has no picture input"))
            codec.queueInputBuffer(i, 0, width * height * 3 / 2, frame++ * 1_000_000L / fps, 0)
            drain(wait = false)
        }
    }

    fun finish() {
        codec.queueInputBuffer(inputBuffer(), 0, 0, frame * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(wait = true)
        muxer.stop()
    }

    private fun inputBuffer(): Int {
        while (true) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) return i
            drain(wait = false)
        }
    }

    private fun drain(wait: Boolean) {
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (wait) 10_000 else 0)
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                }
                i >= 0 -> {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0) muxer.writeSampleData(track, codec.getOutputBuffer(i)!!, info)
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                i == MediaCodec.INFO_TRY_AGAIN_LATER && !wait -> return
            }
        }
    }

    private fun fill(image: Image) {
        val (yp, up, vp) = image.planes
        val row = ByteArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) row[x] = FaceVideoMath.luma(pixels[y * width + x]).toByte()
            if (yp.pixelStride == 1) {
                yp.buffer.position(y * yp.rowStride)
                yp.buffer.put(row)
            } else for (x in 0 until width) yp.buffer.put(y * yp.rowStride + x * yp.pixelStride, row[x])
        }
        for (y in 0 until height / 2) for (x in 0 until width / 2) {
            val p = average(y * 2 * width + x * 2)
            up.buffer.put(y * up.rowStride + x * up.pixelStride, FaceVideoMath.cb(p).toByte())
            vp.buffer.put(y * vp.rowStride + x * vp.pixelStride, FaceVideoMath.cr(p).toByte())
        }
    }

    /** Average color of the 2×2 pixels at [i]. */
    private fun average(i: Int): Int {
        val a = pixels[i]; val b = pixels[i + 1]; val c = pixels[i + width]; val d = pixels[i + width + 1]
        var out = 0
        for (s in intArrayOf(16, 8, 0)) out = out or (((a shr s and 255) + (b shr s and 255) + (c shr s and 255) + (d shr s and 255)) / 4 shl s)
        return out
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
        runCatching { muxer.release() }
    }
}
