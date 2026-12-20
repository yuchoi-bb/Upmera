package com.upmera.camera.face

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Upload settings and the queue of photos waiting to go to Google Photos. */
class PhotosUploadState(context: Context) {
    val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The Google account the photos go to, or null when not connected. */
    var account: String?
        get() = prefs.getString(KEY_ACCOUNT, null)
        set(v) { prefs.edit().putString(KEY_ACCOUNT, v).remove(KEY_ALBUM_ID).remove(KEY_STATUS).apply() }

    var albumTitle: String
        get() = prefs.getString(KEY_ALBUM_TITLE, null) ?: DEFAULT_ALBUM
        set(v) { prefs.edit().putString(KEY_ALBUM_TITLE, v).remove(KEY_ALBUM_ID).apply() }

    var albumId: String?
        get() = prefs.getString(KEY_ALBUM_ID, null)
        set(v) { prefs.edit().putString(KEY_ALBUM_ID, v).apply() }

    /** Problem shown in settings, or null when uploads are fine. */
    var status: String?
        get() = prefs.getString(KEY_STATUS, null)
        set(v) { prefs.edit().putString(KEY_STATUS, v).apply() }

    val uploadedCount: Int get() = prefs.getInt(KEY_UPLOADED, 0)
    val lastUploadedAt: Long get() = prefs.getLong(KEY_LAST_AT, 0L)

    val queue: List<String>
        get() = runCatching {
            val a = JSONArray(prefs.getString(KEY_QUEUE, "[]"))
            (0 until a.length()).map { a.getString(it) }
        }.getOrElse { emptyList() }

    @Synchronized
    fun enqueue(uri: Uri) {
        val q = queue.toMutableList()
        if (uri.toString() !in q) q.add(uri.toString())
        prefs.edit().putString(KEY_QUEUE, JSONArray(q).toString()).apply()
    }

    @Synchronized
    fun remove(uri: String, uploaded: Boolean) {
        val q = queue.toMutableList().apply { remove(uri) }
        val edit = prefs.edit().putString(KEY_QUEUE, JSONArray(q).toString())
        if (uploaded) {
            edit.putInt(KEY_UPLOADED, uploadedCount + 1).putLong(KEY_LAST_AT, System.currentTimeMillis())
        }
        edit.apply()
    }

    fun clearQueue() { prefs.edit().putString(KEY_QUEUE, "[]").apply() }

    companion object {
        const val PREFS = "face_upload"
        const val KEY_ACCOUNT = "account"
        const val KEY_ALBUM_TITLE = "album_title"
        const val KEY_ALBUM_ID = "album_id"
        const val KEY_STATUS = "status"
        const val KEY_QUEUE = "queue"
        const val KEY_UPLOADED = "uploaded"
        const val KEY_LAST_AT = "last_at"
        const val DEFAULT_ALBUM = "Upmera 얼굴 기록"
    }
}

/** Google sign-in for the Google Photos "add photos" permission only. */
object PhotosAuth {
    /** Lets the app add photos and create its own albums. It cannot see the user's other photos. */
    const val SCOPE = "https://www.googleapis.com/auth/photoslibrary.appendonly"

    sealed interface Result {
        data class Token(val token: String) : Result
        data class NeedsUser(val intent: PendingIntent) : Result
        data class Failed(val message: String) : Result
    }

    private fun request(account: String) = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE)))
        .setAccount(Account(account, "com.google"))
        .build()

    /** Blocking. Gets a token, or says the user must approve on screen first. */
    fun authorize(context: Context, account: String): Result = try {
        toResult(Tasks.await(Identity.getAuthorizationClient(context).authorize(request(account)), 30, TimeUnit.SECONDS))
    } catch (e: Exception) {
        Result.Failed(describe(e))
    }

    /** Reads the answer of the approval screen. */
    fun fromIntent(context: Context, data: Intent?): Result = try {
        toResult(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data))
    } catch (e: Exception) {
        Result.Failed(describe(e))
    }

    fun clearToken(context: Context, token: String) {
        runCatching {
            Tasks.await(
                Identity.getAuthorizationClient(context)
                    .clearToken(ClearTokenRequest.builder().setToken(token).build()),
                10, TimeUnit.SECONDS,
            )
        }
    }

    private fun toResult(r: AuthorizationResult): Result {
        val token = r.accessToken
        val pending = r.pendingIntent
        return when {
            r.hasResolution() && pending != null -> Result.NeedsUser(pending)
            token != null -> Result.Token(token)
            else -> Result.Failed("Google에서 권한을 받지 못했어요")
        }
    }

    private fun describe(e: Exception): String {
        val api = (e as? ApiException) ?: (e.cause as? ApiException)
        return when (api?.statusCode) {
            null -> "Google 연결 실패: ${e.message ?: e.javaClass.simpleName}"
            10 -> "Google Cloud 설정이 앱과 맞지 않아요 (코드 10). 패키지 이름과 SHA-1을 확인해 주세요"
            16 -> "연결을 취소했어요"
            7 -> "인터넷 연결을 확인해 주세요"
            else -> "Google 연결 실패 (코드 ${api.statusCode})"
        }
    }
}

