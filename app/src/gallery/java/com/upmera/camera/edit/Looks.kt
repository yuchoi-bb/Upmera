package com.upmera.camera.edit

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Changes only colors around [hue] (0 red, 60 yellow, 120 green, 210 sky, 330 pink), [width] degrees to each side. */
data class Band(val hue: Float, val width: Float, val shift: Float = 0f, val saturation: Float = 0f, val light: Float = 0f)

/**
 * A filter. All parts are made for this app.
 *
 * [fade] lifts black and [cap] lowers white (0..1), [shadow] and [highlight] tint dark and
 * bright areas with their colors, [mono] mixes red, green and blue to gray, [vignette]
 * darkens the corners and [grain] adds film grain (0..1).
 */
data class Look(
    val name: String,
    val adjust: Adjust = Adjust(),
    val bands: List<Band> = emptyList(),
    val fade: Float = 0f,
    val cap: Float = 1f,
    val shadow: Int = 0x808080,
    val highlight: Int = 0x808080,
    val tint: Float = 0f,
    val mono: FloatArray? = null,
    val vignette: Float = 0f,
    val grain: Float = 0f,
) {
    private val matrix = ColorMath.of(adjust)
    private val shade = offsets(shadow)
    private val shine = offsets(highlight)

    /** Color without its brightness, so tinting doesn't lighten or darken. */
    private fun offsets(c: Int): FloatArray {
        val v = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)
        val gray = v[0] * 0.213f + v[1] * 0.715f + v[2] * 0.072f
        return FloatArray(3) { v[it] - gray }
    }

    /** One color, 0..1 in and out, in place. */
    fun apply(c: FloatArray) {
        val r = c[0]; val g = c[1]; val b = c[2]
        for (i in 0..2) c[i] = (matrix[i * 5] * r + matrix[i * 5 + 1] * g + matrix[i * 5 + 2] * b + matrix[i * 5 + 4] / 255f).coerceIn(0f, 1f)
        for (band in bands) band(c, band)
        mono?.let { m -> val v = (c[0] * m[0] + c[1] * m[1] + c[2] * m[2]).coerceIn(0f, 1f); c.fill(v) }
        for (i in 0..2) c[i] = fade + c[i] * (cap - fade)
        if (tint > 0f) {
            val l = c[0] * 0.213f + c[1] * 0.715f + c[2] * 0.072f
            val dark = (1 - l) * (1 - l)
            for (i in 0..2) c[i] = (c[i] + tint * (shade[i] * dark + shine[i] * l * l)).coerceIn(0f, 1f)
        }
    }

    private fun band(c: FloatArray, b: Band) {
        val top = max(c[0], max(c[1], c[2]))
        val low = min(c[0], min(c[1], c[2]))
        val range = top - low
        if (range < 0.004f) return
        val hue = when (top) {
            c[0] -> ((c[1] - c[2]) / range * 60 + 360) % 360
            c[1] -> (c[2] - c[0]) / range * 60 + 120
            else -> (c[0] - c[1]) / range * 60 + 240
        }
        val away = abs((hue - b.hue + 540) % 360 - 180)
        if (away >= b.width) return
        val t = 1 - away / b.width
        // Full in the middle, fading out; pale colors change less, so skin and walls stay calm.
        val w = t * t * (3 - 2 * t) * min(1f, range / top * 2.5f)
        val s = (range / top * (1 + b.saturation * w)).coerceIn(0f, 1f)
        val v = (top + b.light * w * top).coerceIn(0f, 1f)
        val h = ((hue + b.shift * w + 360) % 360) / 60
        val part = h.toInt()
        val f = h - part
        val p = v * (1 - s); val q = v * (1 - s * f); val u = v * (1 - s * (1 - f))
        when (part % 6) {
            0 -> { c[0] = v; c[1] = u; c[2] = p }
            1 -> { c[0] = q; c[1] = v; c[2] = p }
            2 -> { c[0] = p; c[1] = v; c[2] = u }
            3 -> { c[0] = p; c[1] = q; c[2] = v }
            4 -> { c[0] = u; c[1] = p; c[2] = v }
            else -> { c[0] = v; c[1] = p; c[2] = q }
        }
    }
}

data class LookGroup(val name: String, val looks: List<Look>)

