package com.upmera.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.upmera.camera.update.AppUpdater
import com.upmera.camera.update.AppUpdater.State

/** Slim banner under the camera top bar while an update is found / installing. */
@Composable
fun UpdateBanner(updater: AppUpdater) {
    val state = updater.state
    val text: String
    var actionLabel: String? = null
    var action: () -> Unit = {}
    var progress: Float? = null
    when (state) {
        is State.Available -> {
            text = "새 버전 ${state.release.version}이 있어요"
            actionLabel = "설치"
            action = { updater.install(state.release) }
        }
        is State.NeedsPermission -> {
            text = "업데이트하려면 ‘이 출처 허용’을 켜주세요"
            actionLabel = "설정 열기"
            action = updater::openInstallPermissionSettings
        }
        is State.Downloading -> {
            text = "새 버전 ${state.release.version} 내려받는 중…"
            progress = state.progress
        }
        is State.Waiting -> text = "새 버전 ${state.release.version}을 받았어요. 하던 작업이 끝나면 설치해요"
        is State.Installing -> text = "설치 중… 앱이 잠시 닫히면 다시 열어주세요"
        is State.Failed -> {
            text = state.message
            actionLabel = "닫기"
            action = updater::dismiss
        }
        else -> return
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(Color(0xFF23262E), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            actionLabel?.let { TextButton(onClick = action) { Text(it) } }
        }
        progress?.let {
            LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
    }
}

/** Update section of the settings screen. */
@Composable
fun UpdateCard(updater: AppUpdater) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1F26), RoundedCornerShape(14.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("앱 업데이트", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("현재 버전 ${updater.currentVersion}", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("자동 업데이트", color = Color.White)
                Text(
                    "앱을 열 때 새 버전이 있으면 내려받아 설치해요. 녹화나 편집 중에는 끝날 때까지 기다려요.",
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = updater.autoInstall, onCheckedChange = updater::updateAutoInstall)
        }
        Spacer(Modifier.height(8.dp))
        val status = when (val s = updater.state) {
            State.Checking -> "확인 중…"
            State.UpToDate -> "최신 버전이에요"
            is State.Available -> "새 버전 ${s.release.version}이 있어요"
            is State.NeedsPermission -> "‘이 출처 허용’이 필요해요"
            is State.Downloading -> "내려받는 중 ${(s.progress * 100).toInt()}%"
            is State.Waiting -> "받아 뒀어요. 하던 작업이 끝나면 설치해요"
            is State.Installing -> "설치 중…"
            is State.Failed -> s.message
            State.Idle -> null
        }
        status?.let { Text(it, color = Accent, fontSize = 13.sp) }
        Row {
            OutlinedButton(onClick = { updater.check(manual = true) }) { Text("지금 확인") }
            (updater.state as? State.Available)?.let { s ->
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { updater.install(s.release) }) { Text("설치") }
            }
        }
    }
}
