package com.upmera.camera.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.upmera.camera.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for a newer version, downloads its APK and installs it
 * with [PackageInstaller].
 *
 * The first update asks the user to allow "install unknown apps" and to confirm
 * once. After that, on Android 12+, the app is the installer of record and later
 * updates install without a confirmation tap.
 */
class AppUpdater(private val context: Context, private val scope: CoroutineScope) {

    data class Release(val version: String, val apkUrl: String, val notes: String)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class NeedsPermission(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Installing(val release: Release) : State
        data class Failed(val message: String) : State
    }

    private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)
    private var job: Job? = null

    var state by mutableStateOf<State>(State.Idle); private set

    /** Download and install automatically when a new release is found. */
    var autoInstall by mutableStateOf(prefs.getBoolean(KEY_AUTO, true)); private set

    val currentVersion: String = BuildConfig.VERSION_NAME

    fun updateAutoInstall(enabled: Boolean) {
        autoInstall = enabled
        prefs.edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    /** Called on app start; checks at most once every [AUTO_CHECK_INTERVAL_MS]. */
    fun checkOnLaunch(canInstallNow: () -> Boolean) {
        val last = prefs.getLong(KEY_LAST_CHECK, 0)
        if (System.currentTimeMillis() - last < AUTO_CHECK_INTERVAL_MS) return
        check(manual = false, canInstallNow = canInstallNow)
    }

    fun check(manual: Boolean = true, canInstallNow: () -> Boolean = { true }) {
        if (job?.isActive == true) return
        job = scope.launch {
            state = State.Checking
            val release = try {
                withContext(Dispatchers.IO) { fetchLatest() }
            } catch (e: Exception) {
                Log.w(TAG, "update check failed", e)
                state = if (manual) State.Failed("업데이트를 확인하지 못했어요 (${e.message})") else State.Idle
                return@launch
            }
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()

            if (release == null || !isNewer(release.version, currentVersion)) {
                state = if (manual) State.UpToDate else State.Idle
                return@launch
            }
            state = State.Available(release)
            if (autoInstall && canInstallNow()) downloadAndInstall(release)
        }
    }

    /** Starts installing [release]; asks for the install permission first if needed. */
    fun install(release: Release) {
        if (job?.isActive == true && state !is State.Available) return
        job = scope.launch { downloadAndInstall(release) }
    }

    /** Opens the system screen where the user allows this app to install updates. */
    fun openInstallPermissionSettings() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Call on resume: continues an install that was waiting for the permission. */
    fun onResume() {
        val waiting = state as? State.NeedsPermission ?: return
        if (context.packageManager.canRequestPackageInstalls()) install(waiting.release)
    }

    fun dismiss() {
        if (state !is State.Downloading && state !is State.Installing) state = State.Idle
    }

    private suspend fun downloadAndInstall(release: Release) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            state = State.NeedsPermission(release)
            return
        }
        try {
            val apk = File(context.cacheDir, "update.apk")
            state = State.Downloading(release, 0f)
            withContext(Dispatchers.IO) {
                download(release.apkUrl, apk) { p -> scope.launch { state = State.Downloading(release, p) } }
            }
            state = State.Installing(release)
            withContext(Dispatchers.IO) { installApk(apk) }
            // From here the system shows the confirmation (first time) or installs
            // and replaces the running app; results arrive in InstallResultReceiver.
        } catch (e: Exception) {
            Log.w(TAG, "update install failed", e)
            state = State.Failed("업데이트 설치에 실패했어요 (${e.message})")
        }
    }

    internal fun onInstallFailed(message: String) {
        state = State.Failed(message)
    }

    private fun fetchLatest(): Release? {
        val conn = open("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (conn.responseCode == 404) return null // no releases yet
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.getJSONArray("assets")
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
            return Release(
                version = json.getString("tag_name").removePrefix("v"),
                apkUrl = apk.getString("browser_download_url"),
                notes = json.optString("body"),
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        val conn = open(url)
        try {
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong
            var done = 0L
            var lastReported = 0f
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val p = done.toFloat() / total
                            if (p - lastReported >= 0.05f) {
                                lastReported = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun installApk(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("upmera.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
            val pending = PendingIntent.getBroadcast(
                context, sessionId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Upmera-Android/${BuildConfig.VERSION_NAME}")
        }

    companion object {
        private const val TAG = "UpmeraUpdater"
        private const val KEY_AUTO = "auto_install"
        private const val KEY_LAST_CHECK = "last_check"
        private const val AUTO_CHECK_INTERVAL_MS = 60 * 60 * 1000L

        /** The live updater, so the install receiver can report failures to the UI. */
        @Volatile
        internal var instance: AppUpdater? = null

        /** True if [candidate] (e.g. "0.3.0") is a higher version than [current]. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.split(".", "-").mapNotNull { it.toIntOrNull() }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
