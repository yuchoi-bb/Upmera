package com.upmera.camera.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.RecognitionException
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.SmileFace
import com.upmera.camera.gallery.SmileLibrary
import com.upmera.camera.gallery.SmileLibraryMath
import com.upmera.camera.gallery.SmileSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** Asks whose face it is, once: afterwards the library knows it. */
@Composable
internal fun WhoDialog(library: SmileLibrary, onDismiss: () -> Unit, onPicked: (String) -> Unit) {
    var naming by remember { mutableStateOf(library.people.isEmpty()) }
    if (naming) {
        NameDialog("이 얼굴은 누구인가요?", "", { library.problem(it) }, onDismiss) { name -> library.addPerson(name)?.let { onPicked(it.id) } }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("이 얼굴은 누구인가요?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("한 번만 알려주면 다음부터는 알아봐요.", color = Faint, fontSize = 13.sp)
                library.people.forEach { p ->
                    TextButton(onClick = { onPicked(p.id) }, modifier = Modifier.fillMaxWidth()) { Text(p.name, fontSize = 17.sp) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { naming = true }, enabled = library.people.size < SmileLibraryMath.MAX_PEOPLE) { Text("새 이름") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

/** "Which face shall I look for?": shows [uri] and waits for a tap on a face. */
@Composable
internal fun FaceQuestion(uri: Uri, makeSearch: (Context) -> SmileSearch, onClose: () -> Unit, onPicked: (FloatArray) -> Unit) {
    val context = LocalContext.current
    var photo by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var faces by remember(uri) { mutableStateOf<List<SmileFace>>(emptyList()) }
    var message by remember(uri) { mutableStateOf("얼굴을 찾는 중…") }
    LaunchedEffect(uri) {
        try {
            val p = withContext(Dispatchers.IO) { PhotoFiles.load(context, uri, maxSide = 1600) }
            photo = p
            faces = withContext(Dispatchers.Default) { makeSearch(context).use { it.faces(p) } }
            message = if (faces.any { it.print != null }) "찾을 사람의 얼굴을 누르세요. 웃지 않은 얼굴이어도 괜찮아요"
            else "알아볼 수 있는 얼굴이 없어요. 얼굴이 크게 나온 다른 사진을 골라 주세요"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = (e as? RecognitionException)?.message ?: "사진을 열지 못했어요"
        }
    }
    ExtraScreen("어떤 얼굴을 기준으로 찾을까요?", onBack = onClose) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
            photo?.let { p -> FacePicker(p, faces, emptySet()) { i -> faces[i].print?.let(onPicked) } }
        }
        Text(message, color = Faint, fontSize = 15.sp, modifier = Modifier.padding(16.dp))
    }
}

/** How many smiles the first try looks for, to see whether it finds the right person. */
internal const val FIRST_TRY = 4

/** Goes through all photos, newest first, and puts the smiles of one person into the library. */
@Composable
internal fun GatherScreen(library: SmileLibrary, personId: String, photos: List<GalleryItem>, makeSearch: (Context) -> SmileSearch, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val person = library.person(personId) ?: return onClose()
    val before = remember { person.smiles.map { it.id }.toSet() }
    var wrong by remember { mutableStateOf(emptySet<String>()) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var message by remember { mutableStateOf("") }
    var left by remember { mutableStateOf(true) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun start(want: Int) {
        progress = 0 to photos.size
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    makeSearch(context).use { s -> library.gather(personId, photos, want, s) { done, total -> ensureActive(); progress = done to total } }
                }
                left = result.left
                message = when {
                    result.full -> "이 사람의 미소가 가득 찼어요"
                    !result.left && result.added == 0 -> "모든 사진을 봤어요. 더 찾은 웃는 얼굴이 없어요"
                    !result.left -> "모든 사진을 봤어요. 웃는 얼굴 ${result.added}장을 넣었어요"
                    else -> "${result.added}장을 찾아 넣었어요. 모두 ${subject(person.name)} 맞나요? 아닌 얼굴을 눌러서 삭제해 주세요"
                }
            } catch (e: CancellationException) {
                message = "멈췄어요. 찾은 사진은 넣었고, 다음에는 이어서 찾아요"
                throw e
            } catch (e: Exception) {
                message = (e as? RecognitionException)?.message ?: "계속하지 못했어요. 저장 공간을 확인해 주세요"
            } finally {
                progress = null
            }
        }
    }
    LaunchedEffect(Unit) { start(FIRST_TRY) }
    val view = LocalView.current
    if (progress != null) {
        HoldUpdates()
        DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    }

    ExtraScreen("${person.name}의 웃는 얼굴 찾기", onBack = { if (progress != null) job?.cancel() else onClose() }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val found = person.smiles.filter { it.id !in before }
            val at = progress
            if (at != null) {
                val n = NumberFormat.getInstance()
                Text("사진 ${n.format(at.first)} / ${n.format(at.second)}장 확인 · 웃는 얼굴 ${found.size}장", color = Color.White, fontSize = 15.sp)
                LinearProgressIndicator(progress = { at.first / at.second.coerceAtLeast(1).toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("최근 사진부터 봐요. 이 화면을 켜 두세요", color = Faint, fontSize = 13.sp)
            } else Text(message, color = Color.White, fontSize = 15.sp)
            LazyVerticalGrid(
                GridCells.Fixed(if (found.size <= 4) 2 else 3), Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(found, key = { it.id }) { s ->
                    val off = s.id in wrong
                    SmileImage(
                        library, s,
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                            .then(if (off) Modifier.border(5.dp, Color(0xFFFF5252), RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { wrong = if (off) wrong - s.id else wrong + s.id },
                    )
                }
            }
            val out = found.filter { it.id in wrong }
            when {
                at != null -> OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("멈추기") }
                out.isNotEmpty() -> Button(
                    onClick = {
                        // Older smiles aren't shown here; they can be checked in the person's own screen.
                        val more = library.notThem(personId, out).filter { it.id !in before }
                        wrong = more.map { it.id }.toSet()
                        message = notThemText(out.size, more.size)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("${subject(person.name)} 아님 · ${out.size}장 삭제") }
                else -> {
                    if (left) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { start(20) }, modifier = Modifier.weight(1f)) { Text("20장 더 찾기") }
                        OutlinedButton(onClick = { start(Int.MAX_VALUE) }, modifier = Modifier.weight(1f)) { Text("모두 찾기") }
                    }
                    TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("완료") }
                }
            }
        }
    }
}
