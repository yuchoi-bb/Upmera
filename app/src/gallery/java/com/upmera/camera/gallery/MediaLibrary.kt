package com.upmera.camera.gallery

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A photo or video on the phone. */
data class GalleryItem(
    val uri: Uri,
    val mime: String,
    val video: Boolean,
    val name: String = "",
    val takenAt: Long = 0,
    val album: String = "",
    val albumId: Long = 0,
    /** Folder as MediaStore writes it, e.g. "DCIM/Camera/". */
    val folder: String = "",
    val bytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val favorite: Boolean = false,
    /** In the trash: when Android deletes it for good, in ms. */
    val expiresAt: Long = 0,
    /** Changes whenever the file does, so pictures of an old state aren't shown. */
    val modified: Long = 0,
) {
    val day: LocalDate get() = Instant.ofEpochMilli(takenAt).atZone(ZoneId.systemDefault()).toLocalDate()
}

data class Album(val id: Long, val name: String, val folder: String, val cover: GalleryItem, val count: Int)

object GalleryText {
    private val dayFormat = DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E)", Locale.KOREAN)

    fun day(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (d) {
        today -> "오늘"
        today.minusDays(1) -> "어제"
        else -> d.format(dayFormat)
    }

    fun time(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E) a h:mm", Locale.KOREAN))

    /**
     * When a photo was taken, in ms. Android often doesn't know for photos copied from an
     * older phone; then the file's own date is closer than the day it was copied.
     * [addedSec] and [modifiedSec] are in seconds.
     */
    fun takenAt(takenMs: Long, addedSec: Long, modifiedSec: Long): Long = when {
        takenMs > 0 -> takenMs
        modifiedSec in 1 until addedSec -> modifiedSec * 1000
        else -> addedSec * 1000
    }

    /** Started days until [expiresAt]; the trash keeps photos for 30 days. */
    fun daysLeft(expiresAt: Long, now: Long = System.currentTimeMillis()): Int {
        val day = 24 * 60 * 60 * 1000L
        return ((expiresAt - now + day - 1) / day).toInt().coerceAtLeast(0)
    }

    fun left(expiresAt: Long, now: Long = System.currentTimeMillis()): String =
        daysLeft(expiresAt, now).let { if (it == 0) "곧 삭제돼요" else "${it}일 남음" }

    fun size(bytes: Long): String =
        if (bytes >= 1_000_000) String.format(Locale.US, "%.1fMB", bytes / 1e6) else "${bytes / 1000}KB"

    fun duration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** Whether every word of [query] is in the name, album or date ("2026년 12월", "캡처", "동영상"). */
    fun matches(query: String, name: String, album: String, day: LocalDate, video: Boolean): Boolean {
        val text = "$name $album ${day.format(dayFormat)} $day ${if (video) "동영상 비디오" else "사진"}".lowercase()
        return query.lowercase().split(' ').filter { it.isNotEmpty() }.all { it in text }
    }
}

