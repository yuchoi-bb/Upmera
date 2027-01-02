package com.upmera.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.edit.RecognitionException
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.SavedSmile
import com.upmera.camera.gallery.SmileLibrary
import com.upmera.camera.gallery.SmileLibraryMath
import com.upmera.camera.gallery.SmilePerson
import com.upmera.camera.gallery.SmileSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** People and their smiles: up to ten, added to at any time. */
@Composable
internal fun SmileLibraryScreen(photos: List<GalleryItem>, onClose: () -> Unit, makeSearch: (android.content.Context) -> SmileSearch = { SmileSearch(it) }) {
    val library = SmileLibrary.get(LocalContext.current)
    var open by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    /** The automatic search: a photo, the face in it, whose it is, then all photos. */
    var example by remember { mutableStateOf<Uri?>(null) }
    var face by remember { mutableStateOf<FloatArray?>(null) }
    var gathering by remember { mutableStateOf<String?>(null) }
    val exampleFor = remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { example = it }
    fun gather(id: String?) {
        if (id != null && library.person(id)?.prints?.isNotEmpty() == true) { gathering = id; return }
        exampleFor.value = id
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    ExtraScreen("미소 모음", onBack = onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "사람마다 웃는 얼굴을 모아 두면, 사진을 볼 때 얼굴 각도와 밝기가 가장 비슷한 미소를 찾아 나란히 보여줘요. 이 앱 안에만 저장돼요.",
                color = Faint, fontSize = 14.sp,
            )
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(library.people, key = { it.id }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f))
                            .clickable { open = p.id }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // The one used most stands for the person.
                        val cover = p.smiles.maxByOrNull { it.used }
                        if (cover != null) SmileImage(library, cover, Modifier.size(56.dp).clip(CircleShape))
                        else Box(Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                            Text(p.name.take(1), color = Color.White, fontSize = 20.sp)
                        }
                        Column {
                            Text(p.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (p.smiles.isEmpty()) "웃는 사진을 넣어 주세요" else "미소 ${p.smiles.size}장", color = Faint, fontSize = 13.sp)
                        }
                    }
                }
            }
            OutlinedButton(onClick = { gather(null) }, modifier = Modifier.fillMaxWidth()) { Text("웃는 얼굴 찾기 테스트 (전체 사진에서 ${FIRST_TRY}장)") }
            val full = library.people.size >= SmileLibraryMath.MAX_PEOPLE
            Button(onClick = { naming = true }, enabled = !full, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text(if (full) "10명이 모두 찼어요" else "사람 추가 (${library.people.size}/${SmileLibraryMath.MAX_PEOPLE})")
            }
        }
    }
    if (naming) NameDialog("누구의 미소를 모을까요?", "", { library.problem(it) }, onDismiss = { naming = false }) { name ->
        naming = false
        open = library.addPerson(name)?.id
    }
    open?.let { id ->
        val person = library.person(id)
        if (person == null) open = null else PersonScreen(library, person, makeSearch, onGather = { gather(id) }, onClose = { open = null })
    }
    example?.let { uri ->
        FaceQuestion(uri, makeSearch, onClose = { example = null }) { print ->
            val id = exampleFor.value ?: SmileLibraryMath.who(print, library.people)?.id
            if (id == null) face = print else { library.know(id, print); example = null; gathering = id }
        }
    }
    face?.let { print ->
        WhoDialog(library, onDismiss = { face = null }) { id ->
            library.know(id, print)
            face = null
            example = null
            gathering = id
        }
    }
    gathering?.let { id -> GatherScreen(library, id, photos, makeSearch, onClose = { gathering = null; open = id }) }
}

