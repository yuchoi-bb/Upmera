package com.upmera.camera.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
internal fun CleanupScreen(items: List<GalleryItem>, onTrash: (List<GalleryItem>) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val store by produceState<CleanupStore?>(null) { value = withContext(Dispatchers.IO) { CleanupStore.get(context) } }
    store?.let { CleanupContent(it, items, onTrash, onClose) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupContent(store: CleanupStore, items: List<GalleryItem>, onTrash: (List<GalleryItem>) -> Unit, onClose: () -> Unit) {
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
    // The answer doesn't matter for the search, only for the message at the end.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    if (showBlurry) {
        BlurryScreen(blurry, onTrash, onKeep = { store.keepBlurry(it) }, onClose = { showBlurry = false })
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

    ExtraScreen("비슷한·흐린 사진 정리", onClose) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).background(Color(0xFF1C1F26), RoundedCornerShape(14.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val on = state != CleanupScan.State.OFF
                    Text(
                        when {
                            on && waitingForModule -> "인식 모듈을 받는 중이에요. 받으면 이어서 해요"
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
                        else "어제부터 하루씩 과거로 가며, 같은 날 사진끼리만 비교해요. 앱을 닫아도 계속하고, 다 끝나면 알림을 보내고 멈춰요.",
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
            if (blurry.isNotEmpty()) item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp)
                        .background(Color(0xFF1C1F26), RoundedCornerShape(14.dp)).clickable { showBlurry = true }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThumbnailImage(blurry[0], Modifier.size(52.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("흐린 사진", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("흔들렸거나 초점이 안 맞은 사진", color = Faint, fontSize = 13.sp)
                    }
                    Text("${blurry.size}장", color = Accent, fontWeight = FontWeight.Bold)
                }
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
                            val r = withContext(Dispatchers.Default) { CleanupScan.scan(context, store, day, photos) { ensureActive() } }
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

/** The groups of one day; the best photo of each is marked, the others are ticked for the trash. */
@Composable
private fun DayScreen(day: DayCleanup, onTrash: (List<GalleryItem>) -> Unit, onKeepAll: () -> Unit, onClose: () -> Unit) {
    var keep by remember(day.day) { mutableStateOf<Set<Uri>>(emptySet()) }
    var drop by remember(day.day) { mutableStateOf<Set<Uri>>(emptySet()) }
    /** The photo shown big, together with the others of its group. */
    var viewing by remember(day.day) { mutableStateOf<Uri?>(null) }
    val suggested = remember(day) { day.spare.map { it.uri }.toSet() }
    val chosen = day.groups.flatMap { it.items }.filter { (it.uri in suggested && it.uri !in keep) || it.uri in drop }
    val ticked = chosen.map { it.uri }.toSet()
    fun tick(item: GalleryItem, on: Boolean) {
        if (on) { drop = drop + item.uri; keep = keep - item.uri } else { keep = keep + item.uri; drop = drop - item.uri }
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
                                    .clickable(onClickLabel = "크게 보기") { viewing = item.uri },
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
        val group = day.groups.firstOrNull { g -> g.items.any { it.uri == uri } }
        if (group == null) { viewing = null; return@let }
        BigView(
            group.items, uri,
            remark = { shown -> group.items.indexOf(shown).let { if (it == group.best) "추천" else group.notes.getOrNull(it) } },
            onClose = { viewing = null },
        ) { shown ->
            val on = shown.uri in ticked
            Choice("남기기", !on, Modifier.weight(1f)) { tick(shown, false) }
            Choice("버리기", on, Modifier.weight(1f)) { tick(shown, true) }
        }
    }
}

/** One of two answers; the current one is filled. */
@Composable
private fun Choice(label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    if (chosen) Button(onClick, modifier) { Text("✓ $label") } else OutlinedButton(onClick, modifier) { Text(label) }
}

/**
 * Photos of a cleanup list full screen: swipe between them, zoom with two fingers or a
 * double tap. [remark] stands next to the position; [buttons] decide about the shown photo.
 */
@Composable
private fun BigView(
    items: List<GalleryItem>,
    start: Uri,
    remark: (GalleryItem) -> String?,
    onClose: () -> Unit,
    buttons: @Composable RowScope.(GalleryItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(items)
    val pager = rememberPagerState(items.indexOfFirst { it.uri == start }.coerceAtLeast(0)) { latest.size }
    var zoomed by remember { mutableStateOf(false) }
    LaunchedEffect(pager.settledPage) { zoomed = false }
    LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) onClose() }
    val page = pager.currentPage.coerceAtMost(items.lastIndex)
    val item = items.getOrNull(page) ?: return
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClose)
                Column(Modifier.weight(1f)) {
                    Text("${page + 1} / ${items.size}" + (remark(item)?.let { " · $it" } ?: ""), color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(GalleryText.time(item.takenAt), color = Faint, fontSize = 12.sp)
                }
            }
            HorizontalPager(
                pager, Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                key = { latest.getOrNull(it)?.uri?.toString() ?: it },
                beyondViewportPageCount = 1, pageSpacing = 12.dp, userScrollEnabled = !zoomed,
            ) { i ->
                latest.getOrNull(i)?.let { shown ->
                    ViewerPage(shown, active = i == pager.currentPage, onZoomed = { if (i == pager.currentPage) zoomed = it }, onTap = {}, onPlay = {})
                }
            }
            if (items.size > 1) Filmstrip(items, page) { scope.launch { pager.scrollToPage(it) } }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(item) }
        }
    }
}

/** Photos with nothing sharp. None is ticked at first: only a look can tell a failed photo from a wanted one. */
@Composable
private fun BlurryScreen(items: List<GalleryItem>, onTrash: (List<GalleryItem>) -> Unit, onKeep: (Set<String>) -> Unit, onClose: () -> Unit) {
    var ticked by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var viewing by remember { mutableStateOf<GalleryItem?>(null) }
    val chosen = items.filter { it.uri in ticked }
    fun flip(item: GalleryItem) { ticked = if (item.uri in ticked) ticked - item.uri else ticked + item.uri }

    ExtraScreen("흐린 사진", onClose) {
        if (items.isEmpty()) {
            Text("흐린 사진이 없어요 👍", color = Color.White, modifier = Modifier.padding(24.dp))
            return@ExtraScreen
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("사진을 누르면 크게 보고, 동그라미를 누르면 버릴 사진으로 골라요.", color = Faint, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { ticked = if (chosen.size == items.size) emptySet() else items.map { it.uri }.toSet() }) {
                Text(if (chosen.size == items.size) "모두 해제" else "모두 고르기")
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(3), Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(items, key = { it.uri.toString() }) { item ->
                val on = item.uri in ticked
                Box(Modifier.aspectRatio(1f).clickable(onClickLabel = "크게 보기") { viewing = item }) {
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
        BigView(items, first.uri, remark = { "흐림" }, onClose = { viewing = null }) { shown ->
            val on = shown.uri in ticked
            // Leaves the list, so the next photo comes up.
            OutlinedButton(onClick = { ticked = ticked - shown.uri; onKeep(setOf(shown.uri.toString())) }, modifier = Modifier.weight(1f)) { Text("괜찮은 사진") }
            Choice("버리기", on, Modifier.weight(1f)) { flip(shown) }
        }
    }
}
