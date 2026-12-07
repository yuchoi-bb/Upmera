package com.upmera.camera.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.upmera.camera.AppState
import com.upmera.camera.scan.BarcodeResult
import com.upmera.camera.scan.DocumentScans
import com.upmera.camera.scan.SavedScan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CardBg = Color(0xF0181B22)

/**
 * Registers the document scanner launcher in [state] and shows the result of
 * the last scan. Kept composed with the camera screen.
 */
@Composable
fun DocumentScanHost(state: AppState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<SavedScan?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val result = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
            ?: return@rememberLauncherForActivityResult
        scope.launch {
            val scan = withContext(Dispatchers.IO) { DocumentScans.save(context, result) }
            saved = scan
            state.camera.refreshLatestMedia()
            if (scan.pageUris.isEmpty() && scan.pdfUri == null) {
                state.camera.message = "스캔한 문서를 저장하지 못했어요"
            }
        }
    }

    DisposableEffect(activity) {
        state.launchDocumentScan = launch@{
            val host = activity ?: return@launch
            DocumentScans.startIntent(host)
                .addOnSuccessListener { launcher.launch(IntentSenderRequest.Builder(it).build()) }
                .addOnFailureListener {
                    state.camera.message = "문서 스캐너를 열지 못했어요 (${it.message})"
                }
        }
        onDispose { state.launchDocumentScan = null }
    }

    saved?.let { scan -> ScanResultCard(scan, onDismiss = { saved = null }, modifier = modifier) }
}

@Composable
private fun ScanResultCard(scan: SavedScan, onDismiss: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    ResultCard(
        icon = { Icon(Icons.Filled.Description, contentDescription = null, tint = Accent) },
        title = "문서 ${scan.pageUris.size}쪽 저장됨",
        body = buildString {
            if (scan.pageUris.isNotEmpty()) append("사진: 갤러리 › DCIM/Upmera/Scans")
            if (scan.pdfUri != null) {
                if (isNotEmpty()) append("\n")
                append("PDF: 내 파일 › 다운로드 › Upmera")
            }
        },
        onDismiss = onDismiss,
        modifier = modifier,
    ) {
        scan.pdfUri?.let { pdf ->
            Button(onClick = { open(context, Intent(Intent.ACTION_VIEW).setDataAndType(pdf, "application/pdf")) }) {
                Text("PDF 열기")
            }
            OutlinedButton(onClick = { share(context, pdf, "application/pdf") }) { Text("공유") }
        }
        if (scan.pdfUri == null) {
            scan.pageUris.firstOrNull()?.let { page ->
                Button(onClick = { open(context, Intent(Intent.ACTION_VIEW).setDataAndType(page, "image/jpeg")) }) {
                    Text("보기")
                }
            }
        }
    }
}

/** Result of barcode mode: what was read and what to do with it. */
@Composable
fun BarcodeResultCard(result: BarcodeResult, onRescan: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    ResultCard(
        icon = { Icon(Icons.Filled.QrCodeScanner, contentDescription = null, tint = Accent) },
        title = "${result.kind} · ${result.format}",
        body = result.text,
        onDismiss = onRescan,
        modifier = modifier,
    ) {
        if (result.actionLabel != null && result.actionIntent != null) {
            Button(onClick = { open(context, result.actionIntent) }) { Text(result.actionLabel) }
        }
        OutlinedButton(onClick = {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("Upmera", result.copyText))
        }) { Text("복사") }
        OutlinedButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, result.raw)
            open(context, Intent.createChooser(send, null))
        }) { Text("공유") }
    }
}

/** Hint shown in the preview for the scan modes. */
@Composable
fun ScanHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        fontSize = 13.sp,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
private fun ResultCard(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    onDismiss: () -> Unit,
    modifier: Modifier,
    actions: @Composable () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(12.dp)
            .background(CardBg, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(8.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = "닫기", tint = Color.White.copy(alpha = 0.7f))
            }
        }
        Text(
            body,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 14.sp,
            maxLines = 6,
            modifier = Modifier
                .padding(end = 12.dp)
                .verticalScroll(rememberScrollState()),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: ActivityNotFoundException) {
        // Nothing on the phone handles it; nothing else to do.
    } catch (_: SecurityException) {
    }
}

private fun share(context: Context, uri: Uri, mime: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    open(context, Intent.createChooser(send, null))
}

/** Small icon for the shutter in scan modes. */
@Composable
fun ScanShutterIcon(barcode: Boolean) {
    Icon(
        if (barcode) Icons.Filled.QrCodeScanner else Icons.Filled.Description,
        contentDescription = if (barcode) "다시 읽기" else "문서 스캔",
        tint = if (barcode) Color.White else Color.Black,
        modifier = Modifier.size(30.dp),
    )
}
