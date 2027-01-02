package com.upmera.camera.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Turns a face into a 128-number "face print" (MobileFaceNet). Two prints of the same
 * person point the same way. Runs entirely on the phone. All calls block.
 */
class FacePrint(context: Context) : Closeable {
    private val appContext = context.applicationContext

    private val loaded = lazy {
        val model = appContext.assets.openFd(MODEL).use { fd ->
            FileInputStream(fd.fileDescriptor).use { it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        }
        Interpreter(model, Interpreter.Options().setNumThreads(2))
    }
    private val interpreter: Interpreter by loaded

    /** Rotates, scales and cuts a face so eyes and mouth land where the model expects. [points] as in [FaceMath.TEMPLATE]. */
    fun align(photo: Bitmap, points: FloatArray): Bitmap {
        val matrix = Matrix().apply { setValues(FaceMath.similarity(points, FaceMath.TEMPLATE)) }
        return Bitmap.createBitmap(FaceMath.SIZE, FaceMath.SIZE, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                drawColor(Color.BLACK)
                drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            }
        }
    }

    /** Face print of an aligned 112×112 face, length 1. */
    fun of(face: Bitmap): FloatArray = of(listOf(face))[0]

    /** One print per aligned face. The model takes two at a time, so pairs cost as much as one. */
    fun of(faces: List<Bitmap>): List<FloatArray> = faces.chunked(2).flatMap { two -> run(two[0], two.last()).take(two.size) }

    private fun run(a: Bitmap, b: Bitmap): List<FloatArray> {
        val n = FaceMath.SIZE * FaceMath.SIZE
        // RGB planes, 0..1
        fun input(face: Bitmap): ByteBuffer {
            val pixels = IntArray(n)
            face.getPixels(pixels, 0, FaceMath.SIZE, 0, 0, FaceMath.SIZE, FaceMath.SIZE)
            val buf = ByteBuffer.allocateDirect(4 * 3 * n).order(ByteOrder.nativeOrder())
            for (shift in intArrayOf(16, 8, 0)) {
                for (p in pixels) buf.putFloat(((p shr shift) and 0xFF) / 255f)
            }
            buf.rewind()
            return buf
        }
        val output = Array(2) { FloatArray(EMBEDDING) }
        synchronized(this) {
            interpreter.runForMultipleInputsOutputs(arrayOf(input(a), input(b)), mapOf(0 to output))
        }
        return output.map(FaceMath::normalize)
    }

    override fun close() = synchronized(this) { if (loaded.isInitialized()) interpreter.close() }

    private companion object {
        const val MODEL = "face_recognizer.tflite"
        const val EMBEDDING = 128
    }
}
