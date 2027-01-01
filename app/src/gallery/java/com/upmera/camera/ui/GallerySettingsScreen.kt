package com.upmera.camera.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.GeminiClient
import com.upmera.camera.edit.GeminiSettings
import com.upmera.camera.update.AppUpdater

/** Choices of 업 갤러리 that survive a restart. */
internal class GalleryPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("gallery", Context.MODE_PRIVATE)

    var columns: Int
        get() = prefs.getInt("columns", 4).coerceIn(COLUMNS)
        set(v) = prefs.edit().putInt("columns", v).apply()

    /** While cleaning up: swiping up trashes and down keeps, or the other way round. */
    var swipeUpTrashes: Boolean
        get() = prefs.getBoolean("swipe_up_trashes", true)
        set(v) = prefs.edit().putBoolean("swipe_up_trashes", v).apply()

    /** Addresses of photos thrown away while cleaning up, as long as they are in the trash. */
    var cleaned: Set<String>
        get() = prefs.getStringSet("cleaned", null)?.toSet() ?: emptySet()
        set(v) = prefs.edit().putStringSet("cleaned", v).apply()

    /** Look for similar photos only while charging. */
    var cleanupCharging: Boolean
        get() = prefs.getBoolean("cleanup_charging", false)
        set(v) = prefs.edit().putBoolean("cleanup_charging", v).apply()

    /** Where the camera app puts face photos; it tells when it opens the gallery. */
    var faceFolder: String
        get() = prefs.getString("face_folder", null) ?: "Pictures/Upmera 얼굴/"
        set(v) = prefs.edit().putString("face_folder", v).apply()

    companion object {
        val COLUMNS = 3..6
    }
}

/** While shown, an app update waits instead of closing the app in the middle of work. */
@Composable
internal fun HoldUpdates() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val key = Any()
        val updater = AppUpdater.get(context)
        updater.hold(key) { true }
        onDispose { updater.release(key) }
    }
}

/** Settings of 업 갤러리: app update, grid size and the Gemini key. */
@Composable
internal fun GallerySettingsScreen(columns: Int, onColumns: (Int) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val gemini = remember { GeminiSettings(context) }
    val client = remember { GeminiClient(gemini) }
    var askKey by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = GalleryBackground) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClose)
                Text("설정", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                UpdateCard(AppUpdater.get(context))
                Section("사진 크기", "한 줄에 보여줄 사진 수예요.") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GalleryPrefs.COLUMNS.forEach { n ->
                            FilterChip(selected = n == columns, onClick = { onColumns(n) }, label = { Text("${n}장") })
                        }
                    }
                }
                val prefs = remember { GalleryPrefs(context) }
                var upTrashes by remember { mutableStateOf(prefs.swipeUpTrashes) }
                Section("사진 정리 제스처", "사진 정리에서 크게 볼 때 위아래로 밀면 이렇게 해요.") {
                    listOf(true to "위로 버리기 · 아래로 남기기", false to "위로 남기기 · 아래로 버리기").forEach { (up, label) ->
                        FilterChip(selected = upTrashes == up, onClick = { upTrashes = up; prefs.swipeUpTrashes = up }, label = { Text(label) })
                    }
                }
                // Read again whenever the dialog closes.
                val key = remember(askKey) { gemini.apiKey }
                Section(
                    "Gemini API 키",
                    if (key == null) "편집의 '지우기'에 필요해요. 아직 넣지 않았어요."
                    else "편집의 '지우기'에 써요. 저장된 키: …${key.takeLast(4)}",
                ) {
                    OutlinedButton(onClick = { askKey = true }) { Text(if (key == null) "키 넣기" else "바꾸기·지우기") }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
    if (askKey) ApiKeyDialog(gemini, client, onDismiss = { askKey = false }, onReady = { askKey = false })
}

@Composable
private fun Section(title: String, body: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF1C1F26), RoundedCornerShape(14.dp)).padding(16.dp)) {
        Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(body, color = Faint, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}
