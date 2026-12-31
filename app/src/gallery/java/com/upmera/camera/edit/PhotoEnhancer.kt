package com.upmera.camera.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Removes noise and JPEG blocks and sharpens details with a small Real-ESRGAN network,
 * entirely on the phone. It restores what is there and doesn't redraw faces.
 */
class PhotoEnhancer(private val context: Context) {

    /** Blocking, may take a minute. [onProgress] gets 0..1, on any thread, and may throw to cancel. */
    fun enhance(photo: Bitmap, onProgress: (Float) -> Unit): Bitmap {
        val (w, h, scale) = EnhanceMath.plan(photo.width, photo.height)
        val work = resized(photo, w, h)
        val base = resized(photo, w * scale, h * scale)
        val out = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)

        val keep = if (w < photo.width) KEEP_BIG else KEEP
        val step = EnhanceMath.STEP
        val columns = (w + step - 1) / step
        val tiles = columns * ((h + step - 1) / step)
        val next = AtomicInteger()
        val done = AtomicInteger()
        val failure = AtomicReference<Throwable>()
        onProgress(0f)
        // One network per core, each taking the next free tile: the network's own
        // threading option was seen to use a single core on Android.
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        List(minOf(cores, tiles)) {
            thread(name = "enhance-$it") {
                try {
                    interpreter().use { net ->
                        val worker = Worker(net, work, base, out, scale, keep)
                        while (failure.get() == null) {
                            val i = next.getAndIncrement()
                            if (i >= tiles) break
                            worker.run(i % columns * step, i / columns * step)
                            onProgress(done.incrementAndGet().toFloat() / tiles)
                        }
                    }
                } catch (e: Throwable) {
                    failure.compareAndSet(null, e)
                }
            }
        }.forEach { it.join() }
        failure.get()?.let { throw it }
        // Less noise alone hardly shows at screen size: finish with some depth and crisp edges.
        val toned = PhotoOps.toned(out, 0.45f)
        out.recycle()
        return PhotoOps.sharpened(toned, 0.7f).also { toned.recycle() }
    }

    /** One thread's network and buffers. */
    private inner class Worker(
        private val net: Interpreter, private val work: Bitmap, private val base: Bitmap, private val out: Bitmap, private val scale: Int,
        private val keep: Float,
    ) {
        private val tile = EnhanceMath.TILE
        private val side = EnhanceMath.STEP * scale
        private val input = FloatArray(tile * tile * 3)
        private val output = FloatArray(tile * EnhanceMath.UP * tile * EnhanceMath.UP * 3)
        private val inputBuffer = ByteBuffer.allocateDirect(input.size * 4).order(ByteOrder.nativeOrder())
        private val outputBuffer = ByteBuffer.allocateDirect(output.size * 4).order(ByteOrder.nativeOrder())
        private val pixels = IntArray(tile * tile)
        private val basePixels = IntArray(side * side)

        /** Does the tile whose useful part starts at ([x], [y]) of [work]. */
        fun run(x: Int, y: Int) {
            readClamped(work, x - EnhanceMath.PAD, y - EnhanceMath.PAD, tile, pixels)
            for (i in pixels.indices) {
                input[i * 3] = (pixels[i] shr 16 and 255) / 255f
                input[i * 3 + 1] = (pixels[i] shr 8 and 255) / 255f
                input[i * 3 + 2] = (pixels[i] and 255) / 255f
            }
            inputBuffer.rewind()
            inputBuffer.asFloatBuffer().put(input)
            outputBuffer.rewind()
            net.run(inputBuffer, outputBuffer)
            outputBuffer.rewind()
            outputBuffer.asFloatBuffer().get(output)

            readClamped(base, x * scale, y * scale, side, basePixels)
            val result = EnhanceMath.compose(input, output, basePixels, scale, keep)
            val cw = minOf(side, out.width - x * scale)
            val ch = minOf(side, out.height - y * scale)
            out.setPixels(result, 0, side, x * scale, y * scale, cw, ch)
        }
    }

    /** Reads a [side]² square at ([left], [top]); pixels outside repeat the border. */
    private fun readClamped(b: Bitmap, left: Int, top: Int, side: Int, into: IntArray) {
        val x0 = left.coerceAtLeast(0)
        val x1 = (left + side).coerceAtMost(b.width)
        val y0 = top.coerceAtLeast(0)
        val y1 = (top + side).coerceAtMost(b.height)
        b.getPixels(into, (y0 - top) * side + x0 - left, side, x0, y0, x1 - x0, y1 - y0)
        for (y in y0 - top until y1 - top) {
            val r = y * side
            for (x in 0 until x0 - left) into[r + x] = into[r + x0 - left]
            for (x in x1 - left until side) into[r + x] = into[r + x1 - left - 1]
        }
        for (y in 0 until y0 - top) into.copyInto(into, y * side, (y0 - top) * side, (y0 - top + 1) * side)
        for (y in y1 - top until side) into.copyInto(into, y * side, (y1 - top - 1) * side, (y1 - top) * side)
    }

    private fun resized(b: Bitmap, w: Int, h: Int): Bitmap =
        if (b.width == w && b.height == h) b
        else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(b, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        }

    private fun interpreter(): Interpreter = context.assets.openFd("photo_enhancer.tflite").use { fd ->
        val model = FileInputStream(fd.fileDescriptor).channel
            .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        Interpreter(model, Interpreter.Options().setNumThreads(1))
    }

    private companion object {
        /** Share of the original picture kept for natural texture. */
        const val KEEP = 0.25f

        /** Big photos are worked on at half size, so more of the original's fine detail is needed. */
        const val KEEP_BIG = 0.45f
    }
}
