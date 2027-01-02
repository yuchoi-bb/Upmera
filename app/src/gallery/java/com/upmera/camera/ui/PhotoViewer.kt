package com.upmera.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Mood
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.upmera.camera.edit.PhotoFiles
import com.upmera.camera.gallery.Album
import com.upmera.camera.gallery.GalleryItem
import com.upmera.camera.gallery.GalleryText
import com.upmera.camera.gallery.MediaLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One photo at a time; swipe for the ones before and after, which the strip below shows too. */
@Composable
internal fun PhotoViewer(
    items: List<GalleryItem>,
    start: Uri,
    inTrash: Boolean,
    albums: List<Album>,
    library: MediaLibrary,
    actions: GalleryActions,
    onChanged: () -> Unit,
    onClose: () -> Unit,
    /** Where to look for smiles; null without that button (trash, and the results themselves). */
    all: List<GalleryItem>? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(items)
    val pager = rememberPagerState(items.indexOfFirst { it.uri == start }.coerceAtLeast(0)) { latest.size }
    /** Stays on the same photo when the list changes around it. */
    var current by remember { mutableStateOf(start) }
    var zoomed by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var slideshow by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GalleryItem?>(null) }
    var playing by remember { mutableStateOf<GalleryItem?>(null) }
    var info by remember { mutableStateOf<GalleryItem?>(null) }
    var renaming by remember { mutableStateOf<GalleryItem?>(null) }
    var reading by remember { mutableStateOf<GalleryItem?>(null) }
    var moving by remember { mutableStateOf<GalleryItem?>(null) }
    var smiling by remember { mutableStateOf<GalleryItem?>(null) }

    BackHandler { if (slideshow) { slideshow = false; controls = true } else onClose() }
    LaunchedEffect(items) {
        if (items.isEmpty()) { onClose(); return@LaunchedEffect }
        val i = items.indexOfFirst { it.uri == current }
        if (i < 0) current = items[pager.currentPage.coerceAtMost(items.lastIndex)].uri // it was removed
        else if (i != pager.currentPage) pager.scrollToPage(i)
    }
    LaunchedEffect(pager.settledPage) { latest.getOrNull(pager.settledPage)?.let { current = it.uri }; zoomed = false }
    LaunchedEffect(slideshow) {
        while (slideshow) {
            delay(3_000)
            if (latest.isEmpty()) break
            val next = (pager.currentPage + 1) % latest.size
            if (next == 0) pager.scrollToPage(0) else pager.animateScrollToPage(next)
        }
    }
    // After removing the last photo the pager is one page behind for a moment.
    val item = items.getOrNull(pager.currentPage.coerceAtMost(items.lastIndex)) ?: return

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Box(Modifier.fillMaxSize()) {
            HorizontalPager(
                state = pager,
                key = { latest.getOrNull(it)?.uri?.toString() ?: it },
                beyondViewportPageCount = 1,
                pageSpacing = 12.dp,
                userScrollEnabled = !zoomed,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val shown = latest.getOrNull(page)
                if (shown != null) {
                    ViewerPage(
                        shown,
                        active = page == pager.currentPage,
                        onZoomed = { if (page == pager.currentPage) zoomed = it },
                        onTap = {
                            if (slideshow) { slideshow = false; controls = true } else controls = !controls
                        },
                        onPlay = { playing = shown },
                    )
                }
            }

            if (controls && !slideshow) {
                ViewerTopBar(item, inTrash, onClose, onFavorite = { actions.favorite(listOf(item), !item.favorite) }) { choice ->
                    when (choice) {
                        ViewerMenu.INFO -> info = item
                        ViewerMenu.SLIDESHOW -> slideshow = true
                        ViewerMenu.RENAME -> renaming = item
                        ViewerMenu.MOVE -> moving = item
                        ViewerMenu.TEXT -> reading = item
                        ViewerMenu.ROTATE -> actions.rotate(listOf(item)) { 90 }
                        ViewerMenu.WALLPAPER -> open(
                            Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(item.uri, item.mime).putExtra("mimeType", item.mime), context, actions,
                        )
                        ViewerMenu.OPEN_WITH -> open(Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, item.mime), context, actions)
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding(),
                ) {
                    Filmstrip(items, pager.currentPage) { scope.launch { pager.scrollToPage(it) } }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (inTrash) {
                            ActionButton(Icons.Filled.RestoreFromTrash, "복원") { actions.trash(listOf(item), false) }
                            ActionButton(Icons.Filled.Delete, "완전히 삭제") { actions.delete(listOf(item)) }
                        } else {
                            ActionButton(Icons.Filled.AutoFixHigh, "편집", enabled = !item.video) { editing = item }
                            if (all != null) ActionButton(Icons.Filled.Mood, "웃는 얼굴", enabled = !item.video) { smiling = item }
                            ActionButton(Icons.Filled.Share, "공유") { actions.share(listOf(item)) }
                            ActionButton(Icons.Filled.Delete, "휴지통") { actions.trash(listOf(item), true) }
                        }
                    }
                }
            }
        }
    }

    info?.let { shown ->
        val details by produceState<List<Pair<String, String>>>(emptyList(), shown.uri) {
            value = withContext(Dispatchers.IO) { library.details(shown) }
        }
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text("상세 정보") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    details.forEach { (label, value) ->
                        Column { Text(label, color = Faint, fontSize = 12.sp); Text(value, fontSize = 14.sp) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { info = null }) { Text("닫기") } },
        )
    }
    renaming?.let { target ->
        var title by remember(target.uri) { mutableStateOf(target.name.substringBeforeLast('.')) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("이름 변경") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true) },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() && title.none { it in "/\\:*?\"<>|" },
                    onClick = { renaming = null; actions.rename(target, title.trim()) },
                ) { Text("바꾸기") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("취소") } },
        )
    }
    moving?.let { target ->
        AlbumPicker(albums, onDismiss = { moving = null }) { folder, copy ->
            moving = null
            if (copy) scope.launch { actions.copy(listOf(target), folder); onChanged() } else actions.move(listOf(target), folder)
        }
    }
    reading?.let { PhotoTextDialog(it) { reading = null } }
    smiling?.let { target ->
        SmileScreen(target, all.orEmpty(), albums, library, actions, onChanged, onClose = { smiling = null })
    }
    playing?.let { VideoPlayer(it.uri) { playing = null } }
    editing?.let { target ->
        EditorScreen(
            uri = target.uri,
            onClose = { editing = null },
            onSaved = { saved ->
                editing = null
                current = saved // shown as soon as the list has it
                actions.toast("새 사진으로 저장했어요. 원본은 그대로예요")
                onChanged()
            },
        )
    }
}

