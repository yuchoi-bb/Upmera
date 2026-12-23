package com.upmera.camera.ui

import android.accounts.AccountManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.AppState
import com.upmera.camera.face.EnrolledFace
import com.upmera.camera.face.FaceRecord
import com.upmera.camera.face.FaceVerdict
import com.upmera.camera.face.MatchLevel
import com.upmera.camera.face.MinFaceSize
import com.upmera.camera.face.PhotosAuth
import com.upmera.camera.face.PoseReading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private val FaceCardColor = Color(0xFF1C1F26)
private val FaceDim = Color.White.copy(alpha = 0.6f)
private val Warn = Color(0xFFFF8A65)

@Composable
fun FaceSettingsScreen(state: AppState, onBack: () -> Unit) {
    val face = state.face
    Surface(Modifier.fillMaxSize(), color = Color(0xFF0E1015)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로", tint = Color.White)
                }
                Text("얼굴 기록", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(
                Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OnOffCard(face)
                EnrollCard(face)
                CheckCard(face)
                CriteriaCard(face)
                PoseGuideCard(face)
                FolderCard(face)
                GooglePhotosCard(face)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun FaceCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(FaceCardColor, RoundedCornerShape(14.dp)).padding(16.dp),
    ) { content() }
}

@Composable
private fun Title(text: String) = Text(text, color = Color.White, fontWeight = FontWeight.SemiBold)

@Composable
private fun Body(text: String, color: Color = FaceDim) = Text(text, color = color, fontSize = 13.sp)

@Composable
private fun OnOffCard(face: FaceRecord) {
    FaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title("얼굴 기록 켜기")
                Spacer(Modifier.height(4.dp))
                Body("내 얼굴이 크게 나온 독사진은 일반 사진 폴더(DCIM/Upmera) 대신 'Pictures/${face.folderName}' 폴더에 저장해요. 다른 사람이 같이 나온 사진은 일반 폴더에 저장돼요.")
            }
            Switch(checked = face.enabled, onCheckedChange = face::updateEnabled)
        }
        if (face.enabled && face.store.faces.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Body("먼저 아래에서 내 얼굴 사진을 등록해 주세요. 등록 전에는 동작하지 않아요.", Warn)
        }
    }
}

@Composable
private fun EnrollCard(face: FaceRecord) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        result = null
        scope.launch {
            val r = face.enroll(uris)
            busy = false
            result = buildString {
                append("${r.added}장 등록했어요.")
                if (r.noFace > 0) append(" ${r.noFace}장은 얼굴(눈·입)을 찾지 못했어요.")
                if (r.notSolo > 0) append(" ${r.notSolo}장은 여러 명이 나와서 뺐어요. 혼자 나온 사진만 등록할 수 있어요.")
                if (r.failed > 0) append(" ${r.failed}장은 열지 못했어요.")
            }
        }
    }

    FaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Title("내 얼굴 등록")
            Spacer(Modifier.weight(1f))
            Text("${face.store.faces.size}장", color = if (face.store.faces.isEmpty()) Warn else Accent, fontSize = 13.sp)
        }
        Spacer(Modifier.height(4.dp))
        Body("내 얼굴이 잘 보이는 독사진을 3~5장 골라 주세요. 정면, 조금 옆, 안경 쓴 사진, 다른 조명처럼 다양할수록 잘 알아봐요. 사진은 휴대폰 안에만 보관돼요.")
        if (face.store.faces.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                face.store.faces.forEach { f -> EnrolledThumb(f, onRemove = { face.store.remove(f) }) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.Black)
                Spacer(Modifier.width(8.dp))
                Text("얼굴 찾는 중…")
            } else {
                Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("갤러리에서 사진 골라 등록")
            }
        }
        result?.let { Spacer(Modifier.height(6.dp)); Body(it, Color.White) }
        if (face.store.faces.isNotEmpty()) {
            TextButton(onClick = { face.store.clear(); result = null }, modifier = Modifier.fillMaxWidth()) {
                Text("등록한 얼굴 모두 지우기", color = FaceDim)
            }
        }
    }
}