/** Reads and changes the phone's photos and videos. Blocking unless noted. */
class MediaLibrary(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    /** Newest first. Without permission: only what this app made. */
    fun load(trash: Boolean = false): List<GalleryItem> {
        val modern = Build.VERSION.SDK_INT >= 30
        if (trash && !modern) return emptyList()
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val columns = listOf(
            MediaStore.MediaColumns._ID, type, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.DATE_MODIFIED,
        ) + if (modern) listOf(MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.DATE_EXPIRES) else emptyList()
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "$type IN ($image, $video)")
            if (trash) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val items = resolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns.toTypedArray(), query, null,
        )?.use { c ->
            buildList(c.count) {
                while (c.moveToNext()) {
                    val isVideo = c.getInt(1) == video
                    val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    add(
                        GalleryItem(
                            uri = ContentUris.withAppendedId(base, c.getLong(0)),
                            mime = c.getString(2) ?: if (isVideo) "video/*" else "image/*",
                            video = isVideo,
                            name = c.getString(3) ?: "",
                            takenAt = GalleryText.takenAt(c.getLong(4), c.getLong(5), c.getLong(13)),
                            album = c.getString(6) ?: "내부 저장소",
                            albumId = c.getLong(7),
                            folder = c.getString(8) ?: "",
                            bytes = c.getLong(9),
                            width = c.getInt(10),
                            height = c.getInt(11),
                            durationMs = c.getLong(12),
                            favorite = modern && c.getInt(14) == 1,
                            modified = c.getLong(13),
                            expiresAt = if (trash) c.getLong(15) * 1000 else 0,
                        ),
                    )
                }
            }
        } ?: emptyList()
        // In the trash, what goes first comes first.
        return if (trash) items.sortedBy { it.expiresAt } else items.sortedByDescending { it.takenAt }
    }

    fun albums(items: List<GalleryItem>): List<Album> = items.groupBy { it.albumId }
        .map { (id, list) -> Album(id, list[0].album, list[0].folder, list[0], list.size) }
        .sortedByDescending { it.count }

    // Each of these returns the system's confirmation screen, or null before Android 11.

    fun trash(uris: List<Uri>, on: Boolean): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createTrashRequest(resolver, uris, on) else null

    fun delete(uris: List<Uri>): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createDeleteRequest(resolver, uris) else null

    fun favorite(uris: List<Uri>, on: Boolean): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createFavoriteRequest(resolver, uris, on) else null

    fun write(uris: List<Uri>): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createWriteRequest(resolver, uris) else null

    /** After the user allowed [write]. Returns how many could not be moved. */
    fun move(items: List<GalleryItem>, folder: String): Int = items.count { item ->
        runCatching {
            resolver.update(item.uri, ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, folder) }, null, null)
        }.getOrDefault(0) == 0
    }

    /** Returns how many could not be copied. */
    fun copy(items: List<GalleryItem>, folder: String): Int = items.count { runCatching { copy(it, folder) }.isFailure }

    private fun copy(item: GalleryItem, folder: String) {
        val base = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val target = resolver.insert(
            base,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        ) ?: throw IOException("cannot create file")
        try {
            resolver.openInputStream(item.uri)!!.use { input -> resolver.openOutputStream(target)!!.use { input.copyTo(it) } }
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw e
        }
    }

    /**
     * Turns photos clockwise by [degrees], after the user allowed [write]. Only the note in
     * the file that says which way is up changes, so no quality is lost. Returns the photos
     * that could not be turned (videos, and formats without such a note, like HEIC).
     */
    fun rotate(items: List<GalleryItem>, degrees: (GalleryItem) -> Int): List<GalleryItem> {
        val done = mutableListOf<GalleryItem>()
        for (item in items) if (!item.video) runCatching {
            resolver.openFileDescriptor(item.uri, "rw")!!.use { fd ->
                val exif = ExifInterface(fd.fileDescriptor)
                // Without a note (pictures from messengers), rotate() would silently do nothing.
                if (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) == ExifInterface.ORIENTATION_UNDEFINED) {
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                }
                exif.rotate(degrees(item))
                // Saving makes the file look new; keep photos without a date on their day.
                if (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null && item.takenAt > 0) {
                    val t = Instant.ofEpochMilli(item.takenAt).atZone(ZoneId.systemDefault())
                    exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, t.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)))
                    exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, t.format(DateTimeFormatter.ofPattern("xxx", Locale.US)))
                }
                exif.saveAttributes()
            }
            done += item
        }.onFailure { android.util.Log.w("MediaLibrary", "cannot turn ${item.name}", it) }
        rescan(done)
        return items - done.toSet()
    }

    /** Lets Android read changed files again, and waits for it. */
    private fun rescan(items: List<GalleryItem>) {
        val paths = items.mapNotNull { item ->
            @Suppress("DEPRECATION") // only to name the file to the scanner
            resolver.query(item.uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }
        if (paths.isEmpty()) return
        val left = CountDownLatch(paths.size)
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ -> left.countDown() }
        left.await(10L + paths.size / 5, TimeUnit.SECONDS)
    }

    /** After the user allowed [write]. The file type stays as it is. */
    fun rename(item: GalleryItem, title: String): Boolean {
        val extension = item.name.substringAfterLast('.', "")
        val name = if (extension.isEmpty()) title else "$title.$extension"
        return runCatching {
            resolver.update(item.uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }, null, null) > 0
        }.getOrDefault(false)
    }

    /** Label and value pairs for the info screen. */
    fun details(item: GalleryItem): List<Pair<String, String>> = buildList {
        add("날짜" to GalleryText.time(item.takenAt))
        add("이름" to item.name)
        add("위치" to item.folder)
        add("크기" to GalleryText.size(item.bytes) + if (item.width > 0) " · ${item.width}×${item.height}" else "")
        if (item.video) add("길이" to GalleryText.duration(item.durationMs))
        else runCatching {
            val exif = resolver.openInputStream(item.uri)!!.use { ExifInterface(it) }
            val camera = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ")
            if (camera.isNotBlank()) add("카메라" to camera)
            val shot = buildList {
                exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { add("F$it") }
                exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }
                    ?.let { add(if (it < 0.5) "1/${Math.round(1 / it)}초" else String.format(Locale.US, "%.1f초", it)) }
                exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let { add("ISO $it") }
                exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { add(String.format(Locale.US, "%.1fmm", it)) }
            }
            if (shot.isNotEmpty()) add("촬영 정보" to shot.joinToString(" · "))
        }
    }
}