private fun open(intent: Intent, context: android.content.Context, actions: GalleryActions) {
    runCatching {
        context.startActivity(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
    }.onFailure { actions.toast("열 수 있는 앱이 없어요") }
}

private enum class ViewerMenu(val label: String, val photoOnly: Boolean = false) {
    INFO("상세 정보"), SLIDESHOW("슬라이드쇼"), RENAME("이름 변경"), ROTATE("오른쪽으로 90° 회전", photoOnly = true), MOVE("앨범으로 이동·복사"),
    TEXT("글자 복사", photoOnly = true), WALLPAPER("배경화면으로 설정", photoOnly = true), OPEN_WITH("다른 앱으로 열기"),
}

@Composable
private fun ViewerTopBar(item: GalleryItem, inTrash: Boolean, onClose: () -> Unit, onFavorite: () -> Unit, onMenu: (ViewerMenu) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).statusBarsPadding().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClose)
        Column(Modifier.weight(1f)) {
            Text(GalleryText.time(item.takenAt), color = Color.White, fontSize = 14.sp, maxLines = 1)
            Text(if (inTrash) GalleryText.left(item.expiresAt) else item.album, color = Faint, fontSize = 12.sp, maxLines = 1)
        }
        if (!inTrash) {
            IconButton(onClick = onFavorite) {
                Icon(
                    if (item.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = if (item.favorite) "즐겨찾기 해제" else "즐겨찾기",
                    tint = if (item.favorite) Color(0xFFFF5252) else Color.White,
                )
            }
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "더보기", tint = Color.White) }
                DropdownMenu(open, onDismissRequest = { open = false }) {
                    ViewerMenu.entries.filter { !it.photoOnly || !item.video }.forEach { m ->
                        DropdownMenuItem(text = { Text(m.label) }, onClick = { open = false; onMenu(m) })
                    }
                }
            }
        }
    }
}

