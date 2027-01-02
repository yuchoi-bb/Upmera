package com.upmera.camera.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MeteringPointFactory
import androidx.exifinterface.media.ExifInterface
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.video.AudioConfig
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.upmera.camera.remote.CameraAction
import com.upmera.camera.scan.BarcodeAnalyzer
import com.upmera.camera.scan.BarcodeResult
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CaptureMode(val label: String) {
    DOCUMENT("문서"),
    PHOTO("사진"),
    VIDEO("동영상"),
    BARCODE("바코드"),
}

enum class FlashSetting(val cameraXMode: Int) {
    OFF(ImageCapture.FLASH_MODE_OFF),
    AUTO(ImageCapture.FLASH_MODE_AUTO),
    ON(ImageCapture.FLASH_MODE_ON),
}

enum class AspectSetting(val label: String, val ratio: Float, val strategy: AspectRatioStrategy) {
    RATIO_4_3("4:3", 4f / 3f, AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY),
    RATIO_16_9("16:9", 16f / 9f, AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY),
}

data class SavedMedia(val uri: Uri, val mimeType: String)

/** Remote burst: [count] photos, [intervalMs] apart. count <= 1 means off. */
data class BurstSettings(val count: Int, val intervalMs: Long)

/**
 * The camera itself, built on CameraX's [LifecycleCameraController] (preview,
 * pinch zoom, tap-to-focus and device-orientation handling come with it).
 * State is exposed as Compose state so the UI follows it directly.
 */
class UpmeraCamera(private val context: Context, private val scope: CoroutineScope) {