@Composable
private fun EnrolledThumb(f: EnrolledFace, onRemove: () -> Unit) {
    val bitmap = remember(f.id) { BitmapFactory.decodeFile(f.thumbnail.path)?.asImageBitmap() }
    Box(Modifier.size(64.dp)) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = "등록한 얼굴", modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)))
        } else {
            Box(Modifier.fillMaxSize().background(Color.DarkGray, RoundedCornerShape(10.dp)))
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp).background(Color.Black.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            IconButton(onClick = onRemove, modifier = Modifier.size(20.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "이 얼굴 지우기", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun CheckCard(face: FaceRecord) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val v = face.check(uri)
            busy = false
            fun pct(x: Float) = "${(x * 100).toInt()}%"
            result = when (v) {
                null -> "사진을 열지 못했어요"
                FaceVerdict.NoFace -> "얼굴을 찾지 못했어요 → 일반 폴더에 저장될 사진이에요"
                is FaceVerdict.NotSolo -> "독사진이 아니에요 (다른 얼굴 ${v.others}명) → 일반 폴더"
                is FaceVerdict.TooSmall -> "얼굴이 작아요 (크기 ${pct(v.ratio)}, 기준 ${pct(face.minSize.ratio)}) → 일반 폴더"
                is FaceVerdict.NotMe -> "내 얼굴이 아니에요 (일치 ${pct(v.score)}, 기준 ${pct(face.level.threshold)}) → 일반 폴더"
                is FaceVerdict.Me -> "😀 내 얼굴이에요 (일치 ${pct(v.score)}, 크기 ${pct(v.ratio)}) → 얼굴 기록 폴더"
            }
        }
    }
    FaceCard {
        Title("사진으로 확인해 보기")
        Spacer(Modifier.height(4.dp))
        Body("갤러리 사진 한 장으로 내 얼굴로 인식되는지 미리 확인해요. 사진은 옮기지 않아요.")
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            enabled = !busy && face.store.faces.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.AutoMirrored.Filled.FactCheck, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(if (busy) "확인 중…" else "사진 골라서 확인")
        }
        result?.let { Spacer(Modifier.height(6.dp)); Body(it, Color.White) }
    }
}

@Composable
private fun CriteriaCard(face: FaceRecord) {
    FaceCard {
        Title("인식 기준")
        Spacer(Modifier.height(8.dp))
        Body("얼마나 닮아야 내 얼굴로 볼까요?")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MatchLevel.entries.forEach { l ->
                FilterChip(selected = face.level == l, onClick = { face.updateLevel(l) }, label = { Text(l.label) })
            }
        }
        Body(face.level.hint)
        Spacer(Modifier.height(12.dp))
        Body("얼굴이 사진에서 얼마나 커야 할까요? (얼굴 폭 ÷ 사진의 짧은 변)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MinFaceSize.entries.forEach { s ->
                FilterChip(selected = face.minSize == s, onClick = { face.updateMinSize(s) }, label = { Text(s.label) })
            }
        }
        Body("셀카는 보통 30~50%예요. 단체 사진에서 작게 나온 내 얼굴은 빼고 싶다면 '보통' 이상으로 두세요.")
    }
}

@Composable
private fun PoseGuideCard(face: FaceRecord) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val reading = face.photoPose(uri)
            busy = false
            result = when (reading) {
                is PoseReading.Solo -> {
                    face.updateTargetPitch(reading.pose.pitch)
                    "이 사진의 각도를 기준으로 정했어요."
                }
                PoseReading.Group -> "여러 명이 나온 사진이에요. 독사진을 골라 주세요."
                PoseReading.NoFace, null -> "얼굴을 찾지 못했어요. 다른 사진을 골라 주세요."
            }
        }
    }
    FaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title("셀카 각도 안내")
                Spacer(Modifier.height(4.dp))
                Body("전면 카메라에서 얼굴 각도가 맞으면 녹색, 아니면 붉은색 테두리로 알려줘요. 혼자 찍을 때만 나오고 단체사진에서는 나오지 않아요. 얼굴 기록을 꺼도 동작해요.")
            }
            Switch(checked = face.guideEnabled, onCheckedChange = face::updateGuideEnabled)
        }
        if (face.guideEnabled) {
            Spacer(Modifier.height(8.dp))
            val t = face.targetPitch.toInt()
            Body(
                "기준: " + when {
                    t == 0 -> "정면"
                    t > 0 -> "턱을 ${t}° 든 각도"
                    else -> "턱을 ${-t}° 내린 각도"
                },
                Color.White,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (busy) "각도 재는 중…" else "잘 나온 내 사진으로 기준 정하기") }
            result?.let { Spacer(Modifier.height(6.dp)); Body(it, Color.White) }
            if (face.targetPitch != 0f) {
                TextButton(
                    onClick = { face.updateTargetPitch(0f); result = null },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("정면으로 되돌리기", color = FaceDim) }
            }
        }
    }
}

@Composable
private fun FolderCard(face: FaceRecord) {
    var text by remember(face.folderName) { mutableStateOf(face.folderName) }
    var error by remember { mutableStateOf<String?>(null) }
    FaceCard {
        Title("저장 폴더")
        Spacer(Modifier.height(4.dp))
        Body("갤러리 앱에서 이 이름의 앨범으로 보여요.")
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pictures/", color = FaceDim)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = null },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { error = face.updateFolderName(text) }, enabled = text.trim() != face.folderName) {
                Text("적용")
            }
        }
        error?.let { Body(it, Warn) }
        Body("이미 저장된 사진은 옮겨지지 않아요. 새로 찍는 사진부터 적용돼요.")
    }
}

