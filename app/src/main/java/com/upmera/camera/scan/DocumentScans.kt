package com.upmera.camera.scan

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A finished document scan as saved on the phone. */
data class SavedScan(val pageUris: List<Uri>, val pdfUri: Uri?)

/**
 * Document scanning with ML Kit's scanner (edge detection, crop, rotate,
 * filters, multiple pages). Pages are saved as JPEG in DCIM/Upmera/Scans and
 * as one PDF in Download/Upmera.
 */
object DocumentScans {

    private val options = GmsDocumentScannerOptions.Builder()
        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
        .setGalleryImportAllowed(true)
        .setPageLimit(30)
        .setResultFormats(
            GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
            GmsDocumentScannerOptions.RESULT_FORMAT_PDF,
        )
        .build()

    fun startIntent(activity: Activity): Task<IntentSender> =
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)

    /** Copies the scanner's output into shared storage. Run off the main thread. */
    fun save(context: Context, result: GmsDocumentScanningResult): SavedScan {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

        val pages = result.pages.orEmpty().mapIndexedNotNull { i, page ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "SCAN_${stamp}_${i + 1}.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/Upmera/Scans")
            }
            copy(context, page.imageUri, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        }

        val pdf = result.pdf?.let { pdf ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "SCAN_$stamp.pdf")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Upmera")
            }
            copy(context, pdf.uri, MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }
        return SavedScan(pages, pdf)
    }

    private fun copy(context: Context, source: Uri, collection: Uri, values: ContentValues): Uri? {
        val resolver = context.contentResolver
        val target = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openInputStream(source).use { input ->
                resolver.openOutputStream(target).use { output ->
                    requireNotNull(input).copyTo(requireNotNull(output))
                }
            }
            target
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            null
        }
    }
}
