package com.upmera.camera.ui

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.upmera.camera.gallery.Album
import com.upmera.camera.gallery.CleanupStore
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.GalleryText
import com.upmera.camera.gallery.MediaLibrary
import com.upmera.camera.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private enum class GalleryTab(val label: String) { PHOTOS("사진"), ALBUMS("앨범"), FAVORITES("즐겨찾기"), TRASH("휴지통") }

internal val GalleryBackground = Color(0xFF0E1015)
internal val Faint = Color.White.copy(alpha = 0.65f)

/** Changes to photos that need the system's "allow?" screen first. */
open class GalleryActions(
    private val context: Context,
    private val confirm: (PendingIntent?, suspend () -> Unit) -> Unit,
    private val library: MediaLibrary,
) {
    /** Android asks once per [MAX_AT_ONCE] photos, which is as many as it takes in one go. */
    private fun inParts(items: List<GalleryItem>, ask: (List<Uri>) -> PendingIntent?, done: suspend (List<GalleryItem>) -> Unit = {}) {
        if (items.isEmpty()) return
        val now = items.take(MAX_AT_ONCE)
        confirm(ask(now.map { it.uri })) { done(now); inParts(items.drop(MAX_AT_ONCE), ask, done) }
    }

    /** [cleaned]: thrown away while cleaning up, so the photo tab shows them as a small bundle. */
    open fun trash(items: List<GalleryItem>, on: Boolean, cleaned: Boolean = false) = inParts(items, { library.trash(it, on) }) { done ->
        if (cleaned) GalleryPrefs(context).let { it.cleaned = it.cleaned + done.map { d -> d.uri.toString() } }
    }
    fun delete(items: List<GalleryItem>) = inParts(items, library::delete)
    fun favorite(items: List<GalleryItem>, on: Boolean) = inParts(items, { library.favorite(it, on) })

    /** Clockwise, by an angle for each photo. */
    fun rotate(items: List<GalleryItem>, degrees: (GalleryItem) -> Int) = inParts(items, library::write) { now ->
        val failed = withContext(Dispatchers.IO) {
            library.rotate(now, degrees).also { CleanupStore.get(context).forgetTurned((now - it.toSet()).map { d -> d.uri.toString() }.toSet()) }
        }
        toast(
            if (failed.isEmpty()) "${now.size}장을 돌렸어요"
            else "${now.size - failed.size}장을 돌렸어요 · ${failed.size}개는 돌릴 수 없는 형식이에요 (동영상·HEIC 등)",
        )
    }
    fun rename(item: GalleryItem, title: String) = confirm(library.write(listOf(item.uri))) {
        if (!withContext(Dispatchers.IO) { library.rename(item, title) }) toast("이름을 바꾸지 못했어요")
    }
    fun move(items: List<GalleryItem>, folder: String) = inParts(items, library::write) { now ->
        report(withContext(Dispatchers.IO) { library.move(now, folder) }, now.size, "옮겼어요")
    }
    suspend fun copy(items: List<GalleryItem>, folder: String) =
        report(withContext(Dispatchers.IO) { library.copy(items, folder) }, items.size, "복사했어요")

    fun share(items: List<GalleryItem>) {
        if (items.isEmpty()) return
        val mime = when {
            items.size == 1 -> items[0].mime
            items.all { it.video } -> "video/*"
            items.none { it.video } -> "image/*"
            else -> "*/*"
        }
        val send = if (items.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, items[0].uri)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(items.map { it.uri }))
        }
        send.setType(mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(send, null)) }.onFailure { toast("공유하지 못했어요. 더 적게 골라 보세요") }
    }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val MAX_AT_ONCE = 2000
    }

    private fun report(failed: Int, total: Int, done: String) =
        toast(if (failed == 0) "${total}개를 $done" else "${total - failed}개를 $done · ${failed}개는 실패")
}

