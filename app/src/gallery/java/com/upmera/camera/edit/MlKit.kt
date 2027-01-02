package com.upmera.camera.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import java.io.IOException
import java.util.concurrent.ExecutionException

/** A problem to show to the user as it is. */
class RecognitionException(message: String, val moduleMissing: Boolean = false) : IOException(message)

/** What the editor and gallery ask ML Kit. Everything runs on the phone; all calls block. */
object MlKit {

    /** Eyes and mouth corners as [com.upmera.camera.face.FaceMath.TEMPLATE] orders them. */
    class FoundFace(val box: Rect, val points: FloatArray?, val eyesOpen: Float?, val smile: Float? = null, val yaw: Float = 0f, val pitch: Float = 0f)

    /** Faces, biggest first. */
    fun faces(photo: Bitmap): List<FoundFace> {
        val client = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.03f)
                .build(),
        )
        return client.use { c -> await(c.process(InputImage.fromBitmap(photo, 0))) }
            .sortedByDescending { it.boundingBox.width() }
            .map { f -> FoundFace(f.boundingBox, points(f), eyes(f), f.smilingProbability, f.headEulerAngleY, f.headEulerAngleX) }
    }

    private fun points(f: Face): FloatArray? {
        fun pair(a: Int, b: Int) = listOfNotNull(f.getLandmark(a), f.getLandmark(b)).map { it.position }.sortedBy { it.x }
        val eyes = pair(FaceLandmark.LEFT_EYE, FaceLandmark.RIGHT_EYE)
        val mouth = pair(FaceLandmark.MOUTH_LEFT, FaceLandmark.MOUTH_RIGHT)
        if (eyes.size < 2 || mouth.size < 2) return null
        return (eyes + mouth).flatMap { listOf(it.x, it.y) }.toFloatArray()
    }

    private fun eyes(f: Face): Float? {
        val l = f.leftEyeOpenProbability ?: return null
        val r = f.rightEyeOpenProbability ?: return null
        return minOf(l, r)
    }

    /** How surely each pixel belongs to a person, pet or thing in front (0..1), row by row. */
    fun subject(photo: Bitmap): FloatArray {
        val client = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
        val mask = client.use { c -> await(c.process(InputImage.fromBitmap(photo, 0))) }.foregroundConfidenceMask
            ?: throw RecognitionException("앞에 있는 사람이나 물체를 찾지 못했어요")
        mask.rewind()
        return FloatArray(photo.width * photo.height).also { mask.get(it) }
    }

    /** Text in the photo (Korean, English, numbers), one paragraph per block. */
    fun text(photo: Bitmap): String {
        val client = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        return client.use { c -> await(c.process(InputImage.fromBitmap(photo, 0))) }.textBlocks.joinToString("\n\n") { it.text }
    }

    private fun <T> await(task: Task<T>): T = try {
        Tasks.await(task)
    } catch (e: ExecutionException) {
        val code = (e.cause as? MlKitException)?.errorCode
        throw RecognitionException(
            if (code == MlKitException.UNAVAILABLE) "처음 쓸 때 필요한 인식 모듈을 받는 중이에요. 인터넷을 켜고 1~2분 뒤 다시 해 주세요"
            else "인식하지 못했어요 (${code ?: e.cause?.javaClass?.simpleName})",
            moduleMissing = code == MlKitException.UNAVAILABLE,
        )
    }
}
