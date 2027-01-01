package com.upmera.camera.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.gallery.CleanupNotice
import com.upmera.camera.gallery.CleanupPlan
import com.upmera.camera.gallery.CleanupScan
import com.upmera.camera.gallery.CleanupStore
import com.upmera.camera.gallery.DayCleanup
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.GalleryText
import com.upmera.camera.gallery.OrientationFinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Similar photos, day by day: starts the background search and lists the days to clean up. */
@Composable
internal fun CleanupScreen(items: List<GalleryItem>, actions: GalleryActions, onClose: () -> Unit) {
    val context = LocalContext.current
    val store by produceState<CleanupStore?>(null) { value = withContext(Dispatchers.IO) { CleanupStore.get(context) } }
    store?.let { CleanupContent(it, items, actions, onClose) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupContent(store: CleanupStore, items: List<GalleryItem>, actions: GalleryActions, onClose: () -> Unit) {
    val onTrash = { list: List<GalleryItem> -> actions.trash(list, true, cleaned = true) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { GalleryPrefs(context) }
    val records by store.records.collectAsState()
    val state by remember { CleanupScan.state(context) }.collectAsState(CleanupScan.State.OFF)
    val scanning by CleanupScan.current.collectAsState()
    val waitingForModule by CleanupScan.waitingForModule.collectAsState()
    var charging by remember { mutableStateOf(prefs.cleanupCharging) }
    var openDay by remember { mutableStateOf<LocalDate?>(null) }
    var showBlurry by remember { mutableStateOf(false) }
    var showTurned by remember { mutableStateOf(false) }
    var pickDay by remember { mutableStateOf(false) }
    var single by remember { mutableStateOf<LocalDate?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val byDay = remember(items) { items.filter { !it.video }.groupBy { it.day } }
    val present = remember(items) { items.associateBy { it.uri.toString() } }
    val today = LocalDate.now()
    val pending = remember(byDay, records) { CleanupPlan.pending(CleanupPlan.newestIds(byDay), records, today).size }
    val total = byDay.keys.count { it < today }
    val ranked = remember(records, present) { CleanupPlan.ranked(records.values, present) }

    val blurry = remember(records, present) { CleanupPlan.blurry(records.values, present) }
    val turned = remember(records, present) { CleanupPlan.turned(records.values, present) }
    // The answer doesn't matter for the search, only for the message at the end.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    if (showBlurry) {
        BlurryScreen(blurry, onTrash, onKeep = { store.keepBlurry(it) }, onUnkeep = { store.unkeepBlurry(it) }, onClose = { showBlurry = false })
        return
    }
    if (showTurned) {
        TurnedScreen(
            turned,
            onFix = { list -> val by = list.toMap(); actions.rotate(list.map { it.first }) { by.getValue(it) } },
            onKeep = { list -> store.forgetTurned(list.map { it.uri.toString() }.toSet()) },
            onClose = { showTurned = false },
        )
        return
    }
    openDay?.let { day ->
        val record = records[day]
        if (record != null) {
            DayScreen(
                CleanupPlan.cleanup(record, present), onTrash,
                onKeepAll = { store.markDone(day); openDay = null },
                onClose = { openDay = null },
            )
            return
        }
    }

    ExtraScreen("사진 정리", onClose) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Color(0xFF1C1F26), RoundedCornerShape(14.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val on = state != CleanupScan.State.OFF
                    Text(
                        when {
                            on && waitingForModule -> "인식에 필요한 파일을 받는 중이에요. 인터넷이 되면 이어서 해요"
                            state == CleanupScan.State.RUNNING -> "조사 중" + (scanning?.let { " · ${GalleryText.day(it)}" } ?: "")
                            state == CleanupScan.State.WAITING -> if (charging) "충전을 시작하면 이어서 해요" else "곧 이어서 해요 (배터리가 부족하면 기다려요)"
                            pending == 0 -> "조사를 마쳤어요 ✓"
                            records.isEmpty() -> "아직 조사하지 않았어요"
                            else -> "조사하지 않은 날이 ${pending}일 있어요"
                        },
                        color = Color.White, fontWeight = FontWeight.SemiBold,
                    )
                    if (total > 0) {
                        LinearProgressIndicator(progress = { (total - pending).toFloat() / total }, modifier = Modifier.fillMaxWidth())
                        Text("${total}일 중 ${total - pending}일 조사함", color = Faint, fontSize = 13.sp)
                    }
                    Text(
                        if (pending == 0) "한 번 본 날은 다시 보지 않아요. 새로 찍은 날은 여기서 시작을 눌러야 조사해요."
                        else "어제부터 하루씩 과거로 가며, 비슷한 사진, 흐린 사진, 돌아간 사진을 찾아요. 앱을 닫아도 계속하고, 다 끝나면 알림을 보내고 멈춰요.",
                        color = Faint, fontSize = 13.sp,
                    )
                    if (pending > 0) Toggle("충전 중에만 조사하기", charging, true) {
                        charging = it
                        prefs.cleanupCharging = it
                        if (on) CleanupScan.start(context, it)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (on) OutlinedButton(onClick = { CleanupScan.stop(context) }) { Text("멈추기") }
                        else if (pending > 0) Button(onClick = {
                            if (CleanupNotice.needsPermission(context)) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                            CleanupScan.start(context, charging)
                        }) {
                            Text(if (records.isEmpty()) "조사 시작" else "이어서 조사")
                        }
                        OutlinedButton(onClick = { pickDay = true }, enabled = single == null) { Text("날짜 골라 조사") }
                    }
                    single?.let { Working("${GalleryText.day(it)} 조사 중…") { job?.cancel() } }
                    message?.let { Text(it, color = Accent, fontSize = 13.sp) }
                }
            }
            if (turned.isNotEmpty()) item {
                Finding(turned[0].first, "돌아간 사진", "옆으로 눕거나 뒤집힌 사진", turned.size, turn = turned[0].second) { showTurned = true }
            }
            if (blurry.isNotEmpty()) item {
                Finding(blurry[0], "흐린 사진", "흔들렸거나 초점이 안 맞은 사진", blurry.size) { showBlurry = true }
            }
            item {
                Text(
                    if (ranked.isEmpty()) (if (records.isEmpty()) "" else "정리할 비슷한 사진이 없어요 👍")
                    else "먼저 정리하면 좋은 날 · 모두 ${ranked.sumOf { it.spare.size }}장 (${GalleryText.size(ranked.sumOf { d -> d.spare.sumOf { it.bytes } })})",
                    color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
                )
            }
            items(ranked, key = { it.day.toString() }) { d ->
                Row(
                    Modifier.fillMaxWidth().clickable { openDay = d.day }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThumbnailImage(d.groups[0].items[0], Modifier.size(60.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(GalleryText.day(d.day), color = Color.White)
                        Text("비슷한 사진 ${d.groups.size}묶음 · ${GalleryText.size(d.spare.sumOf { it.bytes })}", color = Faint, fontSize = 13.sp)
                    }
                    Text("${d.spare.size}장", color = Accent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (pickDay) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDay = false },
            confirmButton = {
                TextButton(onClick = {
                    pickDay = false
                    val day = picker.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: return@TextButton
                    val photos = byDay[day]
                    if (photos == null) { message = "${GalleryText.day(day)}에는 사진이 없어요"; return@TextButton }
                    single = day
                    message = null
                    job = scope.launch {
                        try {
                            val r = withContext(Dispatchers.Default) { OrientationFinder.open(context).use { finder -> CleanupScan.scan(context, store, day, photos, finder::fix) { ensureActive() } } }
                            if (r.groups.isEmpty()) message = "${GalleryText.day(day)}에는 비슷한 사진이 없어요" else openDay = day
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = problem(e)
                        } finally {
                            single = null
                        }
                    }
                }) { Text("조사") }
            },
            dismissButton = { TextButton(onClick = { pickDay = false }) { Text("취소") } },
        ) { DatePicker(picker) }
    }
}

/** A line for one kind of single photos that were found. [turn]: shows the example upright. */
@Composable
private fun Finding(example: GalleryItem, title: String, body: String, count: Int, turn: Int = 0, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .background(Color(0xFF1C1F26), RoundedCornerShape(14.dp)).clickable(onClick = onOpen).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThumbnailImage(example, Modifier.size(52.dp).rotate(turn.toFloat()))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(body, color = Faint, fontSize = 13.sp)
        }
        Text("${count}장", color = Accent, fontWeight = FontWeight.Bold)
    }
}

/** Photos that are not upright, shown as they will look; tapping one leaves it out. */
@Composable
private fun TurnedScreen(items: List<Pair<GalleryItem, Int>>, onFix: (List<Pair<GalleryItem, Int>>) -> Unit, onKeep: (List<GalleryItem>) -> Unit, onClose: () -> Unit) {
    var skipped by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    val chosen = items.filter { it.first.uri !in skipped }
    ExtraScreen("돌아간 사진", onClose) {
        if (items.isEmpty()) {
            Text("돌아간 사진이 없어요 👍", color = Color.White, modifier = Modifier.padding(24.dp))
            return@ExtraScreen
        }
        Text(
            "큰 사진이 바로 세운 모습, 왼쪽 위 작은 사진이 지금 모습이에요. 이상한 사진은 눌러서 빼세요.",
            color = Faint, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        LazyVerticalGrid(
            GridCells.Fixed(2), Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(items, key = { it.first.uri.toString() }) { (item, turn) ->
                val on = item.uri !in skipped
                Box(Modifier.aspectRatio(1f).clickable { skipped = if (on) skipped + item.uri else skipped - item.uri }) {
                    ThumbnailImage(item, Modifier.fillMaxSize().rotate(turn.toFloat()))
                    ThumbnailImage(item, Modifier.padding(6.dp).size(44.dp).border(1.dp, Color.White))
                    if (!on) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
                    Icon(
                        Icons.Filled.CheckCircle, contentDescription = if (on) "세울 사진" else "그대로 둘 사진",
                        tint = if (on) Accent else Color.White.copy(alpha = 0.5f), modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val left = items.filter { it.first.uri in skipped }.map { it.first }
            OutlinedButton(onClick = { onKeep(left); skipped = emptySet() }, enabled = left.isNotEmpty()) { Text("${left.size}장 그대로 두기") }
            Button(onClick = { onFix(chosen) }, enabled = chosen.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("${chosen.size}장 바로 세우기") }
        }
    }
}

/** The groups of one day; the best photo of each is marked, the others are ticked for the trash. */
@Composable
private fun DayScreen(day: DayCleanup, onTrash: (List<GalleryItem>) -> Unit, onKeepAll: () -> Unit, onClose: () -> Unit) {
    var keep by remember(day.day) { mutableStateOf<Set<Uri>>(emptySet()) }
    var drop by remember(day.day) { mutableStateOf<Set<Uri>>(emptySet()) }
    /** Thrown away while looking through them big: not shown there again. */
    var gone by remember(day.day) { mutableStateOf<Set<Uri>>(emptySet()) }
    /** The photo shown big, together with the others of its group. */
    var viewing by remember(day.day) { mutableStateOf<Uri?>(null) }
    val suggested = remember(day) { day.spare.map { it.uri }.toSet() }
    val chosen = day.groups.flatMap { it.items }.filter { (it.uri in suggested && it.uri !in keep) || it.uri in drop }
    val ticked = chosen.map { it.uri }.toSet()
    fun tick(item: GalleryItem, on: Boolean) {
        if (on) { drop = drop + item.uri; keep = keep - item.uri } else { keep = keep + item.uri; drop = drop - item.uri; gone = gone - item.uri }
    }

    ExtraScreen(GalleryText.day(day.day), onClose) {
        if (day.groups.isEmpty()) {
            Text("이 날은 정리가 끝났어요 👍", color = Color.White, modifier = Modifier.padding(24.dp))
            return@ExtraScreen
        }
        Text(
            "노란 테두리가 남기기를 추천하는 사진이에요. 사진을 누르면 크게 보고, 동그라미를 누르면 버릴지 바꿔요. 빨간 체크만 휴지통으로 가요.",
            color = Faint, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(day.groups, key = { it.items[0].uri.toString() }) { g ->
                Text(GalleryText.time(g.items[0].takenAt), color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 6.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    g.items.forEachIndexed { i, item ->
                        val checked = item.uri in ticked
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(132.dp)
                                    .then(if (i == g.best) Modifier.border(3.dp, Accent, RoundedCornerShape(4.dp)).padding(3.dp) else Modifier)
                                    .clickable(onClickLabel = "크게 보기") { gone = gone - item.uri; viewing = item.uri },
                            ) {
                                ThumbnailImage(item, Modifier.fillMaxSize())
                                if (checked) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                                IconButton(onClick = { tick(item, !checked) }, modifier = Modifier.align(Alignment.TopEnd)) {
                                    Icon(
                                        Icons.Filled.CheckCircle, contentDescription = if (checked) "버릴 사진" else "남길 사진",
                                        tint = if (checked) Color(0xFFFF5252) else Color.White.copy(alpha = 0.6f),
                                    )
                                }
                            }
                            Text(if (i == g.best) "추천" else g.notes[i] ?: "", color = if (i == g.best) Accent else Faint, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onKeepAll) { Text("모두 남기기") }
            Button(onClick = { onTrash(chosen) }, enabled = chosen.isNotEmpty(), modifier = Modifier.weight(1f)) {
                Text("${chosen.size}장 휴지통으로 (${GalleryText.size(chosen.sumOf { it.bytes })})")
            }
        }
    }

    viewing?.let { uri ->
        val context = LocalContext.current
        val upTrashes = remember { GalleryPrefs(context).swipeUpTrashes }
        val groupOf = { shown: GalleryItem -> day.groups.first { shown in it.items } }
        SwipeReview(
            day.groups.flatMap { it.items }, gone, uri, upTrashes, keepLabel = "남기기",
            title = { shown ->
                val g = groupOf(shown)
                val i = g.items.indexOf(shown)
                val remark = if (i == g.best) "추천" else g.notes.getOrNull(i)
                (if (day.groups.size > 1) "묶음 ${day.groups.indexOf(g) + 1}/${day.groups.size} · " else "") +
                    "${i + 1} / ${g.items.size}" + (remark?.let { " · $it" } ?: "")
            },
            strip = { groupOf(it).items },
            trashed = { it.uri in ticked },
            decide = { shown, trash ->
                val oldKeep = keep
                val oldDrop = drop
                val oldGone = gone
                tick(shown, trash)
                if (trash) gone = gone + shown.uri;
                { keep = oldKeep; drop = oldDrop; gone = oldGone }
            },
            onClose = { viewing = null },
        )
    }
}

/** Photos with nothing sharp. None is ticked at first: only a look can tell a failed photo from a wanted one. */
@Composable
private fun BlurryScreen(
    items: List<GalleryItem>,
    onTrash: (List<GalleryItem>) -> Unit,
    onKeep: (Set<String>) -> Unit,
    onUnkeep: (GalleryItem) -> Unit,
    onClose: () -> Unit,
) {
    /** Marked as fine while looking through them; only for showing the choice. */
    var fine by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    /** Thrown away while looking through them big: not shown there again. */
    var gone by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var ticked by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var viewing by remember { mutableStateOf<GalleryItem?>(null) }
    val chosen = items.filter { it.uri in ticked }
    fun flip(item: GalleryItem) { gone = gone - item.uri; ticked = if (item.uri in ticked) ticked - item.uri else ticked + item.uri }

    ExtraScreen("흐린 사진", onClose) {
        if (items.isEmpty()) {
            Text("흐린 사진이 없어요 👍", color = Color.White, modifier = Modifier.padding(24.dp))
            return@ExtraScreen
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("사진을 누르면 크게 보고, 동그라미를 누르면 버릴 사진으로 골라요. 꾹 누른 채 밀면 여러 장을 골라요.", color = Faint, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { ticked = if (chosen.size == items.size) emptySet() else items.map { it.uri }.toSet() }) {
                Text(if (chosen.size == items.size) "모두 해제" else "모두 고르기")
            }
        }
        val grid = rememberLazyGridState()
        val uris = items.map { it.uri }
        LazyVerticalGrid(
            GridCells.Fixed(3),
            Modifier.weight(1f).fillMaxWidth().then(dragSelect(grid, uris.map { it.toString() }, uris, ticked) { ticked = it }),
            state = grid,
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(items, key = { it.uri.toString() }) { item ->
                val on = item.uri in ticked
                Box(Modifier.aspectRatio(1f).clickable(onClickLabel = "크게 보기") { gone = gone - item.uri; viewing = item }) {
                    ThumbnailImage(item, Modifier.fillMaxSize())
                    if (on) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
                    IconButton(onClick = { flip(item) }, modifier = Modifier.align(Alignment.TopEnd)) {
                        Icon(
                            Icons.Filled.CheckCircle, contentDescription = if (on) "버릴 사진" else "버릴 사진으로 고르기",
                            tint = if (on) Color(0xFFFF5252) else Color.White.copy(alpha = 0.6f),
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onKeep(chosen.map { it.uri.toString() }.toSet()); ticked = emptySet() }, enabled = chosen.isNotEmpty()) { Text("괜찮은 사진") }
            Button(onClick = { onTrash(chosen) }, enabled = chosen.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("${chosen.size}장 휴지통으로") }
        }
    }

    viewing?.let { first ->
        val context = LocalContext.current
        val upTrashes = remember { GalleryPrefs(context).swipeUpTrashes }
        val all = remember { items }
        SwipeReview(
            all, gone, first.uri, upTrashes, keepLabel = "괜찮은 사진",
            title = { "${all.indexOf(it) + 1} / ${all.size} · 흐림" },
            strip = { all },
            trashed = { if (it.uri in ticked) true else if (it.uri in fine) false else null },
            decide = { shown, trash ->
                val oldTicked = ticked
                val oldGone = gone
                val wasFine = shown.uri in fine
                if (trash) {
                    gone = gone + shown.uri
                    ticked = ticked + shown.uri
                    if (wasFine) { fine = fine - shown.uri; onUnkeep(shown) }
                } else {
                    ticked = ticked - shown.uri
                    fine = fine + shown.uri
                    onKeep(setOf(shown.uri.toString()))
                };
                {
                    ticked = oldTicked
                    gone = oldGone
                    if (wasFine) { fine = fine + shown.uri; onKeep(setOf(shown.uri.toString())) }
                    else if (!trash) { fine = fine - shown.uri; onUnkeep(shown) }
                }
            },
            onClose = { viewing = null; fine = emptySet() },
        )
    }
}