/** 업 갤러리: photos by day, albums, favorites and trash. */
@Composable
fun UpGalleryScreen(onClose: () -> Unit, onCamera: () -> Unit, openCleanup: Int = 0) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { MediaLibrary(context) }
    var all by remember { mutableStateOf<List<GalleryItem>?>(null) }
    var trashed by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    val updater = remember { AppUpdater.get(context) }
    var fullAccess by remember { mutableStateOf(hasPhotoAccess(context)) }

    var tab by remember { mutableStateOf(GalleryTab.PHOTOS) }
    var album by remember { mutableStateOf<Long?>(null) }
    var search by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var viewing by remember { mutableStateOf<Uri?>(null) }
    val prefs = remember { GalleryPrefs(context) }
    var columns by remember { mutableIntStateOf(prefs.columns) }
    var settings by remember { mutableStateOf(false) }
    fun changeColumns(n: Int) { columns = n; prefs.columns = n }
    var faceVideo by remember { mutableStateOf<List<GalleryItem>?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var smiles by remember { mutableStateOf(false) }
    LaunchedEffect(openCleanup) { if (openCleanup > 0) cleaning = true }
    var menu by remember { mutableStateOf(false) }
    var turning by remember { mutableStateOf(false) }
    /** Day whose cleaned-up photos are being looked at. */
    var cleanedDay by remember { mutableStateOf<LocalDate?>(null) }
    var pickAlbum by remember { mutableStateOf(false) }
    val photosGrid = rememberLazyGridState()
    val albumsGrid = rememberLazyGridState()

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload++ }
    LaunchedEffect(Unit) { if (!fullAccess) ask.launch(photoPermissions()) }
    LifecycleResumeEffect(Unit) {
        reload++
        updater.onResume()
        onPauseOrDispose {}
    }
    LaunchedEffect(reload) {
        fullAccess = hasPhotoAccess(context)
        withContext(Dispatchers.IO) {
            val items = runCatching { library.load() }.getOrDefault(emptyList())
            val gone = runCatching { library.load(trash = true) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) { all = items; trashed = gone }
        }
    }

    var afterAllowed by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val next = afterAllowed
        afterAllowed = null
        if (result.resultCode == Activity.RESULT_OK) scope.launch {
            next?.invoke()
            selected = emptySet()
            reload++
        }
    }
    val actions = remember {
        GalleryActions(context, { request, next ->
            if (request == null) {
                Toast.makeText(context, "Android 11 이상에서 쓸 수 있어요", Toast.LENGTH_SHORT).show()
            } else {
                afterAllowed = next
                allow.launch(IntentSenderRequest.Builder(request).build())
            }
        }, library)
    }

    val items = all ?: emptyList()
    val shown = remember(items, trashed, tab, album, search) {
        val base = when (tab) {
            GalleryTab.PHOTOS -> items
            GalleryTab.ALBUMS -> album?.let { id -> items.filter { it.albumId == id } } ?: emptyList()
            GalleryTab.FAVORITES -> items.filter { it.favorite }
            GalleryTab.TRASH -> trashed
        }
        val q = search?.trim().orEmpty()
        if (q.isEmpty()) base else base.filter { GalleryText.matches(q, it.name, it.album, it.day, it.video) }
    }
    val chosen = shown.filter { it.uri in selected }
    // Also after every reload: the note of what was cleaned up may come after the list.
    val cleaned = remember(trashed, reload) {
        val known = prefs.cleaned
        val left = trashed.filter { it.uri.toString() in known }
        // Forget those restored or deleted since; not before the trash was read.
        if (all != null && left.size < known.size) prefs.cleaned = left.map { it.uri.toString() }.toSet()
        left.sortedByDescending { it.takenAt }.groupBy { it.day }
    }

    BackHandler {
        when {
            selected.isNotEmpty() -> selected = emptySet()
            search != null -> search = null
            album != null -> album = null
            tab != GalleryTab.PHOTOS -> tab = GalleryTab.PHOTOS
            else -> onClose()
        }
    }

    Surface(Modifier.fillMaxSize(), color = GalleryBackground) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected.isNotEmpty()) {
                    IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "선택 취소", tint = Color.White) }
                    Text("${chosen.size}개 선택", color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        selected = if (chosen.size == shown.size) emptySet() else shown.map { it.uri }.toSet()
                    }) { Text("전체") }
                } else if (search != null) {
                    BackButton { search = null }
                    OutlinedTextField(
                        value = search.orEmpty(), onValueChange = { search = it }, singleLine = true,
                        placeholder = { Text("날짜, 앨범, 파일 이름") }, modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                } else {
                    BackButton { if (album != null) album = null else onClose() }
                    Text(
                        if (album != null) shown.firstOrNull()?.album ?: "앨범" else "업 갤러리",
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    if (tab != GalleryTab.ALBUMS || album != null) {
                        IconButton(onClick = { search = "" }) { Icon(Icons.Filled.Search, "검색", tint = Color.White) }
                        IconButton(onClick = { changeColumns(if (columns == 6) 3 else columns + 1) }) {
                            Icon(Icons.Filled.GridView, "사진 크기 바꾸기", tint = Color.White)
                        }
                    }
                    IconButton(onClick = onCamera) { Icon(Icons.Filled.PhotoCamera, "카메라", tint = Color.White) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "더보기", tint = Color.White) }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("얼굴 변화 영상 만들기") }, onClick = {
                                menu = false
                                val folder = prefs.faceFolder
                                faceVideo = items.filter { it.folder == folder }
                            })
                            DropdownMenuItem(text = { Text("미소 모음") }, onClick = { menu = false; smiles = true })
                            DropdownMenuItem(text = { Text("사진 정리") }, onClick = { menu = false; cleaning = true })
                            DropdownMenuItem(text = { Text("설정·업데이트") }, onClick = { menu = false; settings = true })
                        }
                    }
                }
            }
            UpdateBanner(updater)
            if (!fullAccess) AccessHint()

            if (tab == GalleryTab.TRASH && trashed.isNotEmpty() && selected.isEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${trashed.size}개 · ${GalleryText.size(trashed.sumOf { it.bytes })}", color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text("남은 날이 지나면 완전히 삭제돼요", color = Faint, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { actions.delete(trashed) }) { Text("휴지통 비우기") }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (tab == GalleryTab.ALBUMS && album == null) {
                    AlbumGrid(remember(items) { library.albums(items) }, albumsGrid) { album = it.id }
                } else if (all != null && shown.isEmpty() && (tab != GalleryTab.PHOTOS || cleaned.isEmpty() || !search.isNullOrBlank())) {
                    Text(
                        when {
                            !search.isNullOrBlank() -> "찾는 사진이 없어요"
                            tab == GalleryTab.FAVORITES -> "사진을 볼 때 하트를 누르면 여기에 모여요"
                            tab == GalleryTab.TRASH -> "휴지통이 비어 있어요. 버린 사진은 30일 뒤 완전히 지워져요"
                            else -> "사진이 없어요"
                        },
                        color = Faint, modifier = Modifier.padding(24.dp),
                    )
                } else {
                    PhotoGrid(
                        shown, columns, selected, inTrash = tab == GalleryTab.TRASH,
                        state = if (tab == GalleryTab.PHOTOS && search == null) photosGrid else remember(tab, album, search) { LazyGridState() },
                        onOpen = { viewing = it.uri },
                        onSelect = { picked -> selected = if (picked.all { it in selected }) selected - picked.toSet() else selected + picked },
                        onSelection = { selected = it },
                        cleaned = if (tab == GalleryTab.PHOTOS && search.isNullOrBlank()) cleaned else emptyMap(),
                        onCleaned = { cleanedDay = it },
                    )
                }
            }

            if (selected.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF1C1F26)).horizontalScroll(rememberScrollState()).widthIn(min = LocalConfiguration.current.screenWidthDp.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    if (tab == GalleryTab.TRASH) {
                        ActionButton(Icons.Filled.RestoreFromTrash, "복원") { actions.trash(chosen, false) }
                        ActionButton(Icons.Filled.Delete, "완전히 삭제") { actions.delete(chosen) }
                    } else {
                        ActionButton(Icons.Filled.Share, "공유") { actions.share(chosen) }
                        val on = !chosen.all { it.favorite }
                        ActionButton(Icons.Filled.Favorite, if (on) "즐겨찾기" else "해제") { actions.favorite(chosen, on) }
                        ActionButton(Icons.AutoMirrored.Filled.RotateRight, "회전", enabled = chosen.any { !it.video }) { turning = true }
                        ActionButton(Icons.AutoMirrored.Filled.DriveFileMove, "이동·복사") { pickAlbum = true }
                        ActionButton(Icons.Filled.Movie, "얼굴 영상", enabled = chosen.count { !it.video } > 1) { faceVideo = chosen }
                        ActionButton(Icons.Filled.Delete, "휴지통") { actions.trash(chosen, true) }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().background(Color(0xFF15171C)), horizontalArrangement = Arrangement.SpaceEvenly) {
                    GalleryTab.entries.forEach { t ->
                        Text(
                            t.label,
                            color = if (t == tab) Accent else Faint,
                            fontWeight = if (t == tab) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.clip(RoundedCornerShape(50))
                                .clickable { tab = t; album = null; search = null }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }

    if (turning) {
        AlertDialog(
            onDismissRequest = { turning = false },
            title = { Text("${chosen.count { !it.video }}장 회전") },
            text = {
                Column {
                    listOf(90 to "오른쪽으로 90°", 180 to "180° (뒤집기)", 270 to "오른쪽으로 270° (왼쪽으로 90°)").forEach { (turn, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { turning = false; actions.rotate(chosen.filter { !it.video }) { turn } }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.RotateRight, null, modifier = Modifier.rotate(turn - 90f))
                            Text(label, modifier = Modifier.padding(start = 14.dp))
                        }
                    }
                    Text("원본 파일의 방향이 바뀌어요. 화질은 그대로예요.", color = Faint, fontSize = 12.sp)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { turning = false }) { Text("취소") } },
        )
    }
    cleanedDay?.let { day ->
        val list = cleaned[day].orEmpty()
        if (list.isEmpty()) cleanedDay = null else PhotoViewer(
            items = list, start = list[0].uri, inTrash = true, albums = emptyList(), library = library, actions = actions,
            onChanged = { reload++ }, onClose = { cleanedDay = null },
        )
    }
    if (pickAlbum) {
        AlbumPicker(
            albums = remember(items) { library.albums(items) },
            onDismiss = { pickAlbum = false },
            onPicked = { folder, copy ->
                pickAlbum = false
                if (copy) scope.launch { actions.copy(chosen, folder); selected = emptySet(); reload++ } else actions.move(chosen, folder)
            },
        )
    }

    if (settings) GallerySettingsScreen(columns, ::changeColumns, onClose = { settings = false })
    if (smiles) SmileLibraryScreen(items, onClose = { smiles = false })
    if (cleaning) CleanupScreen(items, actions, onClose = { cleaning = false })
    faceVideo?.let { list ->
        FaceVideoScreen(
            list, picked = selected.isNotEmpty(),
            onClose = { faceVideo = null; selected = emptySet() },
            onMade = { reload++ },
        )
    }

    viewing?.let { uri ->
        PhotoViewer(
            items = shown,
            start = uri,
            inTrash = tab == GalleryTab.TRASH,
            albums = remember(items) { library.albums(items) },
            library = library,
            actions = actions,
            onChanged = { reload++ },
            onClose = { viewing = null },
            all = items.takeIf { tab != GalleryTab.TRASH },
        )
    }
}

@Composable
private fun AccessHint() {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF1C1F26)).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "일부 사진만 보여요. 다른 사진도 보려면 사진 권한을 '모두 허용'해 주세요.",
            color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, modifier = Modifier.weight(1f).padding(vertical = 10.dp),
        )
        TextButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", context.packageName, null)),
            )
        }) { Text("설정") }
    }
}

