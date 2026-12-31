package com.upmera.camera.ui

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.upmera.camera.edit.PhotoFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A photo or video on the phone. */
data class GalleryItem(val uri: Uri, val mime: String, val video: Boolean)

private val GalleryBackground = Color(0xFF0E1015)

/** 업 갤러리: recent photos → one photo → erase parts of it. */
@Composable
fun UpGalleryScreen(onClose: () -> Unit, onOpenSystemGallery: () -> Unit) {
    val context = LocalContext.current
    var items by remember { mutableStateOf<List<GalleryItem>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var viewing by remember { mutableStateOf<GalleryItem?>(null) }
    var editing by remember { mutableStateOf(false) }
    var fullAccess by remember { mutableStateOf(hasPhotoAccess(context)) }
    val grid = rememberLazyGridState()

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { reload++ }
    LaunchedEffect(Unit) { if (!fullAccess) ask.launch(photoPermissions()) }
    LifecycleResumeEffect(Unit) {
        reload++
        onPauseOrDispose {}
    }
    LaunchedEffect(reload) {
        fullAccess = hasPhotoAccess(context)
        items = withContext(Dispatchers.IO) { runCatching { recentMedia(context) }.getOrDefault(emptyList()) }
    }

    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = GalleryBackground) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClose)
                Text("업 갤러리", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onOpenSystemGallery) { Text("갤러리 앱 열기") }
            }
            if (!fullAccess) {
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
                            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null)),
                        )
                    }) { Text("설정") }
                }
            }
            val list = items
            if (list != null && list.isEmpty()) {
                Text("사진이 없어요", color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(24.dp))
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = grid,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list ?: emptyList(), key = { it.uri.toString() }) { item ->
                    Thumbnail(item) { if (item.video) openExternally(context, item) else viewing = item }
                }
            }
        }
    }

    viewing?.let { item ->
        if (editing) {
            EraserScreen(
                uri = item.uri,
                onClose = { editing = false },
                onSaved = { saved ->
                    editing = false
                    viewing = GalleryItem(saved, "image/jpeg", false)
                    reload++
                },
            )
        } else {
            PhotoViewer(item, onClose = { viewing = null }, onEdit = { editing = true })
        }
    }
}

@Composable
internal fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로", tint = Color.White)
    }
}

@Composable
private fun Thumbnail(item: GalleryItem, onClick: () -> Unit) {
    val context = LocalContext.current
    val image by produceState(thumbnails[item.uri], item.uri) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.loadThumbnail(item.uri, Size(320, 320), null) }.getOrNull()
            }?.also { thumbnails.put(item.uri, it) }
        }
    }
    Box(Modifier.aspectRatio(1f).background(Color(0xFF1C1F26)).clickable(onClick = onClick)) {
        image?.let {
            Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (item.video) {
            Icon(
                Icons.Filled.PlayCircle, contentDescription = "동영상", tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(32.dp),
            )
        }
    }
}

@Composable
private fun PhotoViewer(item: GalleryItem, onClose: () -> Unit, onEdit: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onClose)
    val photo by produceState<Result<Bitmap>?>(null, item.uri) {
        value = withContext(Dispatchers.IO) { runCatching { PhotoFiles.load(context, item.uri, maxSide = 2048) } }
    }
    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) { BackButton(onClose) }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                photo?.onSuccess {
                    Image(it.asImageBitmap(), contentDescription = "사진", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }?.onFailure { Text("사진을 열지 못했어요", color = Color.White) }
            }
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onEdit, enabled = photo?.isSuccess == true, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("편집 (지우기)")
                }
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType(item.mime)
                        .putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { context.startActivity(Intent.createChooser(send, null)) }
                }) { Icon(Icons.Filled.Share, contentDescription = "공유") }
                OutlinedButton(onClick = { openExternally(context, item) }) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = "갤러리 앱에서 보기")
                }
            }
        }
    }
}

private val thumbnails = object : LruCache<Uri, Bitmap>(48 * 1024 * 1024) {
    override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
}

private fun openExternally(context: Context, item: GalleryItem) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(item.uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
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

/** Photos and videos, newest first. Without permission: only those this app made. */
private fun recentMedia(context: Context): List<GalleryItem> {
    val type = MediaStore.Files.FileColumns.MEDIA_TYPE
    val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
    val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
    return context.contentResolver.query(
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
        arrayOf(MediaStore.MediaColumns._ID, type, MediaStore.MediaColumns.MIME_TYPE),
        "$type IN ($image, $video)",
        null,
        "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
    )?.use { c ->
        buildList(c.count) {
            while (c.moveToNext()) {
                val isVideo = c.getInt(1) == video
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val mime = c.getString(2) ?: if (isVideo) "video/*" else "image/*"
                add(GalleryItem(ContentUris.withAppendedId(base, c.getLong(0)), mime, isVideo))
            }
        }
    } ?: emptyList()
}
