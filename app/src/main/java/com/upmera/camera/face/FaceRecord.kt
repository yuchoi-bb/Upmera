package com.upmera.camera.face

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Face record: photos in which the user's own face is recognized (and big enough)
 * are moved to a separate folder and, if connected, uploaded to another Google
 * Photos account.
 */
class FaceRecord(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val engine by lazy { FaceEngine(appContext) }
    private val mutex = Mutex()

    val store = FaceStore(appContext)
    val upload = PhotosUploadState(appContext)

    var enabled by mutableStateOf(prefs.getBoolean(KEY_ENABLED, false)); private set
    var level by mutableStateOf(enumOr(prefs.getString(KEY_LEVEL, null), MatchLevel.NORMAL)); private set
    var minSize by mutableStateOf(enumOr(prefs.getString(KEY_MIN_SIZE, null), MinFaceSize.MEDIUM)); private set
    var folderName by mutableStateOf(prefs.getString(KEY_FOLDER, null) ?: DEFAULT_FOLDER); private set

    // Upload state for the settings screen; refreshed whenever the worker writes it.
    var account by mutableStateOf(upload.account); private set
    var albumTitle by mutableStateOf(upload.albumTitle); private set
    var uploadStatus by mutableStateOf(upload.status); private set
    var pendingUploads by mutableIntStateOf(upload.queue.size); private set
    var uploadedCount by mutableIntStateOf(upload.uploadedCount); private set
    var lastUploadedAt by mutableStateOf(upload.lastUploadedAt); private set

    private val uploadListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshUpload() }

    init {
        upload.prefs.registerOnSharedPreferenceChangeListener(uploadListener)
    }

    private fun refreshUpload() {
        account = upload.account
        albumTitle = upload.albumTitle
        uploadStatus = upload.status
        pendingUploads = upload.queue.size
        uploadedCount = upload.uploadedCount
        lastUploadedAt = upload.lastUploadedAt
    }

    /** MediaStore folder of face photos, e.g. "Pictures/Upmera 얼굴/". */
    val relativePath: String get() = "Pictures/$folderName/"

    fun updateEnabled(on: Boolean) { enabled = on; prefs.edit().putBoolean(KEY_ENABLED, on).apply() }
    fun updateLevel(l: MatchLevel) { level = l; prefs.edit().putString(KEY_LEVEL, l.name).apply() }
    fun updateMinSize(s: MinFaceSize) { minSize = s; prefs.edit().putString(KEY_MIN_SIZE, s.name).apply() }

    /** Returns an error message, or null when saved. */
    fun updateFolderName(name: String): String? {
        val clean = name.trim().trim('/')
        if (clean.isEmpty()) return "폴더 이름을 입력해 주세요"
        if (clean.any { it in "\\:*?\"<>|" } || clean.contains("..")) return "폴더 이름에 쓸 수 없는 문자가 있어요"
        folderName = clean
        prefs.edit().putString(KEY_FOLDER, clean).apply()
        return null
    }

    fun updateAlbumTitle(title: String) {
        val clean = title.trim().ifEmpty { PhotosUploadState.DEFAULT_ALBUM }
        upload.albumTitle = clean
    }

    // --- Registering faces ----------------------------------------------------------

    data class EnrollResult(val added: Int, val noFace: Int, val failed: Int, val notSolo: Int)

    suspend fun enroll(uris: List<Uri>): EnrollResult = withContext(Dispatchers.Default) {
        var added = 0; var noFace = 0; var failed = 0; var notSolo = 0
        mutex.withLock {
            for (uri in uris) {
                val result = runCatching { engine.analyze(uri) }
                val a = result.getOrNull()
                when {
                    result.isFailure -> failed++
                    a == null -> noFace++
                    // Only solo photos, so another person's face is never registered as mine.
                    a.others > 0 -> notSolo++
                    else -> withContext(Dispatchers.Main) { store.add(a.embedding, a.crop) }.also { added++ }
                }
            }
        }
        EnrollResult(added, noFace, failed, notSolo)
    }

    /** Checks a photo against the registered faces without moving anything. */
    suspend fun check(uri: Uri): FaceVerdict? = withContext(Dispatchers.Default) {
        mutex.withLock { runCatching { verdict(uri) }.getOrNull() }
    }

    private fun verdict(uri: Uri): FaceVerdict {
        val a = engine.analyze(uri)
        return FaceVerdict.decide(
            a?.ratio, a?.let { FaceMath.bestScore(it.embedding, store.embeddings) },
            minSize.ratio, level.threshold, a?.others ?: 0,
        )
    }

    // --- Angle guide ----------------------------------------------------------------

    /** Green/red frame for the head angle on the front camera. Off unless turned on. Works without face record. */
    var guideEnabled by mutableStateOf(prefs.getBoolean(KEY_GUIDE, false)); private set

    /** Up/down head angle that counts as best. */
    var targetPitch by mutableStateOf(prefs.getFloat(KEY_PITCH, PoseGuide.DEFAULT_PITCH)); private set

    fun updateGuideEnabled(on: Boolean) { guideEnabled = on; prefs.edit().putBoolean(KEY_GUIDE, on).apply() }

    fun updateTargetPitch(degrees: Float) {
        targetPitch = degrees.coerceIn(-PoseGuide.MAX_TARGET_PITCH, PoseGuide.MAX_TARGET_PITCH)
        prefs.edit().putFloat(KEY_PITCH, targetPitch).apply()
    }

    /** Blocking; call off the main thread. */
    fun previewPose(image: android.graphics.Bitmap, rotation: Int): PoseReading = engine.pose(image, rotation)

    /** Head angle in a gallery photo, or null when it can't be read. */
    suspend fun photoPose(uri: Uri): PoseReading? = withContext(Dispatchers.Default) {
        runCatching { engine.pose(uri) }.getOrNull()
    }

    // --- Each new photo -------------------------------------------------------------

    /**
     * Called for every photo the camera saves. When it shows the user's face, moves it
     * to the face folder and queues it for Google Photos. Returns null when face
     * record is off or has no registered face.
     */
    suspend fun onPhotoSaved(uri: Uri): FaceVerdict? {
        if (!enabled || store.faces.isEmpty()) return null
        return withContext(Dispatchers.Default) {
            mutex.withLock {
                val v = runCatching { verdict(uri) }.getOrElse { return@withLock null }
                if (v is FaceVerdict.Me) {
                    withContext(Dispatchers.IO) { moveToFaceFolder(uri) }
                    if (upload.account != null) {
                        upload.enqueue(uri)
                        FaceUploadWorker.schedule(appContext)
                    }
                }
                v
            }
        }
    }

    private fun moveToFaceFolder(uri: Uri) {
        runCatching {
            appContext.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath) },
                null, null,
            )
        }.onFailure { android.util.Log.w("FaceRecord", "move failed", it) }
    }

    // --- Google Photos --------------------------------------------------------------

    fun connect(accountName: String) {
        upload.account = accountName
        upload.status = null
        retryUploads()
    }

    fun disconnect() {
        upload.account = null
        upload.clearQueue()
    }

    fun retryUploads() {
        upload.status = null
        if (upload.account != null) FaceUploadWorker.schedule(appContext)
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        runCatching { enumValueOf<E>(name!!) }.getOrDefault(default)

    companion object {
        private const val KEY_ENABLED = "enabled"
        private const val KEY_GUIDE = "pose_guide"
        private const val KEY_PITCH = "pose_pitch"
        private const val KEY_LEVEL = "level"
        private const val KEY_MIN_SIZE = "min_size"
        private const val PREFS = "face_record"
        private const val KEY_FOLDER = "folder"

        /** The face folder without setting up recognition, e.g. for the gallery. */
        fun relativePath(context: Context): String =
            "Pictures/" + (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FOLDER, null) ?: DEFAULT_FOLDER) + "/"

        const val DEFAULT_FOLDER = "Upmera 얼굴"
    }
}