@Composable
private fun PhotoGrid(
    items: List<GalleryItem>,
    columns: Int,
    selected: Set<Uri>,
    inTrash: Boolean,
    state: LazyGridState,
    onOpen: (GalleryItem) -> Unit,
    onSelect: (List<Uri>) -> Unit,
    onSelection: (Set<Uri>) -> Unit,
    cleaned: Map<LocalDate, List<GalleryItem>>,
    onCleaned: (LocalDate) -> Unit,
) {
    val days = remember(items, inTrash, cleaned) {
        if (inTrash) items.groupBy { GalleryText.left(it.expiresAt) }.toList() else {
            val byDay = items.groupBy { it.day }
            // A day stays even when all its photos were thrown away.
            (byDay.keys + cleaned.keys).sortedDescending().map { GalleryText.day(it) to byDay[it].orEmpty() }
        }
    }
    val bundles = remember(cleaned) { cleaned.entries.associate { (day, list) -> GalleryText.day(day) to (day to list) } }
    // In the order shown, which is by day.
    val uris = remember(days) { days.flatMap { (_, list) -> list.map { it.uri } } }
    val keys = remember(uris) { uris.map { it.toString() } }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxSize().then(dragSelect(state, keys, uris, selected, onSelection)),
    ) {
        days.forEach { (day, list) ->
            item(key = "day $day", span = { GridItemSpan(maxLineSpan) }, contentType = "day") {
                Row(Modifier.padding(start = 12.dp, top = 14.dp, bottom = 6.dp, end = 12.dp)) {
                    Text(day, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (selected.isNotEmpty() && list.isNotEmpty()) {
                        Text(if (inTrash) "모두" else "이 날 모두", color = Accent, fontSize = 13.sp, modifier = Modifier.clickable { onSelect(list.map { it.uri }) })
                    }
                }
            }
            items(list, key = { it.uri.toString() }, contentType = { "photo" }) { item ->
                Thumbnail(
                    item, inTrash, selecting = selected.isNotEmpty(), checked = item.uri in selected,
                    onClick = { if (selected.isNotEmpty()) onSelect(listOf(item.uri)) else onOpen(item) },
                    onLongClick = { onSelect(listOf(item.uri)) },
                )
            }
            bundles[day]?.let { (date, list) ->
                item(key = "cleaned $day", span = { GridItemSpan(maxLineSpan) }, contentType = "cleaned") { CleanedBundle(list) { onCleaned(date) } }
            }
        }
    }
}

