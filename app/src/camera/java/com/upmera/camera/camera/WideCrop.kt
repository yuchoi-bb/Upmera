package com.upmera.camera.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.upmera.camera.ExifTags
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Turns a photo into a landscape one, for "wide" shots taken with the phone upright. */
object WideCrop {

    /**
     * Zoom at which an upright phone sees as much from side to side as a phone held
     * sideways does at 1x: the 4:3 sensor's short side then covers its long side's view.
     */
    const val ZOOM = 0.75f

    /** Largest centered landscape area (width : height = [ratio]) of a [width]×[height] picture. */
    fun size(width: Int, height: Int, ratio: Float): Pair<Int, Int> {
        val h = (width / ratio).roundToInt()
        return if (h <= height) width to h else (height * ratio).roundToInt().coerceAtMost(width) to height
    }

    /**
     * Same area as left, top, right, bottom in the stored pixels of a JPEG.
     * [sideways] = its EXIF orientation shows it turned by 90° or 270°.
     */
    fun rawRect(rawWidth: Int, rawHeight: Int, sideways: Boolean, ratio: Float): IntArray {
        val (w, h) = if (sideways) {
            size(rawHeight, rawWidth, ratio).let { it.second to it.first }
        } else {
            size(rawWidth, rawHeight, ratio)
        }
        val left = (rawWidth - w) / 2
        val top = (rawHeight - h) / 2
        return intArrayOf(left, top, left + w, top + h)
    }

    /**
     * Crops the photo in place, keeping its EXIF data. Blocking. The original is only
     * replaced once the cropped file is complete.
     */
    fun crop(context: Context, uri: Uri, ratio: Float) {
        val resolver = context.contentResolver
        fun open() = resolver.openInputStream(uri) ?: throw IOException("cannot open $uri")

        val source = open().use { ExifInterface(it) }
        val sideways = source.rotationDegrees % 180 != 0
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        val r = rawRect(bounds.outWidth, bounds.outHeight, sideways, ratio)
        if (r[2] - r[0] == bounds.outWidth && r[3] - r[1] == bounds.outHeight) return

        val file = File.createTempFile("wide", ".jpg", context.cacheDir)
        try {
            val bitmap = open().use { input ->
                @Suppress("DEPRECATION") // the replacement needs Android 12
                val decoder = BitmapRegionDecoder.newInstance(input, false) ?: throw IOException("cannot decode")
                try {
                    decoder.decodeRegion(Rect(r[0], r[1], r[2], r[3]), BitmapFactory.Options())
                } finally {
                    decoder.recycle()
                }
            } ?: throw IOException("cannot decode")
            val ok = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            bitmap.recycle()
            if (!ok) throw IOException("cannot encode")

            val target = ExifInterface(file)
            ExifTags.KEEP.forEach { tag -> source.getAttribute(tag)?.let { target.setAttribute(tag, it) } }
            target.saveAttributes()

            val out = resolver.openOutputStream(uri, "rwt") ?: throw IOException("cannot write $uri")
            out.use { o -> file.inputStream().use { it.copyTo(o) } }
        } finally {
            file.delete()
        }
    }
}