/** Sends queued face photos to the chosen Google Photos account, into the app's album. */
class FaceUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private class HttpError(val code: Int, body: String) : IOException("HTTP $code: ${body.take(200)}")

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val state = PhotosUploadState(applicationContext)
        val account = state.account ?: return@withContext Result.success()
        if (state.queue.isEmpty()) return@withContext Result.success()

        val token = when (val auth = PhotosAuth.authorize(applicationContext, account)) {
            is PhotosAuth.Result.Token -> auth.token
            is PhotosAuth.Result.NeedsUser -> {
                state.status = "Google 포토 연결이 끊겼어요. 얼굴 기록 설정에서 다시 연결해 주세요"
                return@withContext Result.success()
            }
            is PhotosAuth.Result.Failed -> {
                state.status = auth.message
                return@withContext Result.retry()
            }
        }

        try {
            val albumId = state.albumId ?: createAlbum(token, state.albumTitle).also { state.albumId = it }
            while (true) {
                val uri = state.queue.firstOrNull() ?: break
                try {
                    upload(token, albumId, Uri.parse(uri))
                    state.remove(uri, uploaded = true)
                } catch (e: FileNotFoundException) {
                    state.remove(uri, uploaded = false) // deleted on the phone meanwhile
                } catch (e: SecurityException) {
                    state.remove(uri, uploaded = false)
                }
            }
            state.status = null
            Result.success()
        } catch (e: HttpError) {
            when (e.code) {
                401 -> { PhotosAuth.clearToken(applicationContext, token); Result.retry() }
                403 -> {
                    state.status = "Google 포토가 업로드를 거부했어요 (403). Google Cloud에서 Photos Library API가 켜져 있는지 확인해 주세요"
                    Result.failure()
                }
                400 -> {
                    // Most likely the album is gone; make a new one next time.
                    state.albumId = null
                    state.status = "업로드 오류 (400): ${e.message}"
                    Result.retry()
                }
                429, in 500..599 -> Result.retry()
                else -> { state.status = "업로드 오류: ${e.message}"; Result.failure() }
            }
        } catch (e: IOException) {
            Result.retry()
        }
    }

    private fun createAlbum(token: String, title: String): String {
        val body = JSONObject().put("album", JSONObject().put("title", title)).toString()
        val response = post("$API/albums", token, "application/json", body.toByteArray())
        return JSONObject(response).getString("id")
    }

    private fun upload(token: String, albumId: String, uri: Uri) {
        val resolver = applicationContext.contentResolver
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw FileNotFoundException(uri.toString())
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "upmera.jpg"

        val uploadToken = post(
            "$API/uploads", token, "application/octet-stream", bytes,
            mapOf("X-Goog-Upload-Content-Type" to "image/jpeg", "X-Goog-Upload-Protocol" to "raw"),
        )
        val create = JSONObject()
            .put("albumId", albumId)
            .put(
                "newMediaItems",
                JSONArray().put(
                    JSONObject().put("description", "Upmera 얼굴 기록")
                        .put("simpleMediaItem", JSONObject().put("uploadToken", uploadToken).put("fileName", name)),
                ),
            )
        val result = JSONObject(post("$API/mediaItems:batchCreate", token, "application/json", create.toString().toByteArray()))
        val status = result.optJSONArray("newMediaItemResults")?.optJSONObject(0)?.optJSONObject("status")
        val code = status?.optInt("code", 0) ?: 0
        if (code != 0) throw HttpError(400, status?.optString("message") ?: "batchCreate failed")
    }

    private fun post(url: String, token: String, type: String, body: ByteArray, extra: Map<String, String> = emptyMap()): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", type)
            extra.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: ""
            if (code !in 200..299) throw HttpError(code, text)
            return text
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private const val API = "https://photoslibrary.googleapis.com/v1"
        private const val WORK = "face-upload"

        /** Starts (or queues after the running one) an upload run once there is internet. */
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<FaceUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