/**
 * A look worked out for a grid of colors with [n] steps, so big photos only need looking up.
 * Little pictures do with fewer steps, which are quicker to work out.
 */
class LookTable(private val look: Look, private val strength: Float, private val n: Int = 33) {
    private val table = FloatArray(n * n * n * 3)
    private val scale = (n - 1) / 255f

    init {
        val c = FloatArray(3)
        val from = FloatArray(3)
        var i = 0
        for (r in 0 until n) for (g in 0 until n) for (b in 0 until n) {
            from[0] = r / (n - 1f); from[1] = g / (n - 1f); from[2] = b / (n - 1f)
            from.copyInto(c)
            look.apply(c)
            for (k in 0..2) table[i++] = (from[k] + (c[k] - from[k]) * strength) * 255f
        }
    }

    /** Filters whole rows, the first being row [top] of a picture of [width]×[height], in place. */
    fun apply(pixels: IntArray, rows: Int, top: Int, width: Int, height: Int) {
        val long = max(width, height)
        val dark = look.vignette * strength
        val rough = look.grain * strength * 46f
        val cell = max(1, long / 1500) // grain looks the same at every size
        for (y in 0 until rows) for (x in 0 until width) {
            val i = y * width + x
            val p = pixels[i]
            val r = (p shr 16 and 255) * scale; val g = (p shr 8 and 255) * scale; val b = (p and 255) * scale
            val r0 = min(r.toInt(), n - 2); val g0 = min(g.toInt(), n - 2); val b0 = min(b.toInt(), n - 2)
            val fr = r - r0; val fg = g - g0; val fb = b - b0
            val at = ((r0 * n + g0) * n + b0) * 3
            var add = 0f
            var times = 1f
            if (dark > 0f) {
                val dx = (x - width / 2f) / (width / 2f); val dy = (top + y - height / 2f) / (height / 2f)
                val d = ((sqrt(dx * dx + dy * dy) - 0.55f) / 0.86f).coerceIn(0f, 1f)
                times = 1 - dark * d * d
            }
            if (rough > 0f) add = noise(x / cell, (top + y) / cell) * rough
            var out = p and (0xFF shl 24)
            for (k in 0..2) {
                val j = at + k
                val low = (table[j] * (1 - fb) + table[j + 3] * fb) * (1 - fg) + (table[j + n * 3] * (1 - fb) + table[j + n * 3 + 3] * fb) * fg
                val m = j + n * n * 3
                val high = (table[m] * (1 - fb) + table[m + 3] * fb) * (1 - fg) + (table[m + n * 3] * (1 - fb) + table[m + n * 3 + 3] * fb) * fg
                val v = (low * (1 - fr) + high * fr) * times + add
                out = out or ((v + 0.5f).toInt().coerceIn(0, 255) shl (16 - 8 * k))
            }
            pixels[i] = out
        }
    }

    private companion object {
        /** Same for the same place, -0.5..0.5, strongest around 0. */
        fun noise(x: Int, y: Int): Float {
            fun hash(s: Int): Float {
                var h = x * 374761393 + y * 668265263 + s * 1274126177
                h = (h xor (h ushr 13)) * 1274126177
                return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
            }
            return (hash(1) + hash(2)) / 2 - 0.5f
        }
    }
}

/** All filters in the order shown: the seasons first, the plain ones at the far right. */
object Looks {
    private const val GREEN = 115f
    private const val SKY = 210f
    private const val PINK = 335f

    private fun adjust(light: Float = 0f, contrast: Float = 0f, color: Float = 0f, warm: Float = 0f) = Adjust(light, contrast, color, warm)