    val controller = LifecycleCameraController(context).apply {
        setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE)
        isPinchToZoomEnabled = true
        // Focus is done in focusAt() so the UI can show where and whether it focused.
        isTapToFocusEnabled = false
    }

    /** How the phone is really held, also when it lies flat over a document. */
    val orientation = DeviceOrientation(context)

    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val sound = TickSound()
    private var recording: Recording? = null
    private var countdownJob: Job? = null
    private var burstJob: Job? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val barcodeAnalyzer = BarcodeAnalyzer { barcode ->
        mainExecutor.execute {
            barcodeResult = BarcodeResult.from(barcode)
            sound.play(TickSound.Kind.SHUTTER)
        }
    }
    private var bound = false

    var mode by mutableStateOf(CaptureMode.PHOTO); private set
    var flash by mutableStateOf(FlashSetting.OFF); private set
    var timerSeconds by mutableIntStateOf(0); private set
    var aspect by mutableStateOf(AspectSetting.RATIO_4_3); private set
    var lensFacing by mutableIntStateOf(CameraSelector.LENS_FACING_BACK); private set
    var isRecording by mutableStateOf(false); private set
    var recordingSeconds by mutableLongStateOf(0L); private set
    var countdown by mutableStateOf<Int?>(null); private set

    /** Code found in barcode mode; scanning pauses until [resumeBarcodeScan]. */
    var barcodeResult by mutableStateOf<BarcodeResult?>(null); private set

    /** (shot number, total) while a burst is running. */
    var burstProgress by mutableStateOf<Pair<Int, Int>?>(null); private set
    var thumbnail by mutableStateOf<Bitmap?>(null); private set
    var lastMedia by mutableStateOf<SavedMedia?>(null); private set

    /** Increments on every shutter press; the UI flashes the screen on change. */
    var shutterTick by mutableIntStateOf(0); private set

    /** One-off message for the user (shown as a snackbar, then cleared). */
    var message by mutableStateOf<String?>(null)

    /** Clockwise degrees that turn the (portrait-locked) preview upright for how the phone is held. */
    fun previewUprightRotation(): Int = orientation.uprightRotationDegrees()

    /** Called with each photo the camera saved (after onSaved). */
    var onPhotoSaved: ((Uri) -> Unit)? = null

    /** More MediaStore folders (besides [SAVE_DIR]) whose newest item may be the thumbnail. */
    var extraMediaDirs: () -> List<String> = { emptyList() }

    /** Aspect ratio the preview is currently using. */
    val previewAspect: AspectSetting
        get() = when {
            mode == CaptureMode.VIDEO -> AspectSetting.RATIO_16_9
            // Wide photos are cut from the full 4:3 picture, which sees the most sideways.
            wideActive -> AspectSetting.RATIO_4_3
            else -> aspect
        }

    /** Landscape photos with the phone held upright. */
    var wide by mutableStateOf(false); private set
    val wideActive: Boolean get() = wide && mode == CaptureMode.PHOTO
    private val cropMutex = Mutex()

    fun updateWide(on: Boolean) {
        if (wide == on) return
        wide = on
        if (bound) applyResolution()
    }

    /** Widest useful view for wide photos (needs the ultra-wide lens), 1x otherwise. */
    fun applyWideZoom() {
        val zoom = controller.zoomState.value ?: return
        controller.setZoomRatio(if (wideActive) maxOf(WideCrop.ZOOM, zoom.minZoomRatio).coerceAtMost(1f) else 1f)
    }

    fun bind(owner: LifecycleOwner) {
        if (bound) return
        bound = true
        applyResolution()
        controller.imageCaptureFlashMode = flash.cameraXMode
        controller.bindToLifecycle(owner)
        owner.lifecycle.addObserver(orientation)
    }

    // ---- Focus and exposure ----

    enum class FocusState { FOCUSING, FOCUSED, FAILED }

    /** Last tap position in preview pixels, and the focus result there. */
    var focusPoint by mutableStateOf<Pair<Float, Float>?>(null); private set
    var focusState by mutableStateOf(FocusState.FOCUSING); private set

    /** Increments on every tap, so the UI can restart its fade-out timer. */
    var focusTick by mutableIntStateOf(0); private set

    /** Exposure compensation index (0 = automatic). */
    var exposureIndex by mutableIntStateOf(0); private set

    /** Focuses and meters at (x, y) of the preview. */
    fun focusAt(meteringPoints: MeteringPointFactory, x: Float, y: Float) {
        val control = controller.cameraControl ?: return
        val point = meteringPoints.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB,
        ).setAutoCancelDuration(5, TimeUnit.SECONDS).build()
        focusPoint = x to y
        focusState = FocusState.FOCUSING
        focusTick++
        val tick = focusTick
        val future = control.startFocusAndMetering(action)
        future.addListener({
            if (tick != focusTick) return@addListener
            val ok = runCatching { future.get().isFocusSuccessful }.getOrDefault(false)
            focusState = if (ok) FocusState.FOCUSED else FocusState.FAILED
        }, mainExecutor)
    }

    /** Supported exposure compensation indexes, or null if not adjustable. */
    val exposureRange: IntRange?
        get() = controller.cameraInfo?.exposureState
            ?.takeIf { it.isExposureCompensationSupported }
            ?.exposureCompensationRange?.let { it.lower..it.upper }

    /** EV per index step (e.g. 1/3). */
    val exposureStep: Float
        get() = controller.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat() ?: 0f

    fun setExposure(index: Int) {
        val range = exposureRange ?: return
        val clamped = index.coerceIn(range)
        controller.cameraControl?.setExposureCompensationIndex(clamped)
        exposureIndex = clamped
    }

    /** Darkens by about 1 EV (more if already darkened), to bring back reflected areas. */
    fun reduceGlare() {
        val step = exposureStep.takeIf { it > 0f } ?: return
        val oneEv = (1f / step).roundToInt().coerceAtLeast(1)
        setExposure(minOf(exposureIndex, 0) - oneEv)
        message = "밝기 ${String.format(Locale.US, "%.1f", exposureIndex * step)} EV"
    }

    /**
     * Runs an action triggered by a remote button. With [remoteDelayMs] > 0 a photo
     * (or the start of a video) waits that long with a countdown; with 0 photos
     * follow the on-screen timer.
     */
    fun perform(action: CameraAction, remoteDelayMs: Long = 0, burst: BurstSettings? = null) {
        // Any remote press during a burst stops it.
        if (burstJob?.isActive == true) {
            cancelBurst()
            message = "연속 촬영을 멈췄어요"
            return
        }
        when (action) {
            CameraAction.PHOTO -> {
                val delayMs = if (remoteDelayMs > 0) remoteDelayMs else timerSeconds * 1_000L
                if (burst != null && burst.count > 1 && !isRecording) {
                    startBurst(delayMs, burst)
                } else {
                    capturePhoto(delayMs)
                }
            }
            CameraAction.VIDEO ->
                if (isRecording || countdown != null || remoteDelayMs <= 0) {
                    toggleRecording()
                } else {
                    runCountdown(remoteDelayMs) { toggleRecording() }
                }
            CameraAction.SWITCH_CAMERA -> switchCamera()
            CameraAction.NONE -> Unit
        }
    }

    /** Shutter button in the current mode. */
    fun shutter(burst: BurstSettings? = null) {
        if (burstJob?.isActive == true) {
            cancelBurst()
            message = "연속 촬영을 멈췄어요"
            return
        }
        when {
            mode == CaptureMode.VIDEO || isRecording -> toggleRecording()
            mode != CaptureMode.PHOTO -> Unit // document/barcode are handled by the UI
            burst != null && burst.count > 1 -> startBurst(timerSeconds * 1_000L, burst)
            else -> capturePhoto()
        }
    }

    /** Everybody smiles: takes the photo, or starts the burst, right away and audibly. */
    fun smileShot(burst: BurstSettings? = null) {
        if (mode != CaptureMode.PHOTO || isRecording || countdown != null || burstJob?.isActive == true) return
        if (burst != null && burst.count > 1) runBurst(burst) else takePhotoNow(loud = true)
    }

    /** Takes a photo after [delayMs]; pressing again during the countdown cancels it. */
    fun capturePhoto(delayMs: Long = timerSeconds * 1_000L) {
        if (countdown != null) {
            cancelCountdown()
            return
        }
        if (delayMs <= 0 || isRecording) {
            takePhotoNow()
            return
        }
        runCountdown(delayMs) { takePhotoNow() }
    }

    /** Shows a countdown with a soft tick each second, then runs [then]. */
    private fun runCountdown(totalMs: Long, then: () -> Unit) {
        cancelCountdown()
        countdownJob = scope.launch {
            var remaining = totalMs
            while (remaining > 0) {
                val seconds = ((remaining + 999) / 1_000).toInt()
                countdown = seconds
                sound.play(TickSound.Kind.COUNTDOWN)
                // First step covers any fraction (e.g. 2.5 s → 0.5 s, then 1 s, 1 s).
                val step = remaining - (seconds - 1) * 1_000L
                delay(step)
                remaining -= step
            }
            countdown = null
            countdownJob = null
            then()
        }
    }

    /** Countdown (if any), then [BurstSettings.count] photos with a clearly audible shutter. */
    private fun startBurst(delayMs: Long, burst: BurstSettings) {
        if (countdown != null) {
            cancelCountdown()
            return
        }
        if (delayMs > 0) runCountdown(delayMs) { runBurst(burst) } else runBurst(burst)
    }

    private fun runBurst(burst: BurstSettings) {
        burstJob = scope.launch {
            try {
                for (i in 1..burst.count) {
                    burstProgress = i to burst.count
                    takePhotoNow(loud = true)
                    if (i < burst.count) delay(burst.intervalMs)
                }
                delay(400)
                sound.play(TickSound.Kind.BURST_DONE)
            } finally {
                burstProgress = null
                burstJob = null
            }
        }
    }

    private fun cancelBurst() {
        burstJob?.cancel()
        burstJob = null
        burstProgress = null
    }

    private var recordingExtraRotation = 0

    /** Turns a saved MP4 by rewriting its rotation matrix (no re-encoding). */
    private fun rotateVideo(uri: Uri, degrees: Int) {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val input = java.io.FileInputStream(pfd.fileDescriptor).channel
                val output = java.io.FileOutputStream(pfd.fileDescriptor).channel
                val io = object : Mp4Rotation.Io {
                    override val size: Long = input.size()
                    override fun read(position: Long, length: Int): ByteArray {
                        val buffer = java.nio.ByteBuffer.allocate(length)
                        while (buffer.hasRemaining() && input.read(buffer, position + buffer.position()) >= 0) Unit
                        return buffer.array()
                    }
                    override fun write(position: Long, bytes: ByteArray) {
                        val buffer = java.nio.ByteBuffer.wrap(bytes)
                        while (buffer.hasRemaining()) output.write(buffer, position + buffer.position())
                    }
                }
                if (Mp4Rotation.rotate(io, degrees) == null) {
                    android.util.Log.w("UpmeraCamera", "video rotation: MP4 layout not recognised")
                }
                output.force(true)
            }
            rescan(uri)
        }.onFailure { android.util.Log.w("UpmeraCamera", "video rotate failed", it) }
    }

    /**
     * Makes MediaStore re-read a file we changed, so the gallery picks up the new
     * orientation (it caches it). Toggling IS_PENDING triggers a rescan.
     */
    private fun rescan(uri: Uri) {
        runCatching {
            val resolver = context.contentResolver
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }, null, null)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }.onFailure { android.util.Log.w("UpmeraCamera", "rescan failed", it) }
    }

    /** Turns a saved JPEG by updating its EXIF orientation (no re-encoding). */
    private fun rotateExif(uri: Uri, degrees: Int) {
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.rotate(degrees)
                exif.saveAttributes()
            }
            rescan(uri)
        }.onFailure { android.util.Log.w("UpmeraCamera", "EXIF rotate failed", it) }
    }

    private suspend fun cropWide(uri: Uri, ratio: Float) {
        val error = withContext(Dispatchers.IO) {
            runCatching {
                WideCrop.crop(context, uri, ratio)
                rescan(uri)
            }.exceptionOrNull()
        } ?: return
        android.util.Log.w("UpmeraCamera", "wide crop failed", error)
        message = "가로로 자르지 못해서 원본 그대로 저장했어요"
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        countdown = null
    }

    private fun takePhotoNow(loud: Boolean = false) {
        val values = mediaValues("image/jpeg", "jpg")
        val options = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values,
        ).build()
        sound.play(if (loud) TickSound.Kind.SHUTTER_LOUD else TickSound.Kind.SHUTTER)
        shutterTick++
        // Decided at the shutter moment: how the phone was held then.
        val extraRotation = orientation.extraRotationDegrees(lensFacing == CameraSelector.LENS_FACING_FRONT)
        val wideRatio = if (wideActive) aspect.ratio else null
        controller.takePicture(options, mainExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                val uri = output.savedUri ?: return
                if (extraRotation == 0 && wideRatio == null) {
                    onSaved(SavedMedia(uri, "image/jpeg"))
                    onPhotoSaved?.invoke(uri)
                    return
                }
                scope.launch {
                    if (extraRotation != 0) withContext(Dispatchers.IO) { rotateExif(uri, extraRotation) }
                    // After the rotation is right; one at a time, as bursts would pile up in memory.
                    if (wideRatio != null) cropMutex.withLock { cropWide(uri, wideRatio) }
                    onSaved(SavedMedia(uri, "image/jpeg"))
                    onPhotoSaved?.invoke(uri)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                message = "사진을 저장하지 못했어요 (${exception.imageCaptureError})"
            }
        })
    }

    @SuppressLint("MissingPermission") // audio is only enabled after the permission check below
    fun toggleRecording() {
        recording?.let {
            it.stop()
            recording = null
            return
        }
        cancelCountdown()
        cancelBurst()
        val options = MediaStoreOutputOptions.Builder(
            context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        ).setContentValues(mediaValues("video/mp4", "mp4")).build()

        val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val audio = if (hasMic) AudioConfig.create(true) else AudioConfig.AUDIO_DISABLED
        if (!hasMic) message = "마이크 권한이 없어 소리 없이 녹화해요"

        if (flash == FlashSetting.ON) controller.enableTorch(true)
        // How the phone is held at the start decides the video's orientation.
        recordingExtraRotation = orientation.extraRotationDegrees(lensFacing == CameraSelector.LENS_FACING_FRONT)
        recording = try {
            controller.startRecording(options, audio, mainExecutor) { event -> onRecordEvent(event) }
        } catch (e: RuntimeException) {
            controller.enableTorch(false)
            message = "녹화를 시작하지 못했어요"
            null
        }
    }

    private fun onRecordEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Start -> {
                isRecording = true
                recordingSeconds = 0
                sound.play(TickSound.Kind.RECORD_START)
            }
            is VideoRecordEvent.Status ->
                recordingSeconds = event.recordingStats.recordedDurationNanos / 1_000_000_000L
            is VideoRecordEvent.Finalize -> {
                isRecording = false
                recordingSeconds = 0
                recording = null
                controller.enableTorch(false)
                sound.play(TickSound.Kind.RECORD_STOP)
                val uri = event.outputResults.outputUri
                val extra = recordingExtraRotation
                if (uri != Uri.EMPTY && extra != 0) {
                    scope.launch {
                        withContext(Dispatchers.IO) { rotateVideo(uri, extra) }
                        onSaved(SavedMedia(uri, "video/mp4"))
                    }
                } else if (uri != Uri.EMPTY) {
                    onSaved(SavedMedia(uri, "video/mp4"))
                } else if (event.hasError()) {
                    message = "동영상을 저장하지 못했어요 (${event.error})"
                }
            }
        }
    }

    fun switchCamera() {
        if (isRecording) {
            message = "녹화 중에는 카메라를 바꿀 수 없어요"
            return
        }
        val next = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        val selector = CameraSelector.Builder().requireLensFacing(next).build()
        val available = runCatching { controller.hasCamera(selector) }.getOrDefault(true)
        if (!available) return
        controller.cameraSelector = selector
        lensFacing = next
        exposureIndex = 0
        focusPoint = null
    }

    fun changeMode(newMode: CaptureMode) {
        if (isRecording || newMode == mode) return
        cancelCountdown()
        cancelBurst()
        val wasBarcode = mode == CaptureMode.BARCODE
        mode = newMode
        applyResolution()
        if (newMode == CaptureMode.BARCODE) {
            // Preview + frame analysis only, so the barcode reader gets frames.
            controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            controller.setImageAnalysisAnalyzer(analysisExecutor, barcodeAnalyzer)
            resumeBarcodeScan()
        } else if (wasBarcode) {
            controller.clearImageAnalysisAnalyzer()
            controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE)
            barcodeResult = null
        }
    }

    /** Hides the last result and looks for the next code. */
    fun resumeBarcodeScan() {
        barcodeResult = null
        barcodeAnalyzer.resume()
    }

    fun cycleFlash() {
        flash = FlashSetting.entries[(flash.ordinal + 1) % FlashSetting.entries.size]
        controller.imageCaptureFlashMode = flash.cameraXMode
        if (isRecording) controller.enableTorch(flash == FlashSetting.ON)
    }

    fun cycleTimer() {
        timerSeconds = when (timerSeconds) {
            0 -> 3
            3 -> 10
            else -> 0
        }
    }

    fun toggleAspect() {
        if (isRecording) return
        aspect = if (aspect == AspectSetting.RATIO_4_3) AspectSetting.RATIO_16_9 else AspectSetting.RATIO_4_3
        applyResolution()
    }

    fun setZoom(ratio: Float) {
        controller.setZoomRatio(ratio)
    }

    fun release() {
        recording?.stop()
        recording = null
        barcodeAnalyzer.close()
        analysisExecutor.shutdown()
        sound.release()
    }

    private fun applyResolution() {
        val selector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(previewAspect.strategy)
            .build()
        controller.previewResolutionSelector = selector
        controller.imageCaptureResolutionSelector = selector
    }

    /**
     * Shows the most recent photo/video taken with Upmera (e.g. after reopening the
     * app, or after one was deleted in the gallery). The app can read the files it
     * created without any storage permission.
     */
    fun refreshLatestMedia() {
        scope.launch {
            val latest = withContext(Dispatchers.IO) { runCatching { queryLatestMedia() }.getOrNull() }
            if (latest == null) {
                lastMedia = null
                thumbnail = null
            } else if (latest.uri != lastMedia?.uri || thumbnail == null) {
                onSaved(latest)
            }
        }
    }

    private fun queryLatestMedia(): SavedMedia? {
        val dirs = listOf(SAVE_DIR) + extraMediaDirs()
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "image/jpeg",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video/mp4",
        )
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        return collections.mapNotNull { (collection, fallbackMime) ->
            context.contentResolver.query(
                collection,
                projection,
                dirs.joinToString(" OR ", "(", ")") { "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" },
                dirs.map { "$it%" }.toTypedArray(),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                c.getLong(1) to SavedMedia(uri, c.getString(2) ?: fallbackMime)
            }
        }.maxByOrNull { it.first }?.second
    }

    private fun onSaved(media: SavedMedia) {
        lastMedia = media
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.loadThumbnail(media.uri, Size(256, 256), null) }.getOrNull()
            }
            if (bitmap != null) thumbnail = bitmap
        }
    }

    private fun mediaValues(mime: String, ext: String) = ContentValues().apply {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        put(MediaStore.MediaColumns.DISPLAY_NAME, "UPMERA_$stamp.$ext")
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, SAVE_DIR)
    }

    private companion object {
        const val SAVE_DIR = "DCIM/Upmera/"
    }
}
