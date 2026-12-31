package com.upmera.camera.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.MlKit
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.video.FaceVideo
import com.upmera.camera.video.FaceVideoMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ExtraScreen(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = GalleryBackground) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onBack)
                Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

/** Makes a video of how a face changes. [items]: newest first, from the face folder or picked by hand. */
@Composable
internal fun FaceVideoScreen(items: List<GalleryItem>, picked: Boolean, onClose: () -> Unit, onMade: (Uri) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var speed by remember { mutableFloatStateOf(4f) }
    var daily by remember { mutableStateOf(!picked) }
    var date by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val photos = remember(items, daily) {
        val old = items.filter { !it.video }.sortedBy { it.takenAt }
        if (daily) FaceVideoMath.onePerDay(old) { it.day } else old
    }

    ExtraScreen("얼굴 변화 영상", onBack = { if (progress != null) job?.cancel() else onClose() }) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (picked) "고른 사진을 이어 붙여요. 눈 위치를 맞춰서 얼굴이 한자리에서 변하는 것처럼 보여요."
                else "얼굴 기록 폴더의 사진을 이어 붙여요. 눈 위치를 맞춰서 얼굴이 한자리에서 변하는 것처럼 보여요.",
                color = Faint, fontSize = 14.sp,
            )
            Text("사진 ${photos.size}장", color = Color.White, fontWeight = FontWeight.SemiBold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                photos.take(30).forEach { ThumbnailImage(it, Modifier.size(64.dp)) }
            }
            if (photos.size < 2) {
                Text(
                    "사진이 2장 이상 필요해요. 카메라의 😀 설정에서 얼굴 기록을 켜고 찍거나, 갤러리에서 사진을 여러 장 고른 뒤 '얼굴 영상'을 누르세요.",
                    color = Color(0xFFFF8A65), fontSize = 14.sp,
                )
            }
            Text("속도", color = Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1f to "느리게", 2f to "보통", 4f to "빠르게", 8f to "아주 빠르게").forEach { (s, label) ->
                    FilterChip(selected = speed == s, enabled = progress == null, onClick = { speed = s }, label = { Text(label) })
                }
            }
            Text("1초에 ${speed.toInt()}장 · 영상 약 ${(photos.size / speed + 1).toInt()}초", color = Faint, fontSize = 13.sp)
            Toggle("하루에 한 장만 쓰기", daily, progress == null) { daily = it }
            Toggle("날짜 표시", date, progress == null) { date = it }
            val p = progress
            if (p != null) HoldUpdates()
            if (p == null) {
                Button(
                    enabled = photos.size >= 2, modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        progress = 0f
                        message = null
                        job = scope.launch {
                            try {
                                val r = withContext(Dispatchers.Default) {
                                    FaceVideo(context).make(photos, speed, date) { ensureActive(); progress = it }
                                }
                                message = "영상을 저장했어요. 사진 ${r.used}장을 썼어요" +
                                    if (r.skipped > 0) " (얼굴이 잘 안 보이는 ${r.skipped}장은 뺐어요)" else ""
                                onMade(r.uri)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = problem(e)
                            } finally {
                                progress = null
                            }
                        }
                    },
                ) { Text("영상 만들기") }
            } else {
                Working("영상을 만드는 중… ${(p * 100).toInt()}%") { job?.cancel() }
            }
            message?.let { Text(it, color = Color.White) }
        }
    }
}

@Composable
internal fun Toggle(label: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, modifier = Modifier.weight(1f))
        Switch(on, onChange, enabled = enabled)
    }
}

@Composable
internal fun Working(text: String, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp))
        Text(text, color = Color.White, modifier = Modifier.weight(1f).padding(start = 12.dp))
        TextButton(onClick = onCancel) { Text("취소") }
    }
}

/** Text found in a photo, to select, copy or share. */
@Composable
internal fun PhotoTextDialog(item: GalleryItem, onClose: () -> Unit) {
    val context = LocalContext.current
    val result by produceState<Result<String>?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { runCatching { MlKit.text(PhotoFiles.load(context, item.uri, maxSide = 3072)) } }
    }
    val text = result?.getOrNull()?.trim()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("사진 속 글자") },
        text = {
            when {
                result == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("글자를 읽는 중…", modifier = Modifier.padding(start = 12.dp))
                }
                text == null -> Text(problem(result!!.exceptionOrNull()!!))
                text.isEmpty() -> Text("글자를 찾지 못했어요")
                else -> SelectionContainer { Text(text, modifier = Modifier.verticalScroll(rememberScrollState())) }
            }
        },
        confirmButton = {
            if (!text.isNullOrEmpty()) TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("사진 속 글자", text))
                onClose()
            }) { Text("모두 복사") }
        },
        dismissButton = {
            Row {
                if (!text.isNullOrEmpty()) TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    }
                }) { Text("공유") }
                TextButton(onClick = onClose) { Text("닫기") }
            }
        },
    )
}
