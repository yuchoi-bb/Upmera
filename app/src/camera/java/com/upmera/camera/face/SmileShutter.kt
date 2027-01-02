package com.upmera.camera.face

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.Closeable

/** A face in the preview. Smile and eyes are null when the face is turned too far to tell. */
class WatchedFace(val width: Int, val smile: Float?, val eyesOpen: Float?)

/** [ready] of [people] smile with open eyes. [waiting]: a photo was taken and the next needs a new smile. */
data class SmileStatus(val people: Int, val ready: Int, val waiting: Boolean, val fire: Boolean)

/** Decides when everybody smiles. Pure; [see] is called for every preview picture looked at. */
class SmileTrigger {
    private val counts = ArrayDeque<Pair<Long, Int>>()
    private var good = 0
    private var relaxed = 0
    private var lastSeen = 0L
    private var firedAt: Long? = null

    fun see(faces: List<WatchedFace>, now: Long): SmileStatus {
        // People far in the background don't have to smile.
        val biggest = faces.maxOfOrNull { it.width } ?: 0
        val people = faces.filter { it.width >= biggest * OTHER_FACE_SIZE }
        counts.addLast(now to people.size)
        while (now - counts.first().first > MEMORY_MS) counts.removeFirst()
        // Somebody who just looked away still counts for a moment.
        val expected = counts.maxOf { it.second }
        val ready = people.count { (it.smile ?: 0f) >= SMILE && (it.eyesOpen ?: 1f) >= EYES }

        firedAt?.let { fired ->
            // One photo per smile: somebody has to relax, or everybody leave, before the next.
            if (people.isNotEmpty()) lastSeen = now
            relaxed = if (people.any { it.smile != null && it.smile < RELAXED }) relaxed + 1 else 0
            val gone = now - lastSeen > MEMORY_MS
            if (now - fired < PAUSE_MS || (relaxed < STEADY && !gone)) return SmileStatus(expected, ready, waiting = true, fire = false)
            firedAt = null
            good = 0
        }
        good = if (expected > 0 && ready == expected) good + 1 else 0
        val fire = good >= STEADY
        if (fire) { firedAt = now; lastSeen = now; relaxed = 0 }
        return SmileStatus(expected, ready, waiting = fire, fire = fire)
    }

    companion object {
        const val SMILE = 0.7f
        const val RELAXED = 0.4f
        /** Low, because laughing narrows the eyes. */
        const val EYES = 0.35f
        /** Pictures in a row, so a flicker doesn't count. */
        const val STEADY = 2
        const val MEMORY_MS = 1_200L
        const val PAUSE_MS = 1_500L
        const val OTHER_FACE_SIZE = 0.5f
    }
}

/** Reads smiles and eyes from preview pictures. Blocking; runs on the phone. */
class SmileWatcher : Closeable {
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.06f)
            .build(),
    )

    /** [rotation] = clockwise degrees that turn [image] upright. */
    fun look(image: Bitmap, rotation: Int): List<WatchedFace> =
        Tasks.await(detector.process(InputImage.fromBitmap(image, rotation))).map { f ->
            val l = f.leftEyeOpenProbability
            val r = f.rightEyeOpenProbability
            WatchedFace(f.boundingBox.width(), f.smilingProbability, if (l == null || r == null) null else minOf(l, r))
        }

    override fun close() = detector.close()
}
