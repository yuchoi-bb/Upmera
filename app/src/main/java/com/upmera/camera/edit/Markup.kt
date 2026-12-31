package com.upmera.camera.edit

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max

/** Something drawn on a photo, in photo pixels. */
sealed interface Mark {
    data class Pen(val stroke: Stroke, val color: Int) : Mark
    data class Mosaic(val stroke: Stroke) : Mark
    data class MosaicArea(val area: RectF) : Mark
    /** [x], [y]: the middle of the text. */
    data class Words(val text: String, val x: Float, val y: Float, val size: Float, val color: Int) : Mark
}

/** Draws pen strokes, text and mosaics over [photo]; the same code shows and saves them. */
class Markup(private val photo: Bitmap) {

    /** Each pixel is the average of a big block, so what was under a mosaic is really gone. */
    private val mosaic: Paint by lazy {
        val block = max(photo.width, photo.height) / 45f
        var b = photo
        // Halve step by step: a direct jump would skip pixels instead of averaging them.
        val w = (photo.width / block).toInt().coerceAtLeast(1)
        val h = (photo.height / block).toInt().coerceAtLeast(1)
        while (b.width / 2 > w && b.height / 2 > h) b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        val tiles = Bitmap.createScaledBitmap(b, w, h, true)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(tiles, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(photo.width / w.toFloat(), photo.height / h.toFloat()) })
            }
            isFilterBitmap = false
        }
    }

    fun draw(canvas: Canvas, marks: List<Mark>) {
        // Mosaics first, so text and lines stay readable on top.
        marks.filter { it is Mark.Mosaic || it is Mark.MosaicArea }.forEach { m ->
            if (m is Mark.Mosaic) canvas.drawPath(m.stroke.toPath(), line(Paint(mosaic), m.stroke.width))
            if (m is Mark.MosaicArea) canvas.drawOval(m.area, mosaic)
        }
        marks.forEach { m ->
            if (m is Mark.Pen) canvas.drawPath(m.stroke.toPath(), line(Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m.color }, m.stroke.width))
            if (m is Mark.Words) words(canvas, m)
        }
    }

    fun render(marks: List<Mark>): Bitmap = photo.copy(Bitmap.Config.ARGB_8888, true).also { draw(Canvas(it), marks) }

    private fun line(p: Paint, width: Float) = p.apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = width
    }

    private fun words(canvas: Canvas, m: Mark.Words) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m.color
            textSize = m.size
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        // A thin contrasting edge keeps text readable on any background.
        val edge = Paint(fill).apply {
            style = Paint.Style.STROKE
            strokeWidth = m.size * 0.08f
            strokeJoin = Paint.Join.ROUND
            color = if (Color.luminance(m.color) > 0.4f) Color.BLACK else Color.WHITE
        }
        val lines = m.text.split('\n')
        val step = m.size * 1.2f
        var y = m.y - (lines.size - 1) * step / 2 - (fill.ascent() + fill.descent()) / 2
        for (l in lines) {
            canvas.drawText(l, m.x, y, edge)
            canvas.drawText(l, m.x, y, fill)
            y += step
        }
    }
}