@Composable
internal fun NameDialog(title: String, start: String, problem: (String) -> String?, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val wrong = problem(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it.take(20) }, singleLine = true, label = { Text("이름") },
                placeholder = { Text("예: 나, 엄마, 아빠") },
                supportingText = { if (name.isNotEmpty() && wrong != null) Text(wrong) },
            )
        },
        confirmButton = { TextButton(enabled = wrong == null, onClick = { onDone(name) }) { Text("확인") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

private enum class SmileOrder(val label: String) { USED("많이 쓴 순"), NEW("최근 넣은 순"), DOUBT("다른 사람 같은 순") }

@Composable
private fun PersonScreen(library: SmileLibrary, person: SmilePerson, makeSearch: (android.content.Context) -> SmileSearch, onGather: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var order by remember { mutableStateOf(SmileOrder.USED) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }

    fun add(photos: List<Uri>) {
        if (photos.isEmpty()) return
        message = null
        progress = 0f
        job = scope.launch {
            try {
                message = withContext(Dispatchers.Default) {
                    makeSearch(context).use { s -> library.add(person.id, photos, s) { ensureActive(); progress = it } }
                }.text()
            } catch (e: CancellationException) {
                message = "멈췄어요. 그때까지 넣은 사진은 남아 있어요"
                throw e
            } catch (e: Exception) {
                message = (e as? RecognitionException)?.message ?: "넣지 못했어요. 저장 공간을 확인해 주세요"
            } finally {
                progress = null
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { add(it) }
    val smiles = when (order) {
        SmileOrder.USED -> person.smiles.reversed().sortedByDescending { it.used }
        SmileOrder.NEW -> person.smiles.reversed()
        SmileOrder.DOUBT -> remember(person) { SmileLibraryMath.doubtful(person) }
    }

    ExtraScreen(person.name, onBack = { if (progress != null) job?.cancel() else onClose() }) {
        if (progress != null) HoldUpdates()
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                message ?: if (person.smiles.isEmpty()) {
                    "${person.name}의 웃는 얼굴을 전체 사진에서 자동으로 찾거나, 웃는 사진을 직접 고르세요. 직접 고를 때는 처음에 혼자 나온 사진이 꼭 있어야 해요."
                } else "미소 ${person.smiles.size}장 · ${subject(person.name)} 아닌 얼굴이 있으면 눌러서 고르세요",
                color = Faint, fontSize = 14.sp,
            )
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmileOrder.entries.forEach { o -> FilterChip(selected = order == o, onClick = { order = o }, label = { Text(o.label) }) }
            }
            LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(smiles, key = { it.id }) { s ->
                    val on = s.id in chosen
                    Column(Modifier.clickable(enabled = progress == null) { chosen = if (on) chosen - s.id else chosen + s.id }) {
                        SmileImage(
                            library, s,
                            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                                .then(if (on) Modifier.border(4.dp, Color(0xFFFF5252), RoundedCornerShape(10.dp)) else Modifier),
                        )
                        Text(if (s.used > 0) "${s.used}번 사용" else "아직 안 씀", color = if (s.used > 0) Accent else Faint, fontSize = 12.sp)
                    }
                }
            }
            val marked = person.smiles.filter { it.id in chosen }
            when {
                progress != null -> OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("멈추기") }
                marked.isNotEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(
                        onClick = {
                            val more = library.notThem(person.id, marked)
                            chosen = more.map { it.id }.toSet()
                            message = notThemText(marked.size, more.size)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("${subject(person.name)} 아님 · ${marked.size}장 삭제") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { chosen = emptySet() }, modifier = Modifier.weight(1f)) { Text("선택 해제") }
                        OutlinedButton(onClick = { library.remove(person.id, marked); chosen = emptySet(); message = "${marked.size}장을 모음에서 지웠어요. 원래 사진은 그대로예요" }, modifier = Modifier.weight(1f)) {
                            Text("맞지만 지우기")
                        }
                    }
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onGather, modifier = Modifier.weight(1f)) { Text("자동으로 찾기") }
                    OutlinedButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.weight(1f),
                    ) { Text("직접 넣기") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { renaming = true }, enabled = progress == null) { Text("이름 바꾸기") }
                TextButton(onClick = { removing = true }, enabled = progress == null) { Text("이 사람 지우기", color = Color(0xFFFF8A80)) }
            }
        }
    }
    BackHandler(enabled = chosen.isNotEmpty()) { chosen = emptySet() }
    if (renaming) NameDialog("이름 바꾸기", person.name, { library.problem(it, except = person.id) }, onDismiss = { renaming = false }) {
        renaming = false
        library.rename(person.id, it)
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("${person.name}을(를) 지울까요?") },
        text = { Text("모아 둔 미소 ${person.smiles.size}장과 사용 횟수가 지워지고 되돌릴 수 없어요. 갤러리의 원래 사진은 그대로예요.") },
        confirmButton = { TextButton(onClick = { removing = false; library.removePerson(person.id) }) { Text("지우기") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("취소") } },
    )
}

/** "유리가", "아들이": the particle depends on whether the last syllable ends in a consonant. */
internal fun subject(name: String): String {
    if (name == "나") return "내가"
    val last = name.last()
    return name + if (last in '가'..'힣' && (last - '가') % 28 != 0) "이" else if (last in '가'..'힣') "가" else "이(가)"
}

/** After removing [removed] wrong faces; [more] alike ones are chosen already. */
internal fun notThemText(removed: Int, more: Int): String = "${removed}장을 지웠고, 이 얼굴은 다시 넣지 않아요. 원래 사진은 그대로예요" +
    if (more > 0) ". 비슷한 얼굴 ${more}장도 골라 뒀으니 확인해 주세요" else ""

@Composable
internal fun SmileImage(library: SmileLibrary, smile: SavedSmile, modifier: Modifier) {
    val context = LocalContext.current
    val image by produceState<Bitmap?>(null, smile.id) {
        value = withContext(Dispatchers.IO) { runCatching { PhotoFiles.load(context, library.uri(smile), maxSide = 360) }.getOrNull() }
    }
    Box(modifier.background(Color(0xFF1C1F26))) {
        image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
