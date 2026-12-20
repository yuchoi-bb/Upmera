package com.upmera.camera.face

import kotlin.math.sqrt

/** Pure math for face recognition, kept free of Android types so it can be unit-tested. */
object FaceMath {

    /** Input size of the face model. */
    const val SIZE = 112

    /**
     * Where the eyes and mouth corners sit in a 112×112 aligned face (the ArcFace
     * template), as x0, y0, x1, y1, …: image-left eye, image-right eye,
     * image-left mouth corner, image-right mouth corner.
     */
    val TEMPLATE = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f,
    )

    /**
     * Least-squares similarity transform (rotation, uniform scale, translation) taking
     * [src] points onto [dst] points (both x0, y0, x1, y1, …).
     *
     * Returns the 9 values of an android.graphics.Matrix, in Matrix.setValues order.
     */
    fun similarity(src: FloatArray, dst: FloatArray): FloatArray {
        require(src.size == dst.size && src.size >= 4 && src.size % 2 == 0)
        val n = src.size / 2
        var sx = 0.0; var sy = 0.0; var dx = 0.0; var dy = 0.0
        for (i in 0 until n) {
            sx += src[2 * i]; sy += src[2 * i + 1]; dx += dst[2 * i]; dy += dst[2 * i + 1]
        }
        sx /= n; sy /= n; dx /= n; dy /= n
        var norm = 0.0; var dot = 0.0; var cross = 0.0
        for (i in 0 until n) {
            val px = src[2 * i] - sx; val py = src[2 * i + 1] - sy
            val qx = dst[2 * i] - dx; val qy = dst[2 * i + 1] - dy
            norm += px * px + py * py
            dot += px * qx + py * qy
            cross += px * qy - py * qx
        }
        require(norm > 1e-9) { "points coincide" }
        val a = dot / norm
        val b = cross / norm
        val tx = dx - (a * sx - b * sy)
        val ty = dy - (b * sx + a * sy)
        return floatArrayOf(a.toFloat(), (-b).toFloat(), tx.toFloat(), b.toFloat(), a.toFloat(), ty.toFloat(), 0f, 0f, 1f)
    }

    /** Scales [v] to length 1 (in place) and returns it. */
    fun normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += x * x
        val len = sqrt(sum).toFloat()
        if (len > 0f) for (i in v.indices) v[i] /= len
        return v
    }

    /** Cosine similarity of two unit vectors: 1 = identical, ~0 = unrelated. */
    fun similarityScore(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        for (i in a.indices) dot += a[i] * b[i]
        return dot
    }

    /** Best score of [probe] against any of the [enrolled] faces, or null if none. */
    fun bestScore(probe: FloatArray, enrolled: List<FloatArray>): Float? =
        enrolled.maxOfOrNull { similarityScore(probe, it) }
}

/** How strictly a face must match the enrolled ones. Scores are cosine similarity. */
enum class MatchLevel(val label: String, val threshold: Float, val hint: String) {
    STRICT("엄격", 0.45f, "다른 사람이 들어갈 일이 거의 없지만, 내 사진도 가끔 놓쳐요"),
    NORMAL("보통", 0.40f, "추천"),
    LOOSE("느슨", 0.33f, "내 사진을 더 잘 잡지만, 닮은 사람이 들어갈 수 있어요"),
}

/** How big the face must be in the photo (face width / photo's short side). */
enum class MinFaceSize(val label: String, val ratio: Float) {
    SMALL("작게 (15%)", 0.15f),
    MEDIUM("보통 (25%)", 0.25f),
    LARGE("크게 (40%)", 0.40f),
}

/** What the face check concluded for one photo. */
sealed interface FaceVerdict {
    data object NoFace : FaceVerdict
    data class TooSmall(val ratio: Float) : FaceVerdict
    /** Other people are in the photo too: face record keeps solo photos only. */
    data class NotSolo(val others: Int) : FaceVerdict
    data class NotMe(val score: Float, val ratio: Float) : FaceVerdict
    data class Me(val score: Float, val ratio: Float) : FaceVerdict

    companion object {
        fun decide(ratio: Float?, score: Float?, minRatio: Float, threshold: Float, others: Int = 0): FaceVerdict = when {
            ratio == null || score == null -> NoFace
            ratio < minRatio -> TooSmall(ratio)
            others > 0 -> NotSolo(others)
            score >= threshold -> Me(score, ratio)
            else -> NotMe(score, ratio)
        }
    }
}
