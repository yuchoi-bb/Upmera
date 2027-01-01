package com.upmera.camera.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.upmera.camera.BuildConfig
import com.upmera.camera.edit.PhotoOps
import com.upmera.camera.edit.RecognitionException
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Pure decisions about which way up a photo is. */
object OrientationMath {
    /** Sure enough at first sight to look closer; most photos stop here. */
    private const val SUSPECT = 0.85f
    /** Sure enough after looking at it from all four sides. */
    private const val SURE = 0.8f

    /**
     * Clockwise degrees that put a photo upright, 0 when it is fine or not clear.
     * [look] gives the chances that the photo, turned clockwise by another 90° times its
     * argument, stands 0, 90, 180 or 270 degrees clockwise from upright.
     */
    fun fix(look: (Int) -> FloatArray): Int {
        val first = look(0)
        val guess = (1..3).maxBy { first[it] }
        if (first[guess] <= SUSPECT) return 0
        val views = listOf(first) + (1..3).map(look)
        val chance = views.indices.map { k -> views[k][(guess + k) % 4] }.average()
        return if (chance > SURE) (4 - guess) * 90 else 0
    }
}

/**
 * Tells sideways and upside-down photos with a small network that runs on the phone. Its
 * file is fetched once, when first needed, to keep the app small.
 */
class OrientationFinder private constructor(model: ByteBuffer) : AutoCloseable {
    private val net = Interpreter(model, Interpreter.Options().setNumThreads(4))
    private val input = ByteBuffer.allocateDirect(SIDE * SIDE * 3 * 4).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIDE * SIDE)

    /** Clockwise degrees to turn [photo] by; 0 when it is upright. */
    fun fix(photo: Bitmap): Int {
        val square = square(photo)
        return OrientationMath.fix { k ->
            look(if (k == 0) square else Bitmap.createBitmap(square, 0, 0, SIDE, SIDE, Matrix().apply { postRotate(90f * k) }, false))
        }
    }

    private fun square(photo: Bitmap): Bitmap {
        // First roughly to size, so that fine detail is averaged instead of skipped.
        val small = PhotoOps.small(photo, SIDE * 2)
        val s = SIDE.toFloat() / maxOf(small.width, small.height)
        val w = small.width * s
        val h = small.height * s
        return Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                drawColor(Color.rgb(128, 128, 128))
                drawBitmap(small, null, RectF((SIDE - w) / 2, (SIDE - h) / 2, (SIDE + w) / 2, (SIDE + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
    }

    private fun look(b: Bitmap): FloatArray {
        b.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        input.rewind()
        for (p in pixels) {
            input.putFloat((p shr 16 and 255) / 255f)
            input.putFloat((p shr 8 and 255) / 255f)
            input.putFloat((p and 255) / 255f)
        }
        input.rewind()
        val out = Array(1) { FloatArray(4) }
        net.run(input, out)
        return out[0]
    }

    override fun close() = net.close()

    companion object {
        private const val SIDE = 224
        private const val NAME = "orientation-1.tflite"
        private const val SHA256 = "3aecf8496e1fc8e2eeb16879237f0bcf8a546ffe718706dd9ad9691cf2caa3aa"

        /** Blocking. Fetches the network the first time; without internet the search waits. */
        fun open(context: Context): OrientationFinder {
            val file = File(context.noBackupFilesDir, NAME)
            if (!file.exists()) try {
                download(context, file)
            } catch (e: IOException) {
                throw RecognitionException("사진 방향을 알아보는 파일을 받지 못했어요. 인터넷을 확인해 주세요", moduleMissing = true)
            }
            val bytes = file.readBytes()
            return OrientationFinder(ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() })
        }

        private fun download(context: Context, target: File) {
            val part = File(context.cacheDir, "$NAME.part")
            val c = URL("https://raw.githubusercontent.com/${BuildConfig.UPDATE_REPO}/HEAD/releases/$NAME").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                val digest = MessageDigest.getInstance("SHA-256")
                c.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                            output.write(buffer, 0, n)
                        }
                    }
                }
                if (digest.digest().joinToString("") { "%02x".format(it) } != SHA256) throw IOException("damaged download")
                if (!part.renameTo(target)) throw IOException("cannot store")
            } finally {
                c.disconnect()
                part.delete()
            }
        }
    }
}
