package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import com.upmera.camera.face.FaceMath

/** A face to show: [points] as in [FaceMath.TEMPLATE], in pixels of a photo [width] wide. */
class FaceIn(val points: FloatArray, val width: Int)

/**
 * Two untouched photos of the same people next to each other, one row per person, with the
 * eyes at the same height and equally far apart, so only the expression differs. Blocking.
 */
object SideBySide {
    const val W = 900
    const val H = 1100
    const val GAP = 12

    /** Where the eyes go in a picture of [W]×[H]. Only the eyes: a smile moves the mouth. */
    private val EYES = floatArrayOf(W * 0.36f, H * 0.42f, W * 0.64f, H * 0.42f)

    /** 9 values of a Matrix from a photo [photoWidth] wide to its picture. */
    fun placement(face: FaceIn, photoWidth: Int): FloatArray {
        val s = photoWidth.toFloat() / face.width
        return FaceMath.similarity(FloatArray(4) { face.points[it] * s }, EYES)
    }

    fun make(left: Bitmap, right: Bitmap, people: List<Pair<FaceIn, FaceIn>>): Bitmap {
        val out = Bitmap.createBitmap(W * 2 + GAP, H * people.size + GAP * (people.size - 1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out).apply { drawColor(Color.WHITE) }
        people.forEachIndexed { row, (a, b) ->
            draw(canvas, left, a, 0, row * (H + GAP))
            draw(canvas, right, b, W + GAP, row * (H + GAP))
        }
        return out
    }

    private fun draw(canvas: Canvas, photo: Bitmap, face: FaceIn, x: Int, y: Int) {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val place = Rect(x, y, x + W, y + H)
        val before = canvas.save()
        canvas.clipRect(place)
        // Beyond the photo's edge: its own colors, very blurred, instead of black.
        canvas.drawBitmap(Bitmap.createScaledBitmap(photo, 6, 6, true), null, place, paint)
        canvas.translate(x.toFloat(), y.toFloat())
        canvas.drawBitmap(photo, Matrix().apply { setValues(placement(face, photo.width)) }, paint)
        canvas.restoreToCount(before)
    }
}