@Composable
private fun GooglePhotosCard(face: FaceRecord) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingAccount by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showSetup by remember { mutableStateOf(false) }

    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val account = pendingAccount ?: return@rememberLauncherForActivityResult
        when (val r = PhotosAuth.fromIntent(context, res.data)) {
            is PhotosAuth.Result.Token -> { face.connect(account); message = "연결했어요" }
            is PhotosAuth.Result.Failed -> message = r.message
            is PhotosAuth.Result.NeedsUser -> message = "권한을 허용하지 않았어요"
        }
        pendingAccount = null
    }
    val chooseAccount = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val name = res.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) ?: return@rememberLauncherForActivityResult
        message = "연결하는 중…"
        scope.launch {
            val r = withContext(Dispatchers.IO) { PhotosAuth.authorize(context, name) }
            when (r) {
                is PhotosAuth.Result.Token -> { face.connect(name); message = "연결했어요" }
                is PhotosAuth.Result.NeedsUser -> {
                    pendingAccount = name
                    approve.launch(IntentSenderRequest.Builder(r.intent).build())
                }
                is PhotosAuth.Result.Failed -> { message = r.message; showSetup = true }
            }
        }
    }

    FaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudUpload, contentDescription = null, tint = if (face.account != null) Accent else Color.White)
            Spacer(Modifier.width(8.dp))
            Title("Google 포토에 올리기")
        }
        Spacer(Modifier.height(4.dp))
        val account = face.account
        if (account == null) {
            Body("얼굴 기록 사진을 다른 Google 계정의 Google 포토 앨범에 자동으로 올려요. 앱은 사진을 올리고 자기 앨범을 만들 수만 있고, 그 계정의 다른 사진은 볼 수 없어요.")
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    message = null
                    chooseAccount.launch(
                        AccountManager.newChooseAccountIntent(
                            null, null, arrayOf("com.google"),
                            "얼굴 사진을 올릴 Google 계정을 고르세요", null, null, null,
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Google 계정 연결") }
        } else {
            Body("계정: $account", Color.White)
            Spacer(Modifier.height(8.dp))
            var album by remember(face.albumTitle) { mutableStateOf(face.albumTitle) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = album, onValueChange = { album = it }, singleLine = true,
                    label = { Text("앨범 이름") }, modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { face.updateAlbumTitle(album) }, enabled = album.trim() != face.albumTitle) { Text("적용") }
            }
            Spacer(Modifier.height(8.dp))
            val last = if (face.lastUploadedAt > 0) {
                " · 마지막 " + DateUtils.getRelativeTimeSpanString(face.lastUploadedAt).toString()
            } else ""
            Body("올린 사진 ${face.uploadedCount}장 · 기다리는 사진 ${face.pendingUploads}장$last", Color.White)
            if (face.pendingUploads > 0) Body("인터넷에 연결되면 자동으로 올려요.")
            face.uploadStatus?.let { Spacer(Modifier.height(4.dp)); Body(it, Warn) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { face.retryUploads(); message = "다시 시도할게요" }, modifier = Modifier.weight(1f)) {
                    Text("지금 다시 시도")
                }
                OutlinedButton(onClick = { face.disconnect(); message = null }, modifier = Modifier.weight(1f)) {
                    Text("연결 해제")
                }
            }
        }
        message?.let { Spacer(Modifier.height(6.dp)); Body(it, Color.White) }
        TextButton(onClick = { showSetup = !showSetup }) {
            Text(if (showSetup) "처음 설정 방법 닫기" else "처음 한 번 필요한 설정 (Google Cloud)", color = Accent)
        }
        if (showSetup) SetupGuide(context)
    }
}

@Composable
private fun SetupGuide(context: Context) {
    val sha1 = remember { signingSha1(context) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Body("Google 포토에 올리려면 Google이 이 앱을 알아야 해요. 컴퓨터에서 console.cloud.google.com 에 들어가 한 번만 해 주세요.", Color.White)
        Body("1. 새 프로젝트 만들기")
        Body("2. 'API 및 서비스 → 라이브러리'에서 Photos Library API 사용 설정")
        Body("3. 'OAuth 동의 화면': 외부(External) 선택, 앱 이름 입력, 범위에 photoslibrary.appendonly 추가, 테스트 사용자에 사진을 올릴 계정 추가")
        Body("4. '사용자 인증 정보 → OAuth 클라이언트 ID 만들기 → Android': 아래 패키지 이름과 SHA-1 입력")
        CopyRow("패키지 이름", context.packageName)
        CopyRow("SHA-1", sha1 ?: "읽지 못함")
        Body("5. 몇 분 뒤 'Google 계정 연결'을 누르세요. '확인되지 않은 앱' 화면이 나오면 '고급 → 이동'을 눌러 허용하면 돼요 (내가 만든 앱이라 괜찮아요).")
        Body("테스트 모드에서는 7일마다 다시 연결해야 할 수 있어요. 'OAuth 동의 화면 → 앱 게시'를 누르면 이 제한이 없어져요.")
    }
}

@Composable
private fun CopyRow(label: String, value: String) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(8.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(label, color = FaceDim, fontSize = 11.sp)
            Text(value, color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        IconButton(onClick = {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
        }) { Icon(Icons.Filled.ContentCopy, contentDescription = "$label 복사", tint = Color.White) }
    }
}

/** SHA-1 of the certificate this app is signed with, as Google Cloud wants it (AA:BB:…). */
private fun signingSha1(context: Context): String? = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    val cert = info.signingInfo!!.apkContentsSigners.first().toByteArray()
    MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
}.getOrNull()
