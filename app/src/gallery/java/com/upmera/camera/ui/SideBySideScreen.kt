package com.upmera.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.FaceIn
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.SideBySide
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.SmileHit
import com.upmera.camera.gallery.SmileMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What can stand on the right: [people] in the order of the left ones. [picture] is a little one to choose by. */
internal class SmileChoice(val uri: Uri, val people: List<FaceIn>, val name: String, val label: String, val picture: @Composable (Modifier) -> Unit)

internal fun SmileHit.choice() = SmileChoice(item.uri, people, item.name, SmileMath.label(smile)) { m ->
    Image(crop.asImageBitmap(), null, m, contentScale = ContentScale.Crop)
}

/** The open photo's faces on the left, the same people in one of [choices] on the right. */
@Composable
internal fun SideBySideScreen(
    open: GalleryItem,
    people: List<FaceIn>,
    choices: List<SmileChoice>,
    actions: GalleryActions,
    onSaved: (SmileChoice) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var right by remember { mutableStateOf(choices.first()) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<Uri?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(right) {
        picture = null
        saved = null
        message = null
        try {
            picture = withContext(Dispatchers.Default) {
                val a = PhotoFiles.load(context, open.uri, maxSide = 3000)
                val b = PhotoFiles.load(context, right.uri, maxSide = 3000)
                SideBySide.make(a, b, people.zip(right.people))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = "사진을 열지 못했어요"
        }
    }

    ExtraScreen("나란히 보기", onBack = onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                picture?.let { Image(it.asImageBitmap(), "지금 사진과 웃는 사진", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    ?: Text(message ?: "맞추는 중…", color = Faint)
            }
            Text("왼쪽은 지금 사진, 오른쪽은 아래에서 고른 사진이에요", color = Faint, fontSize = 13.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices, key = { it.uri.toString() }) { h ->
                    Column(Modifier.clickable(enabled = !saving) { right = h }, horizontalAlignment = Alignment.CenterHorizontally) {
                        h.picture(
                            Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).semantics { contentDescription = "오른쪽 ${h.name}" }
                                .then(if (h.uri == right.uri) Modifier.border(3.dp, Accent, RoundedCornerShape(10.dp)) else Modifier),
                        )
                        Text(h.label, color = if (h.uri == right.uri) Accent else Faint, fontSize = 11.sp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                val done = saved
                if (done != null) {
                    Text("저장했어요", color = Accent, modifier = Modifier.weight(1f).align(Alignment.CenterVertically))
                    OutlinedButton(onClick = { actions.share(listOf(GalleryItem(done, "image/jpeg", false))) }) { Text("공유") }
                }
                Button(
                    enabled = picture != null && done == null && !saving,
                    onClick = {
                        val p = picture ?: return@Button
                        val shown = right
                        saving = true
                        scope.launch {
                            val uri = withContext(Dispatchers.IO) { runCatching { PhotoFiles.saveCopy(context, open.uri, p) }.getOrNull() }
                            saving = false
                            saved = uri
                            if (uri == null) actions.toast("저장하지 못했어요. 저장 공간을 확인해 주세요") else onSaved(shown)
                        }
                    },
                ) { Text(if (saving) "저장하는 중…" else "새 사진으로 저장") }
            }
        }
    }
}