/** Neighbouring photos in a row, the current one in the middle. */
@Composable
internal fun Filmstrip(items: List<GalleryItem>, current: Int, onPick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        val state = rememberLazyListState(initialFirstVisibleItemIndex = current)
        LaunchedEffect(current) { state.animateScrollToItem(current) }
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = (maxWidth - 48.dp) / 2),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            itemsIndexed(items, key = { _, it -> it.uri.toString() }) { i, item ->
                ThumbnailImage(
                    item,
                    Modifier.size(48.dp)
                        .then(if (i == current) Modifier.border(2.dp, Accent) else Modifier)
                        .padding(if (i == current) 2.dp else 0.dp)
                        .clickable { onPick(i) },
                )
            }
        }
    }
}

/** A photo that can be zoomed with two fingers or a double tap, or a video's first picture. */
@Composable
internal fun ViewerPage(item: GalleryItem, active: Boolean, onZoomed: (Boolean) -> Unit, onTap: () -> Unit, onPlay: () -> Unit) {
    val context = LocalContext.current
    val photo by produceState<Result<Bitmap>?>(null, item.uri, item.modified) {
        if (!item.video) value = withContext(Dispatchers.IO) { runCatching { PhotoFiles.load(context, item.uri, maxSide = 2560) } }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(active) { if (!active) { zoom = 1f; pan = Offset.Zero } }
    val tap by rememberUpdatedState(onTap)
    val zoomChanged by rememberUpdatedState(onZoomed)

    Box(
        Modifier.fillMaxSize()
            .pointerInput(item.video) {
                detectTapGestures(
                    onTap = { tap() },
                    onDoubleTap = { p ->
                        if (!item.video) {
                            if (zoom > 1f) { zoom = 1f; pan = Offset.Zero } else {
                                zoom = 2.5f
                                pan = (Offset(size.width / 2f, size.height / 2f) - p) * 1.5f
                            }
                            zoomChanged(zoom > 1f)
                        }
                    },
                )
            }
            .pointerInput(item.video) {
                if (item.video) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        // One finger on an unzoomed photo is left to the pager.
                        if (fingers >= 2 || zoom > 1f) {
                            val next = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                            val center = event.calculateCentroid(useCurrent = false)
                            if (center != Offset.Unspecified) {
                                val fromMiddle = center - Offset(size.width / 2f, size.height / 2f)
                                pan = fromMiddle - (fromMiddle - pan) * (next / zoom) + event.calculatePan()
                            }
                            zoom = next
                            val limitX = size.width * (zoom - 1) / 2
                            val limitY = size.height * (zoom - 1) / 2
                            pan = Offset(pan.x.coerceIn(-limitX, limitX), pan.y.coerceIn(-limitY, limitY))
                            zoomChanged(zoom > 1f)
                            if (event.calculatePan() != Offset.Zero || fingers >= 2) event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = photo?.getOrNull()
        if (bitmap != null) {
            Image(
                bitmap.asImageBitmap(), contentDescription = item.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom; scaleY = zoom
                    translationX = pan.x; translationY = pan.y
                },
            )
        } else {
            // The small picture right away, until the sharp one is loaded.
            ThumbnailImage(item, Modifier.fillMaxSize(), ContentScale.Fit)
            if (photo?.isFailure == true) Text("사진을 열지 못했어요", color = Color.White)
        }
        if (item.video) {
            IconButton(onClick = onPlay, modifier = Modifier.size(72.dp)) {
                Icon(Icons.Filled.PlayCircle, contentDescription = "재생", tint = Color.White, modifier = Modifier.size(72.dp))
            }
        }
    }
}

@Composable
private fun VideoPlayer(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = {
                    VideoView(context).apply {
                        setMediaController(MediaController(context).also { it.setAnchorView(this) })
                        setVideoURI(uri)
                        setOnCompletionListener { onClose() }
                        start()
                    }
                },
                onRelease = { it.stopPlayback() },
            )
            Box(Modifier.align(Alignment.TopStart).statusBarsPadding()) { BackButton(onClose) }
        }
    }
}