/** Photos of a day that were thrown away while cleaning up: small, in one line, until the trash is emptied. */
@Composable
private fun CleanedBundle(list: List<GalleryItem>, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "정리한 사진 보기", onClick = onOpen).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            list.take(5).forEach { item ->
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(GalleryBackground).padding(1.dp)) {
                    ThumbnailImage(item, Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)).alpha(0.65f))
                }
            }
        }
        Text("정리한 사진 ${list.size}장", color = Faint, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
        Text("휴지통 · ${GalleryText.left(list.minOf { it.expiresAt })}", color = Faint, fontSize = 11.sp)
    }
}

@Composable
private fun AlbumGrid(albums: List<Album>, state: LazyGridState, onOpen: (Album) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3), state = state,
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(albums, key = { it.id }) { a ->
            Column(Modifier.clickable { onOpen(a) }) {
                Box(Modifier.clip(RoundedCornerShape(14.dp))) { ThumbnailImage(a.cover, Modifier.aspectRatio(1f)) }
                Text(a.name, color = Color.White, fontSize = 14.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                Text("${a.count}", color = Faint, fontSize = 12.sp)
            }
        }
    }
}

/** Existing albums plus "new album"; [onPicked] gets the folder and whether to copy. */
@Composable
internal fun AlbumPicker(albums: List<Album>, onDismiss: () -> Unit, onPicked: (String, Boolean) -> Unit) {
    var copy by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    // MediaStore lets apps put photos and videos only in these folders.
    val usable = albums.filter { it.folder.startsWith("DCIM/") || it.folder.startsWith("Pictures/") }
    val valid = name.isNotBlank() && name.none { it in "/\\:*?\"<>|" } && ".." !in name
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (copy) "어디로 복사할까요?" else "어디로 옮길까요?") },
        text = {
            Column {
                Row {
                    TextButton(onClick = { copy = false }) { Text("이동", color = if (!copy) Accent else Faint) }
                    TextButton(onClick = { copy = true }) { Text("복사", color = if (copy) Accent else Faint) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("새 앨범 이름") }, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onPicked("Pictures/${name.trim()}/", copy) }, enabled = valid) { Text("만들기") }
                }
                LazyColumn(Modifier.height(280.dp)) {
                    items(usable, key = { it.id }) { a ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPicked(a.folder, copy) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.clip(RoundedCornerShape(8.dp))) { ThumbnailImage(a.cover, Modifier.size(44.dp)) }
                            Text("${a.name} (${a.count})", modifier = Modifier.padding(start = 12.dp), maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
internal fun ActionButton(icon: ImageVector, label: String, tint: Color = Color.White, enabled: Boolean = true, onClick: () -> Unit) {
    val color = if (enabled) tint else tint.copy(alpha = 0.3f)
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, color = color, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로", tint = Color.White)
    }
}

@Composable
private fun Thumbnail(item: GalleryItem, inTrash: Boolean, selecting: Boolean, checked: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    // Holding is handled by the whole grid (see dragSelect); this is for screen readers.
    Box(Modifier.aspectRatio(1f).clickable(onClick = onClick).semantics { onLongClick("선택") { onLongClick(); true } }) {
        ThumbnailImage(item, Modifier.fillMaxSize())
        if (item.video) {
            Row(Modifier.align(Alignment.BottomStart).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PlayCircle, contentDescription = "동영상", tint = Color.White, modifier = Modifier.size(14.dp))
                Spacer(Modifier.size(3.dp))
                Text(GalleryText.duration(item.durationMs), color = Color.White, fontSize = 11.sp)
            }
        }
        if (inTrash) {
            Text(
                "${GalleryText.daysLeft(item.expiresAt)}일", color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(50)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        } else if (item.favorite) {
            Icon(
                Icons.Filled.Favorite, contentDescription = "즐겨찾기", tint = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).size(14.dp),
            )
        }
        if (selecting) {
            if (checked) Box(Modifier.fillMaxSize().background(Accent.copy(alpha = 0.3f)))
            Icon(
                Icons.Filled.CheckCircle, contentDescription = if (checked) "선택됨" else "선택 안 됨",
                tint = if (checked) Accent else Color.White.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(20.dp),
            )
        }
    }
}

@Composable
internal fun ThumbnailImage(item: GalleryItem, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    val key = "${item.uri} ${item.modified}"
    val image by produceState(thumbnails[key], key) {
        value = thumbnails[key] ?: withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(item.uri, Size(320, 320), null) }.getOrNull()
        }?.also { thumbnails.put(key, it) }
    }
    Box(modifier.background(Color(0xFF1C1F26))) {
        image?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = scale, modifier = Modifier.fillMaxSize()) }
    }
}

private val thumbnails = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

private fun photoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** Whether all photos can be read, not only the ones this app made or the user picked. */
private fun hasPhotoAccess(context: Context): Boolean = ContextCompat.checkSelfPermission(
    context,
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE,
) == PackageManager.PERMISSION_GRANTED
