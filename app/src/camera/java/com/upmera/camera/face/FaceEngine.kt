package com.upmera.camera.face

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the biggest face in a photo and turns it into a 128-number "face print"
 * (MobileFaceNet). Two prints of the same person point the same way. Runs entirely
 * on the phone. All calls block: use them off the main thread.
 */
class FaceEngine(context: Context) {

    private val appContext = context.applicationContext

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(0.08f)
            .build(),
    )

    private val prints = FacePrint(appContext)

    /**
     * The biggest face of a photo. [ratio] = face width / the photo's short side.
     * [others] = how many other people are in it: faces at least half as wide as the
     * main one (small faces far in the background don't count).
     */
    class Analysis(val ratio: Float, val embedding: FloatArray, val crop: Bitmap, val others: Int)

    /** null when there is no face whose eyes and mouth can be found. */
    fun analyze(uri: Uri): Analysis? = analyze(decode(uri))

    fun analyze(photo: Bitmap): Analysis? {
        val faces = Tasks.await(detector.process(InputImage.fromBitmap(photo, 0)))
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return null
        val ratio = face.boundingBox.width().toFloat() / min(photo.width, photo.height)
        val others = faces.count { it !== face && it.boundingBox.width() >= face.boundingBox.width() * OTHER_FACE_SIZE }

        // Sorted by x so mirrored selfies work the same as normal photos.
        val eyes = listOfNotNull(face.getLandmark(FaceLandmark.LEFT_EYE), face.getLandmark(FaceLandmark.RIGHT_EYE))
            .map { it.position }.sortedBy { it.x }
        val mouth = listOfNotNull(face.getLandmark(FaceLandmark.MOUTH_LEFT), face.getLandmark(FaceLandmark.MOUTH_RIGHT))
            .map { it.position }.sortedBy { it.x }
        if (eyes.size < 2 || mouth.size < 2) return null
        val points = floatArrayOf(
            eyes[0].x, eyes[0].y, eyes[1].x, eyes[1].y,
            mouth[0].x, mouth[0].y, mouth[1].x, mouth[1].y,
        )

        val crop = prints.align(photo, points)
        return Analysis(ratio, prints.of(crop), crop, others)
    }

    /**
     * Head angle of the person in a solo picture; group pictures are only reported as such.
     * [rotation] = clockwise degrees (0/90/180/270) that turn [image] upright.
     */
    fun pose(image: Bitmap, rotation: Int = 0): PoseReading {
        val faces = Tasks.await(detector.process(InputImage.fromBitmap(image, rotation)))
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return PoseReading.NoFace
        if (face.boundingBox.width() < min(image.width, image.height) * MIN_POSE_FACE) return PoseReading.NoFace
        if (PoseGuide.isGroup(faces.map { it.boundingBox.width() })) return PoseReading.Group
        return PoseReading.Solo(HeadPose(face.headEulerAngleX, face.headEulerAngleY, face.headEulerAngleZ))
    }

    fun pose(uri: Uri): PoseReading = pose(decode(uri))

    /** Decodes a photo upright (EXIF applied), at most [MAX_SIDE] pixels on its long side. */
    private fun decode(uri: Uri): Bitmap {
        val source = ImageDecoder.createSource(appContext.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > MAX_SIDE) {
                val scale = MAX_SIDE.toFloat() / long
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
        }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }

    private companion object {
        const val MAX_SIDE = 1600
        const val OTHER_FACE_SIZE = 0.5f
        const val MIN_POSE_FACE = 0.12f
    }
}
