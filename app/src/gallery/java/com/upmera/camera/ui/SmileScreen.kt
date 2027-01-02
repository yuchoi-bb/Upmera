package com.upmera.camera.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.edit.RecognitionException
import com.upmera.camera.gallery.Album
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.MediaLibrary
import com.upmera.camera.gallery.SmileFace
import com.upmera.camera.gallery.SmileHit
import com.upmera.camera.gallery.SmileLibrary
import com.upmera.camera.gallery.SmileLibraryMath
import com.upmera.camera.gallery.SmileMath
import com.upmera.camera.gallery.SmileScope
import com.upmera.camera.gallery.SmileSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Tap faces in a photo and see where the same people smile best in photos taken around it. */
@Composable
internal fun SmileScreen(
    open: GalleryItem,
    all: List<GalleryItem>,
    albums: List<Album>,
    library: MediaLibrary,
    actions: GalleryActions,
    onChanged: () -> Unit,
    onClose: () -> Unit,
    makeSearch: (android.content.Context) -> SmileSearch = { SmileSearch(it) },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val search = remember { makeSearch(context) }
    /** One thing at a time, so closing never happens while the network still runs. */
    val busy = remember { Mutex() }
    DisposableEffect(Unit) {
        onDispose { kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { busy.withLock { search.close() } } }
    }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var faces by remember { mutableStateOf<List<SmileFace>?>(null) }
    var chosen by remember { mutableStateOf(emptySet<Int>()) }
    var range by remember { mutableStateOf(SmileScope.AROUND) }
    var hits by remember { mutableStateOf<List<SmileHit>?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var viewing by remember { mutableStateOf<Uri?>(null) }
    var comparing by remember { mutableStateOf(false) }
    /** Choices from the smile library for the one chosen person, best first. */
    var kept by remember { mutableStateOf<List<SmileChoice>?>(null) }
    val smiles = SmileLibrary.get(context)
    /** Waiting for the user to say whose face it is. */
    var asking by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var gathering by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        message = null
        try {
            busy.withLock {
                val p = withContext(Dispatchers.IO) { search.load(open) }
                photo = p
                faces = withContext(Dispatchers.Default + NonCancellable) { search.faces(open, p) }
            }
            val known = faces!!.indices.filter { faces!![it].print != null }
            if (known.size == 1) chosen = known.toSet()
            if (known.isEmpty()) message = "이 사진에서 알아볼 수 있는 얼굴을 찾지 못했어요. 얼굴이 더 크게 나온 사진에서 해 보세요"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message = (e as? RecognitionException)?.message ?: "사진을 열지 못했어요"
        }
    }

    fun stop() { job?.cancel(); job = null; progress = null }
    fun start() {
        stop()
        val wanted = chosen.sorted().mapNotNull { faces?.getOrNull(it)?.print }
        val list = SmileMath.candidates(open, all, range)
        hits = emptyList()
        message = null
        job = scope.launch {
            var unreadable = 0
            try {
                list.forEachIndexed { i, item ->
                    progress = i to list.size
                    val hit = busy.withLock {
                        withContext(Dispatchers.Default + NonCancellable) { runCatching { search.look(item, wanted) } }
                    }
                    hit.onFailure { if ((it as? RecognitionException)?.moduleMissing == true) throw it else unreadable++ }
                    hit.getOrNull()?.let { h -> hits = (hits.orEmpty() + h).sortedByDescending { it.score } }
                }
                val best = hits.orEmpty()
                message = when {
                    list.size == 1 -> "앞뒤로 찍은 다른 사진이 없어요" + if (range == SmileScope.AROUND) ". '그날 하루'로 찾아보세요" else ""
                    best.none { it.smile >= SmileMath.SMILING } -> "${list.size}장을 봤지만 웃은 사진이 없어요. 표정이 밝은 순서로 보여드려요"
                    best[0].item.uri == open.uri -> "${list.size}장 중에서 지금 사진이 가장 잘 웃었어요"
                    else -> "${list.size}장을 봤어요. 잘 웃은 순서예요"
                } + if (unreadable > 0) " (${unreadable}장은 열지 못했어요)" else ""
            } catch (e: RecognitionException) {
                message = e.message
            }
            progress = null
        }
    }

    /** Runs [then] with the chosen person; asks who it is when the face is new. */
    fun withPerson(then: (String) -> Unit) {
        val print = faces?.getOrNull(chosen.single())?.print ?: return
        val who = SmileLibraryMath.who(print, smiles.people)
        if (who != null) then(who.id) else asking = { id -> smiles.know(id, print); then(id) }
    }

    fun fromLibrary(id: String) {
        val view = faces?.getOrNull(chosen.single())?.view ?: return
        val who = smiles.person(id) ?: return
        if (who.smiles.isEmpty()) {
            message = "'${who.name}'에 모은 미소가 아직 없어요. '전체 사진에서 모으기'를 눌러 보세요"
            return
        }
        kept = SmileLibraryMath.ranked(view, who.smiles).take(30).map { s ->
            SmileChoice(smiles.uri(s), listOf(s.face), s.id, SmileLibraryMath.fit(view, s)) { m -> SmileImage(smiles, s, m) }
        }
    }

    fun keep(id: String, photos: List<Uri>) {
        progress = 0 to photos.size
        job = scope.launch {
            message = try {
                val result = busy.withLock {
                    withContext(Dispatchers.Default + NonCancellable) { smiles.add(id, photos, search) { progress = (it * photos.size).toInt() to photos.size } }
                }
                "'${smiles.person(id)?.name}': ${result.text()}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                (e as? RecognitionException)?.message ?: "넣지 못했어요. 저장 공간을 확인해 주세요"
            }
            progress = null
        }
    }

    ExtraScreen("웃는 얼굴 찾기", onBack = onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val known = faces.orEmpty().count { it.print != null }
            val shown = photo
            val results = hits
            val size = if (results == null) Modifier.weight(1f) else Modifier.height(200.dp)
            Box(size.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (shown == null) ThumbnailImage(open, Modifier.fillMaxSize(), ContentScale.Fit)
                else FacePicker(shown, faces.orEmpty(), chosen) { i ->
                    stop()
                    hits = null
                    message = null
                    chosen = if (i in chosen) chosen - i else chosen + i
                }
            }
            Text(
                message ?: when {
                    faces == null -> "얼굴을 찾는 중…"
                    chosen.isEmpty() -> "찾을 사람의 얼굴을 누르세요. 여러 명을 누르면 모두 잘 웃은 사진을 찾아요"
                    results == null && known > 1 -> "${chosen.size}명을 골랐어요. 더 누르거나 바로 찾으세요"
                    results == null -> "같은 사람이 웃은 다른 사진을 찾아요"
                    else -> "찾는 중…"
                },
                color = Faint, fontSize = 14.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                SmileScope.entries.forEach { r ->
                    FilterChip(selected = range == r, onClick = { if (range != r) { range = r; if (hits != null) start() } }, label = { Text(r.label) })
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    when {
                        progress != null -> OutlinedButton(onClick = { stop(); message = "멈췄어요. 지금까지 본 사진의 결과예요" }) { Text("멈추기") }
                        faces == null && message != null -> Button(onClick = { attempt++ }) { Text("다시 시도") }
                        else -> Button(onClick = ::start, enabled = chosen.isNotEmpty()) { Text("찾기") }
                    }
                }
            }
            progress?.let { (done, total) ->
                LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("${done + 1} / $total", color = Faint, fontSize = 12.sp)
            }
            val there = results.orEmpty().filter { h -> all.any { it.uri == h.item.uri } }
            if (progress == null && chosen.isNotEmpty()) {
                val happy = there.filter { it.smile >= SmileMath.SMILING }.map { it.item.uri }
                val buttons = buildList<Pair<String, () -> Unit>> {
                    if (there.any { it.item.uri != open.uri }) add("나란히 보기" to { comparing = true })
                    if (chosen.size == 1) {
                        if (happy.isNotEmpty()) add("웃음 ${happy.size}장 모으기" to { withPerson { id -> keep(id, happy) } })
                        add("미소 모음과 비교" to { withPerson(::fromLibrary) })
                        add("전체 사진에서 모으기" to { withPerson { gathering = it } })
                    }
                }
                buttons.chunked(2).forEach { two ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        two.forEach { (label, run) ->
                            OutlinedButton(onClick = run, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text(label, fontSize = 14.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (results != null) {
                Results(there, open) { viewing = it }
            }
        }
    }
    asking?.let { then -> WhoDialog(smiles, onDismiss = { asking = null }) { asking = null; then(it) } }
    gathering?.let { id -> GatherScreen(smiles, id, all, makeSearch, onClose = { gathering = null }) }
    kept?.let { choices ->
        val place = faces?.getOrNull(chosen.firstOrNull() ?: -1)?.place
        if (place == null) kept = null else SideBySideScreen(
            open, listOf(place), choices, actions,
            onSaved = { smiles.countUse(it.name); onChanged() }, onClose = { kept = null },
        )
    }
    if (comparing) {
        val others = hits.orEmpty().filter { h -> h.item.uri != open.uri && all.any { it.uri == h.item.uri } }
        val people = chosen.sorted().mapNotNull { faces?.getOrNull(it)?.place }
        if (others.isEmpty() || people.isEmpty()) comparing = false
        else SideBySideScreen(open, people, others.map { it.choice() }, actions, onSaved = { onChanged() }, onClose = { comparing = false })
    }
    viewing?.let { uri ->
        // Newest state of each photo, e.g. after marking a favorite; removed ones disappear.
        val items = hits.orEmpty().mapNotNull { h -> all.firstOrNull { it.uri == h.item.uri } }
        if (items.isEmpty()) viewing = null else PhotoViewer(
            items = items, start = uri, inTrash = false, albums = albums, library = library, actions = actions,
            onChanged = onChanged, onClose = { viewing = null }, all = null,
        )
    }
}

/** The photo with a frame around each face that can be picked. */
@Composable
internal fun FacePicker(photo: Bitmap, faces: List<SmileFace>, chosen: Set<Int>, onPick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val s = min(maxWidth.value / photo.width, maxHeight.value / photo.height)
        Box(Modifier.size((photo.width * s).dp, (photo.height * s).dp)) {
            Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            faces.forEachIndexed { i, f ->
                if (f.print == null) return@forEachIndexed
                val on = i in chosen
                // Faces far away get a frame around them that is still big enough to see and touch.
                val w = max(f.box.width() * s, 30f)
                val h = max(f.box.height() * s, 30f)
                Box(
                    Modifier
                        .offset((f.box.exactCenterX() * s - w / 2).dp, (f.box.exactCenterY() * s - h / 2).dp)
                        .size(w.dp, h.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(if (on) 3.dp else 2.dp, if (on) Accent else Color.White, RoundedCornerShape(6.dp))
                        .clickable { onPick(i) }
                        .semantics { contentDescription = "얼굴 ${i + 1}"; selected = on },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.Results(hits: List<SmileHit>, open: GalleryItem, onOpen: (Uri) -> Unit) {
    LazyVerticalGrid(
        GridCells.Fixed(3), Modifier.weight(1f).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(hits, key = { _, h -> h.item.uri.toString() }) { i, h ->
            val best = i == 0 && h.smile >= SmileMath.SMILING
            Column(Modifier.clickable { onOpen(h.item.uri) }) {
                Image(
                    h.crop.asImageBitmap(), contentDescription = "${i + 1}번째 ${h.item.name}", contentScale = ContentScale.Fit, // nobody cut off
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1C1F26))
                        .then(if (best) Modifier.border(3.dp, Accent, RoundedCornerShape(10.dp)) else Modifier),
                )
                Text(
                    SmileMath.label(h.smile) + if (h.eyesClosed) " · 눈 안 보임" else "",
                    color = if (best) Accent else Color.White, fontSize = 12.sp, maxLines = 1,
                )
                if (h.item.uri == open.uri) Text("지금 사진", color = Faint, fontSize = 11.sp)
            }
        }
    }
}