    val groups: List<LookGroup> = listOf(
        LookGroup(
            "봄",
            listOf(
                Look("벚꽃", adjust(0.1f, -0.06f, 0.04f), listOf(Band(PINK, 50f, 0f, 0.35f, 0.06f), Band(GREEN, 55f, 0f, -0.3f, 0.08f)), 0.05f, 1f, 0xB090A8, 0xFFD3E2, 0.32f),
                Look("새싹", adjust(0.07f, 0f, 0.1f, 0.06f), listOf(Band(GREEN, 60f, -14f, 0.25f, 0.14f)), 0.03f, 1f, 0x7C8C70, 0xF4FFC8, 0.22f),
                Look("봄비", adjust(0.05f, -0.1f, -0.12f, -0.14f), listOf(Band(GREEN, 60f, 12f, 0.1f, 0.03f)), 0.07f, 0.98f, 0x6E8090, 0xDDECF0, 0.3f),
                Look("피크닉", adjust(0.07f, 0.05f, 0.18f, 0.14f), listOf(Band(GREEN, 55f, -8f, 0.1f, 0.06f)), 0.02f, 1f, 0x808070, 0xFFF0C4, 0.2f),
                Look("라일락", adjust(0.08f, -0.06f, 0f, -0.04f), listOf(Band(285f, 60f, 0f, 0.4f, 0.05f), Band(GREEN, 55f, 0f, -0.25f)), 0.05f, 1f, 0x8C7CB0, 0xEADCFF, 0.32f),
                Look("아침 햇살", adjust(0.1f, -0.03f, 0.06f, 0.26f), emptyList(), 0.05f, 1f, 0x9A8878, 0xFFE8B8, 0.3f),
                Look("솜사탕", adjust(0.11f, -0.12f, 0.02f), listOf(Band(SKY, 50f, -12f, 0.2f, 0.1f)), 0.08f, 1f, 0x90A0D0, 0xFFD0E8, 0.42f),
                Look("개나리", adjust(0.08f, 0.04f, 0.1f, 0.2f), listOf(Band(54f, 30f, 0f, 0.3f, 0.08f)), 0.02f, 1f, 0x8A8060, 0xFFF4A8, 0.24f),
            ),
        ),
        LookGroup(
            "여름",
            listOf(
                Look("바다", adjust(0.04f, 0.1f, 0.12f, -0.18f), listOf(Band(SKY, 55f, -14f, 0.35f, 0.04f)), 0f, 1f, 0x40708C, 0xE4FAFF, 0.26f),
                Look("청량", adjust(0.1f, 0.06f, 0.14f, -0.12f), listOf(Band(SKY, 50f, -6f, 0.2f, 0.1f), Band(GREEN, 50f, 8f, 0.1f, 0.06f)), 0.02f, 1f, 0x608CA0, 0xF0FFFF, 0.2f),
                Look("수박", adjust(0.05f, 0.07f, 0.06f), listOf(Band(0f, 40f, -4f, 0.14f, 0.04f), Band(GREEN, 55f, 10f, 0.25f)), 0f, 1f, 0x507860, 0xFFE6E0, 0.18f),
                Look("한낮", adjust(0.08f, 0.16f, 0.16f, 0.1f), emptyList(), 0f, 1f, 0x707070, 0xFFF6DC, 0.14f),
                Look("초록 숲", adjust(0f, 0.1f, 0.04f, -0.04f), listOf(Band(GREEN, 65f, 10f, 0.25f, -0.06f)), 0.02f, 1f, 0x2C5844, 0xF0FFE0, 0.24f),
                Look("산호", adjust(0.06f, 0.03f, 0.1f, 0.12f), listOf(Band(SKY, 50f, -14f, -0.05f, 0.06f)), 0.03f, 1f, 0x508888, 0xFFC8B4, 0.34f),
                Look("열대야", adjust(-0.05f, 0.1f, 0.06f, 0.06f), listOf(Band(SKY, 60f, 9f, -0.1f, -0.06f)), 0.03f, 1f, 0x402C78, 0xFFB890, 0.4f, vignette = 0.2f),
                Look("레모네이드", adjust(0.12f, 0f, 0.08f, 0.08f), listOf(Band(60f, 35f, 4f, 0.2f, 0.08f)), 0.04f, 1f, 0x789C90, 0xFCFFC0, 0.3f),
            ),
        ),
        LookGroup(
            "가을",
            listOf(
                Look("단풍", adjust(0f, 0.08f, 0.08f, 0.16f), listOf(Band(95f, 65f, -52f, 0.2f, 0.02f), Band(15f, 35f, -4f, 0.2f)), 0.02f, 1f, 0x604038, 0xFFDCB0, 0.26f),
                Look("은행잎", adjust(0.05f, 0.05f, 0.08f, 0.2f), listOf(Band(95f, 60f, -38f, 0.25f, 0.12f)), 0.02f, 1f, 0x706048, 0xFFF0B0, 0.26f),
                Look("억새", adjust(0.04f, -0.06f, -0.2f, 0.18f), listOf(Band(100f, 60f, -26f, -0.15f)), 0.07f, 0.98f, 0x7C6C5C, 0xF8E8C8, 0.3f),
                Look("낙엽", adjust(-0.03f, 0.06f, -0.08f, 0.22f), listOf(Band(100f, 65f, -44f, -0.05f, -0.04f)), 0.05f, 0.98f, 0x583C2C, 0xF4D4A4, 0.34f, vignette = 0.16f),
                Look("카페", adjust(0.01f, -0.03f, -0.14f, 0.2f), listOf(Band(GREEN, 60f, -16f, -0.3f)), 0.08f, 0.97f, 0x604838, 0xF8E4CC, 0.38f, vignette = 0.12f),
                Look("노을", adjust(0f, 0.05f, 0.12f, 0.26f), listOf(Band(SKY, 55f, 14f, -0.3f, 0.04f)), 0.03f, 1f, 0x6C3C70, 0xFFB878, 0.42f),
                Look("홍시", adjust(0.02f, 0.08f, 0.16f, 0.22f), listOf(Band(22f, 35f, -4f, 0.25f, 0.03f), Band(100f, 55f, -20f, -0.1f)), 0.01f, 1f, 0x68382C, 0xFFD0A0, 0.24f),
                Look("트렌치", adjust(0.02f, 0.02f, -0.3f, 0.12f), emptyList(), 0.06f, 0.97f, 0x504840, 0xECDCC4, 0.34f),
            ),
        ),
        LookGroup(
            "겨울",
            listOf(
                Look("첫눈", adjust(0.14f, -0.04f, -0.18f, -0.14f), emptyList(), 0.05f, 1f, 0x8098B0, 0xF4FAFF, 0.24f),
                Look("눈꽃", adjust(0.1f, 0.08f, -0.25f, -0.2f), listOf(Band(SKY, 55f, 0f, 0.2f, 0.06f)), 0.02f, 1f, 0x5C7CA0, 0xEAF6FF, 0.28f),
                Look("서리", adjust(0.06f, 0.02f, -0.36f, -0.22f), emptyList(), 0.07f, 0.98f, 0x5C7488, 0xDCEAF4, 0.36f),
                Look("겨울 바다", adjust(-0.03f, 0.1f, -0.16f, -0.24f), listOf(Band(SKY, 60f, -8f, 0.15f, -0.05f)), 0.04f, 0.98f, 0x24445C, 0xD8E8EC, 0.36f, vignette = 0.14f),
                Look("벽난로", adjust(0.01f, 0.06f, 0.06f, 0.34f), emptyList(), 0.04f, 1f, 0x582C24, 0xFFCC8C, 0.36f, vignette = 0.2f),
                Look("오로라", adjust(0f, 0.08f, 0.1f, -0.16f), listOf(Band(SKY, 60f, -18f, 0.08f, 0.03f)), 0.04f, 1f, 0x38287C, 0xB4FFE0, 0.42f),
                Look("새벽", adjust(-0.06f, 0.02f, -0.1f, -0.28f), emptyList(), 0.06f, 0.96f, 0x283C70, 0xE8D8E8, 0.38f, vignette = 0.12f),
                Look("코코아", adjust(0.03f, -0.04f, -0.12f, 0.16f), emptyList(), 0.09f, 0.97f, 0x6C4838, 0xFCECDC, 0.36f),
            ),
        ),
        LookGroup(
            "감성",
            listOf(
                Look("클린 화이트", adjust(0.13f, 0.06f, -0.08f, -0.04f), listOf(Band(50f, 40f, 0f, -0.35f, 0.06f)), 0f, 1f, 0x888888, 0xFCFCFF, 0.1f),
                Look("파스텔", adjust(0.14f, -0.16f, -0.06f), emptyList(), 0.09f, 1f, 0xA0A0C8, 0xFFF0F4, 0.34f),
                Look("무드 있는", adjust(-0.05f, 0.04f, -0.22f, 0.06f), listOf(Band(GREEN, 65f, 12f, -0.35f, -0.06f)), 0.07f, 0.96f, 0x384448, 0xF0DCC8, 0.36f, vignette = 0.16f),
                Look("베이지", adjust(0.07f, -0.06f, -0.26f, 0.16f), listOf(Band(GREEN, 60f, -14f, -0.3f)), 0.06f, 0.99f, 0x847060, 0xFCF0DC, 0.34f),
                Look("크림", adjust(0.1f, -0.08f, -0.1f, 0.12f), emptyList(), 0.07f, 1f, 0x988878, 0xFFF6DC, 0.34f),
                Look("로즈", adjust(0.07f, -0.04f, 0f, 0.04f), listOf(Band(PINK, 45f, 0f, 0.15f, 0.03f)), 0.05f, 0.99f, 0x905C70, 0xFFE0E0, 0.36f),
                Look("인디고", adjust(0f, 0.06f, -0.08f, -0.16f), listOf(Band(SKY, 60f, 10f, 0.05f)), 0.07f, 0.98f, 0x303878, 0xF4ECE4, 0.38f),
                Look("몽환", adjust(0.1f, -0.16f, 0.02f, -0.04f), emptyList(), 0.1f, 0.99f, 0x8070C0, 0xFFD8F0, 0.44f),
                Look("데일리", adjust(0.07f, 0.04f, 0.05f, 0.03f), listOf(Band(GREEN, 55f, 4f, -0.12f)), 0.03f, 1f, 0x707880, 0xFFFAF0, 0.16f),
                Look("민트", adjust(0.08f, -0.04f, -0.02f, -0.08f), listOf(Band(GREEN, 60f, 26f, 0f, 0.06f)), 0.05f, 1f, 0x6CA098, 0xF0FFF8, 0.34f),
            ),
        ),
        LookGroup(
            "인물",
            listOf(
                Look("뽀얀", adjust(0.14f, -0.1f, -0.06f, 0.02f), listOf(Band(22f, 30f, 2f, -0.18f, 0.08f)), 0.03f, 1f, 0xA09090, 0xFFF4F0, 0.2f),
                Look("복숭아", adjust(0.09f, -0.06f, 0.06f, 0.1f), listOf(Band(15f, 35f, -5f, 0.1f, 0.04f)), 0.03f, 1f, 0xA08080, 0xFFDCCC, 0.3f),
                Look("맑은", adjust(0.1f, 0.04f, 0.04f, -0.06f), listOf(Band(25f, 30f, 0f, -0.08f, 0.05f)), 0f, 1f, 0x808890, 0xFAFCFF, 0.14f),
                Look("은은한", adjust(0.06f, -0.14f, -0.12f, 0.08f), emptyList(), 0.07f, 0.98f, 0x907C74, 0xFFF0E4, 0.28f),
                Look("도자기", adjust(0.12f, 0.02f, -0.2f, -0.06f), listOf(Band(22f, 30f, 3f, -0.2f, 0.07f)), 0.02f, 1f, 0x8890A0, 0xFFFAFC, 0.18f),
                Look("생기", adjust(0.07f, 0.06f, 0.14f, 0.06f), listOf(Band(350f, 35f, 0f, 0.2f, 0.02f)), 0f, 1f, 0x806870, 0xFFF0E8, 0.16f),
                Look("건강한", adjust(0.01f, 0.08f, 0.08f, 0.18f), listOf(Band(25f, 30f, 0f, 0.12f, -0.03f)), 0.01f, 1f, 0x604838, 0xFFE8C8, 0.22f),
            ),
        ),
        LookGroup(
            "음식",
            listOf(
                Look("맛있게", adjust(0.07f, 0.08f, 0.22f, 0.12f), listOf(Band(25f, 40f, 0f, 0.15f, 0.04f)), 0f, 1f, 0x705848, 0xFFF4DC, 0.14f),
                Look("따끈한", adjust(0.05f, 0.05f, 0.14f, 0.3f), emptyList(), 0.01f, 1f, 0x704838, 0xFFE4B8, 0.26f),
                Look("신선한", adjust(0.1f, 0.08f, 0.16f, -0.06f), listOf(Band(GREEN, 60f, 4f, 0.25f, 0.06f)), 0f, 1f, 0x688078, 0xFCFFF4, 0.14f),
                Look("디저트", adjust(0.12f, -0.04f, 0.1f, 0.04f), listOf(Band(PINK, 50f, 0f, 0.25f, 0.04f)), 0.03f, 1f, 0x9C8494, 0xFFE8EC, 0.26f),
                Look("브런치", adjust(0.11f, -0.02f, -0.02f, 0.1f), emptyList(), 0.05f, 1f, 0x8C8478, 0xFFF8E8, 0.24f),
                Look("커피", adjust(-0.03f, 0.08f, -0.1f, 0.2f), listOf(Band(25f, 40f, 0f, 0.1f)), 0.05f, 0.98f, 0x483024, 0xF8E0C0, 0.34f, vignette = 0.14f),
            ),
        ),
        LookGroup(
            "사진작가",
            listOf(
                Look("골든아워", adjust(0.02f, 0.06f, 0.08f, 0.28f), listOf(Band(40f, 40f, -4f, 0.12f, 0.04f)), 0.03f, 1f, 0x583C48, 0xFFD494, 0.38f),
                Look("블루아워", adjust(-0.03f, 0.06f, 0.02f, -0.26f), listOf(Band(35f, 35f, 0f, 0.25f, 0.06f)), 0.03f, 0.99f, 0x1C3068, 0xF0E4E8, 0.38f),
                Look("풍경", adjust(0f, 0.16f, 0.12f), listOf(Band(SKY, 55f, 0f, 0.12f, -0.05f), Band(GREEN, 60f, 4f, 0.12f)), 0f, 1f, 0x485860, 0xFFFAF0, 0.14f),
                Look("딥 그린", adjust(-0.05f, 0.08f, -0.08f, -0.02f), listOf(Band(GREEN, 70f, 16f, -0.15f, -0.14f)), 0.05f, 0.97f, 0x24483C, 0xF0E8D0, 0.36f),
                Look("어스 톤", adjust(0f, 0.04f, -0.16f, 0.16f), listOf(Band(GREEN, 65f, -30f, -0.3f, -0.05f), Band(SKY, 55f, -10f, -0.35f)), 0.05f, 0.97f, 0x584434, 0xF8E4C8, 0.34f),
                Look("매트", adjust(0.02f, -0.02f, -0.12f, 0.02f), emptyList(), 0.13f, 0.95f, 0x707078, 0xF8F0E8, 0.2f),
                Look("매거진", adjust(0.05f, 0.18f, -0.1f, 0.02f), emptyList(), 0.01f, 1f, 0x585C68, 0xFFF8F0, 0.18f),
                Look("다큐멘터리", adjust(-0.03f, 0.2f, -0.34f, 0.04f), emptyList(), 0.03f, 0.98f, 0x484C4C, 0xF0ECE0, 0.22f, vignette = 0.18f, grain = 0.25f),
                Look("은 잔류 현상", adjust(0f, 0.28f, -0.5f, -0.04f), emptyList(), 0.02f, 1f, 0x405058, 0xF8F4E8, 0.26f, grain = 0.2f),
                Look("크로스 현상", adjust(0.03f, 0.16f, 0.1f), listOf(Band(GREEN, 60f, -10f, 0.1f)), 0.03f, 1f, 0x143C80, 0xF0FF98, 0.44f),
                Look("로우키", adjust(-0.2f, 0.16f, -0.08f), emptyList(), 0f, 0.97f, 0x303840, 0xF0E4D4, 0.24f, vignette = 0.34f),
                Look("하이키", adjust(0.24f, -0.06f, -0.12f), emptyList(), 0.05f, 1f, 0xA8A8B0, 0xFFFFFF, 0.1f),
            ),
        ),
        LookGroup(
            "필름",
            listOf(
                Look("클래식 필름", adjust(0.02f, 0.02f, -0.08f, 0.08f), listOf(Band(GREEN, 60f, 10f, -0.2f)), 0.07f, 0.97f, 0x406058, 0xFCECCC, 0.34f, grain = 0.35f),
                Look("빛바랜 사진", adjust(0.06f, -0.16f, -0.28f, 0.16f), emptyList(), 0.14f, 0.95f, 0x706080, 0xFCE8C0, 0.4f, grain = 0.3f),
                Look("골드", adjust(0.04f, 0.06f, 0.12f, 0.24f), listOf(Band(50f, 35f, -4f, 0.15f, 0.04f)), 0.04f, 0.99f, 0x584C3C, 0xFFE4A0, 0.32f, grain = 0.25f),
                Look("쿨 필름", adjust(0.03f, 0.04f, -0.04f, -0.12f), listOf(Band(GREEN, 60f, 20f, -0.1f)), 0.07f, 0.98f, 0x305870, 0xF0F4E4, 0.36f, grain = 0.3f),
                Look("90년대", adjust(0.04f, 0.1f, 0.06f, 0.1f), emptyList(), 0.08f, 0.96f, 0x503C78, 0xFFDCB4, 0.38f, vignette = 0.2f, grain = 0.45f),
                Look("일회용 카메라", adjust(0.08f, 0.18f, 0.14f, 0.1f), emptyList(), 0.04f, 1f, 0x345048, 0xFFE8C8, 0.3f, vignette = 0.36f, grain = 0.5f),
                Look("시네마", adjust(-0.03f, 0.1f, -0.1f), listOf(Band(25f, 40f, 0f, 0.15f)), 0.05f, 0.97f, 0x1C4858, 0xFCDCB8, 0.42f, vignette = 0.16f, grain = 0.15f),
                Look("청록과 주황", adjust(0f, 0.12f, 0.04f), listOf(Band(SKY, 70f, -15f, -0.05f), Band(GREEN, 50f, 30f, -0.25f)), 0.02f, 1f, 0x106070, 0xFFC890, 0.44f),
            ),
        ),
        LookGroup(
            "카메라",
            listOf(
                Look("즉석 사진", adjust(0.07f, -0.06f, -0.12f, 0.06f), listOf(Band(SKY, 55f, -16f, -0.1f)), 0.11f, 0.95f, 0x506C80, 0xFFF0CC, 0.42f, vignette = 0.2f, grain = 0.2f),
                Look("즉석 사진 쿨", adjust(0.07f, -0.02f, -0.12f, -0.12f), emptyList(), 0.1f, 0.96f, 0x385C84, 0xF4F8E4, 0.4f, vignette = 0.2f, grain = 0.2f),
                Look("토이 카메라", adjust(0.03f, 0.2f, 0.2f, 0.06f), listOf(Band(GREEN, 60f, -8f, 0.1f)), 0.02f, 1f, 0x1C4C54, 0xFFF0A8, 0.38f, vignette = 0.6f, grain = 0.3f),
                Look("옛날 디카", adjust(0.1f, 0.14f, 0.06f, -0.08f), emptyList(), 0f, 1f, 0x506088, 0xF8FAFF, 0.24f, grain = 0.3f),
                Look("2000년대", adjust(0.08f, 0.1f, 0.1f, -0.04f), listOf(Band(PINK, 45f, 0f, 0.15f, 0.04f)), 0.04f, 1f, 0x4C4CA0, 0xFFE4F4, 0.34f, grain = 0.2f),
                Look("캠코더", adjust(0.02f, -0.04f, -0.14f, 0.04f), emptyList(), 0.1f, 0.95f, 0x406878, 0xF4E8D0, 0.36f, vignette = 0.14f, grain = 0.6f),
                Look("슬라이드 필름", adjust(-0.02f, 0.2f, 0.16f, 0.02f), listOf(Band(SKY, 55f, 4f, 0.1f, -0.05f)), 0f, 1f, 0x383C58, 0xFFF8E8, 0.2f, grain = 0.12f),
                Look("고감도 필름", adjust(0.02f, 0.1f, -0.12f, 0.06f), listOf(Band(GREEN, 60f, 14f, -0.15f)), 0.07f, 0.97f, 0x38504C, 0xFCECD0, 0.34f, grain = 0.85f),
                Look("텅스텐 필름", adjust(0.02f, 0.08f, 0.02f, -0.3f), listOf(Band(30f, 40f, 0f, 0.35f, 0.04f)), 0.05f, 0.98f, 0x1C3C6C, 0xFFE8D8, 0.34f, grain = 0.3f),
                Look("역광", adjust(0.14f, -0.18f, -0.04f, 0.2f), emptyList(), 0.14f, 1f, 0xB08870, 0xFFF0D0, 0.36f),
            ),
        ),
        LookGroup(
            "도시·밤",
            listOf(
                Look("네온", adjust(0.02f, 0.14f, 0.16f, -0.06f), listOf(Band(300f, 60f, 0f, 0.2f, 0.06f)), 0.02f, 1f, 0x3C1478, 0xFFC0F0, 0.42f),
                Look("야경", adjust(0.05f, 0.14f, 0.12f, -0.06f), listOf(Band(45f, 35f, 0f, 0.2f, 0.06f)), 0f, 1f, 0x182C60, 0xFFF0C8, 0.3f),
                Look("비 오는 밤", adjust(-0.03f, 0.06f, -0.1f, -0.2f), emptyList(), 0.05f, 0.98f, 0x143C54, 0xE0ECE8, 0.4f, vignette = 0.16f),
                Look("사이버", adjust(0f, 0.12f, 0.06f), listOf(Band(SKY, 60f, -12f, 0.1f, 0.05f), Band(10f, 50f, -14f, 0.05f)), 0.03f, 1f, 0x005C78, 0xFFA0DC, 0.44f),
                Look("회색 도시", adjust(0.02f, 0.12f, -0.5f, -0.06f), emptyList(), 0.04f, 0.98f, 0x4C5864, 0xECECE8, 0.28f),
                Look("가로등", adjust(-0.02f, 0.08f, 0.06f, 0.24f), emptyList(), 0.03f, 1f, 0x20305C, 0xFFD088, 0.44f, vignette = 0.2f),
            ),
        ),
        LookGroup(
            "흑백·세피아",
            listOf(
                Look("부드러운 흑백", adjust(0.06f, -0.1f), mono = floatArrayOf(0.4f, 0.5f, 0.1f), fade = 0.05f),
                Look("강한 흑백", adjust(0f, 0.34f), mono = floatArrayOf(0.35f, 0.55f, 0.1f)),
                Look("은빛", adjust(0.05f, 0.1f), mono = floatArrayOf(0.25f, 0.6f, 0.15f), fade = 0.03f, shadow = 0x607080, highlight = 0xF0F4FC, tint = 0.3f),
                Look("잉크", adjust(-0.06f, 0.24f), mono = floatArrayOf(0.5f, 0.45f, 0.05f), vignette = 0.3f),
                Look("안개", adjust(0.08f, -0.22f), mono = floatArrayOf(0.3f, 0.55f, 0.15f), fade = 0.14f, cap = 0.97f),
                Look("흑백 필름", adjust(0f, 0.14f), mono = floatArrayOf(0.35f, 0.5f, 0.15f), fade = 0.05f, cap = 0.97f, grain = 0.7f),
                Look("세피아", adjust(0.03f, -0.02f), mono = floatArrayOf(0.35f, 0.55f, 0.1f), fade = 0.05f, cap = 0.97f, shadow = 0x6C4830, highlight = 0xFFE0A8, tint = 0.95f),
                Look("오래된 사진", adjust(0.02f, -0.12f), mono = floatArrayOf(0.35f, 0.55f, 0.1f), fade = 0.12f, cap = 0.94f, shadow = 0x705038, highlight = 0xFCDCA4, tint = 0.85f, vignette = 0.3f, grain = 0.4f),
            ),
        ),
        LookGroup(
            "기본",
            listOf(
                Look("생생하게", adjust(0f, 0.12f, 0.35f)),
                Look("따뜻하게", adjust(0.03f, 0f, 0.08f, 0.45f)),
                Look("시원하게", adjust(0.03f, 0f, 0f, -0.45f)),
                Look("부드럽게", adjust(0.1f, -0.18f, -0.1f)),
                Look("필름", adjust(0.04f, -0.1f, -0.3f, 0.3f)),
                Look("흑백", adjust(0f, 0.08f, -1f)),
            ),
        ),
    )

    val all: List<Look> = groups.flatMap { it.looks }

    /** [photo] with a look at [strength] 0..1. Blocking; the input is never changed. */
    fun apply(photo: Bitmap, look: Look, strength: Float): Bitmap {
        val w = photo.width
        val h = photo.height
        val table = LookTable(look, strength, if (w * h < 60_000) 17 else 33)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strip = 128
        // Rows don't depend on each other, so all cores can help.
        (0 until h step strip).toList().parallelStream().forEach { y ->
            val n = min(strip, h - y)
            val rows = IntArray(w * n)
            photo.getPixels(rows, 0, w, 0, y, w, n)
            table.apply(rows, n, y, w, h)
            out.setPixels(rows, 0, w, 0, y, w, n)
        }
        return out
    }
}
